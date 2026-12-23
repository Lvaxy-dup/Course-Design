from __future__ import annotations

import asyncio

from starlette.responses import JSONResponse


class BodyLimitMiddleware:
    """Bound chunked bodies too, before FastAPI buffers or decodes the payload."""
    def __init__(self, app, limit=65536):
        self.app, self.limit = app, limit

    async def __call__(self, scope, receive, send):
        if scope["type"] != "http" or scope["method"] in {"GET", "HEAD", "OPTIONS"}:
            return await self.app(scope, receive, send)
        pieces = []
        total = 0
        try:
            async with asyncio.timeout(15):
                while True:
                    message = await receive()
                    if message["type"] == "http.disconnect":
                        return
                    total += len(message.get("body", b""))
                    if total > self.limit:
                        return await JSONResponse({"detail": "请求内容过大。"}, 413)(scope, receive, send)
                    pieces.append(message)
                    if not message.get("more_body", False):
                        break
        except TimeoutError:
            return await JSONResponse({"detail": "请求接收超时。"}, 408)(scope, receive, send)
        index = 0
        async def bounded_receive():
            nonlocal index
            if index < len(pieces):
                message = pieces[index]
                index += 1
                return message
            return await receive()
        await self.app(scope, bounded_receive, send)
