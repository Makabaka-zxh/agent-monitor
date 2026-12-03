from __future__ import annotations

import json
from pathlib import Path
from unittest.mock import patch

from fastapi.testclient import TestClient

from agent_monitor.native_access import challenge_for
from agent_monitor.remote_agent import AgentConfig, HubClient, ResultSync, heartbeat
from agent_monitor.server import COOKIE, create_app
from agent_monitor.session_stream import (
    LocalSessionStreams,
    _is_temp_scratch_path,
    is_sensitive_path,
    parse_claude_stream,
    redact_secrets,
)
from agent_monitor.task_results import LocalResults, TaskResults


def _sample_claude_records(cwd: str) -> list[dict]:
    return [
        {
            "type": "user",
            "uuid": "u-001",
            "sessionId": "sess-stream-1",
            "cwd": cwd,
            "timestamp": "2026-12-02T10:00:00Z",
            "message": {
                "role": "user",
                "content": [
                    {"type": "text", "text": "<system-reminder>internal context</system-reminder>"},
                    {"type": "text", "text": "帮我检查认证模块并修复空指针"},
                    {"type": "image", "source": {"type": "base64", "data": "AA=="}},
                ],
            },
        },
        {
            "type": "assistant",
            "uuid": "a-think-1",
            "sessionId": "sess-stream-1",
            "cwd": cwd,
            "timestamp": "2026-12-02T10:00:02Z",
            "message": {
                "model": "claude-opus-5-5",
                "stop_reason": "tool_use",
                "content": [
                    {"type": "thinking", "thinking": "先阅读 auth.py 与配置结构\n确认 token 判空边界"},
                    {"type": "tool_use", "id": "tu_read_1", "name": "Read", "input": {"file_path": f"{cwd}/src/auth.py"}},
                ],
            },
        },
        {
            "type": "user",
            "uuid": "u-res-1",
            "sessionId": "sess-stream-1",
            "timestamp": "2026-12-02T10:00:03Z",
            "toolUseResult": {
                "type": "text",
                "file": {
                    "filePath": f"{cwd}/src/auth.py",
                    "content": "def verify(token):\n    return token.strip()\n",
                    "numLines": 2,
                    "startLine": 1,
                    "totalLines": 2,
                },
            },
            "message": {
                "role": "user",
                "content": [{"type": "tool_result", "tool_use_id": "tu_read_1", "content": "ok"}],
            },
        },
        # Empty signature-only thinking block between consecutive exploration tools must not break grouping
        {
            "type": "assistant",
            "uuid": "a-empty-think",
            "sessionId": "sess-stream-1",
            "timestamp": "2026-12-02T10:00:04Z",
            "message": {
                "model": "claude-opus-5-5",
                "stop_reason": "tool_use",
                "content": [
                    {"type": "thinking", "thinking": ""},
                    {"type": "tool_use", "id": "tu_grep_1", "name": "Grep", "input": {"pattern": "verify(", "path": f"{cwd}/src"}},
                ],
            },
        },
        {
            "type": "user",
            "uuid": "u-res-2",
            "sessionId": "sess-stream-1",
            "timestamp": "2026-12-02T10:00:05Z",
            "toolUseResult": {
                "mode": "files_with_matches",
                "numFiles": 2,
                "numLines": 4,
                "filenames": [f"{cwd}/src/auth.py", f"{cwd}/tests/test_auth.py"],
                "content": "src/auth.py:1:def verify(token):",
            },
            "message": {
                "role": "user",
                "content": [{"type": "tool_result", "tool_use_id": "tu_grep_1", "content": "matched"}],
            },
        },
        # Sensitive .env read must redact contents
        {
            "type": "assistant",
            "uuid": "a-read-env",
            "sessionId": "sess-stream-1",
            "timestamp": "2026-12-02T10:00:06Z",
            "message": {
                "model": "claude-opus-5-5",
                "stop_reason": "tool_use",
                "content": [
                    {"type": "tool_use", "id": "tu_read_env", "name": "Read", "input": {"file_path": f"{cwd}/.env"}},
                ],
            },
        },
        {
            "type": "user",
            "uuid": "u-res-env",
            "sessionId": "sess-stream-1",
            "timestamp": "2026-12-02T10:00:07Z",
            "toolUseResult": {
                "type": "text",
                "file": {
                    "filePath": f"{cwd}/.env",
                    "content": "ANTHROPIC_API_KEY=" + "sk-" + "ant-api03-supersecretvalue1234567890\n",
                    "numLines": 1,
                    "startLine": 1,
                    "totalLines": 1,
                },
            },
            "message": {
                "role": "user",
                "content": [{"type": "tool_result", "tool_use_id": "tu_read_env", "content": "ANTHROPIC_API_KEY=" + "sk-" + "ant-api03-supersecretvalue1234567890"}],
            },
        },
        # Structured Edit patch
        {
            "type": "assistant",
            "uuid": "a-edit-1",
            "sessionId": "sess-stream-1",
            "timestamp": "2026-12-02T10:00:09Z",
            "message": {
                "model": "claude-opus-5-5",
                "stop_reason": "tool_use",
                "content": [
                    {"type": "text", "text": "定位到 `verify` 未处理 `None`，现在加上空值保护。"},
                    {
                        "type": "tool_use",
                        "id": "tu_edit_1",
                        "name": "Edit",
                        "input": {
                            "file_path": f"{cwd}/src/auth.py",
                            "old_string": "    return token.strip()",
                            "new_string": "    return (token or '').strip()",
                        },
                    },
                ],
            },
        },
        {
            "type": "user",
            "uuid": "u-res-edit",
            "sessionId": "sess-stream-1",
            "timestamp": "2026-12-02T10:00:10Z",
            "toolUseResult": {
                "filePath": f"{cwd}/src/auth.py",
                "structuredPatch": [
                    {
                        "oldStart": 1,
                        "oldLines": 2,
                        "newStart": 1,
                        "newLines": 3,
                        "lines": [
                            " def verify(token):",
                            "-    return token.strip()",
                            "+    if not token:",
                            "+        return ''",
                        ],
                    }
                ],
            },
            "message": {
                "role": "user",
                "content": [{"type": "tool_result", "tool_use_id": "tu_edit_1", "content": "File updated"}],
            },
        },
        # Bash command with >40 lines output + secret token in stdout
        {
            "type": "assistant",
            "uuid": "a-bash-1",
            "sessionId": "sess-stream-1",
            "timestamp": "2026-12-02T10:00:12Z",
            "message": {
                "model": "claude-opus-5-5",
                "stop_reason": "tool_use",
                "content": [
                    {
                        "type": "tool_use",
                        "id": "tu_bash_1",
                        "name": "Bash",
                        "input": {"command": "pytest -q", "description": "运行认证单元测试"},
                    }
                ],
            },
        },
        {
            "type": "user",
            "uuid": "u-res-bash",
            "sessionId": "sess-stream-1",
            "timestamp": "2026-12-02T10:00:15Z",
            "toolUseResult": {
                "stdout": "\n".join([f"test_case_{i:02d} PASSED" for i in range(1, 56)] + ["Authorization: Bearer eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJzdWIiOiIxMjM0NTY3ODkwIn0.SflKxwRJSMeKKF2QT4fwpMeJf36POk6yJV_adQssw5c", "55 passed in 0.42s"]),
                "stderr": "",
                "interrupted": False,
            },
            "message": {
                "role": "user",
                "content": [{"type": "tool_result", "tool_use_id": "tu_bash_1", "is_error": False, "content": "ok"}],
            },
        },
        # Final assistant turn
        {
            "type": "assistant",
            "uuid": "a-final-1",
            "sessionId": "sess-stream-1",
            "timestamp": "2026-12-02T10:00:18Z",
            "message": {
                "model": "claude-opus-5-5",
                "stop_reason": "end_turn",
                "content": [{"type": "text", "text": "已完成空指针修复并通过全部 **55** 项单元测试。"}],
            },
        },
    ]


def test_secret_redaction_and_sensitive_paths(tmp_path):
    raw = (
        "OPENAI_API_KEY=" + "sk-" + "proj-1234567890abcdefghijklmnop\n"
        "ANTHROPIC_API_KEY='" + "sk-" + "ant-api03-abcdef1234567890'\n"
        "DB_URL=postgres://admin:MyS3cretPass!@127.0.0.1:5432/prod\n"
        "Authorization: Bearer super_secret_token_value_12345\n"
        "SAFE_PLACEHOLDER: API_KEY=example\n"
        + "-----BEGIN " + "OPENSSH PRIVATE KEY-----\nb3BlbnNzaC1rZXktdjEAAAAABG5vbmU=\n-----END OPENSSH PRIVATE KEY-----"
    )
    cleaned = redact_secrets(raw)
    assert "sk-proj-" not in cleaned
    assert "sk-ant-" not in cleaned
    assert "MyS3cretPass!" not in cleaned
    assert "super_secret_token_value_12345" not in cleaned
    assert "b3BlbnNzaC1rZXktdjE" not in cleaned
    assert "API_KEY=example" in cleaned

    assert is_sensitive_path(str(tmp_path / ".env"), tmp_path) is True
    assert is_sensitive_path(str(tmp_path / ".env.production"), tmp_path) is True
    assert is_sensitive_path(str(tmp_path / ".env.example"), tmp_path) is False
    assert is_sensitive_path(str(tmp_path / "certs" / "private.pem"), tmp_path) is True
    assert is_sensitive_path(str(tmp_path / "src" / "auth.py"), tmp_path) is False
    assert _is_temp_scratch_path(r"C:\Users\alice\AppData\Local\Temp\claude\patch.py", "~/AppData/Local/Temp/claude/patch.py") is True
    assert _is_temp_scratch_path("/tmp/claude/scratch.py", "/tmp/claude/scratch.py") is True
    assert _is_temp_scratch_path(str(tmp_path / "src" / "auth.py"), "src/auth.py") is False

    # Verify legacy 3-column preferences SQLite database upgrades without OperationalError
    import sqlite3
    from agent_monitor.store import Store
    legacy_db = tmp_path / "legacy-v127.sqlite3"
    conn = sqlite3.connect(str(legacy_db))
    conn.execute("CREATE TABLE preferences (id INTEGER PRIMARY KEY CHECK(id=1), tool_filter TEXT NOT NULL, sync_output INTEGER NOT NULL)")
    conn.execute("INSERT INTO preferences VALUES (1, 'claude', 1)")
    conn.commit()
    conn.close()
    upgraded = Store(legacy_db)
    try:
        assert upgraded.preferences() == {"tool_filter": "claude", "sync_output": True, "stream_depth": "light"}
    finally:
        upgraded.close()


def test_claude_stream_grouping_dual_depth_and_session_diff(tmp_path):
    ws = tmp_path / "project"
    ws.mkdir()
    records = _sample_claude_records(str(ws))

    light_stream, details = parse_claude_stream(records, cwd=ws, depth="light")
    items = light_stream["items"]
    kinds = [it["kind"] for it in items]
    assert kinds == [
        "user_turn",
        "thinking",
        "explore_group",
        "assistant_text",
        "file_edit",
        "command_run",
        "assistant_text",
    ]

    # 1. User prompt stripped <system-reminder> and counted attached image
    user_item = items[0]
    assert user_item["text"] == "帮我检查认证模块并修复空指针"
    assert user_item["image_count"] == 1
    assert "system-reminder" not in user_item["text"]

    # 2. Consecutive Read + (empty thinking) + Grep + .env Read coalesced into ONE explore_group
    explore = items[2]
    assert explore["read_count"] == 2
    assert explore["search_count"] == 1
    assert len(explore["steps"]) == 3
    assert explore["steps"][0]["label"] == "src/auth.py"
    assert explore["steps"][0]["has_full"] is True
    assert explore["steps"][2]["sensitive"] is True
    assert explore["steps"][2]["has_full"] is False
    assert "tool:tu_read_env" not in details
    assert "sk-ant-" not in json.dumps(light_stream, ensure_ascii=False)
    assert "sk-ant-" not in json.dumps(details, ensure_ascii=False)

    # 3. Structured Edit patch & aggregated session_diff
    edit_item = items[4]
    assert edit_item["path"] == "src/auth.py"
    assert edit_item["additions"] == 2
    assert edit_item["deletions"] == 1
    assert light_stream["session_diff"]["total_files"] == 1
    assert light_stream["session_diff"]["additions"] == 2
    assert light_stream["session_diff"]["deletions"] == 1

    # 4. Dual depth: light truncates >40 lines & exposes detail_index; full keeps all 57 lines inline
    cmd_light = items[5]
    assert cmd_light["total_lines"] == 57
    assert cmd_light["truncated"] is True
    assert cmd_light["has_full"] is True
    assert "test_case_01" not in cmd_light["preview_output"]
    assert "55 passed in 0.42s" in cmd_light["preview_output"]
    assert "eyJhbGciOi" not in cmd_light["preview_output"]
    assert "test_case_01 PASSED" in details["tool:tu_bash_1"]["content"]
    assert "eyJhbGciOi" not in details["tool:tu_bash_1"]["content"]

    full_stream, _ = parse_claude_stream(records, cwd=ws, depth="full")
    cmd_full = [it for it in full_stream["items"] if it["kind"] == "command_run"][0]
    assert cmd_full["truncated"] is False
    assert "test_case_01 PASSED" in cmd_full["preview_output"]
    assert full_stream["items"][2]["steps"][0]["preview"].startswith("def verify(token):")


def _create_authenticated_native_reader(client: TestClient, app) -> str:
    app.state.store.setup("adminuser", "correct-horse-battery-staple")
    login = client.post(
        "/api/login",
        headers={"Origin": "https://monitor.example.test"},
        json={"username": "adminuser", "password": "correct-horse-battery-staple", "device_name": "Web"},
    )
    assert login.status_code == 200
    csrf = login.json()["csrf_token"]
    verifier = "v" * 43
    started = client.post(
        "/api/native/pairing/start",
        headers={"Origin": "https://monitor.example.test"},
        json={"device_name": "Xiaomi 15", "code_challenge": challenge_for(verifier), "mode": "full_app"},
    )
    assert started.status_code == 200
    req_id = started.json()["request_id"]
    approved = client.post(
        f"/api/native/pairing/{req_id}/approve",
        headers={"Origin": "https://monitor.example.test", "X-CSRF-Token": csrf},
        json={"mode": "full_app", "consent_version": "full_app_v1"},
    )
    assert approved.status_code == 200
    polled = client.post(
        f"/api/native/pairing/{req_id}/poll",
        headers={"Origin": "https://monitor.example.test"},
        json={"code_verifier": verifier},
    )
    assert polled.status_code == 200
    client.cookies.pop(COOKIE, None)
    return polled.json()["reader_token"]


def test_native_stream_endpoints_incremental_cursor_and_remote_connector_sync(tmp_path):
    ws = tmp_path / "repo"
    ws.mkdir()
    claude_home = tmp_path / "claude_home"
    proj_dir = claude_home / "projects" / "repo-slug"
    proj_dir.mkdir(parents=True)
    jsonl_path = proj_dir / "sess-stream-1.jsonl"

    records = _sample_claude_records(str(ws))
    # Inject a huge synthetic api-request-blob line to verify fast byte-skip
    blob_line = json.dumps({"type": "api-request-blob", "sessionId": "sess-stream-1", "blob": "X" * 200_000})
    jsonl_path.write_text(
        blob_line + "\n" + "\n".join(json.dumps(r, ensure_ascii=False) for r in records) + "\n",
        encoding="utf-8",
    )

    hub_dir = tmp_path / "hub"
    app = create_app(hub_dir, public_url="https://monitor.example.test", allowed_hosts=["monitor.example.test"])
    isolated_local = LocalResults(
        codex_home=tmp_path / "codex", claude_home=claude_home, antigravity_home=tmp_path / "agy"
    )
    app.state.task_results.local = isolated_local
    app.state.task_results.streams = LocalSessionStreams(isolated_local)
    # Re-bind routes to use isolated local dirs
    local_dev = app.state.store.ensure_local("Workstation", "Windows")
    app.state.store.ingest(
        local_dev,
        [{
            "id": "claude:sess-stream-1",
            "tool": "claude",
            "title": "检查认证模块",
            "status": "completed",
            "updated_at": "2026-12-02T10:00:18Z",
            "project": "repo",
        }],
        [],
    )

    with TestClient(app, base_url="https://monitor.example.test") as client:
        reader_token = _create_authenticated_native_reader(client, app)
        headers = {"Authorization": f"Bearer {reader_token}"}
        local_task_id = f"{local_dev}:claude:sess-stream-1"

        # Verify custom TaskResults instance serves routes cleanly
        app.state.task_results.local = LocalResults(
            codex_home=tmp_path / "codex", claude_home=claude_home, antigravity_home=tmp_path / "agy"
        )
        app.state.task_results.streams = LocalSessionStreams(app.state.task_results.local)

        # Disabled sync_output blocks stream access with 409
        denied = client.get("/api/native/tasks/stream", params={"task_id": local_task_id}, headers=headers)
        assert denied.status_code == 409

        # Enable sync_output and verify stream_depth preference
        pref_resp = client.patch(
            "/api/native/preferences",
            headers={**headers, "Origin": "https://monitor.example.test"},
            json={"sync_output": True, "stream_depth": "light"},
        )
        assert pref_resp.status_code == 200
        assert pref_resp.json()["stream_depth"] == "light"

        # Initial stream load
        s1 = client.get("/api/native/tasks/stream", params={"task_id": local_task_id}, headers=headers)
        assert s1.status_code == 200
        body1 = s1.json()
        assert body1["available"] is True
        assert body1["reset"] is True
        assert body1["total_items"] == 7
        stream_id = body1["stream_id"]

        # Unchanged poll returns 0 items
        s2 = client.get(
            "/api/native/tasks/stream",
            params={"task_id": local_task_id, "after_seq": 7, "stream_id": stream_id, "depth": "light"},
            headers=headers,
        )
        assert s2.status_code == 200
        assert s2.json()["unchanged"] is True
        assert s2.json()["items"] == []

        # On-demand full item expansion for truncated Bash command
        item_resp = client.get(
            "/api/native/tasks/stream/item",
            params={"task_id": local_task_id, "item_id": "tool:tu_bash_1"},
            headers=headers,
        )
        assert item_resp.status_code == 200
        assert "test_case_01 PASSED" in item_resp.json()["content"]

        # Remote computer connector sync (ResultSync._sync_streams)
        pair_code = app.state.store.create_pairing()["code"]
        reg = client.post(
            "/api/agent/register",
            headers={"Origin": "https://monitor.example.test"},
            json={"code": pair_code, "name": "Mac mini", "platform": "macOS"},
        ).json()
        remote_cfg = AgentConfig("https://monitor.example.test", reg["device_id"], reg["token"], sync_output=True)

        def _client_post(endpoint: str, payload: dict, token: str | None = None):
            r = client.post(
                endpoint,
                headers={
                    "Origin": "https://monitor.example.test",
                    **({"Authorization": f"Bearer {token}"} if token else {}),
                },
                json=payload,
            )
            assert r.status_code == 200, r.text
            return r.json()

        remote_snap = {
            "tasks": [{
                "id": "claude:sess-stream-1",
                "tool": "claude",
                "title": "远程 Mac 会话",
                "status": "running",
                "updated_at": "2026-12-02T10:00:18Z",
            }],
            "sources": [{"tool": "claude", "available": True, "mode": "local_log", "detail": ""}],
        }
        with patch.object(HubClient, "post", side_effect=_client_post):
            hub_client = HubClient("https://monitor.example.test")
            assert heartbeat(hub_client, remote_cfg, remote_snap) is True
            assert remote_cfg.stream_sync_v1 is True
            syncer = ResultSync(local=app.state.task_results.local)
            syncer.sync(hub_client, remote_cfg, remote_snap)

        remote_task_id = f"{reg['device_id']}:claude:sess-stream-1"
        rs = client.get("/api/native/tasks/stream", params={"task_id": remote_task_id}, headers=headers)
        assert rs.status_code == 200
        assert rs.json()["available"] is True
        assert rs.json()["capability"] == "remote"
        assert rs.json()["total_items"] == 7

        # Turning off sync_output immediately purges cached remote session_streams
        client.patch(
            "/api/native/preferences",
            headers={**headers, "Origin": "https://monitor.example.test"},
            json={"sync_output": False},
        )
        with app.state.store.lock:
            rem_count = app.state.store.db.execute("SELECT COUNT(*) FROM session_streams").fetchone()[0]
        assert rem_count == 0
