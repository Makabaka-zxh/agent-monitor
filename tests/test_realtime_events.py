"""Tests for authenticated SSE real-time wakeup push and quiet unchanged-heartbeat filtering."""
from __future__ import annotations

import secrets
import threading
import time

from fastapi.testclient import TestClient

from agent_monitor.native_access import challenge_for
from agent_monitor.server import create_app
from agent_monitor.store import iso


ORIGIN = "https://sse.test"
SESSION = "00000000-0000-4000-8000-0000000000e5"


def _claim(client: TestClient, csrf: dict[str, str], mode: str = "full_app") -> dict[str, str]:
    verifier = secrets.token_urlsafe(32)
    started = client.post(
        "/api/native/pairing/start",
        json={"device_name": "sse-phone", "mode": mode, "code_challenge": challenge_for(verifier)},
    ).json()
    path = "/api/native/pairing/" + started["request_id"]
    assert client.post(
        path + "/approve",
        headers=csrf,
        json={"mode": mode, "consent_version": mode + "_v1"},
    ).status_code == 200
    token = client.post(path + "/poll", json={"code_verifier": verifier}).json()["reader_token"]
    return {"Authorization": "Bearer " + token}


def test_sse_auth_quiet_dedup_and_instant_push(tmp_path):
    app = create_app(tmp_path, public_url=ORIGIN, allowed_hosts=["sse.test"], collect_local=False)
    store = app.state.store
    account = {"username": "sse-owner", "password": "Synthetic-sse-password-123"}
    store.setup(**account)
    client = TestClient(app, base_url=ORIGIN)
    try:
        login = client.post("/api/login", json=account).json()
        csrf = {"Origin": ORIGIN, "X-CSRF-Token": login["csrf_token"]}
        readonly = _claim(client, csrf, "read_only")
        full = _claim(client, csrf, "full_app")

        # 1. Auth & origin boundaries
        assert client.get("/api/native/events", params={"max_seconds": 0.2}).status_code == 401
        assert client.get("/api/native/events", headers=readonly, params={"max_seconds": 0.2}).status_code == 403
        assert client.get(
            "/api/native/events",
            headers={**full, "Origin": "https://evil.test"},
            params={"max_seconds": 0.2},
        ).status_code == 403

        # 2. Quiet unchanged heartbeat filtering on Store.event_bus
        dev_id = store.ensure_local("SSE PC", "Windows")
        task = {
            "id": "claude:" + SESSION,
            "tool": "claude",
            "title": "Build SSE push",
            "status": "running",
            "updated_at": iso(),
            "output": "",
            "preview": "",
            "project": "agent-monitor",
        }
        seq_before = store.event_bus.current_seq
        store.ingest(dev_id, [task], [])
        seq_after_first = store.event_bus.current_seq
        assert seq_after_first == seq_before + 1

        # Second heartbeat with identical task status emits ZERO wakeup events!
        store.ingest(dev_id, [{**task, "updated_at": iso()}], [])
        assert store.event_bus.current_seq == seq_after_first

        # Status change (running -> waiting) immediately increments seq!
        def _trigger_transition():
            time.sleep(0.08)
            store.ingest(dev_id, [{**task, "status": "waiting"}], [])

        trigger = threading.Thread(target=_trigger_transition, daemon=True)
        trigger.start()
        resp = client.get(
            "/api/native/events",
            headers=full,
            params={"max_events": 1, "max_seconds": 2.0},
        )
        trigger.join(timeout=2.0)
        assert resp.status_code == 200
        assert resp.headers["content-type"].startswith("text/event-stream")
        body = resp.text
        assert "event: connected" in body
        assert "event: update" in body
        assert '"kind":"snapshot"' in body
        assert "Build SSE push" not in body  # Never leaks titles/prompts over SSE frames!
    finally:
        app.state.workspace_actions.close()
        app.state.task_replies.close()
        client.close()
        store.close()
