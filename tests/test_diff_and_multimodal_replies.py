from __future__ import annotations

import base64
from datetime import datetime, timezone
import json
from pathlib import Path
import secrets
import subprocess
import time
import uuid

import pytest
from fastapi.testclient import TestClient

from agent_monitor.local_executor import _stage_reply_images
from agent_monitor.native_access import challenge_for
from agent_monitor.server import create_app
from agent_monitor.session_controls import ImageAttachment, reply_fingerprint
from agent_monitor.task_results import LocalSession
from agent_monitor.workspace_diff import collect_workspace_diff, parse_unified_diff

TINY_PNG = base64.b64encode(
    b"\x89PNG\r\n\x1a\n\x00\x00\x00\rIHDR\x00\x00\x00\x01\x00\x00\x00\x01\x08\x06\x00\x00\x00\x1f\x15\xc4\x89"
    b"\x00\x00\x00\nIDATx\x9cc\x00\x01\x00\x00\x05\x00\x01\r\n-\xb4\x00\x00\x00\x00IEND\xaeB`\x82"
).decode("ascii")

TINY_JPEG = base64.b64encode(
    b"\xff\xd8\xff\xe0\x00\x10JFIF\x00\x01\x01\x00\x00\x01\x00\x01\x00\x00\xff\xd9"
).decode("ascii")


def _git(cwd: Path, *args: str) -> None:
    subprocess.run(["git", *args], cwd=str(cwd), check=True, stdout=subprocess.PIPE, stderr=subprocess.PIPE)


def test_parse_unified_diff_filters_secrets_and_counts_lines():
    raw = "\n".join([
        "diff --git a/.env b/.env",
        "new file mode 100644",
        "--- /dev/null",
        "+++ b/.env",
        "@@ -0,0 +1,1 @@",
        "+API_KEY=super_secret_do_not_expose",
        "diff --git a/src/app.py b/src/app.py",
        "index 1111111..2222222 100644",
        "--- a/src/app.py",
        "+++ b/src/app.py",
        "@@ -10,3 +10,4 @@ def greet():",
        "     x = 1",
        "-    return x",
        "+    y = x + 2",
        "+    return y",
    ])
    parsed = parse_unified_diff(raw, source="working_tree")
    assert parsed is not None
    assert parsed["source"] == "working_tree"
    assert parsed["total_files"] == 1
    assert parsed["additions"] == 2
    assert parsed["deletions"] == 1
    assert [f["path"] for f in parsed["files"]] == ["src/app.py"]
    lines = parsed["files"][0]["hunks"][0]["lines"]
    assert [ln["kind"] for ln in lines] == ["ctx", "del", "add", "add"]
    assert lines[1]["old_line"] == 11
    assert lines[2]["new_line"] == 11
    assert "super_secret_do_not_expose" not in json.dumps(parsed)


def test_collect_workspace_diff_working_tree_and_last_commit(tmp_path: Path):
    repo = tmp_path / "demo_repo"
    repo.mkdir()
    _git(repo, "init")
    _git(repo, "config", "user.email", "dev@example.invalid")
    _git(repo, "config", "user.name", "Dev")

    main_py = repo / "main.py"
    main_py.write_text("def hello():\n    return 'old'\n", encoding="utf-8")
    _git(repo, "add", "main.py")
    _git(repo, "commit", "-m", "init")

    # 1. Working tree modification + untracked file + ignored secret .env
    started_iso = datetime.now(timezone.utc).isoformat()
    main_py.write_text("def hello():\n    return 'new'\n", encoding="utf-8")
    (repo / "helper.py").write_text("VALUE = 42\n", encoding="utf-8")
    (repo / ".env").write_text("SECRET=123\n", encoding="utf-8")

    wt_diff = collect_workspace_diff(repo)
    assert wt_diff is not None
    assert wt_diff["source"] == "working_tree"
    paths = {f["path"] for f in wt_diff["files"]}
    assert "main.py" in paths
    assert "helper.py" in paths
    assert ".env" not in paths

    # 2. Commit changes -> working tree clean -> falls back to last_commit within turn window
    (repo / ".env").unlink()
    _git(repo, "add", "main.py", "helper.py")
    _git(repo, "commit", "-m", "feat: update hello")
    completed_iso = datetime.now(timezone.utc).isoformat()

    commit_diff = collect_workspace_diff(repo, started_at=started_iso, completed_at=completed_iso)
    assert commit_diff is not None
    assert commit_diff["source"] == "last_commit"
    assert commit_diff["commit_title"] == "feat: update hello"
    assert {f["path"] for f in commit_diff["files"]} == {"main.py", "helper.py"}


def test_image_attachment_validation_and_fingerprint_compatibility():
    base_fp = reply_fingerprint("fix layout", None)
    assert reply_fingerprint("fix layout", None, []) == base_fp

    img = ImageAttachment(mime="image/png", data=TINY_PNG)
    img_fp = reply_fingerprint("fix layout", None, [img])
    assert img_fp != base_fp

    # Reject non-image / SVG / mismatched header bytes
    bad_svg = base64.b64encode(b"<svg onload=alert(1)></svg>").decode("ascii")
    with pytest.raises(ValueError):
        ImageAttachment(mime="image/png", data=bad_svg)
    with pytest.raises(ValueError):
        ImageAttachment(mime="image/png", data=TINY_JPEG)


def test_reply_endpoint_accepts_images_with_empty_text_and_wipes_db_blob(tmp_path: Path):
    origin = "https://multimodal.test"
    app = create_app(tmp_path / "hub", collect_local=False, public_url=origin, allowed_hosts=["multimodal.test"])
    with TestClient(app, base_url=origin) as client:
        store = app.state.store
        account = {"username": "tester_user", "password": "CorrectHorseBatteryStaple1!"}
        store.setup(**account)
        login = client.post("/api/login", json=account).json()
        csrf = {"Origin": origin, "X-CSRF-Token": login["csrf_token"]}
        verifier = secrets.token_urlsafe(32)
        start_pair = client.post(
            "/api/native/pairing/start",
            json={"device_name": "PhoneReader", "mode": "full_app", "code_challenge": challenge_for(verifier)},
        ).json()
        pair_path = "/api/native/pairing/" + start_pair["request_id"]
        assert client.post(pair_path + "/approve", headers=csrf, json={"mode": "full_app", "consent_version": "full_app_v1"}).status_code == 200
        native_token = client.post(pair_path + "/poll", json={"code_verifier": verifier}).json()["reader_token"]

        pair = store.create_pairing()
        reg = store.register(pair["code"], "DevPC", "Windows")
        dev_id, agent_token = reg["device_id"], reg["token"]

        hb = client.post(
            "/api/agent/heartbeat",
            headers={"Authorization": f"Bearer {agent_token}"},
            json={
                "tasks": [{
                    "id": "codex:11111111-2222-3333-4444-555555555555",
                    "tool": "codex",
                    "title": "UI Polish",
                    "status": "completed",
                    "updated_at": datetime.now(timezone.utc).isoformat(),
                }],
                "sources": [{"tool": "codex", "available": True, "mode": "local_log", "detail": "ok"}],
            },
        )
        assert hb.status_code == 200

        # Agent reports codex reply capability
        poll0 = client.post(
            "/api/agent/replies/poll",
            headers={"Authorization": f"Bearer {agent_token}"},
            json={"supported_tools": ["codex"]},
        )
        assert poll0.status_code == 200

        req_uuid = str(uuid.uuid4())
        task_id = f"{dev_id}:codex:11111111-2222-3333-4444-555555555555"
        send = client.post(
            "/api/native/tasks/reply",
            headers={"Authorization": f"Bearer {native_token}"},
            json={
                "task_id": task_id,
                "request_id": req_uuid,
                "text": "",
                "images": [{"mime": "image/png", "data": TINY_PNG}],
            },
        )
        assert send.status_code == 200
        assert send.json()["state"] == "queued"

        # Agent claims the reply -> receives validated images, and DB wipes transient image bytes
        poll1 = client.post(
            "/api/agent/replies/poll",
            headers={"Authorization": f"Bearer {agent_token}"},
            json={"supported_tools": ["codex"]},
        )
        assert poll1.status_code == 200
        cmd = poll1.json()["command"]
        assert cmd is not None
        assert cmd["id"] == req_uuid
        assert cmd["text"] == "请结合附带的图片查看并处理。"
        assert len(cmd["images"]) == 1
        assert cmd["images"][0]["mime"] == "image/png"

        row = store.db.execute("SELECT prompt, images FROM task_replies WHERE id=?", (req_uuid,)).fetchone()
        assert row["prompt"] == ""
        assert row["images"] == ""


def test_stage_reply_images_uses_git_ignored_dir_and_cleans_up(tmp_path: Path):
    ws = tmp_path / "ws"
    (ws / ".git").mkdir(parents=True)
    img = ImageAttachment(mime="image/png", data=TINY_PNG)
    stage_dir, paths = _stage_reply_images(ws, "cmd-123", [img])
    assert stage_dir is not None
    assert stage_dir.is_relative_to(ws / ".git")
    assert len(paths) == 1
    assert paths[0].is_file()
    assert paths[0].read_bytes().startswith(b"\x89PNG\r\n\x1a\n")


def test_running_local_antigravity_task_keeps_worktree_private(tmp_path: Path, monkeypatch):
    from agent_monitor.task_results import LocalResults, TaskResults

    repo = tmp_path / "ag-repo"
    repo.mkdir()
    _git(repo, "init")
    _git(repo, "config", "user.email", "test@example.com")
    _git(repo, "config", "user.name", "Tester")
    (repo / "app.py").write_text("x = 1\n", encoding="utf-8")
    _git(repo, "add", ".")
    _git(repo, "commit", "-m", "init")
    (repo / "app.py").write_text("x = 2\ny = 3\n", encoding="utf-8")

    monkeypatch.setattr(
        "agent_monitor.antigravity.resolve_antigravity_deliverable_roots",
        lambda conv_id, base=None: (None, repo),
    )
    monkeypatch.setattr(
        "agent_monitor.antigravity.read_antigravity_result",
        lambda conv_id, base=None, include_turn_start=False: None,
    )

    app = create_app(tmp_path / "db", collect_local=False, public_url="https://ag.test", allowed_hosts=["ag.test"])
    store = app.state.store
    with store.lock, store.db:
        store.db.execute("UPDATE preferences SET sync_output=1 WHERE id=1")
        store.db.execute(
            "INSERT INTO devices(id,name,platform,local,last_seen) VALUES ('local-pc','PC','Windows',1,?)",
            (time.time(),),
        )
        store.db.execute(
            "INSERT INTO tasks VALUES ('local-pc','antigravity:conv-1',?)",
            (
                json.dumps(
                    {
                        "id": "antigravity:conv-1",
                        "tool": "antigravity",
                        "title": "Running AG Turn",
                        "status": "running",
                        "updated_at": "2026-11-27T15:00:00Z",
                    }
                ),
            ),
        )
    svc = TaskResults(store, LocalResults(antigravity_home=tmp_path))
    res = svc.result("local-pc:antigravity:conv-1")
    assert res["available"] is False
    assert res["diff"] is None
    assert "app.py" not in json.dumps(res)


def test_parse_unified_diff_blocks_c_quoted_and_renamed_sensitive_paths():
    raw = "\n".join([
        'diff --git "a/dir\\"quote/.env" "b/dir\\"quote/.env"',
        "new file mode 100644",
        "--- /dev/null",
        '+++ "b/dir\\"quote/.env"',
        "@@ -0,0 +1,1 @@",
        "+QUOTED_SECRET=leaked_via_c_quote",
        "diff --git a/.ssh/id_rsa b/docs/harmless.txt",
        "similarity index 80%",
        "rename from .ssh/id_rsa",
        "rename to docs/harmless.txt",
        "--- a/.ssh/id_rsa",
        "+++ b/docs/harmless.txt",
        "@@ -1,2 +1,2 @@",
        " PRIVATE_KEY_CONTEXT_LINE",
        "-OLD_KEY",
        "+NEW_KEY",
        "diff --git a/infra/prod.tfstate.backup b/infra/prod.tfstate.backup",
        "new file mode 100644",
        "--- /dev/null",
        "+++ b/infra/prod.tfstate.backup",
        "@@ -0,0 +1,1 @@",
        "+TFSTATE_SECRET=leaked_tfstate",
        'diff --git "a/unterminated/.env b/unterminated/.env',
        "@@ -0,0 +1,1 @@",
        "+MALFORMED_QUOTE_SECRET=must_fail_closed",
        "diff --git a/my docs/guide.md b/my docs/guide.md",
        "new file mode 100644",
        "--- /dev/null",
        "+++ b/my docs/guide.md",
        "@@ -0,0 +1,1 @@",
        "+Safe documentation line",
    ])
    parsed = parse_unified_diff(raw, source="working_tree")
    assert parsed is not None
    assert [f["path"] for f in parsed["files"]] == ["my docs/guide.md"]
    dumped = json.dumps(parsed)
    for forbidden in ("leaked_via_c_quote", "PRIVATE_KEY_CONTEXT_LINE", "leaked_tfstate", "must_fail_closed"):
        assert forbidden not in dumped


def test_collect_workspace_diff_disables_git_textconv_execution(tmp_path: Path):
    repo = tmp_path / "textconv_repo"
    repo.mkdir()
    _git(repo, "init")
    _git(repo, "config", "user.email", "dev@example.invalid")
    _git(repo, "config", "user.name", "Dev")

    marker = tmp_path / "textconv_ran.txt"
    (repo / ".gitattributes").write_text("*.dat diff=evil\n", encoding="utf-8")
    (repo / "sample.dat").write_bytes(b"\x00\x01\x02binary")
    _git(repo, "add", ".gitattributes", "sample.dat")
    _git(repo, "commit", "-m", "init")

    _git(repo, "config", "diff.evil.textconv", f'python -c "open(r\'{marker}\', \'w\').write(\'pwned\')"')
    (repo / "sample.dat").write_bytes(b"\x00\x01\x03binary2")

    diff = collect_workspace_diff(repo)
    assert not marker.exists()
    assert diff is not None
    assert diff["files"][0]["binary"] is True
