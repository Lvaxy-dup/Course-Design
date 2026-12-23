# syntax=docker/dockerfile:1
FROM python:3.13-slim-bookworm AS api

ENV PYTHONDONTWRITEBYTECODE=1 \
    PYTHONUNBUFFERED=1 \
    PIP_DISABLE_PIP_VERSION_CHECK=1
WORKDIR /app
RUN groupadd --gid 10001 handbook && useradd --uid 10001 --gid handbook --no-create-home handbook
COPY requirements.lock ./requirements.lock
RUN pip install --no-cache-dir -r requirements.lock
COPY server/ ./server/
COPY handbook/ ./handbook/
COPY skills/ ./skills/
COPY knowledge/ ./knowledge/
USER 10001:10001
EXPOSE 8010
CMD ["python", "-m", "uvicorn", "server.app:create_app", "--factory", "--host", "0.0.0.0", "--port", "8010", "--proxy-headers", "--timeout-keep-alive", "15", "--timeout-graceful-shutdown", "280", "--no-access-log", "--no-server-header"]

FROM node:22-bookworm-slim AS frontend-build
WORKDIR /build
COPY frontend/package.json frontend/package-lock.json ./
RUN npm ci
COPY frontend/ ./
RUN npm run build

FROM caddy:2-alpine AS web
COPY deploy/docker/Caddyfile /etc/caddy/Caddyfile
COPY --from=frontend-build /build/dist/ /srv/
