from __future__ import annotations

import time
import uuid
from sqlalchemy import JSON, Boolean, Float, ForeignKey, Index, Integer, String, Text, UniqueConstraint, cast, delete, event, func, select, update
from sqlalchemy.ext.asyncio import async_sessionmaker, create_async_engine
from sqlalchemy.orm import DeclarativeBase, Mapped, mapped_column


class Base(DeclarativeBase):
    pass


class Conversation(Base):
    __tablename__ = "conversations"
    id: Mapped[str] = mapped_column(String(36), primary_key=True)
    owner: Mapped[str] = mapped_column(String(64), index=True)
    title: Mapped[str] = mapped_column(String(120), default="新对话")
    created_at: Mapped[float] = mapped_column(Float)
    updated_at: Mapped[float] = mapped_column(Float)
    active_turn: Mapped[str | None] = mapped_column(String(36), nullable=True)
    lease_until: Mapped[float] = mapped_column(Float, default=0)
    cancel_requested: Mapped[bool] = mapped_column(Boolean, default=False)
    __table_args__ = (Index("ix_owner_updated", "owner", "updated_at"),)


class Message(Base):
    __tablename__ = "messages"
    id: Mapped[str] = mapped_column(String(36), primary_key=True)
    conversation_id: Mapped[str] = mapped_column(ForeignKey("conversations.id", ondelete="CASCADE"), index=True)
    request_id: Mapped[str] = mapped_column(String(36))
    role: Mapped[str] = mapped_column(String(16))
    content: Mapped[str] = mapped_column(Text, default="")
    status: Mapped[str] = mapped_column(String(20), default="completed")
    citations: Mapped[list] = mapped_column(JSON, default=list)
    steps: Mapped[list] = mapped_column(JSON, default=list)
    feedback: Mapped[int] = mapped_column(Integer, default=0)
    created_at: Mapped[float] = mapped_column(Float)
    __table_args__ = (UniqueConstraint("conversation_id", "request_id", "role"), Index("ix_conversation_created", "conversation_id", "created_at"))


def conversation_dict(row: Conversation):
    return {"id": row.id, "title": row.title, "created_at": row.created_at, "updated_at": row.updated_at, "generating": bool(row.active_turn)}


def message_dict(row: Message):
    return {"id": row.id, "role": row.role, "content": row.content, "status": row.status,
            "citations": row.citations, "steps": row.steps, "feedback": row.feedback, "created_at": row.created_at}


class Database:
    def __init__(self, settings):
        options = {"pool_pre_ping": True}
        if not settings.database_url.startswith("sqlite"):
            options.update(pool_size=settings.db_pool_size, max_overflow=5, pool_timeout=10, pool_recycle=1800)
        self.engine = create_async_engine(settings.database_url, **options)
        if settings.database_url.startswith("sqlite"):
            @event.listens_for(self.engine.sync_engine, "connect")
            def configure(connection, _):
                cursor = connection.cursor()
                cursor.execute("PRAGMA foreign_keys=ON")
                cursor.execute("PRAGMA journal_mode=WAL")
                cursor.execute("PRAGMA busy_timeout=10000")
                cursor.close()
        self.sessions = async_sessionmaker(self.engine, expire_on_commit=False)

    def epoch(self):
        if self.engine.dialect.name == "postgresql":
            return cast(func.extract("epoch", func.clock_timestamp()), Float)
        return (func.julianday("now") - 2440587.5) * 86400.0

    async def initialize(self):
        async with self.engine.begin() as connection:
            # Only the first deploying worker should perform schema setup in production.
            if connection.dialect.name == "postgresql":
                from sqlalchemy import text
                await connection.execute(text("SELECT pg_advisory_xact_lock(738146902)"))
            await connection.run_sync(Base.metadata.create_all)

    async def close(self):
        await self.engine.dispose()

    async def create_conversation(self, owner):
        now = time.time()
        row = Conversation(id=str(uuid.uuid4()), owner=owner, title="新对话", created_at=now, updated_at=now)
        async with self.sessions.begin() as session:
            session.add(row)
        return conversation_dict(row)

    async def conversations(self, owner):
        async with self.sessions() as session:
            rows = (await session.scalars(select(Conversation).where(Conversation.owner == owner).order_by(Conversation.updated_at.desc()).limit(200))).all()
            return [conversation_dict(row) for row in rows]

    async def get(self, owner, conv_id):
        async with self.sessions() as session:
            row = await session.scalar(select(Conversation).where(Conversation.id == conv_id, Conversation.owner == owner))
            return conversation_dict(row) if row else None

    async def messages(self, owner, conv_id, before=None, limit=50):
        async with self.sessions() as session:
            if not await session.scalar(select(Conversation.id).where(Conversation.id == conv_id, Conversation.owner == owner)):
                return None
            query = select(Message).where(Message.conversation_id == conv_id)
            if before is not None:
                query = query.where(Message.created_at < before)
            rows = (await session.scalars(query.order_by(Message.created_at.desc()).limit(limit + 1))).all()
            return {"messages": [message_dict(row) for row in reversed(rows[:limit])], "has_more": len(rows) > limit}

    async def mutate(self, owner, conv_id, title=None, remove=False):
        async with self.sessions.begin() as session:
            condition = (Conversation.id == conv_id, Conversation.owner == owner, Conversation.active_turn.is_(None))
            stmt = delete(Conversation).where(*condition) if remove else update(Conversation).where(*condition).values(title=title, updated_at=time.time())
            return (await session.execute(stmt)).rowcount > 0

    async def begin_turn(self, owner, conv_id, request_id, question, ttl):
        now = time.time()
        assistant_id = str(uuid.uuid4())
        async with self.sessions.begin() as session:
            exists = await session.scalar(select(Message.id).where(Message.conversation_id == conv_id, Message.request_id == request_id))
            if exists:
                return None
            locked = await session.execute(update(Conversation).where(Conversation.id == conv_id, Conversation.owner == owner,
                Conversation.active_turn.is_(None)).values(active_turn=request_id, lease_until=self.epoch() + ttl, cancel_requested=False, updated_at=now))
            if not locked.rowcount:
                return None
            await session.execute(update(Conversation).where(Conversation.id == conv_id, Conversation.title == "新对话").values(title=question[:45]))
            session.add(Message(id=str(uuid.uuid4()), conversation_id=conv_id, request_id=request_id, role="user", content=question,
                                created_at=now, status="completed", citations=[], steps=[]))
            session.add(Message(id=assistant_id, conversation_id=conv_id, request_id=request_id, role="assistant", content="",
                                created_at=now + 0.0001, status="generating", citations=[], steps=[]))
        return assistant_id

    async def finish_turn(self, conv_id, request_id, content, status, citations, steps):
        async with self.sessions.begin() as session:
            # Fence stale workers before changing their messages or a newer turn's lock.
            owned = await session.execute(update(Conversation).where(Conversation.id == conv_id, Conversation.active_turn == request_id,
                Conversation.lease_until >= self.epoch()).values(active_turn=None, lease_until=0, cancel_requested=False, updated_at=time.time()))
            if not owned.rowcount:
                return False
            await session.execute(update(Message).where(Message.conversation_id == conv_id, Message.request_id == request_id,
                Message.role == "assistant").values(content=content, status=status, citations=citations, steps=steps))
        return True

    async def stop(self, owner, conv_id):
        async with self.sessions.begin() as session:
            return (await session.execute(update(Conversation).where(Conversation.id == conv_id, Conversation.owner == owner)
                .values(cancel_requested=True))).rowcount > 0

    async def cancelled(self, conv_id, request_id):
        async with self.sessions() as session:
            row = await session.get(Conversation, conv_id)
            return not row or row.active_turn != request_id or row.cancel_requested

    async def recover_expired(self, owner, conv_id):
        async with self.sessions.begin() as session:
            result = await session.execute(update(Conversation).where(Conversation.id == conv_id, Conversation.owner == owner,
                Conversation.active_turn.is_not(None), Conversation.lease_until < self.epoch())
                .values(active_turn=None, cancel_requested=False, lease_until=0))
            if result.rowcount:
                await session.execute(update(Message).where(Message.conversation_id == conv_id, Message.status == "generating")
                    .values(status="failed", content="上次生成已中断，请重新提问。"))

    async def feedback(self, owner, message_id, value):
        async with self.sessions.begin() as session:
            return (await session.execute(update(Message).where(Message.id == message_id, Message.role == "assistant",
                Message.conversation_id.in_(select(Conversation.id).where(Conversation.owner == owner))).values(feedback=value))).rowcount > 0
