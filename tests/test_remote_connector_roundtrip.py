"""Public connector and phone API round trip. Only provider I/O and user data are synthetic."""
import asyncio
from functools import partial
import json
import secrets
import socket
import threading
import time
from types import SimpleNamespace
import uuid

from fastapi.testclient import TestClient
import pytest
import uvicorn

from agent_monitor import local_executor
from agent_monitor.collector import project_id_for_cwd
from agent_monitor.model_capabilities import normalize_catalog
from agent_monitor.native_access import challenge_for
from agent_monitor.remote_agent import HubClient
from agent_monitor.remote_replies import RemoteReplyWorker
from agent_monitor.server import create_app
from agent_monitor.store import iso
from test_new_task_and_previews import _FakeNewChild, _Pipe, NEW_UUID
from test_local_executor import SESSION, target
from test_local_executor_controls import InteractiveChild

TOOLS = ["codex", "claude", "antigravity"]
WIRE_ID = "original-request"
TURN = "turn-new-1"


def wait_for(read, description):
    deadline = time.monotonic() + 7
    while time.monotonic() < deadline:
        item = read()
        if item:
            return item
        time.sleep(.025)
    raise AssertionError("Timed out waiting for " + description)


class Provider(_FakeNewChild):
    """Exercise the production executor's stdin/stdout protocol without launching a tool."""
    def __init__(self, argv, cwd, tool, scenario):
        super().__init__(argv, cwd, tool=tool)
        self.scenario = scenario
        self.responses = []
        self.session = NEW_UUID
        self.question = {"header": "Colour", "question": "Choose colours", "multiSelect": scenario == "multi",
                         "options": [{"label": label, "description": label} for label in ("Blue", "Green")]}
        self.prompt_id = None

    def offer(self):
        if self.tool == "codex":
            binding = {"threadId": self.session, "turnId": TURN}
            if self.scenario == "async":
                self.proc.stdout.put({"method": "item/completed", "params": {**binding, "item": {
                    "type": "agentMessage", "id": "item-colour",
                    "questions": [{"title": "Choose colours", "options": ["Blue", "Green"]}]}}})
                return
            params = {**binding, "itemId": "item-colour"}
            if self.scenario == "question":
                method = "item/tool/requestUserInput"
                params["questions"] = [{"id": "colour", "header": "Colour", "question": "Choose colours",
                                        "options": self.question["options"]}]
            elif self.scenario == "file":
                method = "item/fileChange/requestApproval"
                self.proc.stdout.put({"method": "item/started", "params": {**binding, "item": {
                    "id": "item-colour", "type": "fileChange", "changes": [{"path": "sample.txt", "diff": "+blue"}]}}})
            else:
                method = "item/commandExecution/requestApproval"
                params.update(command="show-colour", cwd=self.cwd, environmentId="local",
                              availableDecisions=["accept", "decline"])
            self.proc.stdout.put({"id": WIRE_ID, "method": method, "params": params})
        elif self.tool == "claude":
            question = self.scenario in ("question", "multi")
            self.proc.stdout.put({"type": "control_request", "request_id": WIRE_ID, "session_id": self.session,
                                  "request": {"subtype": "can_use_tool", "tool_use_id": "call-1",
                                              "tool_name": "AskUserQuestion" if question else "Demo",
                                              "input": {"questions": [self.question]} if question else {"path": "sample.txt"}}})
        else:
            if self.scenario == "question":
                method = "elicitation/create"
                extra = {"mode": "form", "message": "Choose colours", "requestedSchema": {"type": "object",
                         "required": ["colour"], "properties": {"colour": {"type": "string",
                         "oneOf": [{"const": "b", "title": "Blue"}, {"const": "g", "title": "Green"}]}}}}
            else:
                method = "session/request_permission"
                extra = {"toolCall": {"toolCallId": "call-1", "name": "Demo", "args": {"path": "sample.txt"}},
                         "options": [{"kind": kind, "optionId": key, "name": key} for kind, key in
                                     [("allow_always", "persistent"), ("allow_once", "allow-1"), ("reject_once", "deny-1")]]}
            self.proc.stdout.put({"jsonrpc": "2.0", "id": WIRE_ID, "method": method,
                                  "params": {"sessionId": self.session, **extra}})

    def on_line(self, msg):
        method = msg.get("method")
        if self.tool == "codex" and method == "turn/start":
            self.proc.stdout.put({"id": msg["id"], "result": {"turn": {"id": TURN, "status": "inProgress"}}})
            self.offer()
        elif self.tool == "claude" and msg.get("type") == "user":
            self.session = self.argv[self.argv.index("--session-id") + 1]
            self.proc.stdout.put({"type": "system", "subtype": "init", "session_id": self.session,
                                  "permissionMode": "default", "model": "synthetic"})
            self.offer()
        elif self.tool == "antigravity" and method == "session/prompt":
            self.prompt_id = msg["id"]
            self.offer()
        elif msg.get("id") == WIRE_ID or msg.get("type") == "control_response" or method == "turn/steer":
            self.responses.append(msg)
            if self.tool == "codex":
                if method == "turn/steer":
                    self.proc.stdout.put({"id": msg["id"], "result": {"turnId": TURN}})
                else:
                    self.proc.stdout.put({"method": "serverRequest/resolved",
                                          "params": {"threadId": self.session, "requestId": WIRE_ID}})
                self.proc.stdout.put({"method": "turn/completed", "params": {"threadId": self.session,
                                      "turn": {"id": TURN, "status": "completed"}}})
            elif self.tool == "claude":
                self.proc.stdout.put({"type": "result", "subtype": "success", "session_id": self.session})
            else:
                self.proc.stdout.put({"jsonrpc": "2.0", "id": self.prompt_id, "result": {"stopReason": "end_turn"}})
        else:
            super().on_line(msg)


@pytest.fixture
def remote(tmp_path, monkeypatch):
    profile = tmp_path / "home"
    (profile / ".gemini" / "antigravity").mkdir(parents=True)
    monkeypatch.setenv("USERPROFILE", str(profile))
    monkeypatch.setenv("HOME", str(profile))
    monkeypatch.setenv("CLAUDE_CONFIG_DIR", str(profile / ".claude"))
    monkeypatch.setenv("CODEX_HOME", str(profile / ".codex"))
    monkeypatch.setenv("NO_PROXY", "127.0.0.1")
    project = tmp_path / "new-project"
    project.mkdir()
    pid = project_id_for_cwd(project)
    sock = socket.socket()
    sock.bind(("127.0.0.1", 0))
    origin = "http://127.0.0.1:" + str(sock.getsockname()[1])
    public = "https://phone.test"
    app = create_app(tmp_path / "hub", public_url=public, allowed_hosts=["phone.test", "127.0.0.1"])
    # Both clients use the same service. The collector connects through an OS socket.
    phone = TestClient(app, base_url=public)
    owner = {"username": "owner", "password": "Synthetic-password-123"}
    app.state.store.setup(**owner)
    csrf = phone.post("/api/login", json=owner).json()["csrf_token"]
    def pair_phone():
        verifier = secrets.token_urlsafe(32)
        started = phone.post("/api/native/pairing/start", json={
            "device_name": "Offline test", "mode": "full_app", "code_challenge": challenge_for(verifier)})
        path = "/api/native/pairing/" + started.json()["request_id"]
        ok = phone.post(path + "/approve", headers={"Origin": public, "X-CSRF-Token": csrf},
                        json={"mode": "full_app", "consent_version": "full_app_v1"})
        assert ok.status_code == 200
        receipt = phone.post(path + "/poll", json={"code_verifier": verifier})
        return {"Authorization": "Bearer " + receipt.json()["reader_token"]}

    http_paths = []
    dropped = SimpleNamespace(enabled=False, fail=True, claimed=threading.Event(), release=threading.Event())
    async def observe(scope, receive, send):
        if scope["type"] == "http":
            http_paths.append(scope["path"])
        if (scope.get("path") == "/api/agent/controls/poll" and dropped.enabled):
            output = []
            async def buffer(message):
                output.append(message)
            await app(scope, receive, buffer)
            payload = b"".join(m.get("body", b"") for m in output)
            if json.loads(payload).get("decision"):
                dropped.claimed.set()
                await asyncio.to_thread(dropped.release.wait, 5)
                if dropped.fail:
                    await send({"type": "http.response.start", "status": 503, "headers": []})
                    await send({"type": "http.response.body", "body": b""})
                    return
            for message in output:
                await send(message)
        else:
            await app(scope, receive, send)
    server = uvicorn.Server(uvicorn.Config(observe, log_config=None, access_log=False, lifespan="off"))
    thread = threading.Thread(target=server.run, kwargs={"sockets": [sock]}, daemon=True)
    thread.start()
    hub = HubClient(origin)
    workers = []
    try:
        wait_for(lambda: server.started, "loopback HTTP server")
        auth = pair_phone()
        registration = hub.post("/api/agent/register", {"code": app.state.store.create_pairing()["code"],
                                                        "name": "Remote test", "platform": "Windows"})
        device = registration["device_id"]
        def connect(scenario, tool, resume=None, *, extra_device=False):
            registered = registration if not extra_device else hub.post("/api/agent/register", {
                "code": app.state.store.create_pairing()["code"], "name": "Second test connector", "platform": "Windows"})
            token, device_id = registered["token"], registered["device_id"]
            children = []
            def child(argv, cwd):
                if resume:
                    proc = InteractiveChild(argv, cwd)
                    # Keep both synthetic pipes open until the resumed process exits.
                    proc.proc.stdout, proc.proc.stderr = _Pipe(), _Pipe()
                else:
                    proc = Provider(argv, cwd, tool, scenario)
                children.append(proc)
                return proc
            real_executor = local_executor.LocalReplyExecutor
            # The worker still constructs its executor and owns the interaction callback.
            with monkeypatch.context() as patch:
                patch.setattr(local_executor, "LocalReplyExecutor", partial(real_executor, timeout_seconds=12,
                    process_factory=child, executable_finder=lambda name: "synthetic-" + name + ".exe",
                    project_resolver=lambda key: project if key == pid else None,
                    resolver=lambda source: resume.resolved(tool) if resume and source == tool + ":" + SESSION else None,
                    status_reader=lambda item: {"id": item.source_id, "tool": tool, "status": "completed"}))
                worker = RemoteReplyWorker(hub, SimpleNamespace(token=token, device_id=device_id), tmp_path / device_id,
                    tool_finder=lambda: [tool],
                    catalog_provider=lambda source: normalize_catalog(tool, [{"model": "demo", "value": "demo",
                           "displayName": "Demo", "supportedReasoningEfforts": []}]))
            workers.append(worker)
            hub.post("/api/agent/heartbeat", {"collected_at": iso(),
                     "tasks": [{"id": tool + ":" + SESSION, "tool": tool, "title": "Continue",
                                "status": "completed", "updated_at": iso()}] if resume else [],
                     "sources": [], "projects": [{"id": pid, "name": "Test", "tools": [tool], "updated_at": iso()}]}, token)
            worker._tick()  # Advertise this connector's supported tools through the real API.
            return worker, children
        yield SimpleNamespace(phone=phone, auth=auth, pair_phone=pair_phone, project=pid, device=device,
                              connect=connect, paths=http_paths, dropped=dropped)
    finally:
        dropped.release.set()
        for worker in workers:
            worker.close()
        hub.close()
        server.should_exit = True
        thread.join(timeout=8)
        sock.close()
        phone.close()
        app.state.task_replies.close()
        app.state.store.close()
        assert not thread.is_alive()


def controls(r, task, headers=None):
    reply = r.phone.get("/api/native/tasks/controls", params={"task_id": task}, headers=headers or r.auth)
    assert reply.status_code == 200, reply.text
    return reply.json()


def start_remote(r, provider, scenario, resume=None, *, extra_device=False):
    worker, children = r.connect(scenario, provider, resume, extra_device=extra_device)
    device = worker.config.device_id
    command = str(uuid.uuid4())
    if resume:
        initial_task = device + ":" + provider + ":" + SESSION
        started = r.phone.post("/api/native/tasks/reply", headers=r.auth, json={
            "task_id": initial_task, "request_id": command, "text": "Synthetic continuation"})
    else:
        initial_task = device + ":" + provider + ":new_" + r.project
        started = r.phone.post("/api/native/tasks/start", headers=r.auth, json={
            "device_id": device, "project_id": r.project, "tool": provider, "request_id": command, "text": "Synthetic turn"})
    assert started.status_code == 200, started.text
    worker._tick()
    def find_pending():
        task = initial_task
        if not resume:
            state = r.phone.get("/api/native/tasks/reply", headers=r.auth,
                                params={"task_id": initial_task, "request_id": command}).json()
            task = state.get("created_task_id")
        if task:
            rows = controls(r, task)["pending"]
            if rows:
                return task, rows[0]
    task, pending = wait_for(find_pending, "provider request published by connector")
    assert pending["state"] == "pending" and len(children) == 1
    return worker, children[0], task, pending


MATRIX = [(tool, kind, action) for tool in TOOLS for kind, action in (
    ("question", "answer"), ("approval", "allow_once"), ("approval", "deny"))] + [
    ("codex", "async", "answer"), ("codex", "file", "allow_once"), ("claude", "multi", "answer")]


@pytest.mark.parametrize("provider,scenario,action", MATRIX)
def test_remote_first_turn_returns_decision_and_receipt(remote, provider, scenario, action):
    r = remote
    worker, child, task, pending = start_remote(r, provider, scenario)
    assert task == r.device + ":" + provider + ":" + child.session
    assert pending["provider"] == provider
    answers = []
    if action == "answer":
        [question] = pending["questions"]
        assert [o["label"] for o in question["options"]] == ["Blue", "Green"]
        picked = question["options"] if scenario == "multi" else question["options"][1:]
        answers = [{"question_id": question["id"], "choices": [o["id"] for o in picked]}]
    else:
        expected_scope = "+blue" if scenario == "file" else "show-colour" if provider == "codex" else "sample.txt"
        assert expected_scope in pending["operation"]
    body = {"task_id": task, "request_id": pending["id"], "revision": pending["revision"],
            "decision_id": str(uuid.uuid4()), "decision": action, "answers": answers}
    url = "/api/native/tasks/controls/decision"
    other = r.pair_phone()
    assert controls(r, task, other)["pending"] == []
    assert r.phone.post(url, headers=other, json=body).status_code == 404
    assert r.phone.post(url, headers=r.auth, json={**body, "revision": "stale"}).status_code == 404
    submitted = r.phone.post(url, headers=r.auth, json=body)
    assert submitted.status_code == 200 and submitted.json()["state"] == "submitted"
    assert r.phone.post(url, headers=r.auth, json=body).status_code == 200
    assert r.phone.post(url, headers=r.auth, json={**body, "decision_id": str(uuid.uuid4())}).status_code == 409
    def receipt():
        row = controls(r, task)["pending"][0]
        return row if row["state"] in ("forwarded", "acknowledged") else None
    wait_for(receipt, "reader's end-to-end receipt")
    wait_for(lambda: next(iter(worker.ledger.values()))["state"] in ("succeeded", "failed", "blocked", "uncertain"),
             "provider turn completion")
    row = controls(r, task)["pending"][0]
    assert row["delivered"] and row["decision_id"] == body["decision_id"]
    if scenario == "async":
        assert (row["state"], row["outcome"]) == ("acknowledged", "adopted")
    else:
        assert row["state"] == "forwarded" and "outcome" not in row
    [message] = child.responses
    if provider == "codex" and scenario == "async":
        params = message["params"]
        assert message["method"] == "turn/steer" and params["threadId"] == child.session and params["expectedTurnId"] == TURN
        [answer] = json.loads(params["input"][0]["text"].splitlines()[1])
        assert json.loads(answer["questionItemId"]) == ["request_user_input_async", "item-colour", 0]
        assert (answer["question"], answer["answer"]) == ("Choose colours", "Green")
    elif provider == "codex":
        assert message["id"] == WIRE_ID
        expected = {"answers": {"colour": {"answers": ["Green"]}}} if action == "answer" else {
            "decision": "accept" if action == "allow_once" else "decline"}
        assert message["result"] == expected
    elif provider == "claude":
        response = message["response"]
        assert response["request_id"] == WIRE_ID
        if action == "deny":
            assert response["response"] == {"behavior": "deny", "message": "User declined this request", "interrupt": True}
        else:
            updated = {"path": "sample.txt"} if action == "allow_once" else {
                "questions": [child.question], "answers": {"Choose colours": "Blue, Green" if scenario == "multi" else "Green"}}
            assert response["response"] == {"behavior": "allow", "updatedInput": updated}
    else:
        assert message["id"] == WIRE_ID
        expected = {"action": "accept", "content": {"colour": "g"}} if action == "answer" else {
            "outcome": {"outcome": "selected", "optionId": "allow-1" if action == "allow_once" else "deny-1"}}
        assert message["result"] == expected
    assert r.phone.post(url, headers=r.auth, json=body).json()["state"] == row["state"]
    worker._tick()
    assert len(child.responses) == 1
    for path in ("replies/poll", "replies/update", "controls/request", "controls/poll", "controls/resolve"):
        assert "/api/agent/" + path in r.paths
    if provider == "codex" and scenario == "approval" and action == "allow_once":
        assert r.paths.count("/api/agent/controls/resolve") == 1
        # Older collectors report adoption for a generic serverRequest/resolved.
        legacy = worker.client.post("/api/agent/controls/resolve", {
            "request_id": pending["id"], "revision": pending["revision"],
            "state": "acknowledged", "outcome": "adopted"}, token=worker.config.token)
        assert legacy["state"] == "forwarded" and "outcome" not in legacy


def test_remote_resumed_session_cancels_on_revocation(remote, target):
    r = remote
    worker, child, task, pending = start_remote(r, "codex", "approval", resume=target)
    assert task.endswith(":codex:" + SESSION)
    assert r.phone.delete("/api/native/session", headers=r.auth).status_code == 200
    body = {"task_id": task, "request_id": pending["id"], "revision": pending["revision"],
            "decision_id": str(uuid.uuid4()), "decision": "allow_once", "answers": []}
    assert r.phone.post("/api/native/tasks/controls/decision", headers=r.auth, json=body).status_code == 401
    worker._tick()
    wait_for(lambda: child.close_calls, "revoked provider session to close")
    assert not any(msg.get("id") == "server-1" and "result" in msg for msg in child.requests)


def test_lost_poll_response_cannot_confirm_or_repeat_decision(remote):
    r = remote
    r.dropped.enabled = True
    worker, provider, task, pending = start_remote(r, "codex", "approval")
    body = {"task_id": task, "request_id": pending["id"], "revision": pending["revision"],
            "decision_id": str(uuid.uuid4()), "decision": "allow_once", "answers": []}
    url = "/api/native/tasks/controls/decision"
    assert r.phone.post(url, headers=r.auth, json=body).status_code == 200
    assert r.dropped.claimed.wait(4)
    try:
        row = r.phone.post(url, headers=r.auth, json=body).json()
        assert row["state"] == "submitted" and not row["delivered"] and "delivered_at" not in row
        assert provider.responses == []
    finally:
        r.dropped.release.set()
    wait_for(lambda: controls(r, task)["pending"][0]["state"] == "cancelled", "unconfirmed decision cancellation")
    worker._tick()
    assert provider.responses == []


def test_revocation_while_claimed_decision_is_in_transit(remote):
    r = remote
    r.dropped.enabled = True
    r.dropped.fail = False
    worker, provider, task, pending = start_remote(r, "codex", "approval")
    body = {"task_id": task, "request_id": pending["id"], "revision": pending["revision"],
            "decision_id": str(uuid.uuid4()), "decision": "allow_once", "answers": []}
    assert r.phone.post("/api/native/tasks/controls/decision", headers=r.auth, json=body).status_code == 200
    assert r.dropped.claimed.wait(4)
    try:
        assert r.phone.delete("/api/native/session", headers=r.auth).status_code == 200
    finally:
        r.dropped.release.set()
    wait_for(lambda: any(entry["state"] == "blocked" for entry in worker.ledger.values()), "revoked grant")
    assert provider.responses == []


def test_concurrent_devices_return_to_their_own_resumed_and_new_sessions(remote, target):
    r = remote
    _, resumed, task_a, a = start_remote(r, "codex", "approval", resume=target)
    _, created, task_b, b = start_remote(r, "antigravity", "approval", extra_device=True)
    assert (task_a, a["id"]) != (task_b, b["id"])
    url = "/api/native/tasks/controls/decision"
    for task, request, action in [(task_b, b, "allow_once"), (task_a, a, "deny")]:
        body = {"task_id": task, "request_id": request["id"], "revision": request["revision"],
                "decision_id": str(uuid.uuid4()), "decision": action, "answers": []}
        assert r.phone.post(url, json={**body, "task_id": task_b if task == task_a else task_a},
                            headers=r.auth).status_code == 404
        assert r.phone.post(url, headers=r.auth, json=body).status_code == 200
        wait_for(lambda: controls(r, task)["pending"][0]["state"] == "forwarded", "separate session receipt")
    assert [msg["result"] for msg in resumed.requests if msg.get("id") == "server-1"] == [{"decision": "decline"}]
    assert created.responses == [{"jsonrpc": "2.0", "id": WIRE_ID, "result": {
        "outcome": {"outcome": "selected", "optionId": "allow-1"}}}]


def test_catalog_uses_connector_http_for_new_and_existing_antigravity_source(remote):
    r = remote
    worker, children = r.connect("question", "antigravity", resume=True)
    for source in ("new_" + r.project, SESSION):
        task = r.device + ":antigravity:" + source
        assert controls(r, task)["catalog_status"] == "pending"
        worker._tick()
        catalog = wait_for(lambda: controls(r, task).get("catalog"), "Antigravity catalog on phone")
        assert catalog["provider"] == "antigravity" and catalog["models"][0]["id"] == "demo"
    assert r.paths.count("/api/agent/controls/catalog") == 2
    assert children == []
