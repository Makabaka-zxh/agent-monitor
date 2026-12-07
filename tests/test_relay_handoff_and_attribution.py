"""Tests for task relay queue, cross-agent handoff, usage advisor, and per-project token attribution."""
from __future__ import annotations

from datetime import datetime, timedelta, timezone
import secrets
import uuid

from fastapi.testclient import TestClient

from agent_monitor.native_access import challenge_for
from agent_monitor.server import create_app
from agent_monitor.store import iso
from agent_monitor.task_replies import TaskReplies
from agent_monitor.usage_ledger import _iso
from agent_monitor.usage_service import compute_tool_advisor


ORIGIN = "https://relay.test"
SESSION_A = "00000000-0000-4000-8000-0000000000a1"
SESSION_B = "00000000-0000-4000-8000-0000000000b2"
PROJ_ID_1 = "111111111111111111111111"
PROJ_ID_2 = "222222222222222222222222"


def _pair_native(client: TestClient, csrf: dict[str, str], mode: str = "full_app") -> dict[str, str]:
    verifier = secrets.token_urlsafe(32)
    started = client.post(
        "/api/native/pairing/start",
        json={"device_name": "relay-phone", "mode": mode, "code_challenge": challenge_for(verifier)},
    ).json()
    path = "/api/native/pairing/" + started["request_id"]
    assert client.post(
        path + "/approve",
        headers=csrf,
        json={"mode": mode, "consent_version": mode + "_v1"},
    ).status_code == 200
    token = client.post(path + "/poll", json={"code_verifier": verifier}).json()["reader_token"]
    return {"Authorization": "Bearer " + token}


def test_relay_queue_auto_promotion_cancel_and_error_circuit_breaker(tmp_path):
    app = create_app(tmp_path, public_url=ORIGIN, allowed_hosts=["relay.test"])
    store = app.state.store
    account = {"username": "relay-owner", "password": "Synthetic-relay-password-123"}
    store.setup(**account)
    client = TestClient(app, base_url=ORIGIN)
    try:
        login = client.post("/api/login", json=account).json()
        csrf = {"Origin": ORIGIN, "X-CSRF-Token": login["csrf_token"]}
        headers = _pair_native(client, csrf)

        device = store.ensure_local("Dev PC", "Windows")
        source = "claude:" + SESSION_A
        running_task = {
            "id": source,
            "tool": "claude",
            "title": "Implement core API",
            "status": "running",
            "updated_at": iso(),
            "output": "",
            "preview": "",
            "project": "alpha-repo",
            "project_id": PROJ_ID_1,
        }
        store.ingest(
            device,
            [running_task],
            [],
            projects=[{"id": PROJ_ID_1, "name": "alpha-repo", "tools": ["claude", "codex"]}],
        )
        replies = app.state.task_replies
        replies.local_enabled = True
        replies.inspector = lambda _: {"available": True}
        starts: list[tuple[str, str, str]] = []

        class FakeExecutor:
            def __init__(self, emit):
                self.emit = emit

            def start(self, command_id, source_id, prompt, **kwargs):
                starts.append((command_id, source_id, prompt))
                return {"state": "running"}

            def cancel(self, command_id):
                pass

            def close(self):
                pass

        replies.executor_factory = FakeExecutor
        task_id = device + ":" + source

        # Busy task exposes can_stage=True, while ordinary queue_when_busy=False still returns 409.
        cap = client.get("/api/native/tasks/reply", headers=headers, params={"task_id": task_id}).json()
        assert cap["available"] is False
        assert cap["can_stage"] is True

        req0 = str(uuid.uuid4())
        denied = client.post(
            "/api/native/tasks/reply",
            headers=headers,
            json={"task_id": task_id, "request_id": req0, "text": "Run tests next"},
        )
        assert denied.status_code == 409

        # Stage 2 relay commands; 3rd is rejected by queue_full; secret in preview is scrubbed.
        req1, req2, req3 = str(uuid.uuid4()), str(uuid.uuid4()), str(uuid.uuid4())
        r1 = client.post(
            "/api/native/tasks/reply",
            headers=headers,
            json={"task_id": task_id, "request_id": req1, "text": "Step 1: run unit tests", "queue_when_busy": True},
        )
        assert r1.status_code == 200 and r1.json()["state"] == "staged"
        assert "prompt" not in r1.json()

        r2 = client.post(
            "/api/native/tasks/reply",
            headers=headers,
            json={"task_id": task_id, "request_id": req2, "text": "Step 2: update changelog", "queue_when_busy": True},
        )
        assert r2.status_code == 200 and r2.json()["state"] == "staged"

        r3 = client.post(
            "/api/native/tasks/reply",
            headers=headers,
            json={"task_id": task_id, "request_id": req3, "text": "Step 3: overflow", "queue_when_busy": True},
        )
        assert r3.status_code == 409

        cap2 = client.get("/api/native/tasks/reply", headers=headers, params={"task_id": task_id}).json()
        assert cap2.get("can_stage") is not True
        assert [item["id"] for item in cap2["staged_queue"]] == [req1, req2]

        # Cancel req2 and stage a replacement req2b.
        cancelled = client.post(
            "/api/native/tasks/reply/cancel",
            headers=headers,
            json={"task_id": task_id, "request_id": req2},
        )
        assert cancelled.status_code == 200 and cancelled.json()["state"] == "blocked"
        row2 = store.db.execute("SELECT prompt,spawn_title,reason_code FROM task_replies WHERE id=?", (req2,)).fetchone()
        assert tuple(row2) == ("", "", "cancelled")

        req2b = str(uuid.uuid4())
        assert client.post(
            "/api/native/tasks/reply",
            headers=headers,
            json={"task_id": task_id, "request_id": req2b, "text": "Step 2b: lint check", "queue_when_busy": True},
        ).status_code == 200

        # While task is still running, _tick() must NOT launch anything.
        replies._tick()
        assert not starts

        # Task completes normally -> _tick() auto-promotes req1 (oldest) and dispatches it; req2b stays staged.
        store.ingest(device, [{**running_task, "status": "completed"}], [])
        replies._tick()
        assert len(starts) == 1
        assert starts[0] == (req1, source, "Step 1: run unit tests")
        s_req2b = client.get("/api/native/tasks/reply", headers=headers, params={"task_id": task_id, "request_id": req2b}).json()
        assert s_req2b["state"] == "staged"

        # Simulate req1 failing -> circuit-breaker must immediately block req2b with upstream_error and wipe prompt!
        replies.update(req1, "failed")
        replies._tick()
        assert len(starts) == 1
        s_req2b_after = client.get("/api/native/tasks/reply", headers=headers, params={"task_id": task_id, "request_id": req2b}).json()
        assert s_req2b_after["state"] == "blocked"
        assert "自动熔断" in s_req2b_after["reason"]
        row2b = store.db.execute("SELECT prompt,spawn_title,reason_code FROM task_replies WHERE id=?", (req2b,)).fetchone()
        assert tuple(row2b) == ("", "", "upstream_error")

        # Stage one more item on a running task and verify Hub restart wipes staged prompt too.
        store.ingest(device, [{**running_task, "status": "running"}], [])
        req_restart = str(uuid.uuid4())
        assert client.post(
            "/api/native/tasks/reply",
            headers=headers,
            json={"task_id": task_id, "request_id": req_restart, "text": "Never replay after restart", "queue_when_busy": True},
        ).status_code == 200
        recovered = TaskReplies(store, local_enabled=True, executor_factory=FakeExecutor)
        try:
            row_r = store.db.execute("SELECT state,prompt,spawn_title,reason_code FROM task_replies WHERE id=?", (req_restart,)).fetchone()
            assert tuple(row_r) == ("uncertain", "", "", "restarted")
        finally:
            recovered.close()
    finally:
        app.state.task_replies.close()
        client.close()
        store.close()


def test_cross_agent_handoff_advisor_and_project_token_attribution(tmp_path):
    now = datetime.now(timezone.utc)
    app = create_app(tmp_path, public_url=ORIGIN, allowed_hosts=["relay.test"], collect_local=False)
    store = app.state.store
    account = {"username": "handoff-owner", "password": "Synthetic-handoff-password-123"}
    store.setup(**account)
    client = TestClient(app, base_url=ORIGIN)
    try:
        login = client.post("/api/login", json=account).json()
        csrf = {"Origin": ORIGIN, "X-CSRF-Token": login["csrf_token"]}
        headers = _pair_native(client, csrf)
        store.update_preferences({"sync_output": True})

        remote = store.register(store.create_pairing()["code"], "Workstation", "Windows")
        dev_id = remote["device_id"]
        agent_headers = {"Authorization": "Bearer " + remote["token"]}

        # Report remote capabilities: claude, codex, antigravity.
        assert client.post(
            "/api/agent/replies/poll",
            headers=agent_headers,
            json={"supported_tools": ["claude", "codex", "antigravity"]},
        ).status_code == 200

        claude_task = {
            "id": "claude:" + SESSION_A,
            "tool": "claude",
            "title": "Refactor payment webhook handler",
            "status": "error",
            "updated_at": iso(),
            "output": "",
            "preview": "",
            "project": "billing-service",
            "project_id": PROJ_ID_1,
            "failure_code": "rate_limit",
            "error_analysis": {"title": "触发额度上限", "summary": "当前 5 小时窗口额度已耗尽"},
        }
        codex_task = {
            "id": "codex:" + SESSION_B,
            "tool": "codex",
            "title": "Optimize search query index",
            "status": "completed",
            "updated_at": iso(),
            "output": "",
            "preview": "",
            "project": "search-engine",
            "project_id": PROJ_ID_2,
        }
        store.ingest(
            dev_id,
            [claude_task, codex_task],
            [],
            projects=[
                {"id": PROJ_ID_1, "name": "billing-service", "tools": ["claude", "codex"]},
                {"id": PROJ_ID_2, "name": "search-engine", "tools": ["codex"]},
            ],
        )

        # Seed remote session_streams with changed files + secret token to verify redaction in handoff_prompt.
        fake_secret = "sk-ant-" + "a" * 24
        with store.lock, store.db:
            store.db.execute(
                "INSERT INTO session_streams(device_id,source_id,stream_id,depth,payload,details,updated) VALUES (?,?,?,?,?,?,?)",
                (
                    dev_id,
                    "claude:" + SESSION_A,
                    "a" * 64,
                    "light",
                    '{"items":[{"kind":"assistant_text","text":"已完成签名校验模块，忽略测试密钥 '
                    + fake_secret
                    + '"}],"session_diff":{"files":[{"path":"src/webhook.py","additions":42,"deletions":8}]}}',
                    "{}",
                    now.timestamp(),
                ),
            )

        # Seed usage ledger with 7-day events for both projects + live quotas (Claude 99% used, Codex 18% used, Antigravity 91% used).
        source_ledger = app.state.usage.ledger
        from agent_monitor.usage_ledger import UsageLedger as IndependentLedger
        sender_ledger = IndependentLedger(tmp_path / "sender.sqlite3")
        try:
            with sender_ledger.lock, sender_ledger.db:
                sender_ledger._record(
                    {
                        "type": "assistant",
                        "sessionId": SESSION_A,
                        "timestamp": _iso(now - timedelta(days=2)),
                        "message": {
                            "id": "msg-1",
                            "model": "claude-sonnet-4-6",
                            "stop_reason": "end_turn",
                            "usage": {
                                "input_tokens": 12000,
                                "output_tokens": 3000,
                                "cache_read_input_tokens": 5000,
                                "cache_creation_input_tokens": 0,
                            },
                        },
                    },
                    "claude",
                    {},
                    tmp_path / "a.jsonl",
                    now,
                )
                sender_ledger._record(
                    {
                        "type": "assistant",
                        "sessionId": SESSION_B,
                        "timestamp": _iso(now),
                        "message": {
                            "id": "msg-2",
                            "model": "claude-sonnet-4-6",
                            "stop_reason": "end_turn",
                            "usage": {
                                "input_tokens": 4000,
                                "output_tokens": 1000,
                                "cache_read_input_tokens": 0,
                                "cache_creation_input_tokens": 0,
                            },
                        },
                    },
                    "claude",
                    {},
                    tmp_path / "b.jsonl",
                    now,
                )
            sender_ledger.ingest_claude_quota(
                {
                    "observed_at": _iso(now - timedelta(seconds=20)),
                    "snapshot_complete": True,
                    "quota_windows": [
                        {
                            "kind": "five_hour",
                            "window_minutes": 300,
                            "used_percentage": 99,
                            "resets_at": int((now + timedelta(hours=2)).timestamp()),
                        }
                    ],
                },
                now,
            )
            sender_ledger.ingest_antigravity_quota(
                {
                    "observed_at": _iso(now - timedelta(seconds=20)),
                    "snapshot_complete": True,
                    "quota_windows": [
                        {
                            "slot": "pool_0",
                            "bucket_id": "gemini",
                            "bucket_label": "Gemini Pro",
                            "window_minutes": 300,
                            "used_percentage": 91,
                            "resets_at": int((now + timedelta(hours=3)).timestamp()),
                        }
                    ],
                },
                now,
            )
            batch = sender_ledger.export_batch()
        finally:
            sender_ledger.close()

        assert client.post("/api/agent/usage", headers=agent_headers, json=batch).status_code == 200
        # Also record a direct codex quota on dev_id in source_ledger (18% used -> 82% remaining).
        with source_ledger.lock, source_ledger.db:
            source_ledger._quota(
                {
                    "tool": "codex",
                    "key": "c" * 64,
                    "used_percent": 18,
                    "window_minutes": 300,
                    "resets_at": int((now + timedelta(hours=4)).timestamp()),
                    "observed_at": _iso(now - timedelta(seconds=15)),
                    "present": True,
                },
                dev_id,
            )

        # Map codex_task to claude SESSION_B too? Wait: codex_task has tool='codex', let's also add a claude task on search-engine to verify multi-project ranking!
        store.ingest(
            dev_id,
            [
                claude_task,
                {**codex_task, "id": "claude:" + SESSION_B, "tool": "claude"},
            ],
            [],
            projects=[
                {"id": PROJ_ID_1, "name": "billing-service", "tools": ["claude", "codex"]},
                {"id": PROJ_ID_2, "name": "search-engine", "tools": ["codex", "claude"]},
            ],
        )
        app.state.usage.refresh()

        # 1. Verify Cross-Agent Handoff picks Codex (82% remaining) over exhausted Claude (1%) & overpace Antigravity (9%)!
        handoff_resp = client.get(
            "/api/native/tasks/handoff",
            headers=headers,
            params={"task_id": dev_id + ":claude:" + SESSION_A},
        )
        assert handoff_resp.status_code == 200
        handoff = handoff_resp.json()
        assert handoff["project_id"] == PROJ_ID_1
        assert handoff["project_name"] == "billing-service"
        assert handoff["recommended_tool"] == "codex"
        assert "codex" in handoff["target_tools"] and "claude" not in handoff["target_tools"]
        assert "Refactor payment webhook handler" in handoff["handoff_prompt"]
        assert "src/webhook.py (+42/-8)" in handoff["handoff_prompt"]
        assert fake_secret not in handoff["handoff_prompt"]

        # When sync_output is turned off, handoff_prompt omits transcript excerpts and diff details.
        store.update_preferences({"sync_output": False})
        handoff_nosync = client.get(
            "/api/native/tasks/handoff",
            headers=headers,
            params={"task_id": dev_id + ":claude:" + SESSION_A},
        ).json()
        assert "src/webhook.py" not in handoff_nosync["handoff_prompt"]
        assert "已完成签名校验模块" not in handoff_nosync["handoff_prompt"]

        # 2. Verify Per-Project Token Attribution in /api/native/usage (and omitted from /api/native/workbench).
        usage_detail = client.get("/api/native/usage", headers=headers).json()
        attr = usage_detail["project_attribution"]
        assert attr["window_days"] == 7
        assert attr["total_week_tokens"] == 25000
        assert len(attr["projects"]) == 2
        assert attr["projects"][0]["project"] == "billing-service"
        assert attr["projects"][0]["week_tokens"] == 20000
        assert attr["projects"][0]["today_tokens"] == 0
        assert attr["projects"][0]["share_percent"] == 80.0
        assert attr["projects"][1]["project"] == "search-engine"
        assert attr["projects"][1]["week_tokens"] == 5000
        assert attr["projects"][1]["today_tokens"] == 5000
        assert attr["projects"][1]["share_percent"] == 20.0

        workbench = client.get("/api/native/workbench", headers=headers).json()
        assert "project_attribution" not in workbench["usage"]

        # 3. Verify compute_tool_advisor direct unit behavior.
        adv = compute_tool_advisor(
            usage_detail,
            dev_id,
            ["codex", "claude", "antigravity"],
            now_ts=now.timestamp(),
        )
        assert adv["recommended_tool"] == "codex"
    finally:
        app.state.task_replies.close()
        client.close()
        store.close()


def test_local_running_session_preserves_can_stage_with_real_inspector(tmp_path, monkeypatch):
    """Real unmocked inspect_reply_target must preserve can_stage=True on running local sessions."""
    import json
    from agent_monitor import local_executor

    workspace = tmp_path / "live-repo"
    workspace.mkdir()
    codex_home = tmp_path / "codex_home"
    sess_dir = codex_home / "sessions" / "2026" / "12" / "07"
    sess_dir.mkdir(parents=True)
    rollout = sess_dir / f"rollout-2026-12-07T20-00-00-{SESSION_B}.jsonl"
    now_iso = iso()
    lines = [
        {"timestamp": now_iso, "type": "session_meta", "payload": {"id": SESSION_B, "cwd": str(workspace)}},
        {
            "timestamp": now_iso,
            "type": "turn_context",
            "payload": {
                "cwd": str(workspace),
                "model": "gpt-5",
                "effort": "high",
                "permission_profile": {"type": "disabled"},
            },
        },
        {"timestamp": now_iso, "type": "event_msg", "payload": {"type": "task_started"}},
        {"timestamp": now_iso, "type": "event_msg", "payload": {"type": "user_message", "message": "Implement feature"}},
        {"timestamp": now_iso, "type": "event_msg", "payload": {"type": "agent_reasoning", "text": "Working..."}},
    ]
    rollout.write_text("\n".join(json.dumps(x) for x in lines) + "\n", encoding="utf-8")

    fake_exe = tmp_path / "codex.exe"
    fake_exe.write_bytes(b"MZ")
    monkeypatch.setenv("CODEX_HOME", str(codex_home))
    monkeypatch.setattr(local_executor, "find_executable", lambda tool: str(fake_exe) if tool == "codex" else None)

    app = create_app(tmp_path / "hub_real", collect_local=True, public_url=ORIGIN, allowed_hosts=["relay.test"])
    store = app.state.store
    account = {"username": "live-owner", "password": "Synthetic-live-password-123"}
    store.setup(**account)
    client = TestClient(app, base_url=ORIGIN)
    try:
        login = client.post("/api/login", json=account).json()
        csrf = {"Origin": ORIGIN, "X-CSRF-Token": login["csrf_token"]}
        headers = _pair_native(client, csrf)

        device = store.ensure_local("Live PC", "Windows")
        source = "codex:" + SESSION_B
        store.ingest(
            device,
            [{
                "id": source,
                "tool": "codex",
                "title": "Implement feature",
                "status": "running",
                "updated_at": now_iso,
                "output": "",
                "preview": "",
                "project": "live-repo",
            }],
            [],
        )
        task_id = device + ":" + source
        # NOTE: app.state.task_replies.inspector is None (uses real inspect_reply_target)!
        assert app.state.task_replies.inspector is None
        cap = client.get("/api/native/tasks/reply", headers=headers, params={"task_id": task_id}).json()
        assert cap["available"] is False
        assert cap.get("can_stage") is True
    finally:
        app.state.workspace_actions.close()
        app.state.task_replies.close()
        client.close()
        store.close()
