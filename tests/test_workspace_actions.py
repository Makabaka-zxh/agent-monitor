"""Tests for allowlisted mobile test runner and safe Git checkpoint / stash actions."""
from __future__ import annotations

from dataclasses import dataclass
from pathlib import Path
import secrets
import subprocess
import time
import uuid

from fastapi.testclient import TestClient

from agent_monitor.native_access import challenge_for
from agent_monitor.server import create_app
from agent_monitor.store import iso
from agent_monitor.workspace_actions import execute_workspace_action


ORIGIN = "https://actions.test"
SESSION = "00000000-0000-4000-8000-0000000000c3"


@dataclass(frozen=True)
class _FakeSession:
    cwd: Path


def _init_git_repo(repo: Path) -> None:
    repo.mkdir(parents=True, exist_ok=True)
    subprocess.run(["git", "init"], cwd=str(repo), check=True, capture_output=True)
    subprocess.run(["git", "config", "user.name", "Test Dev"], cwd=str(repo), check=True, capture_output=True)
    subprocess.run(["git", "config", "user.email", "dev@example.test"], cwd=str(repo), check=True, capture_output=True)
    (repo / "pyproject.toml").write_text("[tool.pytest.ini_options]\npythonpath = [\".\"]\n", encoding="utf-8")
    (repo / "app.py").write_text("def add(a, b):\n    return a + b\n", encoding="utf-8")
    tests_dir = repo / "tests"
    tests_dir.mkdir()
    (tests_dir / "test_app.py").write_text(
        "from app import add\n\ndef test_add():\n    assert add(2, 3) == 5\n",
        encoding="utf-8",
    )
    subprocess.run(["git", "add", "."], cwd=str(repo), check=True, capture_output=True)
    subprocess.run(["git", "commit", "-m", "initial"], cwd=str(repo), check=True, capture_output=True)


def test_execute_workspace_action_tests_checkpoint_secret_guard_and_stash(tmp_path):
    repo = tmp_path / "sample-repo"
    _init_git_repo(repo)
    resolver = lambda _sid: _FakeSession(cwd=repo)

    # 1. Passing pytest run scrubs raw tmp_path directory paths.
    res_pass = execute_workspace_action("claude:" + SESSION, "run_tests", workspace_resolver=resolver)
    assert res_pass["state"] == "succeeded"
    assert res_pass["passed"] is True
    assert res_pass["exit_code"] == 0
    assert str(repo) not in res_pass["output"]

    # 2. Modify app.py (breaking test) AND drop a sensitive .env file.
    (repo / "app.py").write_text("def add(a, b):\n    return a - b\n", encoding="utf-8")
    (repo / ".env").write_text("OPENAI_API_KEY=sk-proj-" + "x" * 28 + "\n", encoding="utf-8")

    res_fail = execute_workspace_action("claude:" + SESSION, "run_tests", workspace_resolver=resolver)
    assert res_fail["state"] == "failed"
    assert res_fail["passed"] is False

    status_dirty = execute_workspace_action("claude:" + SESSION, "git_status", workspace_resolver=resolver)
    assert status_dirty["state"] == "succeeded"
    assert "app.py" in status_dirty["output"]
    assert ".env" not in status_dirty["output"]
    assert "敏感凭据文件" in status_dirty["output"]

    # 3. Safe Git checkpoint commits app.py while strictly skipping .env!
    (repo / "app.py").write_text("def add(a, b):\n    return a + b  # fixed\n", encoding="utf-8")
    ckpt = execute_workspace_action(
        "claude:" + SESSION,
        "git_checkpoint",
        "验证通过后保存",
        workspace_resolver=resolver,
    )
    assert ckpt["state"] == "succeeded"
    assert ckpt["passed"] is True
    assert "跳过 1 个敏感文件" in ckpt["summary"]

    committed_files = subprocess.run(
        ["git", "show", "--name-only", "--pretty=format:", "HEAD"],
        cwd=str(repo),
        check=True,
        capture_output=True,
        text=True,
        encoding="utf-8",
        errors="replace",
    ).stdout.splitlines()
    assert "app.py" in committed_files
    assert ".env" not in committed_files

    # Verify untracked .env is NEVER wiped/swept into git_stash, while tracked edits still stash cleanly.
    (repo / ".env").write_text("SECRET_TOKEN=keep_me_on_disk\n", encoding="utf-8")
    (repo / "app.py").write_text("def add(a, b):\n    return 999\n", encoding="utf-8")
    stashed = execute_workspace_action("claude:" + SESSION, "git_stash", "回退实验改动", workspace_resolver=resolver)
    assert stashed["state"] == "succeeded"
    assert "# fixed" in (repo / "app.py").read_text(encoding="utf-8")
    assert (repo / ".env").exists() and "keep_me_on_disk" in (repo / ".env").read_text(encoding="utf-8")
    stash_list = subprocess.run(
        ["git", "stash", "list"],
        cwd=str(repo),
        check=True,
        capture_output=True,
        text=True,
        encoding="utf-8",
        errors="replace",
    ).stdout
    assert "monitor-mobile: 回退实验改动" in stash_list


def test_workspace_actions_api_local_and_remote_and_sync_output_gate(tmp_path):
    repo = tmp_path / "api-repo"
    _init_git_repo(repo)

    app = create_app(tmp_path / "hub", public_url=ORIGIN, allowed_hosts=["actions.test"])
    store = app.state.store
    account = {"username": "action-owner", "password": "Synthetic-action-password-123"}
    store.setup(**account)
    client = TestClient(app, base_url=ORIGIN)
    try:
        login = client.post("/api/login", json=account).json()
        csrf = {"Origin": ORIGIN, "X-CSRF-Token": login["csrf_token"]}
        verifier = secrets.token_urlsafe(32)
        started = client.post(
            "/api/native/pairing/start",
            json={"device_name": "action-phone", "mode": "full_app", "code_challenge": challenge_for(verifier)},
        ).json()
        p_url = "/api/native/pairing/" + started["request_id"]
        assert client.post(p_url + "/approve", headers=csrf, json={"mode": "full_app", "consent_version": "full_app_v1"}).status_code == 200
        token = client.post(p_url + "/poll", json={"code_verifier": verifier}).json()["reader_token"]
        headers = {"Authorization": "Bearer " + token}

        device = store.ensure_local("Local PC", "Windows")
        source = "claude:" + SESSION
        task = {
            "id": source,
            "tool": "claude",
            "title": "Fix math module",
            "status": "running",
            "updated_at": iso(),
            "output": "",
            "preview": "",
            "project": "api-repo",
        }
        store.ingest(device, [task], [])
        app.state.task_replies.local_enabled = True
        app.state.workspace_actions.local_enabled = True
        app.state.workspace_actions.action_runner = lambda sid, act, lbl: execute_workspace_action(
            sid, act, lbl, workspace_resolver=lambda _: _FakeSession(cwd=repo)
        )
        task_id = device + ":" + source

        # Mutating / test action is blocked while agent task is running; git_status is still allowed!
        assert client.post(
            "/api/native/tasks/actions",
            headers=headers,
            json={"task_id": task_id, "request_id": str(uuid.uuid4()), "action": "git_checkpoint"},
        ).status_code == 409

        # Mark task completed and run tests with sync_output=False -> output hidden, summary visible.
        store.ingest(device, [{**task, "status": "completed"}], [])
        req_id = str(uuid.uuid4())
        queued = client.post(
            "/api/native/tasks/actions",
            headers=headers,
            json={"task_id": task_id, "request_id": req_id, "action": "git_status"},
        )
        assert queued.status_code == 200

        deadline = time.monotonic() + 10.0
        polled = {}
        while time.monotonic() < deadline:
            polled = client.get(
                "/api/native/tasks/actions",
                headers=headers,
                params={"task_id": task_id, "request_id": req_id},
            ).json()
            if polled.get("state") in {"succeeded", "failed", "blocked"}:
                break
            time.sleep(0.05)
        assert polled["state"] == "succeeded"
        assert polled["output"] == ""  # sync_output is False by default!

        store.update_preferences({"sync_output": True})
        polled_with_sync = client.get(
            "/api/native/tasks/actions",
            headers=headers,
            params={"task_id": task_id, "request_id": req_id},
        ).json()
        assert "分支" in polled_with_sync["output"]

        # Remote computer action claim & update via /api/agent/replies/poll + /api/agent/actions/update
        remote = store.register(store.create_pairing()["code"], "Remote Mac", "macOS")
        r_dev = remote["device_id"]
        agent_headers = {"Authorization": "Bearer " + remote["token"]}
        store.ingest(r_dev, [{**task, "status": "completed"}], [])
        assert client.post("/api/agent/replies/poll", headers=agent_headers, json={"supported_tools": ["claude"]}).status_code == 200

        rem_task_id = r_dev + ":" + source
        rem_req = str(uuid.uuid4())
        r_enq = client.post(
            "/api/native/tasks/actions",
            headers=headers,
            json={"task_id": rem_task_id, "request_id": rem_req, "action": "run_tests"},
        )
        assert r_enq.status_code == 200 and r_enq.json()["state"] == "queued"

        poll_resp = client.post("/api/agent/replies/poll", headers=agent_headers, json={"supported_tools": ["claude"]}).json()
        assert poll_resp["workspace_action"]["id"] == rem_req
        assert poll_resp["workspace_action"]["action"] == "run_tests"

        upd = client.post(
            "/api/agent/actions/update",
            headers=agent_headers,
            json={
                "id": rem_req,
                "state": "succeeded",
                "passed": True,
                "exit_code": 0,
                "runner_label": "pytest -q",
                "summary": "pytest -q 测试通过（0.4s）",
                "output": "4 passed in 0.40s",
            },
        )
        assert upd.status_code == 200 and upd.json()["state"] == "succeeded"
    finally:
        app.state.workspace_actions.close()
        app.state.task_replies.close()
        client.close()
        store.close()


def test_hub_client_allows_actions_update_and_stale_running_actions_expire_and_env_is_sanitized(tmp_path, monkeypatch):
    from agent_monitor.remote_agent import HubClient
    from agent_monitor.workspace_actions import WorkspaceActionInput, _sanitized_env

    hub = HubClient("https://hub.example.test")
    monkeypatch.setattr(hub, "_post_keepalive", lambda *a, **kw: b'{"ok":true}')
    assert hub.post("/api/agent/actions/update", {"id": "1"}, token="test-token") == {"ok": True}

    monkeypatch.setenv("MONITOR_TEST_PARENT_SECRET", "super-secret-do-not-leak")
    env = _sanitized_env()
    assert "MONITOR_TEST_PARENT_SECRET" not in env
    assert env["GIT_TERMINAL_PROMPT"] == "0"

    app = create_app(tmp_path / "stale-hub", public_url=ORIGIN, allowed_hosts=["actions.test"])
    store = app.state.store
    monkeypatch.setattr(store, "valid_full_reader", lambda _rid: True)
    actions = app.state.workspace_actions
    try:
        remote = store.register(store.create_pairing()["code"], "Stale Mac", "macOS")
        dev_id = remote["device_id"]
        source = "claude:" + SESSION
        store.ingest(dev_id, [{
            "id": source,
            "tool": "claude",
            "title": "Stale test",
            "status": "completed",
            "updated_at": iso(),
        }], [])
        app.state.task_replies._capabilities[dev_id] = (["claude"], time.time())
        task_id = dev_id + ":" + source
        reader = {"id": "reader-1"}

        req1 = str(uuid.uuid4())
        enq1, _ = actions.enqueue(reader, WorkspaceActionInput(task_id=task_id, request_id=req1, action="run_tests"))
        assert enq1["state"] == "queued"
        claimed = actions.claim_for_agent(dev_id)
        assert claimed is not None and claimed["id"] == req1

        # Backdate expires_at past current time so a new action is not wedged by an orphaned worker
        with store.lock, store.db:
            store.db.execute("UPDATE workspace_actions SET expires_at = ? WHERE id = ?", (time.time() - 5, req1))

        req2 = str(uuid.uuid4())
        enq2, _ = actions.enqueue(reader, WorkspaceActionInput(task_id=task_id, request_id=req2, action="git_status"))
        assert enq2["state"] == "queued"
        expired = actions.get(reader, task_id, req1)
        assert expired["state"] == "uncertain"
    finally:
        actions.close()
        app.state.task_replies.close()
        store.close()
