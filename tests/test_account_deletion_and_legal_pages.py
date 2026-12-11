"""Google Play compliance tests: 5-language Privacy Policy, Account Deletion web page, and permanent account erasure APIs."""
from __future__ import annotations

import secrets
from fastapi.testclient import TestClient

from agent_monitor.native_access import challenge_for
from agent_monitor.server import create_app
from agent_monitor.store import iso

ORIGIN = "https://monitor.example.test"
ACCOUNT = {"username": "play-owner", "password": "Play-test-password-123"}


def _issue_native_reader(owner: TestClient, native: TestClient, csrf_headers: dict, *, mode: str = "full_app") -> str:
    verifier = secrets.token_urlsafe(32)
    payload = {"device_name": "Pixel Test", "code_challenge": challenge_for(verifier)}
    if mode == "full_app":
        payload["mode"] = "full_app"
    started = native.post("/api/native/pairing/start", json=payload)
    assert started.status_code == 200, started.text
    req_id = started.json()["request_id"]
    details = owner.get(f"/api/native/pairing/{req_id}").json()
    body = {"mode": details["mode"], "consent_version": details["consent_version"]}
    approved = owner.post(f"/api/native/pairing/{req_id}/approve", headers=csrf_headers, json=body)
    assert approved.status_code == 200, approved.text
    polled = native.post(f"/api/native/pairing/{req_id}/poll", json={"code_verifier": verifier})
    assert polled.status_code == 200, polled.text
    return polled.json()["reader_token"]


def test_five_language_legal_pages_and_csp(tmp_path):
    app = create_app(tmp_path, public_url=ORIGIN, allowed_hosts=["monitor.example.test"])
    with TestClient(app, base_url=ORIGIN) as client:
        for path in ("/privacy.html", "/account-deletion.html"):
            resp = client.get(path)
            assert resp.status_code == 200
            assert "script-src 'self'" in resp.headers.get("content-security-policy", "")
            text = resp.text
            for lang in ("zh-CN", "en", "zh-TW", "ja", "ko"):
                assert f'data-lang-section="{lang}"' in text
                assert f'data-lang-btn="{lang}"' in text
            # Ensure zero inline <script> blocks that would violate script-src 'self'
            assert "<script>" not in text

        for js_path in ("/legal.js", "/i18n.js"):
            js_resp = client.get(js_path)
            assert js_resp.status_code == 200
            assert "zh-TW" in js_resp.text and "ja" in js_resp.text and "ko" in js_resp.text


def test_web_account_deletion_wipes_account_devices_tasks_and_usage(tmp_path):
    app = create_app(tmp_path, public_url=ORIGIN, allowed_hosts=["monitor.example.test"])
    app.state.store.setup(**ACCOUNT)
    with TestClient(app, base_url=ORIGIN, client=("127.0.0.1", 21000)) as owner:
        # Unauthenticated must fail 401
        assert owner.post("/api/account/delete", headers={"Origin": ORIGIN}).status_code == 401

        login = owner.post("/api/login", json=ACCOUNT, headers={"Origin": ORIGIN})
        assert login.status_code == 200
        csrf = {"Origin": ORIGIN, "X-CSRF-Token": login.json()["csrf_token"]}

        # Missing CSRF must fail 403
        assert owner.post("/api/account/delete", headers={"Origin": ORIGIN}).status_code == 403

        # Wrong optional password must fail 403 and keep account intact
        wrong = owner.post("/api/account/delete", headers=csrf, json={"confirm": True, "password": "wrong-password"})
        assert wrong.status_code == 403
        assert app.state.store.has_account() is True

        # Pair an agent device + ingest a task and usage batch
        code = owner.post("/api/pairing", headers=csrf).json()["code"]
        reg = owner.post("/api/agent/register", json={"code": code, "name": "DevBox", "platform": "Windows"})
        assert reg.status_code == 200
        agent_token = reg.json()["token"]
        hb = owner.post(
            "/api/agent/heartbeat",
            headers={"Authorization": f"Bearer {agent_token}"},
            json={
                "tasks": [{
                    "id": "codex:1",
                    "tool": "codex",
                    "title": "Sample Task",
                    "status": "running",
                    "updated_at": iso(),
                }],
                "sources": [{"tool": "codex", "available": True, "mode": "local"}],
            },
        )
        assert hb.status_code == 200

        # Confirmed deletion wipes everything
        deleted = owner.post("/api/account/delete", headers=csrf, json={"confirm": True})
        assert deleted.status_code == 200
        assert deleted.json() == {"ok": True, "deleted": True}
        assert app.state.store.has_account() is False
        assert owner.get("/api/bootstrap").json()["needs_setup"] is True
        assert owner.get("/api/me").status_code == 401
        assert owner.post(
            "/api/agent/heartbeat",
            headers={"Authorization": f"Bearer {agent_token}"},
            json={"tasks": [], "sources": []},
        ).status_code == 401


def test_native_account_deletion_enforces_full_app_scope_and_wipes_all(tmp_path):
    app = create_app(tmp_path, public_url=ORIGIN, allowed_hosts=["monitor.example.test"])
    app.state.store.setup(**ACCOUNT)
    with TestClient(app, base_url=ORIGIN, client=("127.0.0.1", 21010)) as owner, \
         TestClient(app, base_url=ORIGIN, client=("127.0.0.2", 21011)) as native:
        login = owner.post("/api/login", json=ACCOUNT, headers={"Origin": ORIGIN})
        assert login.status_code == 200
        csrf = {"Origin": ORIGIN, "X-CSRF-Token": login.json()["csrf_token"]}

        ro_token = _issue_native_reader(owner, native, csrf, mode="read_only")
        full_token = _issue_native_reader(owner, native, csrf, mode="full_app")

        # Read-only widget token cannot delete account
        ro_attempt = native.post(
            "/api/native/account/delete",
            headers={"Authorization": f"Bearer {ro_token}", "Origin": ORIGIN},
        )
        assert ro_attempt.status_code == 403
        assert app.state.store.has_account() is True

        # Full-app native token deletes account and invalidates both native & web sessions
        ok_resp = native.post(
            "/api/native/account/delete",
            headers={"Authorization": f"Bearer {full_token}", "Origin": ORIGIN},
        )
        assert ok_resp.status_code == 200
        assert ok_resp.json() == {"ok": True, "deleted": True}
        assert app.state.store.has_account() is False
        assert native.get("/api/native/workbench", headers={"Authorization": f"Bearer {full_token}"}).status_code == 401
        assert owner.get("/api/me").status_code == 401
