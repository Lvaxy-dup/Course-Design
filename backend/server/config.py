from __future__ import annotations

import os
import secrets
from dataclasses import dataclass
from pathlib import Path

from dotenv import dotenv_values

ROOT = Path(__file__).resolve().parents[1]


@dataclass(frozen=True)
class Settings:
    environment: str = "development"
    database_url: str = "sqlite+aiosqlite:///./.runtime/handbook.db"
    redis_url: str = ""
    session_secret: str = ""
    cookie_secure: bool = False
    origins: tuple[str, ...] = ("http://127.0.0.1:5173", "http://localhost:5173")
    api_base: str = "https://api.deepseek.com"
    api_key: str = ""
    model: str = "deepseek-v4-flash"
    knowledge_path: Path = ROOT / "knowledge"
    source_root: Path = ROOT.parent
    sources: tuple[str, ...] = ("student_2026", "competitions_2024", "shuttle_20260907")
    max_concurrent: int = 32
    requests_per_minute: int = 12
    ip_requests_per_minute: int = 60
    turn_timeout: int = 240
    model_timeout: int = 90
    max_rounds: int = 8
    max_output_tokens: int = 3072
    session_days: int = 30
    max_history_chars: int = 18000
    max_context_chars: int = 100000
    db_pool_size: int = 10
    admin_token: str = ""

    @classmethod
    def load(cls):
        local = dotenv_values(ROOT / ".env")
        env = {**local, **os.environ}
        mode = env.get("APP_ENV", "development")
        provider_file = Path(env.get("PROVIDER_CONFIG_FILE", str(ROOT / ".runtime" / "provider.env")))
        provider = dotenv_values(provider_file) if mode == "development" and provider_file.is_file() else {}
        values = {**provider, **env}
        secret = values.get("SESSION_SECRET", "")
        if not secret and mode == "development":
            folder = ROOT / ".runtime"
            folder.mkdir(exist_ok=True)
            path = folder / "session.key"
            try:
                with path.open("x", encoding="utf-8") as handle:
                    handle.write(secrets.token_hex(32))
            except FileExistsError:
                pass
            secret = path.read_text(encoding="utf-8").strip()
        settings = cls(
            environment=mode,
            database_url=values.get("DATABASE_URL", f"sqlite+aiosqlite:///{(ROOT / '.runtime/handbook.db').as_posix()}"),
            redis_url=values.get("REDIS_URL", ""), session_secret=secret,
            cookie_secure=values.get("COOKIE_SECURE", "0") == "1",
            origins=tuple(s.strip() for s in values.get("ALLOWED_ORIGINS", "http://127.0.0.1:5173,http://localhost:5173").split(",") if s.strip()),
            api_base=values.get("OPENAI_BASE_URL", cls.api_base).rstrip("/"),
            api_key=values.get("OPENAI_API_KEY", ""), model=values.get("AGENT_MODEL", cls.model),
            knowledge_path=Path(values.get("KNOWLEDGE_PATH", str(ROOT / "knowledge"))),
            source_root=Path(values.get("SOURCE_ROOT", str(ROOT.parent))),
            sources=tuple(s.strip() for s in values.get("HANDBOOK_SOURCES", ",".join(cls.sources)).split(",") if s.strip()),
            max_concurrent=int(values.get("MAX_CONCURRENT_GENERATIONS", "32")),
            requests_per_minute=int(values.get("REQUESTS_PER_MINUTE", "12")),
            ip_requests_per_minute=int(values.get("IP_REQUESTS_PER_MINUTE", "60")),
            turn_timeout=int(values.get("TURN_TIMEOUT", "240")), model_timeout=int(values.get("MODEL_TIMEOUT", "90")),
            max_rounds=int(values.get("MAX_AGENT_ROUNDS", "8")), max_output_tokens=int(values.get("MAX_OUTPUT_TOKENS", "3072")),
            db_pool_size=int(values.get("DB_POOL_SIZE", "10")), admin_token=values.get("ADMIN_TOKEN", ""),
        )
        settings.validate()
        return settings

    def validate(self):
        if self.environment not in {"development", "test", "production"}:
            raise ValueError("APP_ENV must be development, test, or production")
        for name in ("max_concurrent", "requests_per_minute", "ip_requests_per_minute", "turn_timeout",
                     "model_timeout", "max_rounds", "max_output_tokens", "session_days", "max_history_chars",
                     "max_context_chars", "db_pool_size"):
            if type(getattr(self, name)) is not int or getattr(self, name) < 1:
                raise ValueError(f"{name} must be a positive integer")
        if len(self.session_secret) < 32:
            raise ValueError("SESSION_SECRET must contain at least 32 characters")
        if not self.sources or not self.origins or "*" in self.origins:
            raise ValueError("Explicit allowed sources and origins are required")
        if self.max_concurrent < 1 or self.requests_per_minute < 1 or self.ip_requests_per_minute < 1:
            raise ValueError("Concurrency and rate limits must be positive")
        if not self.api_base.startswith("https://") and self.environment != "test":
            raise ValueError("The model endpoint must use HTTPS")
        if self.environment == "production":
            if not self.database_url.startswith("postgresql+asyncpg://") or not self.redis_url:
                raise ValueError("Production requires PostgreSQL and shared Redis")
            if not self.cookie_secure or any(not x.startswith("https://") for x in self.origins):
                raise ValueError("Production requires secure cookies and HTTPS origins")
            if not self.api_key:
                raise ValueError("Configure OPENAI_API_KEY in the backend environment")
