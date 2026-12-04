from __future__ import annotations

import asyncio
from contextlib import redirect_stdout
import hashlib
import io
import json
from pathlib import Path
import re
import tempfile
import unittest
from unittest.mock import patch

from dotenv import dotenv_values
from fastapi.testclient import TestClient
from uvicorn.middleware.proxy_headers import ProxyHeadersMiddleware
import yaml

from scripts.configure_docker import PUBLIC_SOURCES, SECRET_NAMES, env_literal, make_config, verify_pdfs, write_config
from scripts import verify_release
from server.app import create_app
from server.config import Settings
from tests.fake_provider import FakeProvider

ROOT = Path(__file__).resolve().parents[1]


class DeploymentConfigTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.compose = yaml.safe_load((ROOT / "compose.yaml").read_text(encoding="utf-8"))
        cls.caddy = (ROOT / "deploy/docker/Caddyfile").read_text(encoding="utf-8")
        cls.dockerfile = (ROOT / "Dockerfile").read_text(encoding="utf-8")

    def test_only_https_gateway_publishes_ports(self):
        services = self.compose["services"]
        self.assertEqual(set(services), {"web", "api", "postgres", "redis"})
        self.assertEqual(services["web"]["ports"], ["80:80", "443:443", "443:443/udp"])
        for name in ("api", "postgres", "redis"):
            self.assertNotIn("ports", services[name])
        self.assertTrue(self.compose["networks"]["data"]["internal"])
        self.assertEqual(services["postgres"]["networks"], ["data"])
        self.assertEqual(services["redis"]["networks"], ["data"])

    def test_api_secure_defaults_and_bounded_proxy_trust(self):
        api = self.compose["services"]["api"]
        env = api["environment"]
        self.assertEqual(env["APP_ENV"], "production")
        self.assertEqual(env["COOKIE_SECURE"], "1")
        self.assertEqual(env["ALLOWED_ORIGINS"], "https://chat.lovexh.me")
        self.assertEqual(env["HANDBOOK_SOURCES"].split(","), list(PUBLIC_SOURCES))
        trusted = env["FORWARDED_ALLOW_IPS"]
        self.assertNotEqual(trusted, "*")
        self.assertEqual(trusted, self.compose["services"]["web"]["networks"]["proxy"]["ipv4_address"])
        self.assertTrue(api["read_only"])
        self.assertEqual(api["cap_drop"], ["ALL"])
        self.assertIn("USER 10001:10001", self.dockerfile)
        self.assertIn('"--timeout-graceful-shutdown", "280"', self.dockerfile)
        self.assertEqual(api["stop_grace_period"], "300s")

    def test_mounts_and_startup_order(self):
        services = self.compose["services"]
        for service in ("postgres", "redis"):
            self.assertEqual(services["api"]["depends_on"][service]["condition"], "service_healthy")
        self.assertEqual(services["web"]["depends_on"]["api"]["condition"], "service_healthy")
        source = services["api"]["volumes"][0]
        self.assertEqual(source["target"], "/sources")
        self.assertTrue(source["read_only"])
        self.assertFalse(source["bind"]["create_host_path"])
        self.assertEqual(set(self.compose["volumes"]), {"postgres_data", "redis_data", "caddy_data", "caddy_config"})
        for service in services.values():
            self.assertIn("healthcheck", service)
            self.assertEqual(service["logging"]["options"]["max-size"], "10m")

    def test_database_user_and_secrets_are_separated(self):
        services = self.compose["services"]
        self.assertTrue(services["api"]["environment"]["DATABASE_URL"].startswith("postgresql+asyncpg://handbook:"))
        self.assertEqual(services["postgres"]["environment"]["POSTGRES_USER"], "postgres")
        sql = (ROOT / "deploy/docker/init-db.sh").read_text(encoding="utf-8")
        self.assertIn("NOSUPERUSER NOCREATEDB NOCREATEROLE", sql)
        self.assertNotIn("POSTGRES_PASSWORD", services["api"]["environment"])
        for name in ("OPENAI_API_KEY", "SESSION_SECRET", "ADMIN_TOKEN"):
            self.assertIn(":?", services["api"]["environment"][name])

    def test_caddy_preserves_api_prefix_and_disconnects(self):
        config = "\n".join(line.split("#", 1)[0] for line in self.caddy.splitlines())
        self.assertIn("chat.lovexh.me {", config)
        self.assertIn("@api path /api /api/*", config)
        self.assertIn("reverse_proxy api:8010", config)
        self.assertNotIn("handle_path", config)
        self.assertNotIn("flush_interval", config)
        self.assertIn("header_up X-Forwarded-For {remote_host}", config)
        self.assertIn("header_up -Forwarded", config)
        self.assertIn("root * /srv", config)
        self.assertIn("COPY --from=frontend-build /build/dist/ /srv/", self.dockerfile)
        self.assertNotIn("tls internal", config)
        self.assertNotIn("auto_https off", config)

    def test_build_context_uses_allowlist_and_excludes_secrets(self):
        rules = (ROOT / ".dockerignore").read_text(encoding="utf-8").splitlines()
        active = [line for line in rules if line and not line.startswith("#")]
        self.assertEqual(active[0], "**")
        for rule in ("**/.env", "**/.env.*", "**/deepseek.txt", "**/*.key", "**/node_modules", "**/.git"):
            self.assertIn(rule, active)
        self.assertNotRegex(self.dockerfile, r"(?m)^COPY\s+\.\s")
        self.assertNotRegex(self.dockerfile, r"(?m)^(ARG|ENV)\s+(OPENAI_API_KEY|SESSION_SECRET)")


class SecretSetupTests(unittest.TestCase):
    def test_release_scan_includes_new_deployment_files_but_not_secret_config(self):
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            (root / "knowledge").mkdir()
            (root / "knowledge/build_manifest.json").write_text('{"sources": {}, "artifacts": {}}', encoding="utf-8")
            secret = "synthetic-deployment-test-secret-0123456789"
            write_config(root / ".env.docker", "HANDBOOK_DB_PASSWORD=" + env_literal(secret) + "\n")
            with patch.object(verify_release, "ROOT", root), redirect_stdout(io.StringIO()):
                self.assertEqual(verify_release.main(), 0)
                for name in ("compose.yaml", "Dockerfile", "deploy/docker/Caddyfile", "deploy/docker/init-db.sh"):
                    with self.subTest(name=name):
                        path = root / name
                        path.parent.mkdir(parents=True, exist_ok=True)
                        path.write_text(secret, encoding="utf-8")
                        self.assertEqual(verify_release.main(), 1)
                        report = json.loads((root / "artifacts/release-integrity.json").read_text(encoding="utf-8"))
                        self.assertEqual(report["key_exposure_paths"], [name])
                        path.unlink()

    def test_release_scan_uses_dotenv_source_and_provider_paths(self):
        with tempfile.TemporaryDirectory() as folder:
            base = Path(folder)
            root = base / "repo"
            ext_sources = base / "external_sources"
            ext_sources.mkdir(parents=True)
            (root / "knowledge").mkdir(parents=True)
            sample = b"sample-pdf-bytes"
            (ext_sources / "sample.pdf").write_bytes(sample)
            digest = hashlib.sha256(sample).hexdigest()
            (root / "knowledge/build_manifest.json").write_text(
                json.dumps({"sources": {"sample.pdf": digest}, "artifacts": {}}), encoding="utf-8"
            )
            secret = "synthetic-provider-key-abcdefghijklmnopqrstuvwxyz"
            key_file = base / "custom_provider.txt"
            key_file.write_text(f"OPENAI_API_KEY={secret}\n", encoding="utf-8")
            (root / ".env").write_text(
                f"SOURCE_ROOT={ext_sources.as_posix()}\nPROVIDER_CONFIG_FILE={key_file.as_posix()}\n", encoding="utf-8"
            )
            with patch.object(verify_release, "ROOT", root), redirect_stdout(io.StringIO()):
                self.assertEqual(verify_release.main(), 0)
                (root / "README.md").write_text(f"leaked {secret}", encoding="utf-8")
                self.assertEqual(verify_release.main(), 1)
                report = json.loads((root / "artifacts/release-integrity.json").read_text(encoding="utf-8"))
                self.assertEqual(report["key_exposure_paths"], ["README.md"])

    def test_secrets_are_random_url_safe_and_literal(self):
        key = "test-only-key-${NOT_INTERPOLATED}-'quote'"
        first = dotenv_values(stream=io.StringIO(make_config(ROOT, key)), interpolate=False)
        second = dotenv_values(stream=io.StringIO(make_config(ROOT, key)), interpolate=False)
        self.assertEqual(first["OPENAI_API_KEY"], key)
        self.assertEqual(first["SOURCE_ROOT"], ROOT.as_posix())
        self.assertEqual(len({first[name] for name in SECRET_NAMES}), len(SECRET_NAMES))
        for name in SECRET_NAMES:
            self.assertTrue(re.fullmatch(r"[0-9a-f]{64}", first[name]))
            self.assertNotEqual(first[name], second[name])

    def test_invalid_values_cannot_inject_env_lines(self):
        for value in ("a\nb", "a\rb", "a\0b", "a\\b"):
            with self.subTest(value=value), self.assertRaises(ValueError):
                env_literal(value)
        for key in ("", " ", " test-only "):
            with self.subTest(key=key), self.assertRaises(ValueError):
                make_config(ROOT, key)

    def test_config_creation_never_overwrites(self):
        with tempfile.TemporaryDirectory() as folder:
            output = Path(folder) / ".env.docker"
            write_config(output, "first\n")
            with self.assertRaises(FileExistsError):
                write_config(output, "second\n")
            self.assertEqual(output.read_bytes(), b"first\n")

    def test_missing_changed_or_outside_pdf_is_rejected(self):
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            sources, knowledge = root / "sources", root / "knowledge"
            sources.mkdir()
            knowledge.mkdir()
            content = b"%PDF-test-only"
            pdf = sources / "public.pdf"
            pdf.write_bytes(content)
            catalog = {"sources": [{"id": source_id, "pdf": "public.pdf"} for source_id in PUBLIC_SOURCES]}
            manifest = {"sources": {"public.pdf": hashlib.sha256(content).hexdigest()}}
            (knowledge / "catalog.json").write_text(json.dumps(catalog), encoding="utf-8")
            (knowledge / "build_manifest.json").write_text(json.dumps(manifest), encoding="utf-8")
            self.assertEqual(len(verify_pdfs(sources, knowledge)), 3)
            pdf.write_bytes(b"%PDF-changed")
            with self.assertRaisesRegex(ValueError, "differs"):
                verify_pdfs(sources, knowledge)
            pdf.unlink()
            with self.assertRaises(FileNotFoundError):
                verify_pdfs(sources, knowledge)
            (root / "outside.pdf").write_bytes(content)
            catalog["sources"][0]["pdf"] = "../outside.pdf"
            (knowledge / "catalog.json").write_text(json.dumps(catalog), encoding="utf-8")
            with self.assertRaisesRegex(ValueError, "inside SOURCE_ROOT"):
                verify_pdfs(sources, knowledge)


class HTTPSContractTests(unittest.TestCase):
    def test_cookie_and_csrf_on_production_origin_without_model_calls(self):
        with tempfile.TemporaryDirectory() as folder:
            settings = Settings(environment="test", session_secret="test-only-secret-" * 4, cookie_secure=True,
                origins=("https://chat.lovexh.me",), database_url="sqlite+aiosqlite:///" + (Path(folder) / "db.sqlite").as_posix())
            provider = FakeProvider()
            with TestClient(create_app(settings, provider), base_url="https://chat.lovexh.me") as client:
                session = client.get("/api/session")
                self.assertIn("Secure", session.headers["set-cookie"])
                self.assertIn("HttpOnly", session.headers["set-cookie"])
                headers = {"X-CSRF-Token": session.json()["csrf_token"], "Origin": "https://chat.lovexh.me"}
                response = client.post("/api/conversations", headers=headers)
                self.assertEqual(response.status_code, 201)
                self.assertEqual(client.post("/api/conversations", headers={**headers, "Origin": "http://chat.lovexh.me"}).status_code, 403)
                self.assertEqual(client.delete("/api/conversations/" + response.json()["id"], headers=headers).status_code, 200)
                self.assertEqual(provider.calls, 0)

    def test_uvicorn_trusts_only_caddy_for_client_address(self):
        async def capture(scope, receive, send):
            return scope
        middleware = ProxyHeadersMiddleware(capture, trusted_hosts="172.30.84.2")
        async def check(peer):
            scope = {"type": "http", "scheme": "http", "client": (peer, 1234), "headers": [
                (b"x-forwarded-for", b"203.0.113.9"), (b"x-forwarded-proto", b"https")]}
            return await middleware(scope, None, None)
        trusted = asyncio.run(check("172.30.84.2"))
        self.assertEqual(trusted["client"][0], "203.0.113.9")
        self.assertEqual(trusted["scheme"], "https")
        untrusted = asyncio.run(check("172.30.84.3"))
        self.assertEqual(untrusted["client"][0], "172.30.84.3")
        self.assertEqual(untrusted["scheme"], "http")
