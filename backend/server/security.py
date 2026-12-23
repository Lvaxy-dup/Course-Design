from __future__ import annotations

import base64
import hashlib
import hmac
import secrets
import time

from fastapi import HTTPException, Request

COOKIE = "xh_handbook_session"


def sign(value: str, secret: str) -> str:
    return base64.urlsafe_b64encode(hmac.digest(secret.encode(), value.encode(), "sha256")).decode().rstrip("=")


def issue_session(secret: str):
    owner = secrets.token_urlsafe(24)
    body = f"{owner}.{int(time.time())}"
    return owner, f"{body}.{sign(body, secret)}"


def session_owner(cookie: str | None, secret: str, days: int) -> str | None:
    if not cookie or len(cookie) > 200:
        return None
    try:
        owner, timestamp, signature = cookie.split(".")
        age = time.time() - int(timestamp)
        if not 0 <= age <= days * 86400 or len(owner) != 32:
            return None
        if not hmac.compare_digest(signature, sign(f"{owner}.{timestamp}", secret)):
            return None
        return owner
    except (ValueError, TypeError):
        return None


def csrf_token(owner: str, secret: str) -> str:
    return sign("csrf:" + owner, secret)


def require_owner(request: Request) -> str:
    settings = request.app.state.settings
    owner = session_owner(request.cookies.get(COOKIE), settings.session_secret, settings.session_days)
    if not owner:
        raise HTTPException(401, "会话已过期，请刷新页面后重试。")
    if request.method not in {"GET", "HEAD", "OPTIONS"}:
        origin = request.headers.get("origin")
        if origin and origin not in settings.origins:
            raise HTTPException(403, "请求来源不被允许。")
        received = request.headers.get("x-csrf-token", "")
        if not hmac.compare_digest(received, csrf_token(owner, settings.session_secret)):
            raise HTTPException(403, "会话校验失败，请刷新页面。")
    return owner


def private_bucket(value: str) -> str:
    return hashlib.sha256(value.encode()).hexdigest()[:32]
