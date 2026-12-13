"""Authenticated, idempotent replies to an existing task on its owning computer."""
from __future__ import annotations

import asyncio
import hashlib
import json
import re
import threading
import time
from typing import Literal

from fastapi import HTTPException, Request
from pydantic import BaseModel, ConfigDict, Field, field_validator, model_validator

from .store import ONLINE_SECONDS, iso
from .failure_reasons import FAILURE_LABELS
from .session_controls import ImageAttachment, MAX_REPLY_IMAGES, ModelSelection, reply_fingerprint

UUID_PATTERN = re.compile(r"[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}\Z")
NEW_SOURCE_PATTERN = re.compile(r"^(codex|claude|antigravity):new_([0-9a-f]{24})\Z")
CREATED_SOURCE_PATTERN = re.compile(r"^(codex|claude|antigravity):[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}\Z")
LIVE = ("queued", "dispatching", "running")
FINAL = ("succeeded", "failed", "blocked", "uncertain")
MAX_STAGED_PER_TASK = 2
STAGED_TTL_SECONDS = 86400
_TOOL_LABELS = {"codex": "Codex", "claude": "Claude Code", "antigravity": "Antigravity"}
REASONS = {
    "staged": "已排入接力队列，当前步骤正常完成后自动接续",
    "queued": "等待电脑接收", "running": "正在回复", "succeeded": "回复完成",
    "dispatching": "等待电脑确认",
    "failed": "回复未完成，请查看任务结果", "blocked": "需要在电脑端确认后继续",
    "uncertain": "执行结果尚未确认，请先查看任务，避免重复发送",
    "busy": "任务正在运行或等待确认", "offline": "电脑当前离线",
    "archived": "请先恢复此任务", "unsupported": "这台电脑尚未启用远程回复，请在电脑端检查回复设置",
    "reply_not_ready": "回复连接尚未就绪，请检查电脑端的回复设置与连接",
    "codex_missing": "电脑连接器未找到 Codex 命令程序，请在电脑上安装或配置后重试",
    "claude_missing": "电脑连接器未找到 Claude Code 命令程序，请在电脑上安装或配置后重试",
    "antigravity_missing": "电脑连接器未找到 Antigravity 命令程序，请在电脑上安装或配置后重试",
    "unavailable": "此会话暂时不能续接", "expired": "发送已过期，请确认任务后重新发送",
    "revoked": "账号连接已失效，本次回复已停止", "restarted": "服务曾中断，请核对任务后再发送",
    "upstream_error": "上一轮执行出错或未完成，接力指令已自动熔断暂停",
    "cancelled": "已取消该条接力指令",
    "queue_full": "当前会话最多可排入 2 条接力指令",
    # Local continuation reports only these fixed diagnostics; never pass through
    # the executor's free-text reason or a provider's raw exception.
    "permissions": "无法保留这个会话的权限设置，请在电脑上继续",
    "changed": "任务状态或设置已变化，请刷新后重新发送",
    "cli": "电脑端未找到所需的命令程序，请检查安装后重试",
    "approval": "这一步需要在电脑端确认权限或补充信息",
    "declined": "已拒绝本次操作，本轮已停止",
    "settings_changed": "模型设置已过期或变化，请刷新后重新选择",
}
REASONS.update(FAILURE_LABELS)


DEFAULT_IMAGE_PROMPT = "请结合附带的图片查看并处理。"


class ReplyInput(BaseModel):
    model_config = ConfigDict(extra="forbid")
    task_id: str = Field(min_length=1, max_length=500)
    request_id: str = Field(pattern=r"^[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}$")
    text: str = Field(default="", max_length=8000)
    selection: ModelSelection | None = None
    images: list[ImageAttachment] = Field(default_factory=list, max_length=MAX_REPLY_IMAGES)
    queue_when_busy: bool = False

    @model_validator(mode="after")
    def valid_text_and_images(self):
        if any(ord(c) < 32 and c not in "\r\n\t" for c in self.text):
            raise ValueError("回复内容无效")
        if not self.text.strip():
            if not self.images:
                raise ValueError("回复内容无效")
            object.__setattr__(self, "text", DEFAULT_IMAGE_PROMPT)
        return self


class CancelReplyInput(BaseModel):
    model_config = ConfigDict(extra="forbid")
    task_id: str = Field(min_length=1, max_length=500)
    request_id: str = Field(pattern=r"^[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}$")


class TaskStartInput(BaseModel):
    model_config = ConfigDict(extra="forbid")
    device_id: str = Field(min_length=1, max_length=120)
    project_id: str = Field(pattern=r"^[0-9a-f]{24}$")
    tool: Literal["codex", "claude", "antigravity"]
    request_id: str = Field(pattern=r"^[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}$")
    text: str = Field(default="", max_length=8000)
    selection: ModelSelection | None = None
    images: list[ImageAttachment] = Field(default_factory=list, max_length=MAX_REPLY_IMAGES)

    @model_validator(mode="after")
    def valid_text_and_images(self):
        if any(ord(c) < 32 and c not in "\r\n\t" for c in self.text):
            raise ValueError("任务内容无效")
        if not self.text.strip():
            if not self.images:
                raise ValueError("任务内容无效")
            object.__setattr__(self, "text", DEFAULT_IMAGE_PROMPT)
        return self


class AgentPoll(BaseModel):
    model_config = ConfigDict(extra="forbid")
    supported_tools: list[Literal["codex", "claude", "antigravity"]] = Field(default_factory=list, max_length=3)


MODEL_ID_PATTERN = re.compile(r"^[A-Za-z0-9][A-Za-z0-9._:/-]*(?:\[[A-Za-z0-9._-]+\])?\Z")
EFFORT_PATTERN = re.compile(r"^[a-z0-9_]{1,32}\Z")


def sanitize_applied_settings(value) -> dict[str, str] | None:
    if not isinstance(value, dict):
        return None
    cleaned: dict[str, str] = {}
    model = value.get("model")
    if isinstance(model, str) and 1 <= len(model) <= 120 and MODEL_ID_PATTERN.fullmatch(model):
        cleaned["model"] = model
    effort = value.get("effort")
    if isinstance(effort, str) and EFFORT_PATTERN.fullmatch(effort):
        cleaned["effort"] = effort
    tier = value.get("service_tier")
    if tier == "priority":
        cleaned["service_tier"] = "priority"
    mode = value.get("collaboration_mode")
    if mode == "plan":
        cleaned["collaboration_mode"] = "plan"
    return cleaned or None


class AgentUpdate(BaseModel):
    model_config = ConfigDict(extra="forbid")
    id: str = Field(pattern=r"^[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}$")
    state: Literal["running", "succeeded", "failed", "blocked", "uncertain"]
    error_code: str = Field(default="", max_length=80, pattern=r"^[a-z_]*$")
    applied: dict[str, str] | None = None
    created_source_id: str = Field(default="", max_length=200)

    @field_validator("created_source_id")
    @classmethod
    def valid_created_source(cls, value):
        if not value:
            return ""
        if not CREATED_SOURCE_PATTERN.fullmatch(value):
            raise ValueError("无效的新建会话编号")
        return value

    @field_validator("applied")
    @classmethod
    def valid_applied(cls, value):
        if value is None:
            return None
        if set(value) - {"model", "effort", "service_tier", "collaboration_mode"}:
            raise ValueError("无效的运行设置回执")
        cleaned = sanitize_applied_settings(value)
        if cleaned is None or set(cleaned) != set(value):
            raise ValueError("无效的运行设置回执")
        return cleaned


class TaskReplies:
    def __init__(self, store, *, local_enabled=False, inspector=None, executor_factory=None):
        self.store = store
        self.local_enabled = local_enabled
        self.inspector = inspector
        self.executor_factory = executor_factory
        self.executor = None
        self.stopping = threading.Event()
        self.lifecycle_lock = threading.RLock()
        self.closed = False
        self._capabilities = {}
        self._local_tools_cache: tuple[set[str], float] = (set(), 0.0)
        with store.lock, store.db:
            store.db.executescript("""
                CREATE TABLE IF NOT EXISTS task_replies (
                    id TEXT PRIMARY KEY, reader_id TEXT NOT NULL, device_id TEXT NOT NULL,
                    source_id TEXT NOT NULL, task_id TEXT NOT NULL, tool TEXT NOT NULL,
                    prompt TEXT NOT NULL, prompt_hash TEXT NOT NULL, state TEXT NOT NULL,
                    reason_code TEXT NOT NULL DEFAULT '', queued_at REAL NOT NULL,
                    started_at REAL, finished_at REAL, expires_at REAL NOT NULL, claimed_at REAL
                );
                CREATE INDEX IF NOT EXISTS task_replies_pending ON task_replies(device_id,state);
                CREATE INDEX IF NOT EXISTS task_replies_task_reader ON task_replies(task_id, reader_id, queued_at DESC);
            """)
            if 'claimed_at' not in {r['name'] for r in store.db.execute('PRAGMA table_info(task_replies)')}:
                store.db.execute('ALTER TABLE task_replies ADD COLUMN claimed_at REAL')
            columns = {r['name'] for r in store.db.execute('PRAGMA table_info(task_replies)')}
            if 'selection' not in columns:
                store.db.execute("ALTER TABLE task_replies ADD COLUMN selection TEXT NOT NULL DEFAULT ''")
            if 'request_schema' not in columns:
                store.db.execute('ALTER TABLE task_replies ADD COLUMN request_schema INTEGER NOT NULL DEFAULT 1')
            if 'applied' not in columns:
                store.db.execute("ALTER TABLE task_replies ADD COLUMN applied TEXT NOT NULL DEFAULT ''")
            if 'created_task_id' not in columns:
                store.db.execute("ALTER TABLE task_replies ADD COLUMN created_task_id TEXT NOT NULL DEFAULT ''")
            if 'spawn_title' not in columns:
                store.db.execute("ALTER TABLE task_replies ADD COLUMN spawn_title TEXT NOT NULL DEFAULT ''")
            if 'images' not in columns:
                store.db.execute("ALTER TABLE task_replies ADD COLUMN images TEXT NOT NULL DEFAULT ''")
            # Never replay a command after a hub restart; the tool may have received it.
            store.db.execute("UPDATE task_replies SET state='uncertain',reason_code='restarted',"
                             "prompt='',images='',spawn_title='',finished_at=? WHERE state IN ('staged','queued','dispatching','running')", (time.time(),))
        from .task_interactions import TaskInteractions
        self.controls = TaskInteractions(store, self)

    def _task(self, task_id):
        device_id, sep, source_id = task_id.partition(":")
        if not sep:
            raise HTTPException(404, "任务不存在")
        new_match = NEW_SOURCE_PATTERN.fullmatch(source_id)
        if new_match is not None:
            tool, project_id = new_match.group(1), new_match.group(2)
            dev = self.store.db.execute(
                "SELECT id,local,last_seen,projects FROM devices WHERE id=?",
                (device_id,),
            ).fetchone()
            if not dev:
                raise HTTPException(404, "电脑不存在或已断开")
            raw_projects = json.loads(dev["projects"]) if "projects" in dev.keys() and dev["projects"] else []
            proj = next((p for p in raw_projects if isinstance(p, dict) and p.get("id") == project_id), None)
            if proj is None:
                raise HTTPException(404, "所选项目目录不可用或尚未同步")
            device_row = {"local": dev["local"], "last_seen": dev["last_seen"], "archived": 0}
            synthetic_task = {
                "id": source_id,
                "tool": tool,
                "status": "idle",
                "project": proj.get("name", ""),
                "project_id": project_id,
            }
            return device_id, source_id, device_row, synthetic_task
        row = self.store.db.execute("""SELECT t.payload,d.local,d.last_seen,
                COALESCE(a.archived,0) AS archived FROM tasks t JOIN devices d ON t.device_id=d.id
                LEFT JOIN task_archive a ON a.device_id=t.device_id AND a.source_id=t.source_id
                WHERE t.device_id=? AND t.source_id=?""", (device_id, source_id)).fetchone()
        if not row:
            raise HTTPException(404, "任务不存在或已不再同步")
        return device_id, source_id, row, json.loads(row["payload"])

    def _valid_reader(self, reader_id):
        return self.store.valid_full_reader(reader_id)

    @staticmethod
    def _public(row):
        value = {key: row[key] for key in ("id", "task_id", "state")}
        value["found"] = True
        value["reason"] = REASONS.get(row["reason_code"], REASONS[row["state"]])
        keys = row.keys()
        for key in ("queued_at", "claimed_at", "started_at", "finished_at"):
            value[key] = iso(row[key]) if key in keys and row[key] is not None else None
        if row["started_at"]:
            value["delivery_ms"] = max(0, round((row["started_at"] - row["queued_at"]) * 1000))
        if "created_task_id" in keys and row["created_task_id"]:
            value["created_task_id"] = row["created_task_id"]
        if row["state"] == "staged" and "spawn_title" in keys and row["spawn_title"]:
            value["preview"] = row["spawn_title"]
        if "selection" in keys and row["selection"]:
            try:
                parsed_sel = sanitize_applied_settings(json.loads(row["selection"]))
                if parsed_sel:
                    value["requested_selection"] = parsed_sel
            except (ValueError, TypeError):
                pass
        if "applied" in keys and row["applied"]:
            try:
                parsed_app = sanitize_applied_settings(json.loads(row["applied"]))
                if parsed_app:
                    value["applied"] = parsed_app
            except (ValueError, TypeError):
                pass
        return value

    def _local_supported_tools(self) -> set[str]:
        if not self.local_enabled:
            return set()
        if self.inspector is not None or self.executor_factory is not None:
            return {"codex", "claude", "antigravity"}
        now = time.monotonic()
        cached, stamp = self._local_tools_cache
        if stamp > 0 and now - stamp < 15.0:
            return cached
        try:
            from .local_executor import supported_tools
            found = set(supported_tools())
        except Exception:
            found = set()
        self._local_tools_cache = (found, now)
        return found

    def device_supported_tools(self, snapshot: dict) -> dict[str, list[str]]:
        now = time.time()
        devices = snapshot.get("devices", [])
        local_tools = self._local_supported_tools() if any(isinstance(d, dict) and d.get("local") and d.get("online") for d in devices) else set()
        order = ("codex", "claude", "antigravity")
        result: dict[str, list[str]] = {}
        for dev in devices:
            if not isinstance(dev, dict) or "id" not in dev:
                continue
            dev_id = dev["id"]
            if not dev.get("online"):
                result[dev_id] = []
            elif dev.get("local"):
                result[dev_id] = [t for t in order if self.local_enabled and t in local_tools]
            else:
                rem_tools, stamp = self._capabilities.get(dev_id, ([], 0))
                if now - stamp < ONLINE_SECONDS:
                    result[dev_id] = [t for t in order if t in rem_tools]
                else:
                    result[dev_id] = []
        return result

    def continuation_states(self, snapshot: dict) -> dict[str, str]:
        """Classify each live, unarchived task as continuable, computer_in_use, or view_only."""
        now = time.time()
        devices = {d["id"]: d for d in snapshot.get("devices", []) if isinstance(d, dict) and "id" in d}
        busy_devices = {
            r["device_id"]
            for r in self.store.db.execute(
                "SELECT DISTINCT device_id FROM task_replies WHERE state IN ('queued','dispatching','running')"
            ).fetchall()
        }
        local_tools = self._local_supported_tools() if any(d.get("local") and d.get("online") for d in devices.values()) else set()
        states: dict[str, str] = {}
        for task in snapshot.get("tasks", []):
            if not isinstance(task, dict) or task.get("archived") or task.get("stale"):
                continue
            dev = devices.get(task.get("device_id", ""))
            if not dev or not dev.get("online"):
                continue
            tool = task.get("tool", "")
            status = task.get("status", "")
            if tool not in {"codex", "claude", "antigravity"} or status not in {"running", "waiting", "completed", "idle", "error"}:
                states[task["id"]] = "view_only"
                continue
            if dev.get("local"):
                supported = self.local_enabled and tool in local_tools
            else:
                rem_tools, stamp = self._capabilities.get(dev["id"], ([], 0))
                supported = (now - stamp < ONLINE_SECONDS) and (tool in rem_tools)
            if not supported:
                states[task["id"]] = "view_only"
            elif status in {"running", "waiting"} or dev["id"] in busy_devices:
                states[task["id"]] = "computer_in_use"
            else:
                states[task["id"]] = "continuable"
        return states

    def _base_capability(self, task_id, *, for_catalog=False):
        device_id, source_id, row, task = self._task(task_id)
        reason = ""
        if task.get("tool") not in {"codex", "claude", "antigravity"}:
            reason = "unsupported"
        elif row["archived"]:
            reason = "archived"
        elif time.time() - row["last_seen"] >= ONLINE_SECONDS:
            reason = "offline"
        elif not for_catalog and task.get("status") not in {"completed", "idle", "error"}:
            reason = "busy"
        elif not for_catalog and self.store.db.execute("SELECT 1 FROM task_replies WHERE device_id=? AND state IN ('queued','dispatching','running')", (device_id,)).fetchone():
            reason = "busy"
        elif row["local"]:
            if not self.local_enabled:
                reason = "unsupported"
            elif NEW_SOURCE_PATTERN.fullmatch(source_id) and task.get("tool") not in self._local_supported_tools():
                reason = {"codex": "codex_missing", "claude": "claude_missing",
                          "antigravity": "antigravity_missing"}.get(task.get("tool"), "unsupported")
        else:
            supported, stamp = self._capabilities.get(device_id, ([], 0))
            if time.time() - stamp >= ONLINE_SECONDS:
                reason = "reply_not_ready"
            elif task.get("tool") not in supported:
                reason = {"codex": "codex_missing", "claude": "claude_missing",
                          "antigravity": "antigravity_missing"}.get(task.get("tool"), "unsupported")
        return device_id, source_id, row, task, reason

    def _can_stage_busy_target(self, device_id: str, source_id: str, device_row, task: dict, reason: str) -> str:
        if reason != "busy":
            return reason or "unavailable"
        if NEW_SOURCE_PATTERN.fullmatch(source_id):
            return "busy"
        if task.get("status") not in {"running", "waiting", "completed", "idle"}:
            return "busy"
        _, _, _, _, cat_reason = self._base_capability(f"{device_id}:{source_id}", for_catalog=True)
        if cat_reason:
            return cat_reason
        if device_row["local"] and task.get("tool") not in self._local_supported_tools():
            return {"codex": "codex_missing", "claude": "claude_missing",
                    "antigravity": "antigravity_missing"}.get(task.get("tool"), "unsupported")
        return ""

    def _staged_queue_public(self, reader_id: str, task_id: str) -> list[dict]:
        rows = self.store.db.execute(
            "SELECT id,spawn_title,queued_at,images FROM task_replies "
            "WHERE reader_id=? AND task_id=? AND state='staged' ORDER BY queued_at ASC",
            (reader_id, task_id),
        ).fetchall()
        return [
            {
                "id": r["id"],
                "preview": r["spawn_title"] or "（图片接力指令）",
                "queued_at": iso(r["queued_at"]),
                "has_images": bool(r["images"]),
            }
            for r in rows
        ]

    def get(self, reader, task_id, request_id=None):
        if request_id:
            if not UUID_PATTERN.fullmatch(request_id):
                raise HTTPException(422, "发送编号格式无效")
            row = self.store.db.execute("SELECT * FROM task_replies WHERE id=? AND reader_id=? AND task_id=?",
                                        (request_id, reader["id"], task_id)).fetchone()
            if not row:
                return {"found": False, "state": "not_found"}
            return self._public(row)
        device_id, source_id, device_row, task, reason = self._base_capability(task_id)
        latest = self.store.db.execute(
            "SELECT * FROM task_replies WHERE reader_id=? AND task_id=? AND state!='staged' ORDER BY queued_at DESC LIMIT 1",
            (reader["id"], task_id),
        ).fetchone()
        staged_queue = self._staged_queue_public(reader["id"], task_id)
        can_stage = (
            len(staged_queue) < MAX_STAGED_PER_TASK
            and self._can_stage_busy_target(device_id, source_id, device_row, task, reason) == ""
        )
        payload = {
            "available": not reason,
            "reason": REASONS.get(reason, ""),
            "latest": self._public(latest) if latest else None,
        }
        if can_stage:
            payload["can_stage"] = True
        if staged_queue:
            payload["staged_queue"] = staged_queue
        return payload

    def enqueue(self, reader, data):
        prompt_hash = reply_fingerprint(data.text, data.selection, data.images)
        row = self.store.db.execute("SELECT * FROM task_replies WHERE id=?", (data.request_id,)).fetchone()
        if row:
            expected = prompt_hash if row['request_schema'] >= 2 else hashlib.sha256(data.text.encode('utf-8')).hexdigest()
            if (row["reader_id"] != reader["id"] or row["task_id"] != data.task_id or row["prompt_hash"] != expected
                    or (row['request_schema'] < 2 and (data.selection is not None or bool(data.images)))):
                raise HTTPException(409, "发送编号已使用，请先查询原回复")
            return self._public(row)
        device_id, source_id, device, task, reason = self._base_capability(data.task_id)
        staging = False
        if reason:
            if data.queue_when_busy and reason == "busy":
                stage_err = self._can_stage_busy_target(device_id, source_id, device, task, reason)
                if stage_err:
                    raise HTTPException(409, REASONS[stage_err])
                staged_count = self.store.db.execute(
                    "SELECT COUNT(*) FROM task_replies WHERE reader_id=? AND task_id=? AND state='staged'",
                    (reader["id"], data.task_id),
                ).fetchone()[0]
                if staged_count >= MAX_STAGED_PER_TASK:
                    raise HTTPException(409, REASONS["queue_full"])
                staging = True
            else:
                raise HTTPException(409, REASONS[reason])
        if data.selection is not None:
            self.controls.validate_selection(device_id, source_id, data.selection)
        # Keep request IDs as durable tombstones: an old mobile retry must never
        # become a new execution after result/history retention or a restart.
        now = time.time()
        self.store.db.execute(
            "DELETE FROM task_replies WHERE state NOT IN ('staged','queued','dispatching','running') AND queued_at < ?",
            (now - 14 * 86400,),
        )
        total_rows = self.store.db.execute("SELECT COUNT(*) FROM task_replies").fetchone()[0]
        if total_rows >= 45000:
            self.store.db.execute(
                "DELETE FROM task_replies WHERE id IN ("
                "SELECT id FROM task_replies WHERE state NOT IN ('staged','queued','dispatching','running') "
                "ORDER BY queued_at ASC LIMIT 5000)"
            )
            total_rows = self.store.db.execute("SELECT COUNT(*) FROM task_replies").fetchone()[0]
        if total_rows >= 50000:
            raise HTTPException(429, "发送记录较多，请稍后再试")
        if staging:
            from .session_stream import redact_secrets
            spawn_title = " ".join(redact_secrets(data.text, max_input_chars=400).split())[:80]
            target_state = "staged"
            expires_at = now + STAGED_TTL_SECONDS
        else:
            spawn_title = " ".join(data.text.split())[:72] if NEW_SOURCE_PATTERN.fullmatch(source_id) else ""
            target_state = "queued"
            expires_at = now + 120
        images_json = json.dumps([img.model_dump() for img in data.images], separators=(",", ":")) if data.images else ""
        self.store.db.execute("""INSERT INTO task_replies
            (id,reader_id,device_id,source_id,task_id,tool,prompt,prompt_hash,state,queued_at,expires_at,selection,request_schema,spawn_title,images)
            VALUES (?,?,?,?,?,?,?,?,?,?,?,?,2,?,?)""", (data.request_id, reader["id"], device_id, source_id,
            data.task_id, task["tool"], data.text, prompt_hash, target_state, now, expires_at,
            data.selection.model_dump_json() if data.selection is not None else '', spawn_title, images_json))
        pub = self._public(self.store.db.execute("SELECT * FROM task_replies WHERE id=?", (data.request_id,)).fetchone())
        self.store.notify_event("reply", task_id=data.task_id)
        return pub

    def cancel_staged(self, reader, data: CancelReplyInput):
        row = self.store.db.execute(
            "SELECT * FROM task_replies WHERE id=? AND reader_id=? AND task_id=?",
            (data.request_id, reader["id"], data.task_id),
        ).fetchone()
        if not row:
            raise HTTPException(404, "接力指令不存在")
        if row["state"] != "staged":
            if row["state"] in LIVE:
                raise HTTPException(409, "该接力指令已开始发送，无法撤回")
            return self._public(row)
        self.store.db.execute(
            "UPDATE task_replies SET state='blocked',reason_code='cancelled',prompt='',images='',spawn_title='',finished_at=? "
            "WHERE id=? AND state='staged'",
            (time.time(), data.request_id),
        )
        pub = self._public(self.store.db.execute("SELECT * FROM task_replies WHERE id=?", (data.request_id,)).fetchone())
        self.store.notify_event("reply", task_id=data.task_id)
        return pub

    def handoff_base(self, task_id: str) -> dict:
        device_id, source_id, device_row, task = self._task(task_id)
        if NEW_SOURCE_PATTERN.fullmatch(source_id):
            raise HTTPException(400, "新建任务尚未开始，无需跨工具转交")
        now = time.time()
        if now - device_row["last_seen"] >= ONLINE_SECONDS:
            raise HTTPException(409, REASONS["offline"])
        dev_full = self.store.db.execute(
            "SELECT id,name,platform,local,projects FROM devices WHERE id=?",
            (device_id,),
        ).fetchone()
        if not dev_full:
            raise HTTPException(404, "电脑不存在或已断开")
        raw_projects = json.loads(dev_full["projects"]) if "projects" in dev_full.keys() and dev_full["projects"] else []
        valid_projects = [p for p in raw_projects if isinstance(p, dict) and isinstance(p.get("id"), str) and isinstance(p.get("name"), str)]
        if not valid_projects:
            raise HTTPException(409, "这台电脑尚未同步可用的项目目录")

        order = ("codex", "claude", "antigravity")
        if dev_full["local"]:
            local_tools = self._local_supported_tools()
            supported = [t for t in order if self.local_enabled and t in local_tools]
        else:
            rem_tools, stamp = self._capabilities.get(device_id, ([], 0))
            supported = [t for t in order if (now - stamp < ONLINE_SECONDS) and t in rem_tools]
        if not supported:
            raise HTTPException(409, REASONS["unsupported"])

        matched = None
        wanted_pid = task.get("project_id", "")
        if wanted_pid:
            matched = next((p for p in valid_projects if p.get("id") == wanted_pid), None)
        wanted_name = (task.get("project") or "").strip()
        if matched is None and wanted_name:
            matched = next((p for p in valid_projects if p.get("name") == wanted_name), None)
        if matched is None and wanted_name:
            wanted_leaf = wanted_name.replace("\\", "/").rstrip("/").rsplit("/", 1)[-1].lower()
            matched = next(
                (p for p in valid_projects if p.get("name", "").replace("\\", "/").rstrip("/").rsplit("/", 1)[-1].lower() == wanted_leaf),
                None,
            )
        project_exact = matched is not None
        if matched is None:
            matched = valid_projects[0]

        sync_output = bool(self.store.preferences().get("sync_output"))
        remote_final = None
        remote_stream = None
        if sync_output and not dev_full["local"]:
            f_row = self.store.db.execute(
                "SELECT payload FROM final_results WHERE device_id=? AND source_id=?",
                (device_id, source_id),
            ).fetchone()
            if f_row and f_row["payload"]:
                try:
                    remote_final = json.loads(f_row["payload"])
                except (ValueError, TypeError):
                    remote_final = None
            s_row = self.store.db.execute(
                "SELECT payload FROM session_streams WHERE device_id=? AND source_id=?",
                (device_id, source_id),
            ).fetchone()
            if s_row and s_row["payload"]:
                try:
                    remote_stream = json.loads(s_row["payload"])
                except (ValueError, TypeError):
                    remote_stream = None

        return {
            "task_id": task_id,
            "device_id": device_id,
            "device_name": dev_full["name"],
            "local": bool(dev_full["local"]),
            "source_id": source_id,
            "source_tool": task.get("tool", ""),
            "status": task.get("status", ""),
            "title": task.get("title", ""),
            "error_analysis": task.get("error_analysis"),
            "failure_code": task.get("failure_code", ""),
            "project_id": matched["id"],
            "project_name": matched["name"],
            "project_tools": [t for t in (matched.get("tools") or []) if isinstance(t, str)],
            "project_exact": project_exact,
            "supported_tools": supported,
            "sync_output": sync_output,
            "remote_final": remote_final,
            "remote_stream": remote_stream,
        }

    @staticmethod
    def assemble_handoff_payload(base: dict, *, usage_summary: dict | None = None, local_final: dict | None = None, local_stream: dict | None = None) -> dict:
        from .session_stream import redact_secrets
        from .usage_service import compute_tool_advisor

        source_tool = base["source_tool"]
        source_label = _TOOL_LABELS.get(source_tool, source_tool or "原代理工具")
        supported = base["supported_tools"]
        target_tools = [t for t in supported if t != source_tool] or list(supported)
        advisor = compute_tool_advisor(
            usage_summary,
            base["device_id"],
            supported,
            project_tools=base["project_tools"],
            exclude_tool=source_tool if len(supported) > 1 else "",
        )
        rec_tool = advisor["recommended_tool"] or target_tools[0]
        if rec_tool not in target_tools:
            rec_tool = target_tools[0]

        clean_title = " ".join(redact_secrets(str(base.get("title") or ""), max_input_chars=500).split())[:240] or "继续当前项目开发任务"
        status_map = {
            "error": "执行遇到错误中断",
            "waiting": "等待确认或交互阻塞",
            "running": "正在运行中提前切换接力",
            "completed": "上一阶段已完成，继续后续步骤",
            "idle": "会话空闲，切换工具继续",
        }
        status_desc = status_map.get(base.get("status", ""), "跨工具接力继续")
        err_obj = base.get("error_analysis")
        err_summary = ""
        if isinstance(err_obj, dict):
            raw_err = str(err_obj.get("summary") or err_obj.get("title") or "").strip()
            if raw_err:
                err_summary = " ".join(redact_secrets(raw_err, max_input_chars=400).split())[:200]
        elif base.get("failure_code") and base["failure_code"] in REASONS:
            err_summary = REASONS[base["failure_code"]]

        excerpt = ""
        diff_obj = None
        if base.get("sync_output"):
            final_doc = local_final if base["local"] else base.get("remote_final")
            stream_doc = local_stream if base["local"] else base.get("remote_stream")
            if isinstance(final_doc, dict):
                raw_txt = str(final_doc.get("text") or "").strip()
                if raw_txt:
                    excerpt = redact_secrets(raw_txt, max_input_chars=1200).strip()[:700]
                if isinstance(final_doc.get("diff"), dict):
                    diff_obj = final_doc["diff"]
            if isinstance(stream_doc, dict):
                if diff_obj is None and isinstance(stream_doc.get("session_diff"), dict):
                    diff_obj = stream_doc["session_diff"]
                if not excerpt and isinstance(stream_doc.get("items"), list):
                    for item in reversed(stream_doc["items"]):
                        if isinstance(item, dict) and item.get("kind") == "assistant_text":
                            cand = str(item.get("text") or "").strip()
                            if cand:
                                excerpt = redact_secrets(cand, max_input_chars=1200).strip()[:700]
                                break

        lines = [
            f"请接手继续当前工作区的开发任务（由 {source_label} 转交）：",
            "",
            "【原任务目标】",
            clean_title,
            "",
            "【前序状态与上下文】",
            f"- 转交前状态：{status_desc}" + (f"（{err_summary}）" if err_summary else ""),
        ]
        if excerpt:
            lines.append(f"- 最近进展摘要：\n{excerpt}")

        if isinstance(diff_obj, dict) and isinstance(diff_obj.get("files"), list) and diff_obj["files"]:
            file_lines = []
            for f in diff_obj["files"][:12]:
                if not isinstance(f, dict) or not isinstance(f.get("path"), str):
                    continue
                p = redact_secrets(f["path"], max_input_chars=180).strip()
                if not p:
                    continue
                add_n = int(f.get("additions") or 0)
                del_n = int(f.get("deletions") or 0)
                file_lines.append(f"  - {p} (+{add_n}/-{del_n})")
            if file_lines:
                lines.append("")
                lines.append("【工作区已变更文件】")
                lines.extend(file_lines)

        lines.extend([
            "",
            "请先检查当前工作区现有代码与未提交变更，不要盲目覆盖已完成的部分，在此基础上无缝接续完成任务并验证结果。",
        ])
        handoff_prompt = "\n".join(lines)[:3200]

        return {
            "task_id": base["task_id"],
            "source_tool": source_tool,
            "device_id": base["device_id"],
            "device_name": base["device_name"],
            "project_id": base["project_id"],
            "project_name": base["project_name"],
            "project_exact": base["project_exact"],
            "supported_tools": supported,
            "target_tools": target_tools,
            "recommended_tool": rec_tool,
            "advisor_summary": advisor["advisor_summary"],
            "tool_advice": advisor["tools"],
            "handoff_prompt": handoff_prompt,
        }

    def _record_created_session(self, row, created_source_id: str) -> None:
        if not created_source_id or not CREATED_SOURCE_PATTERN.fullmatch(created_source_id):
            return
        new_match = NEW_SOURCE_PATTERN.fullmatch(row["source_id"])
        if new_match is None or not created_source_id.startswith(row["tool"] + ":"):
            return
        if row["created_task_id"]:
            return
        created_task_id = row["device_id"] + ":" + created_source_id
        self.store.db.execute(
            "UPDATE task_replies SET created_task_id=?,spawn_title='' WHERE id=?",
            (created_task_id, row["id"]),
        )
        proj_id = new_match.group(2)
        proj_name = ""
        dev = self.store.db.execute("SELECT projects FROM devices WHERE id=?", (row["device_id"],)).fetchone()
        if dev and "projects" in dev.keys() and dev["projects"]:
            try:
                proj_list = json.loads(dev["projects"])
                matched = next((p for p in proj_list if isinstance(p, dict) and p.get("id") == proj_id), None)
                if matched:
                    proj_name = matched.get("name", "")
            except (ValueError, TypeError):
                pass
        self.store.upsert_spawned_task(
            row["device_id"],
            created_source_id,
            row["tool"],
            row["spawn_title"] if "spawn_title" in row.keys() else "",
            project=proj_name,
            project_id=proj_id,
        )

    def update(self, command_id, state, error_code="", *, device_id=None, applied=None, created_source_id=""):
        if state not in (*FINAL, "running"):
            return
        cleaned_applied = sanitize_applied_settings(applied)
        applied_json = json.dumps(cleaned_applied, separators=(",", ":"), sort_keys=True) if cleaned_applied else None
        with self.store.lock, self.store.db:
            row = self.store.db.execute("SELECT * FROM task_replies WHERE id=?", (command_id,)).fetchone()
            if not row or (device_id and row["device_id"] != device_id):
                raise HTTPException(404, "发送记录不存在")
            # An acknowledgement cannot resurrect a terminal request.
            if row["state"] not in LIVE:
                return self._public(row)
            if row["state"] not in ("dispatching", "running"):
                raise HTTPException(409, "电脑尚未领取此回复")
            reason = error_code if error_code in REASONS else ""
            if state == 'running':
                self.store.db.execute('UPDATE task_replies SET started_at=COALESCE(started_at,?) WHERE id=?', (time.time(), command_id))
            if created_source_id:
                self._record_created_session(row, created_source_id)
            if applied_json is not None:
                self.store.db.execute("UPDATE task_replies SET applied=? WHERE id=?", (applied_json, command_id))
            if state in FINAL:
                self.store.db.execute(
                    "UPDATE task_replies SET state=?,reason_code=?,prompt='',images='',spawn_title='',finished_at=? WHERE id=?",
                    (state, reason, time.time(), command_id),
                )
            else:
                self.store.db.execute(
                    "UPDATE task_replies SET state=?,reason_code=?,prompt='',images='',finished_at=NULL WHERE id=?",
                    (state, reason, command_id),
                )
            if state in FINAL:
                self.controls.cancel_command(command_id)
            updated_row = self.store.db.execute("SELECT * FROM task_replies WHERE id=?", (command_id,)).fetchone()
            pub = self._public(updated_row)
            target_tid = updated_row["created_task_id"] or updated_row["task_id"]
        self.store.notify_event("reply", task_id=target_tid)
        return pub

    def _emit(self, event):
        try:
            self.update(
                event.get("command_id", event.get("id", "")),
                event["state"],
                event.get("error_code", ""),
                applied=event.get("applied"),
                created_source_id=event.get("created_source_id", ""),
            )
        except (HTTPException, KeyError):
            pass

    def _claim(self, device_id):
        """Caller owns database lock; claim is committed before any external action."""
        row = self.store.db.execute("SELECT * FROM task_replies WHERE device_id=? AND state='queued' ORDER BY queued_at LIMIT 1", (device_id,)).fetchone()
        if not row:
            return None
        reason = ""
        if not self._valid_reader(row["reader_id"]):
            reason = "revoked"
        elif time.time() > row["expires_at"]:
            reason = "expired"
        else:
            try:
                _, _, device, task = self._task(row["task_id"])
                if device["archived"] or task.get("status") not in {"completed", "idle", "error"}:
                    reason = "busy"
                elif time.time() - device["last_seen"] >= ONLINE_SECONDS:
                    reason = "offline"
            except HTTPException:
                reason = "unavailable"
        selection = None
        if not reason and row['selection']:
            try:
                selection = ModelSelection.model_validate_json(row['selection'])
                self.controls.validate_selection(row['device_id'], row['source_id'], selection)
            except (HTTPException, ValueError):
                reason = 'settings_changed'
        images = []
        if not reason and "images" in row.keys() and row["images"]:
            try:
                raw_imgs = json.loads(row["images"])
                images = [ImageAttachment.model_validate(item) for item in raw_imgs]
                if not images or len(images) > MAX_REPLY_IMAGES:
                    raise ValueError()
            except (ValueError, TypeError):
                reason = "unavailable"
        if reason:
            self.store.db.execute("UPDATE task_replies SET state='blocked',reason_code=?,prompt='',images='',finished_at=? WHERE id=?", (reason, time.time(), row["id"]))
            return None
        self.store.db.execute("UPDATE task_replies SET state='dispatching',claimed_at=?,prompt='',images='' WHERE id=?", (time.time(), row["id"]))
        command = {"id": row["id"], "source_id": row["source_id"], "text": row["prompt"], "tool": row["tool"]}
        if selection is not None:
            command['selection'] = selection.model_dump(mode='json')
        if images:
            command['images'] = [img.model_dump(mode='json') for img in images]
        return command

    def poll_agent(self, device_id, supported_tools):
        with self.store.lock, self.store.db:
            self._capabilities[device_id] = (list(set(supported_tools)), time.time())
            running = self.store.db.execute("SELECT id,reader_id FROM task_replies WHERE device_id=? AND state IN ('dispatching','running')", (device_id,)).fetchall()
            cancel_ids = [row["id"] for row in running if not self._valid_reader(row["reader_id"])]
            cancel_ids += [row["id"] for row in self.store.db.execute(
                "SELECT id FROM task_replies WHERE device_id=? AND state='blocked' AND reason_code='revoked' AND finished_at>?",
                (device_id, time.time() - 3600)).fetchall()]
            if running:
                return {"command": None, "cancel_ids": cancel_ids, 'catalog_requests': self.controls.take_catalog_requests(device_id)}
            command = self._claim(device_id)
            resp = {"command": command, "cancel_ids": cancel_ids, 'catalog_requests': self.controls.take_catalog_requests(device_id)}
            ws_svc = getattr(self, "workspace_actions", None)
            if command is None and ws_svc is not None:
                ws_action = ws_svc.claim_for_agent(device_id)
                if ws_action is not None:
                    resp["workspace_action"] = ws_action
            return resp

    def _tick(self):
        if self.stopping.is_set():
            return
        with self.store.lock, self.store.db:
            self.controls.expire_invalid()
            if not self.store.db.execute("SELECT 1 FROM task_replies WHERE state IN ('staged','queued','dispatching','running') LIMIT 1").fetchone():
                return
            now = time.time()
            self.store.db.execute("UPDATE task_replies SET state='blocked',reason_code='expired',prompt='',images='',spawn_title='',finished_at=? WHERE state IN ('staged','queued') AND expires_at < ?", (now, now))
            self.store.db.execute("UPDATE task_replies SET state='uncertain',prompt='',images='',finished_at=? WHERE state='running' AND started_at < ?", (now, now - 3600))
            self.store.db.execute("UPDATE task_replies SET state='uncertain',prompt='',images='',finished_at=? WHERE state='dispatching' AND claimed_at < ?", (now, now - 30))
            running = self.store.db.execute("SELECT * FROM task_replies WHERE state IN ('dispatching','running')").fetchall()
            canceled = [r["id"] for r in running if not self._valid_reader(r["reader_id"])]
            for command_id in canceled:
                self.store.db.execute("UPDATE task_replies SET state='blocked',reason_code='revoked',prompt='',images='',finished_at=? WHERE id=?", (now, command_id))
            staged_rows = self.store.db.execute("SELECT * FROM task_replies WHERE state='staged' ORDER BY queued_at ASC").fetchall()
            if staged_rows:
                busy_devices = {
                    r["device_id"]
                    for r in self.store.db.execute(
                        "SELECT DISTINCT device_id FROM task_replies WHERE state IN ('queued','dispatching','running')"
                    ).fetchall()
                }
                for srow in staged_rows:
                    if not self._valid_reader(srow["reader_id"]):
                        self.store.db.execute(
                            "UPDATE task_replies SET state='blocked',reason_code='revoked',prompt='',images='',spawn_title='',finished_at=? WHERE id=?",
                            (now, srow["id"]),
                        )
                        continue
                    try:
                        dev_id, _, dev_row, stask = self._task(srow["task_id"])
                    except HTTPException:
                        self.store.db.execute(
                            "UPDATE task_replies SET state='blocked',reason_code='unavailable',prompt='',images='',spawn_title='',finished_at=? WHERE id=?",
                            (now, srow["id"]),
                        )
                        continue
                    if dev_row["archived"]:
                        self.store.db.execute(
                            "UPDATE task_replies SET state='blocked',reason_code='archived',prompt='',images='',spawn_title='',finished_at=? WHERE id=?",
                            (now, srow["id"]),
                        )
                        continue
                    upstream_failed = stask.get("status") == "error" or bool(
                        self.store.db.execute(
                            "SELECT 1 FROM task_replies WHERE task_id=? AND id!=? "
                            "AND state IN ('failed','blocked','uncertain') AND reason_code!='cancelled' "
                            "AND finished_at IS NOT NULL AND finished_at>=? LIMIT 1",
                            (srow["task_id"], srow["id"], srow["queued_at"]),
                        ).fetchone()
                    )
                    if upstream_failed:
                        self.store.db.execute(
                            "UPDATE task_replies SET state='blocked',reason_code='upstream_error',prompt='',images='',spawn_title='',finished_at=? WHERE id=?",
                            (now, srow["id"]),
                        )
                        continue
                    if (
                        dev_id not in busy_devices
                        and now - dev_row["last_seen"] < ONLINE_SECONDS
                        and stask.get("status") in {"completed", "idle"}
                    ):
                        self.store.db.execute(
                            "UPDATE task_replies SET state='queued',spawn_title='',expires_at=? WHERE id=? AND state='staged'",
                            (now + 120, srow["id"]),
                        )
                        busy_devices.add(dev_id)
            self.controls.expire_invalid()
            locals_ = [r["id"] for r in self.store.db.execute("SELECT id FROM devices WHERE local=1").fetchall()] if self.local_enabled else []
        if self.executor:
            for command_id in canceled:
                self.executor.cancel(command_id)
        for device_id in locals_:
            with self.store.lock, self.store.db:
                command = self._claim(device_id)
            if not command:
                continue
            with self.lifecycle_lock:
                if self.stopping.is_set():
                    self.update(command['id'], 'uncertain')
                    continue
                try:
                    self.update(command['id'], 'running')
                    if self.executor is None:
                        if self.executor_factory:
                            self.executor = self.executor_factory(self._emit)
                            if hasattr(self.executor, "report_applied"):
                                self.executor.report_applied = True
                        else:
                            from .local_executor import LocalReplyExecutor
                            self.executor = LocalReplyExecutor(
                                emit=self._emit,
                                interaction_handler=self.controls.local_handler,
                                report_applied=True,
                            )
                    extra_kwargs = {}
                    if 'selection' in command:
                        extra_kwargs['selection'] = command['selection']
                    if command.get('images'):
                        extra_kwargs['images'] = command['images']
                    result = self.executor.start(command["id"], command["source_id"], command["text"], **extra_kwargs)
                    if isinstance(result, dict) and result.get("state") in FINAL:
                        self.update(
                            command["id"],
                            result["state"],
                            result.get("error_code", ""),
                            applied=result.get("applied"),
                            created_source_id=result.get("created_source_id", ""),
                        )
                except Exception:
                    # Do not reveal raw errors (which can contain prompt, path or credentials).
                    self.update(command["id"], "uncertain")

    async def run(self):
        try:
            while not self.stopping.is_set():
                await asyncio.to_thread(self._tick)
                await asyncio.sleep(0.25)
        finally:
            self.close()

    def reset_for_account_delete(self) -> None:
        with self.lifecycle_lock:
            if self.executor is not None:
                self.executor.cancel_all()
        with self.store.lock:
            self._capabilities.clear()
            self.controls.catalogs.clear()
            self.controls.catalog_requests.clear()
            self.controls.catalog_attempts.clear()

    def close(self):
        self.stopping.set()
        with self.lifecycle_lock:
            if self.closed:
                return
            self.closed = True
            try:
                if self.executor:
                    self.executor.close()
            finally:
                with self.store.lock, self.store.db:
                    self.store.db.execute("UPDATE task_interactions SET state='cancelled',payload='',decision='',finished_at=? WHERE state IN ('pending','submitted')", (time.time(),))


def install_reply_routes(app, store, perform):
    service = app.state.task_replies

    @app.get("/api/native/tasks/reply")
    def get_reply(request: Request, task_id: str, request_id: str | None = None):
        result = perform(request, lambda reader: service.get(reader, task_id, request_id))
        if not request_id and (result.get("available") or result.get("can_stage")):
            with store.lock:
                _, source_id, task, _ = service._task(task_id)
                local = task["local"]
            if local:
                try:
                    from .local_executor import inspect_reply_target
                    want_busy_stage = not result.get("available") and bool(result.get("can_stage"))
                    if service.inspector is not None:
                        inspection = service.inspector(source_id)
                    else:
                        inspection = inspect_reply_target(source_id, allow_busy=want_busy_stage)
                    # Recheck identity, expiry and task lifecycle after filesystem I/O.
                    result = perform(request, lambda reader: service.get(reader, task_id))
                    if not inspection.get("available"):
                        if not result.get("available") and result.get("can_stage") and inspection.get("code") in {"busy", "changed"}:
                            pass
                        else:
                            result.pop("can_stage", None)
                            result.update(available=False, reason=inspection.get("reason") or REASONS["unavailable"])
                except (OSError, ValueError):
                    result.pop("can_stage", None)
                    result.update(available=False, reason=REASONS["unavailable"])
        return result

    @app.post("/api/native/tasks/reply")
    def send_reply(data: ReplyInput, request: Request):
        return perform(request, lambda reader: service.enqueue(reader, data), write=True)

    @app.post("/api/native/tasks/reply/cancel")
    def cancel_staged_reply(data: CancelReplyInput, request: Request):
        return perform(request, lambda reader: service.cancel_staged(reader, data), write=True)

    @app.get("/api/native/tasks/handoff")
    def get_handoff(request: Request, task_id: str):
        base = perform(request, lambda reader: service.handoff_base(task_id))
        local_final = None
        local_stream = None
        results_svc = getattr(app.state, "task_results", None)
        if base["local"] and base["sync_output"] and results_svc is not None:
            try:
                local_final = results_svc.local.read(base["source_id"])
            except Exception:
                local_final = None
            try:
                stream_state = results_svc.streams.read_full_state(base["source_id"], depth="light")
                if stream_state is not None:
                    local_stream = stream_state[0]
            except Exception:
                local_stream = None
        usage_svc = getattr(app.state, "usage", None)
        usage_summary = usage_svc.summary() if usage_svc is not None else None
        return service.assemble_handoff_payload(
            base,
            usage_summary=usage_summary,
            local_final=local_final,
            local_stream=local_stream,
        )

    @app.post("/api/native/tasks/start")
    def start_task(data: TaskStartInput, request: Request):
        synthetic = ReplyInput(
            task_id=f"{data.device_id}:{data.tool}:new_{data.project_id}",
            request_id=data.request_id,
            text=data.text,
            selection=data.selection,
            images=data.images,
        )
        return perform(request, lambda reader: service.enqueue(reader, synthetic), write=True)

    @app.post("/api/agent/replies/poll")
    def poll_reply(data: AgentPoll, request: Request):
        return app.state.agent_operation(request, lambda device_id: service.poll_agent(device_id, data.supported_tools))

    @app.post("/api/agent/replies/update")
    def update_reply(data: AgentUpdate, request: Request):
        return app.state.agent_operation(
            request,
            lambda device_id: service.update(
                data.id,
                data.state,
                data.error_code,
                device_id=device_id,
                applied=data.applied,
                created_source_id=data.created_source_id,
            ),
        )
