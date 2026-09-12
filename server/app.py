from __future__ import annotations

import asyncio
import contextlib
import json
import logging
import hmac
import time
from contextlib import asynccontextmanager
from pathlib import Path
from typing import Literal
from uuid import UUID

import anyio
from fastapi import Depends, FastAPI, HTTPException, Query, Request, Response
from fastapi.middleware.cors import CORSMiddleware
from fastapi.responses import FileResponse, JSONResponse, StreamingResponse
from pydantic import BaseModel, Field
from redis.exceptions import RedisError
from sqlalchemy.exc import SQLAlchemyError

from handbook.store import KnowledgeStore
from handbook.tables import parse_table
from server.agent import HandbookAgent
from server.config import ROOT, Settings
from server.db import Database
from server.limits import Limits
from server.middleware import BodyLimitMiddleware
from server.provider import ChatProvider, ProviderError
from server.security import COOKIE, csrf_token, issue_session, private_bucket, require_owner, session_owner

log = logging.getLogger("handbook")
FINALIZE_TIMEOUT = 10.0
RELEASE_TIMEOUT = 3.0
STATUS_POLL_INTERVAL = 2.0
STATUS_QUERY_TIMEOUT = 5.0


class Question(BaseModel):
    request_id: UUID
    message: str = Field(min_length=1, max_length=4000)
    source_id: str | None = None


class Rename(BaseModel):
    title: str = Field(min_length=1, max_length=80)


class Feedback(BaseModel):
    value: Literal[-1, 0, 1]


def create_app(settings=None, provider=None):
    settings = settings or Settings.load()
    settings.validate()
    if settings.environment != "test" and not log.handlers and not logging.getLogger().handlers:
        # Uvicorn only configures its own loggers; give per-turn usage lines a place to go.
        handler = logging.StreamHandler()
        handler.setFormatter(logging.Formatter("%(levelname)s:     %(name)s: %(message)s"))
        log.addHandler(handler)
        log.setLevel(logging.INFO)

    @asynccontextmanager
    async def lifespan(app):
        db = Database(settings)
        limits = Limits(settings)
        llm = provider or ChatProvider(settings)
        try:
            await db.initialize()
            await limits.start()
            store = await asyncio.to_thread(KnowledgeStore, settings.knowledge_path, settings.sources, True)
            app.state.store, app.state.db, app.state.limits = store, db, limits
            app.state.agent = HandbookAgent(settings, store, llm, (ROOT / "skills/student-handbook/SKILL.md").read_text(encoding="utf-8"))
            app.state.streams = 0
            app.state.total_turns = 0
            app.state.failed_turns = 0
            app.state.cleanup_failures = 0
            app.state.local_tasks = {}
            yield
        finally:
            await llm.close()
            await limits.close()
            await db.close()

    app = FastAPI(title="徐海学生手册", lifespan=lifespan, docs_url=None if settings.environment == "production" else "/api/docs")
    app.state.settings = settings
    app.add_middleware(BodyLimitMiddleware)
    app.add_middleware(CORSMiddleware, allow_origins=list(settings.origins), allow_credentials=True,
                       allow_methods=["GET", "POST", "PATCH", "DELETE"], allow_headers=["Content-Type", "X-CSRF-Token"])

    @app.exception_handler(RedisError)
    @app.exception_handler(SQLAlchemyError)
    async def dependency_unavailable(request: Request, exc: Exception):
        log.warning("Backing service unavailable (%s)", type(exc).__name__)
        return JSONResponse({"detail": "服务依赖暂时不可用，请稍后再试。"}, status_code=503, headers={"Retry-After": "5"})

    async def release_slot(token):
        try:
            async with asyncio.timeout(RELEASE_TIMEOUT):
                await app.state.limits.release(token)
        except Exception as exc:
            app.state.cleanup_failures += 1
            # Keep the remote lease until expiry; never broaden admission on errors.
            log.error("Generation lease release failed (%s)", type(exc).__name__)

    @app.middleware("http")
    async def boundaries(request, call_next):
        try:
            size = int(request.headers.get("content-length", "0") or "0")
        except ValueError:
            return Response(status_code=400)
        if size > 65536:
            return Response(status_code=413)
        response = await call_next(request)
        response.headers["X-Content-Type-Options"] = "nosniff"
        response.headers["Referrer-Policy"] = "same-origin"
        if not request.url.path.endswith("/pdf"):
            response.headers["Cache-Control"] = "no-store"
        return response

    @app.get("/api/health")
    async def health():
        return {"status": "ok", "model": settings.model, "model_configured": bool(settings.api_key) or provider is not None,
                "knowledge_revision": app.state.store.revision, "source_count": len(app.state.store.allowed)}

    @app.get("/api/ready")
    async def ready():
        from sqlalchemy import text
        try:
            async with app.state.db.engine.connect() as connection:
                await connection.execute(text("SELECT 1"))
            await app.state.limits.start()
        except Exception:
            raise HTTPException(503, "服务依赖尚未就绪。")
        return {"status": "ready"}

    @app.get("/api/metrics")
    async def metrics(request: Request):
        if not settings.admin_token or not hmac.compare_digest(request.headers.get("authorization", ""), "Bearer " + settings.admin_token):
            raise HTTPException(403, "需要运维访问凭证。")
        return {"scope": "this_worker", "active_streams": app.state.streams, "total_turns": app.state.total_turns,
                "failed_turns": app.state.failed_turns, "cleanup_failures": app.state.cleanup_failures,
                "max_concurrent_global": settings.max_concurrent}

    @app.get("/api/session")
    async def session(request: Request, response: Response):
        ip = private_bucket(request.client.host if request.client else "unknown")
        if not await app.state.limits.rate("session:" + ip, 120):
            raise HTTPException(429, "请求过于频繁，请稍后再试。", headers={"Retry-After": "60"})
        owner = session_owner(request.cookies.get(COOKIE), settings.session_secret, settings.session_days)
        if not owner:
            owner, cookie = issue_session(settings.session_secret)
            response.set_cookie(COOKIE, cookie, max_age=settings.session_days * 86400, httponly=True, secure=settings.cookie_secure, samesite="lax")
        return {"csrf_token": csrf_token(owner, settings.session_secret), "mode": "private_browser_session"}

    @app.get("/api/conversations")
    async def conversations(owner=Depends(require_owner)):
        return {"conversations": await app.state.db.conversations(owner)}

    @app.post("/api/conversations", status_code=201)
    async def new_conversation(owner=Depends(require_owner)):
        if not await app.state.limits.rate("create:" + owner, 30):
            raise HTTPException(429, "创建对话过于频繁，请稍后再试。")
        return await app.state.db.create_conversation(owner)

    @app.get("/api/conversations/{conv_id}")
    async def conversation(conv_id: UUID, before: float | None = None, owner=Depends(require_owner)):
        await app.state.db.recover_expired(owner, str(conv_id))
        data = await app.state.db.get(owner, str(conv_id))
        if not data:
            raise HTTPException(404, "找不到这段对话。")
        messages = await app.state.db.messages(owner, str(conv_id), before)
        return {**data, **messages}

    @app.patch("/api/conversations/{conv_id}")
    async def rename(conv_id: UUID, body: Rename, owner=Depends(require_owner)):
        if not body.title.strip():
            raise HTTPException(422, "标题不能为空。")
        if not await app.state.db.mutate(owner, str(conv_id), title=body.title.strip()):
            raise HTTPException(409, "对话不存在或正在生成，请稍后重试。")
        return {"ok": True}

    @app.delete("/api/conversations/{conv_id}")
    async def remove(conv_id: UUID, owner=Depends(require_owner)):
        if not await app.state.db.mutate(owner, str(conv_id), remove=True):
            raise HTTPException(409, "对话不存在或正在生成，请先停止生成。")
        return {"ok": True}

    @app.post("/api/conversations/{conv_id}/stop")
    async def stop(conv_id: UUID, owner=Depends(require_owner)):
        if not await app.state.db.stop(owner, str(conv_id)):
            raise HTTPException(404, "找不到这段对话。")
        task = app.state.local_tasks.get(str(conv_id))
        if task and not task.done() and task.cancelling() == 0:
            task.cancel()
        return {"ok": True}

    @app.post("/api/messages/{message_id}/feedback")
    async def feedback(message_id: UUID, body: Feedback, owner=Depends(require_owner)):
        if not await app.state.db.feedback(owner, str(message_id), body.value):
            raise HTTPException(404, "找不到这条回答。")
        return {"ok": True}

    @app.get("/api/knowledge/catalog")
    async def catalog(query: str | None = Query(None, max_length=100), source_id: str | None = None, owner=Depends(require_owner)):
        try:
            return await asyncio.to_thread(app.state.store.list_catalog, source_id=source_id, query=query, limit=50)
        except ValueError as exc:
            raise HTTPException(422, str(exc)) from exc

    @app.get("/api/knowledge/sections/{section_id}")
    async def section(section_id: str, cursor: int = Query(0, ge=0), revision: str | None = None, owner=Depends(require_owner)):
        if revision is not None and revision != app.state.store.revision:
            raise HTTPException(409, "该回答引用的资料版本已更新，不能用新原文代替旧证据。请从资料目录查看当前版本。")
        try:
            result = await asyncio.to_thread(app.state.store.read_section, section_id, cursor=cursor, max_chars=16000)
            blocks = []
            for block in result["blocks"]:
                item = dict(block)
                if item["kind"] == "table":
                    item["table"] = parse_table(item["text"])
                    item["table"].pop("html", None)
                blocks.append(item)
            return {**result, "blocks": blocks}
        except ValueError as exc:
            raise HTTPException(404, "该资料不可读取。") from exc

    @app.get("/api/sources/{source_id}/pdf")
    async def pdf(source_id: str, owner=Depends(require_owner)):
        store = app.state.store
        if source_id not in store.allowed:
            raise HTTPException(404, "来源不存在。")
        path = (settings.source_root / store.sources[source_id]["pdf"]).resolve()
        if not path.is_relative_to(settings.source_root.resolve()) or not path.is_file():
            raise HTTPException(404, "原始 PDF 暂未部署，请先查看文字原文。")
        return FileResponse(path, media_type="application/pdf", filename=path.name, content_disposition_type="inline")

    @app.post("/api/conversations/{conv_id}/stream")
    async def chat(conv_id: UUID, body: Question, request: Request, owner=Depends(require_owner)):
        if not settings.api_key and provider is None:
            raise HTTPException(503, "尚未配置模型服务，请联系管理员。")
        question = body.message.strip()
        if not question:
            raise HTTPException(422, "问题不能为空。")
        if body.source_id and body.source_id not in app.state.store.allowed:
            raise HTTPException(403, "所选资料不可访问。")
        conv_id, turn_id = str(conv_id), str(body.request_id)
        await app.state.db.recover_expired(owner, conv_id)
        history = await app.state.db.messages(owner, conv_id, limit=12)
        if history is None:
            raise HTTPException(404, "找不到这段对话。")
        ip = private_bucket(request.client.host if request.client else "unknown")
        if not await app.state.limits.rate("chat:" + owner, settings.requests_per_minute) or not await app.state.limits.rate("ip:" + ip, settings.ip_requests_per_minute):
            raise HTTPException(429, "提问较频繁，请稍等一分钟再试。", headers={"Retry-After": "60"})
        slot = await app.state.limits.acquire()
        if not slot:
            raise HTTPException(503, "当前问答人数较多，请稍后重试。", headers={"Retry-After": "5"})
        try:
            message_id = await app.state.db.begin_turn(owner, conv_id, turn_id, question, settings.turn_timeout + 10)
        except BaseException:
            with anyio.CancelScope(shield=True):
                await release_slot(slot)
            raise
        if not message_id:
            await release_slot(slot)
            raise HTTPException(409, "该问题已提交或对话正在生成，请等待当前回答。")

        async def stream():
            queue = asyncio.Queue(maxsize=32)
            state = {"content": "", "status": "failed", "citations": [], "steps": []}
            saved = False
            interruption = None
            app.state.streams += 1
            app.state.total_turns += 1

            async def produce():
                nonlocal saved
                app.state.local_tasks[conv_id] = asyncio.current_task()
                cancelled = False
                try:
                    async with asyncio.timeout(settings.turn_timeout):
                        await queue.put({"type": "meta", "conversation_id": conv_id, "message_id": message_id})
                        async for event in app.state.agent.events(question, history["messages"], body.source_id):
                            if event["type"] == "delta":
                                state["content"] += event["text"]
                            elif event["type"] == "citation":
                                state["citations"].append(event["citation"])
                            elif event["type"] == "answer_final":
                                state.update({key: event[key] for key in ("content", "citations", "status")})
                            elif event["type"] in {"tool_start", "tool_end"}:
                                if event["type"] == "tool_start":
                                    state["content"] = ""  # prose before a tool call is a progress note, not the answer
                                state["steps"].append(event)
                            await queue.put(event)
                except asyncio.CancelledError:
                    cancelled = True
                    state["status"] = "failed" if interruption else "cancelled"
                    state["content"] = interruption or state["content"] or "生成已停止。"
                except (TimeoutError, ProviderError, ValueError) as exc:
                    state["status"] = "failed"
                    message = "本次查阅超时，请缩小问题范围后重试。" if isinstance(exc, TimeoutError) else str(exc)
                    state["content"] = message
                    await queue.put({"type": "error", "message": message})
                except Exception:
                    log.error("Generation failed", exc_info=True)
                    state["status"], state["content"] = "failed", "问答服务暂时不可用，请稍后重试。"
                    await queue.put({"type": "error", "message": state["content"]})
                finally:
                    with anyio.CancelScope(shield=True):
                        try:
                            async with asyncio.timeout(FINALIZE_TIMEOUT):
                                persisted = await app.state.db.finish_turn(conv_id, turn_id, **state)
                            if not persisted:
                                raise ValueError("Generation lease is no longer owned")
                            saved = True
                        except Exception as exc:
                            state["status"] = "failed"
                            state["content"] = "回答未能确认保存，请稍后刷新对话核实；本次结果不能视为已完成。"
                            log.error("Turn persistence failed (%s)", type(exc).__name__)
                        finally:
                            try:
                                await release_slot(slot)
                            finally:
                                if state["status"] == "failed":
                                    app.state.failed_turns += 1
                                app.state.streams -= 1
                                if app.state.local_tasks.get(conv_id) is asyncio.current_task():
                                    app.state.local_tasks.pop(conv_id, None)
                    if not cancelled:
                        await queue.put({"type": "done", "message_id": message_id, "saved": saved, **state})

            task = asyncio.create_task(produce())

            async def should_stop():
                nonlocal interruption
                if task.done():
                    return False
                try:
                    async with asyncio.timeout(STATUS_QUERY_TIMEOUT):
                        return await app.state.db.cancelled(conv_id, turn_id)
                except Exception as exc:
                    interruption = "无法确认当前生成状态，本次回答已停止，请稍后重试。"
                    log.warning("Generation status check failed (%s)", type(exc).__name__)
                    return True

            last_check = time.monotonic()
            try:
                while True:
                    if time.monotonic() - last_check > STATUS_POLL_INTERVAL:
                        last_check = time.monotonic()
                        if await should_stop():
                            if task.cancelling() == 0:
                                task.cancel()
                            await task
                            yield "data: " + json.dumps({"type": "done", "message_id": message_id, "saved": saved, **state}, ensure_ascii=False) + "\n\n"
                            break
                    try:
                        event = await asyncio.wait_for(queue.get(), STATUS_POLL_INTERVAL)
                    except TimeoutError:
                        if task.done():
                            yield "data: " + json.dumps({"type": "done", "message_id": message_id, "saved": saved, **state}, ensure_ascii=False) + "\n\n"
                            break
                        if await should_stop():
                            if task.cancelling() == 0:
                                task.cancel()
                            await task
                            yield "data: " + json.dumps({"type": "done", "message_id": message_id, "saved": saved, **state}, ensure_ascii=False) + "\n\n"
                            break
                        yield ": heartbeat\n\n"
                        continue
                    yield "data: " + json.dumps(event, ensure_ascii=False) + "\n\n"
                    if event["type"] == "done":
                        break
            finally:
                with anyio.CancelScope(shield=True):
                    if not task.done() and task.cancelling() == 0:
                        task.cancel()
                    with contextlib.suppress(asyncio.CancelledError):
                        await task

        return StreamingResponse(stream(), media_type="text/event-stream", headers={"Cache-Control": "no-store", "X-Accel-Buffering": "no"})

    return app
