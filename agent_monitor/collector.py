"""Bounded, read-only adapters for local coding-agent session logs.

The adapters never open auth files, issue commands to either agent, or infer
successful work from prose. ``completed`` means an explicit end-of-turn event.
Local formats can change; unrecognized lifecycle data deliberately stays unknown.
"""
from __future__ import annotations

import contextvars
import hashlib
import heapq
import json
import os
import re
import stat
import time
from datetime import datetime, timezone
from pathlib import Path, PureWindowsPath
from typing import Any

MAX_SESSION_FILES = 50  # per tool, including files later rejected as subagents
MAX_DISCOVERED_FILES = 20_000
MAX_LOG_BYTES = 256 * 1024
MAX_CODEX_RECOVERY_BYTES = 1024 * 1024
HEAD_BYTES = 64 * 1024
CODEX_GROWTH_SLOTS = 4
CODEX_PRIMARY_LOOKAHEAD = 32
CODEX_PRIMARY_BACKFILL_SLOTS = 16
PUBLISHED_TASKS_PER_TOOL_RESERVE = 20
STALE_SECONDS = 5 * 60
OUTPUT_CHAR_LIMIT = 2_000
STATUS_PREVIEWS = {
    "running": "正在处理任务",
    "waiting": "等待确认或补充信息",
    "completed": "本轮已结束",
    "error": "本轮遇到错误",
    "unknown": "当前状态暂时无法确认",
    "idle": "会话未在执行",
}


def utc_now() -> datetime:
    return datetime.now(timezone.utc)


def _timestamp(value: Any) -> datetime | None:
    try:
        if isinstance(value, bool):
            return None
        if isinstance(value, (float, int)):
            if value > 10_000_000_000:
                value /= 1000
            return datetime.fromtimestamp(value, timezone.utc)
        if isinstance(value, str):
            parsed = datetime.fromisoformat(value.replace("Z", "+00:00"))
            return parsed.replace(tzinfo=timezone.utc) if parsed.tzinfo is None else parsed.astimezone(timezone.utc)
    except (ValueError, TypeError, OverflowError, OSError):
        pass
    return None


def _iso(value: datetime) -> str:
    return value.astimezone(timezone.utc).isoformat(timespec="milliseconds").replace("+00:00", "Z")


def _text(value: Any, limit: int = 120) -> str:
    if not isinstance(value, str):
        return ""
    return " ".join(value.replace("\x00", "").split())[:limit]


def project_name(value: Any) -> str:
    """Windows paths must also be stripped correctly on a Linux relay."""
    if not isinstance(value, str) or not value:
        return ""
    value = value.rstrip("/\\")
    if "\\" in value or re.match(r"^[A-Za-z]:", value):
        name = PureWindowsPath(value).name
    else:
        name = Path(value).name
    return _text(name, 80)


def project_id_for_cwd(value: Any) -> str:
    """Return a deterministic opaque 24-hex workspace ID for a local path."""
    if isinstance(value, Path):
        text = str(value)
    elif isinstance(value, str):
        text = value.strip()
    else:
        return ""
    if not text or len(text) > 4096 or any(c in text for c in "*?\x00\r\n"):
        return ""
    if text.startswith(("\\\\", "//")):
        return ""
    try:
        candidate = Path(text)
        if not candidate.is_absolute() or ".." in candidate.parts:
            return ""
        resolved = Path(os.path.abspath(str(candidate)))
        if resolved.parent == resolved:
            return ""
        norm = os.path.normcase(str(resolved))
    except (OSError, ValueError):
        return ""
    return hashlib.sha256(("project\0" + norm).encode("utf-8")).hexdigest()[:24]


def _plain_workspace_dir(value: Any, *, _memo: dict[str, Path | None] | None = None) -> Path | None:
    if not project_id_for_cwd(value):
        return None
    try:
        resolved = Path(os.path.abspath(str(value)))
    except (OSError, ValueError):
        return None
    key = os.path.normcase(str(resolved))
    if _memo is not None and key in _memo:
        return _memo[key]
    reparse = getattr(stat, "FILE_ATTRIBUTE_REPARSE_POINT", 0x400)
    result: Path | None = resolved
    try:
        if resolved.parent == resolved or resolved.anchor.startswith(("\\\\", "//")):
            result = None
        else:
            for piece in (*reversed(resolved.parents), resolved):
                info = piece.lstat()
                if not stat.S_ISDIR(info.st_mode) or stat.S_ISLNK(info.st_mode) or getattr(info, "st_file_attributes", 0) & reparse:
                    result = None
                    break
    except OSError:
        result = None
    if _memo is not None:
        _memo[key] = result
    return result


_ACTIVE_WORKSPACE_SINK: contextvars.ContextVar[dict | None] = contextvars.ContextVar(
    "_active_workspace_sink", default=None
)


def _record_workspace(sink: dict | None, proj_id: str, cwd: Any, tool: str, updated_at: str) -> None:
    target_sink = sink if sink is not None else _ACTIVE_WORKSPACE_SINK.get()
    if target_sink is None or not proj_id or tool not in {"codex", "claude", "antigravity"}:
        return
    entry = target_sink.get(proj_id)
    if entry is None:
        target_sink[proj_id] = {"cwd": cwd, "tools": {tool}, "updated_at": updated_at}
        return
    entry["tools"].add(tool)
    if updated_at > entry["updated_at"]:
        entry["updated_at"] = updated_at
        entry["cwd"] = cwd


def _finalize_projects(sink: dict, *, limit: int = 24) -> tuple[list[dict], dict[Path, str]]:
    memo: dict[str, Path | None] = {}
    verified: list[tuple[str, Path, str, list[str], str]] = []
    for proj_id, info in sink.items():
        directory = _plain_workspace_dir(info["cwd"], _memo=memo)
        if directory is None:
            continue
        base_name = project_name(str(directory))
        if not base_name:
            continue
        order = ("codex", "claude", "antigravity")
        tools = [t for t in order if t in info["tools"]]
        verified.append((proj_id, directory, base_name, tools, info["updated_at"]))
    verified.sort(key=lambda item: item[4], reverse=True)
    verified = verified[:limit]
    try:
        home_norm = os.path.normcase(os.path.abspath(str(Path.home())))
    except (OSError, ValueError):
        home_norm = ""
    counts: dict[str, int] = {}
    for _, directory, base_name, _, _ in verified:
        label = "主目录" if home_norm and os.path.normcase(str(directory)) == home_norm else base_name
        counts[label] = counts.get(label, 0) + 1
    projects: list[dict] = []
    by_path: dict[Path, str] = {}
    for proj_id, directory, base_name, tools, updated_at in verified:
        dir_norm = os.path.normcase(str(directory))
        label = "主目录" if home_norm and dir_norm == home_norm else base_name
        if counts.get(label, 0) > 1 and label != "主目录":
            parent = directory.parent
            parent_norm = os.path.normcase(str(parent))
            if home_norm and parent_norm == home_norm:
                label = f"{base_name} (主目录)"[:80]
            elif parent.parent != parent:
                parent_label = project_name(str(parent))
                if parent_label:
                    label = f"{parent_label}/{base_name}"[:80]
        projects.append({
            "id": proj_id,
            "name": label,
            "tools": tools,
            "updated_at": updated_at,
        })
        by_path[directory] = proj_id
    return projects, by_path


_ACTIVE_STATE_DIR: contextvars.ContextVar[Path | None] = contextvars.ContextVar(
    "_active_state_dir", default=None
)


def state_directory() -> Path:
    custom = os.environ.get("AGENT_MONITOR_STATE_DIR")
    if custom:
        return Path(custom).expanduser()
    scoped = _ACTIVE_STATE_DIR.get()
    if scoped is not None:
        return scoped
    return Path(__file__).resolve().parents[1] / "state"


def _json_lines(data: bytes) -> list[dict[str, Any]]:
    rows = []
    for line in data.splitlines(keepends=True):
        # A writer may still be appending the final line. Do not consume it yet.
        if not line.endswith(b"\n"):
            continue
        try:
            record = json.loads(line)
            if isinstance(record, dict):
                rows.append(record)
        except (ValueError, UnicodeError, RecursionError):
            continue
    return rows


def _read_window(path: Path, *, max_bytes: int = MAX_LOG_BYTES,
                 _codex_candidate: str | None = None,
                 _expected: os.stat_result | None = None) -> tuple[list[dict], list[dict], bool]:
    """Read one bounded window; never combine head/tail states across its gap."""
    if path.name.endswith(".jsonl.zst"):
        from .compressed_logs import read_zstd_window
        return _decoded_window(*read_zstd_window(path, head_bytes=HEAD_BYTES, max_bytes=max_bytes),
                               max_bytes=max_bytes)
    with path.open("rb") as handle:
        info = os.fstat(handle.fileno())
        if _expected is not None and (not stat.S_ISREG(info.st_mode) or not os.path.samestat(info, _expected)):
            raise OSError("extra Codex candidate changed before reading")
        size = info.st_size
        prefix = b""
        if _codex_candidate is not None:
            prefix = handle.read(min(HEAD_BYTES, max_bytes))
            _gate_codex_candidate(prefix, require_primary=_codex_candidate == "primary")
        if size <= max_bytes:
            records = _json_lines(prefix + handle.read(max_bytes - len(prefix)))
            return records, records, False
        head = _json_lines(prefix if _codex_candidate is not None else handle.read(HEAD_BYTES))
        start = size - (max_bytes - HEAD_BYTES)
        handle.seek(start)
        tail = handle.read(max_bytes - HEAD_BYTES)
        # First line may begin midway through UTF-8 / JSON. Always discard it.
        newline = tail.find(b"\n")
        tail = tail[newline + 1:] if newline >= 0 else b""
        return head, _json_lines(tail), True


def _decoded_window(head: bytes, tail: bytes, gap: bool, *, max_bytes: int) -> tuple[list[dict], list[dict], bool]:
    """Apply the same complete-line boundaries as the seekable plain reader."""
    if not gap and len(head) <= max_bytes:
        records = _json_lines(head)
        return records, records, False
    tail = tail[-(max_bytes - HEAD_BYTES):]
    newline = tail.find(b"\n")
    tail = tail[newline + 1:] if newline >= 0 else b""
    return _json_lines(head[:HEAD_BYTES]), _json_lines(tail), True


def _read_head(path: Path) -> list[dict]:
    """Metadata-only read, without asserting that a compressed frame is complete."""
    if path.name.endswith(".jsonl.zst"):
        from .compressed_logs import read_zstd_head
        return _json_lines(read_zstd_head(path, max_bytes=HEAD_BYTES))
    with path.open("rb") as handle:
        return _json_lines(handle.read(HEAD_BYTES))


class _CodexCandidateSkipped(Exception):
    def __init__(self, *, subagent=False):
        self.subagent = subagent


def _codex_is_subagent(metadata):
    source = metadata.get("source")
    return bool(metadata.get("parent_thread_id")) or (isinstance(source, dict) and "subagent" in source)


def _gate_codex_candidate(prefix, *, require_primary):
    for line in prefix.splitlines(keepends=True):
        # The regular parser still handles legacy or ambiguous ordinary files.
        # A backup must have explicit, complete session metadata in this head.
        if (b"session_meta" not in line and b"\\" not in line) or not line.endswith(b"\n"):
            continue
        rows = _json_lines(line)
        metadata = rows[0].get("payload") if rows and rows[0].get("type") == "session_meta" else None
        if not isinstance(metadata, dict):
            continue
        if _codex_is_subagent(metadata):
            raise _CodexCandidateSkipped(subagent=True)
        if not require_primary or _text(metadata.get("id") or metadata.get("session_id"), 160):
            return
        break
    if require_primary:
        raise _CodexCandidateSkipped()


def _plain_codex_identity(path, base):
    """Recheck the directory scan's no-link rule for an extra plain candidate."""
    reparse = getattr(stat, "FILE_ATTRIBUTE_REPARSE_POINT", 0x400)
    current = path
    while True:
        info = current.lstat()
        if getattr(info, "st_file_attributes", 0) & reparse:
            return None
        if current == path:
            if not stat.S_ISREG(info.st_mode) or not info.st_ino:
                return None
            identity = info
        elif not stat.S_ISDIR(info.st_mode):
            return None
        if current == base:
            return identity
        if current.parent == current:
            return None
        current = current.parent


class CodexGrowthTracker:
    """Process-local discovery hints, owned by one sequential collection loop."""

    def __init__(self):
        self._previous = {}

    def observe(self, sizes, now):
        # Windows may defer updating LastWriteTime while the writer's handle
        # stays open. Compare EOF from the existing directory metadata instead.
        current, growing = {}, {}
        for path, (identity, size, modified) in sizes.items():
            last_growth = None
            before = self._previous.get(path)
            if before is not None and identity == before[0]:
                if size > before[1]:
                    last_growth = now
                elif size == before[1]:
                    last_growth = before[2]
            if last_growth is not None and last_growth <= modified:
                last_growth = None
            current[path] = (identity, size, last_growth)
            if last_growth is not None:
                growing[path] = last_growth
        # Replace the entire bounded sample; deletions and skipped paths
        # cannot keep an old growth hint, and nothing is persisted.
        self._previous = current
        return growing


def _recent_files(base: Path, limit: int, *, claude: bool = False,
                  codex_growth: CodexGrowthTracker | None = None,
                  _codex_backup: list[Path] | None = None) -> tuple[list[Path], int, bool]:
    # At most MAX_DISCOVERED_FILES entries. Resolve plain/compressed pairs
    # before selecting the newest candidates: a later-discovered plain file
    # can be older than its compressed copy and must still take precedence.
    candidates: dict[Path, tuple[float, str, Path]] = {}
    track_growth = codex_growth is not None and not claude and limit > 0
    sizes = {}
    discovered = 0
    capped = False
    directories = [base]
    reparse = getattr(stat, "FILE_ATTRIBUTE_REPARSE_POINT", 0x400)
    # Keep DirEntry metadata for this traversal only. Recreating Paths and
    # asking is_symlink/is_file/stat per file discards scandir's cached Windows
    # metadata. No cross-poll cache: appends, removals and lifecycle expiry must
    # still be observed on every collection.
    while directories and not capped:
        directory = directories.pop()
        children = []
        try:
            # A directory may have become a link since it was queued. Never
            # enter symlinks or Windows junctions/other reparse points.
            info = directory.lstat()
            if not stat.S_ISDIR(info.st_mode) or getattr(info, "st_file_attributes", 0) & reparse:
                continue
            with os.scandir(directory) as entries:
                for entry in entries:
                    try:
                        if entry.is_symlink():
                            continue
                        if entry.is_dir(follow_symlinks=False):
                            # Only projects/<project>/<session>.jsonl for Claude.
                            if not claude or directory == base:
                                info = entry.stat(follow_symlinks=False)
                                if not getattr(info, "st_file_attributes", 0) & reparse:
                                    children.append(Path(entry.path))
                            continue
                        compressed = not claude and entry.name.endswith(".jsonl.zst")
                        if not entry.name.endswith(".jsonl") and not compressed:
                            continue
                        info = entry.stat(follow_symlinks=False)
                        if not stat.S_ISREG(info.st_mode) or getattr(info, "st_file_attributes", 0) & reparse:
                            continue
                        path = Path(entry.path)
                        logical_path = path.with_suffix("") if compressed else path
                        item = (info.st_mtime, str(logical_path), path)
                    except OSError:
                        continue
                    discovered += 1
                    if logical_path not in candidates or not compressed:
                        candidates[logical_path] = item
                        if track_growth and not compressed:
                            # Birth time also guards replacements on Windows,
                            # where DirEntry may not provide a device/inode.
                            identity = (info.st_dev, info.st_ino, getattr(info, "st_birthtime_ns", None))
                            sizes[logical_path] = (identity, info.st_size, info.st_mtime)
                    if discovered >= MAX_DISCOVERED_FILES:
                        capped = True
                        break
        except OSError:
            # One inaccessible/removed directory must not hide its siblings.
            pass
        directories.extend(reversed(children))
    # The scan cap counts physical files, while discovery reports candidates
    # after pairing. Neither duplicate copies nor rejected subagents refill
    # the per-tool selection budget.
    lookahead = CODEX_PRIMARY_LOOKAHEAD if _codex_backup is not None and not claude and limit else 0
    ranked = heapq.nlargest(limit + lookahead, candidates.values()) if limit else []
    selected = ranked[:limit]
    if track_growth:
        growth = codex_growth.observe(sizes, time.time())
        if growth and selected:
            # An observed append only helps this file compete on recency. It
            # stays eligible while idle with an open writer, and falls out as
            # newer files replace it. Limit the number of overrides.
            ordinary = {item[2] for item in selected}
            cutoff = selected[-1][0]
            promoted = heapq.nlargest(
                min(limit, CODEX_GROWTH_SLOTS),
                ((at, candidates[path][1], path) for path, at in growth.items()
                 if path not in ordinary and at > cutoff),
            )
            ordinary_ranks = [(growth.get(path, at), name, path) for at, name, path in selected]
            selected = heapq.nlargest(limit, (*ordinary_ranks, *promoted))
    if lookahead:
        chosen_paths = {item[2] for item in selected}
        _codex_backup.extend([path for _, _, path in ranked
                              if path not in chosen_paths and path.name.endswith(".jsonl")][:lookahead])
    return [item[2] for item in selected], len(candidates), capped


def _default_id(path: Path) -> str:
    name = path.name[:-4] if path.name.endswith(".jsonl.zst") else path.name
    match = re.search(r"[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}", Path(name).stem)
    return match.group(0) if match else hashlib.sha256(name.encode()).hexdigest()[:24]


def _task(tool: str, session: str, title: str, status: str, updated: datetime,
          project: str, output: str = "", source: str = "local_log", *,
          project_id: str = "") -> dict:
    return {
        "id": f"{tool}:{session}", "tool": tool,
        "title": title or f"{'Codex' if tool == 'codex' else 'Claude Code'} 会话 {session[:8]}",
        "status": status, "updated_at": _iso(updated),
        "preview": STATUS_PREVIEWS[status], "output": output[:OUTPUT_CHAR_LIMIT],
        "project": project, "project_id": project_id,
        "status_source": source, "error_analysis": None, "failure_code": "",
    }


def _assistant_text(content: Any) -> str:
    if isinstance(content, str):
        return content[:OUTPUT_CHAR_LIMIT]
    if not isinstance(content, list):
        return ""
    # Never include tool inputs/results, reasoning, attachments or user prompts.
    texts = [item.get("text", "") for item in content if isinstance(item, dict)
             and item.get("type") in {"text", "output_text"} and isinstance(item.get("text"), str)]
    return "\n".join(texts)[:OUTPUT_CHAR_LIMIT]


def _codex_titles(home: Path) -> dict[str, str]:
    try:
        head, tail, gap = _read_window(home / "session_index.jsonl")
    except OSError:
        return {}
    result = {}
    for record in (head + tail if gap else tail):
        session = _text(record.get("id"), 160)
        title = _text(record.get("thread_name"))
        if session and title:
            result[session] = title
    return result


def parse_codex_session(path: Path, *, titles: dict[str, str] | None = None,
                        include_output: bool = False, now: datetime | None = None,
                        diagnostics: dict | None = None, _candidate: str | None = None,
                        _expected: os.stat_result | None = None,
                        workspace_sink: dict | None = None) -> dict | None:
    now = now or utc_now()
    if path.name.endswith(".jsonl.zst"):
        return _parse_compressed_codex(path, titles=titles, include_output=include_output,
                                       now=now, diagnostics=diagnostics, workspace_sink=workspace_sink)
    options = {"_codex_candidate": _candidate, "_expected": _expected} if _candidate else {}
    head, tail, gap = _read_window(path, **options)
    task = _parse_codex_window(path, head, tail, titles=titles, include_output=include_output, now=now,
                               workspace_sink=workspace_sink)
    if task is not None and task["status"] == "unknown" and gap:
        # A single screenshot/tool result can occupy the entire 192 KiB tail.
        # mtime only gates extra I/O, including when no complete tail row remains;
        # it is never activity evidence. Old files keep the ordinary 256 KiB cap.
        modified = datetime.fromtimestamp(path.stat().st_mtime, timezone.utc)
        if -60 <= (now - modified).total_seconds() <= STALE_SECONDS:
            identity = {"_expected": _expected} if _expected is not None else {}
            head, tail, _ = _read_window(path, max_bytes=MAX_CODEX_RECOVERY_BYTES, **identity)
            # Start again from unknown over this complete, contiguous tail.
            # Do not retain state from the first read or bridge its omitted bytes.
            recovered = _parse_codex_window(path, head, tail, titles=titles, include_output=include_output, now=now,
                                            workspace_sink=workspace_sink)
            if _expected is None or recovered is not None and recovered["id"] == task["id"]:
                task = recovered
    return task


def _parse_compressed_codex(path: Path, *, titles, include_output, now, diagnostics, workspace_sink=None):
    from .compressed_logs import ZstdReadError, read_zstd_head, read_zstd_window
    modified = datetime.fromtimestamp(path.stat().st_mtime, timezone.utc)
    recent = -60 <= (now - modified).total_seconds() <= STALE_SECONDS
    window_size = MAX_CODEX_RECOVERY_BYTES if recent else MAX_LOG_BYTES
    try:
        # Decode once, retaining at most the recovery window. Repeated decoding
        # would multiply compressed input and work budgets on every poll.
        raw = read_zstd_window(path, head_bytes=HEAD_BYTES, max_bytes=window_size)
    except ZstdReadError as error:
        if diagnostics is not None:
            diagnostics["compressed_incomplete"] = diagnostics.get("compressed_incomplete", 0) + 1
        # A bounded prefix can identify a main task, but none of its lifecycle
        # or output is current evidence until the complete stream is verified.
        prefix = error.head
        if not prefix and error.reason in {"scan_input_limit", "scan_decoded_limit", "scan_time_limit", "time_limit"}:
            # An earlier candidate can consume the full-scan allowance before
            # this file starts. A separately bounded prefix can still identify
            # its main task, without trusting lifecycle state or backfilling.
            try:
                prefix = read_zstd_head(path, max_bytes=HEAD_BYTES)
            except ZstdReadError as prefix_error:
                prefix = prefix_error.head
        head = [row for row in _json_lines(prefix) if row.get("type") == "session_meta"
                and isinstance(row.get("payload"), dict)]
        if not head or not _text(head[0]["payload"].get("id") or head[0]["payload"].get("session_id"), 160):
            return None
        return _parse_codex_window(path, head, [], titles=titles, include_output=False, now=now,
                                   workspace_sink=workspace_sink)
    head, tail, gap = _decoded_window(*raw, max_bytes=MAX_LOG_BYTES)
    task = _parse_codex_window(path, head, tail, titles=titles, include_output=include_output, now=now,
                               workspace_sink=workspace_sink)
    if task is not None and task["status"] == "unknown" and gap and recent:
        head, tail, _ = _decoded_window(*raw, max_bytes=window_size)
        task = _parse_codex_window(path, head, tail, titles=titles, include_output=include_output, now=now,
                                   workspace_sink=workspace_sink)
    return task


def _parse_codex_window(path: Path, head: list[dict], tail: list[dict], *,
                        titles: dict[str, str] | None, include_output: bool, now: datetime,
                        workspace_sink: dict | None = None) -> dict | None:
    from .failure_reasons import failure_code_for_codex, has_codex_error_info, runtime_analysis
    session, project, raw_cwd = _default_id(path), "", ""
    for record in head:
        payload = record.get("payload")
        if record.get("type") == "session_meta" and isinstance(payload, dict):
            if _codex_is_subagent(payload):
                return None
            session = _text(payload.get("id") or payload.get("session_id"), 160) or session
            if isinstance(payload.get("cwd"), str):
                raw_cwd = payload["cwd"]
            project = project_name(raw_cwd)
            break
    if not head and not tail:
        return None
    status = "unknown"
    failure_code, failure_turn = "", ""
    active_turn = ""
    evidence: datetime | None = None
    latest: datetime | None = None
    output = ""
    active_events = {"task_started", "turn_started", "exec_command_begin", "exec_command_output_delta",
                     "exec_command_end", "mcp_tool_call_begin", "mcp_tool_call_end", "patch_apply_begin",
                     "patch_apply_end", "agent_message_delta", "agent_message_content_delta"}
    waiting_events = {"exec_approval_request", "apply_patch_approval_request", "request_permissions",
                      "request_user_input", "elicitation_request"}
    for record in tail:
        payload = record.get("payload")
        if not isinstance(payload, dict):
            continue
        stamp = _timestamp(record.get("timestamp")) or _timestamp(payload.get("timestamp"))
        if stamp and (latest is None or stamp > latest):
            latest = stamp
        kind = payload.get("type")
        if record.get("type") == "event_msg":
            turn = payload.get("turn_id")
            if kind in {"turn_started", "task_started"}:
                active_turn = turn if isinstance(turn, str) else ""
            elif kind in {"error", "turn_failed", "task_failed", "task_complete", "turn_complete", "turn_aborted"}:
                if active_turn and isinstance(turn, str) and turn and turn != active_turn:
                    continue  # A delayed event from an old turn cannot end this one.
            if kind in active_events:
                status, evidence = "running", stamp
            elif kind in waiting_events:
                status, evidence = "waiting", stamp
            elif kind in {"task_complete", "turn_complete"}:
                # A closed turn can carry a failure (for example an API
                # authentication error) without a separate error event.
                failed = bool(payload.get("error")) or payload.get("status") == "failed"
                turn = payload.get("turn_id")
                explicit = failure_code_for_codex(payload)
                failure_code = explicit if has_codex_error_info(payload) else (failure_code if failed and status == "error" and isinstance(turn, str) and turn and turn == failure_turn else "")
                failure_turn = turn if isinstance(turn, str) else ""
                status, evidence = ("error" if failed else "completed"), stamp
            elif kind in {"error", "turn_failed", "task_failed"}:
                if kind == "error" and (payload.get("will_retry") is True or payload.get("retrying") is True):
                    status, evidence = "running", stamp
                else:
                    turn = payload.get("turn_id")
                    explicit = failure_code_for_codex(payload)
                    failure_code = explicit if has_codex_error_info(payload) else (failure_code if status == "error" and isinstance(turn, str) and turn and turn == failure_turn else "")
                    failure_turn = turn if isinstance(turn, str) else ""
                    status, evidence = "error", stamp
            elif kind in {"turn_aborted", "shutdown_complete"}:
                status, evidence = "idle", stamp
            elif kind == "user_message" and status in {"completed", "error", "idle"}:
                status, evidence = "unknown", stamp
                active_turn = ""
            elif kind in {"agent_message", "item_completed"} and status == "running":
                # Keep an already-proven run fresh, never use text to end it.
                evidence = stamp or evidence
        if record.get("type") == "response_item" and kind in {"function_call", "custom_tool_call"} and stamp is not None:
            # Desktop logs may retain a tool invocation after the turn-start
            # event falls outside the bounded tail. The invocation is activity;
            # its output or an item-completed event alone cannot start a run.
            status, evidence = "running", stamp
        if (record.get("type") == "response_item" and stamp is not None and status in {"unknown", "running"}
                and -60 <= (now - stamp).total_seconds() <= STALE_SECONDS):
            if kind == "reasoning" or (kind == "message" and payload.get("role") == "assistant"
                                       and payload.get("phase") == "commentary"):
                # Model-generated response metadata also proves recent activity
                # after a window gap. It cannot dismiss an approval wait or
                # revive a terminated turn; no text content is interpreted.
                status, evidence = "running", stamp
        if record.get("type") == "response_item" and kind == "message":
            if payload.get("role") == "user" and status in {"completed", "error", "idle"}:
                status, evidence = "unknown", stamp
                active_turn = ""
            if payload.get("role") == "assistant":
                if status == "running":
                    evidence = stamp or evidence
        if record.get("type") == "turn_context" and not project:
            if isinstance(payload.get("cwd"), str) and not raw_cwd:
                raw_cwd = payload["cwd"]
            project = project_name(payload.get("cwd"))
        if status != "error":
            failure_code, failure_turn = "", ""
    if status in {"running", "waiting"} and (evidence is None or (now - evidence).total_seconds() > STALE_SECONDS
                                             or (evidence - now).total_seconds() > 60):
        status = "unknown"
    # mtime orders discovery only. It never establishes a lifecycle state.
    updated = latest or datetime.fromtimestamp(path.stat().st_mtime, timezone.utc)
    proj_id = project_id_for_cwd(raw_cwd)
    task = _task("codex", session, (titles or {}).get(session, ""), status, updated, project, project_id=proj_id)
    if proj_id and raw_cwd:
        _record_workspace(workspace_sink, proj_id, raw_cwd, "codex", task["updated_at"])
    _add_final_preview(task, tail, "codex", include_output)
    if status == "error" and include_output:
        task["failure_code"] = failure_code
        task["error_analysis"] = runtime_analysis(failure_code)
        current = _current_turn_final(tail, "codex")
        if task["error_analysis"] is None and current and current["result_id"] == task["final_result_id"]:
            from .error_analysis import analyze_final_text
            task["error_analysis"] = analyze_final_text(task["output"])
    return task


_CLAUDE_API_QUOTA_RE = re.compile(
    r"\bhit your (?:[0-9]+[- ](?:hour|day|week)|weekly|daily|monthly|session|usage) limit\b"
    r"|\busage limit (?:reached|exceeded)\b",
    re.IGNORECASE,
)
_CLAUDE_API_SAFETY_RE = re.compile(
    r"\bsafeguards flagged\b|\bsafety classifier\b|\bcontent_policy_violation\b",
    re.IGNORECASE,
)
_CLAUDE_API_CONTEXT_RE = re.compile(
    r"\bprompt is too long\b|\bcontext (?:window|length) exceeded\b|\bmaximum context length\b",
    re.IGNORECASE,
)
_CLAUDE_API_NETBLOCK_RE = re.compile(
    r"\bRequest blocked before it reached Anthropic's API\b|\bnetwork this request came from isn't allowed\b",
    re.IGNORECASE,
)


def _claude_api_error_code(record: dict, message: dict) -> str:
    """Classify synthetic Claude CLI API-error banners into fixed FailureCode enums."""
    from .failure_reasons import failure_code_for_claude
    stop_reason = message.get("stop_reason")
    raw_err = record.get("error")
    code = failure_code_for_claude(raw_err, stop_reason=stop_reason)
    if code == "safety_refusal":
        return code
    banner = _assistant_text(message.get("content"))[:400]
    if raw_err == "rate_limit" and _CLAUDE_API_QUOTA_RE.search(banner):
        return "quota_exhausted"
    if raw_err == "invalid_request":
        if _CLAUDE_API_SAFETY_RE.search(banner):
            return "safety_refusal"
        if _CLAUDE_API_CONTEXT_RE.search(banner):
            return "context_limit"
        if _CLAUDE_API_NETBLOCK_RE.search(banner):
            return "network_error"
    return code


def _claude_session(path: Path, *, include_output: bool = False,
                    workspace_sink: dict | None = None) -> tuple[dict | None, dict]:
    from .failure_reasons import runtime_analysis
    head, tail, gap = _read_window(path)
    if not head and not tail:
        return None, {}
    session, project, raw_cwd, title, output = _default_id(path), "", "", "", ""
    latest: datetime | None = None
    latest_prompt: datetime | None = None
    latest_prompt_id = ""
    turn_finished_assistant = False
    inferred_status = "unknown"
    transcript_failure_code = ""
    if gap:
        for record in head:
            if record.get("isSidechain") is True:
                continue
            session = _text(record.get("sessionId"), 160) or session
            if isinstance(record.get("cwd"), str) and record["cwd"]:
                raw_cwd = record["cwd"]
                project = project_name(raw_cwd) or project
            kind = record.get("type")
            if kind == "custom-title":
                title = _text(record.get("customTitle")) or title
            elif kind == "ai-title" and not title:
                title = _text(record.get("aiTitle"))
            stamp = _timestamp(record.get("timestamp"))
            if stamp and (latest is None or stamp > latest):
                latest = stamp
    for record in tail:
        if record.get("isSidechain") is True:
            continue
        session = _text(record.get("sessionId"), 160) or session
        if isinstance(record.get("cwd"), str) and record["cwd"]:
            raw_cwd = record["cwd"]
            project = project_name(raw_cwd) or project
        kind = record.get("type")
        if kind == "custom-title":
            title = _text(record.get("customTitle")) or title
        elif kind == "ai-title" and not title:
            title = _text(record.get("aiTitle"))
        stamp = _timestamp(record.get("timestamp"))
        if stamp and (latest is None or stamp > latest):
            latest = stamp
        # Only an actual new user prompt in the active tail window invalidates
        # a prior lifecycle hook. Never use an old prompt from head across a gap.
        message = record.get("message")
        if kind == "user":
            turn_finished_assistant = False
            inferred_status = "unknown"
            transcript_failure_code = ""
        elif kind == "assistant" and isinstance(message, dict):
            content = message.get("content")
            has_tool_call = isinstance(content, list) and any(
                isinstance(block, dict) and (
                    block.get("type") in {"tool_use", "server_tool_use", "mcp_tool_use"}
                    or str(block.get("type", "")).endswith("_tool_use")
                )
                for block in content
            )
            if record.get("isApiErrorMessage") is True and not has_tool_call:
                turn_finished_assistant = False
                inferred_status = "unknown"
                transcript_failure_code = _claude_api_error_code(record, message)
            elif message.get("stop_reason") in {"end_turn", "stop_sequence"} and not has_tool_call:
                turn_finished_assistant = True
                transcript_failure_code = ""
            else:
                turn_finished_assistant = False
                inferred_status = "unknown"
                transcript_failure_code = ""
        elif turn_finished_assistant and (
            kind == "last-prompt" or (kind == "system" and record.get("subtype") == "stop_hook_summary")
        ):
            inferred_status = "idle"
            transcript_failure_code = ""
        if kind == "user" and stamp and isinstance(message, dict) and not any(
            record.get(flag) for flag in ("isMeta", "isCompactSummary", "isVisibleInTranscriptOnly", "toolUseResult")
        ):
            content = message.get("content")
            is_prompt = isinstance(content, str) or (isinstance(content, list) and any(
                isinstance(block, dict) and block.get("type") in {"text", "image"} for block in content
            ) and not any(isinstance(block, dict) and block.get("type") == "tool_result" for block in content))
            if is_prompt and (latest_prompt is None or stamp >= latest_prompt):
                latest_prompt = stamp
                latest_prompt_id = _text(record.get("promptId") or record.get("prompt_id"), 160)
    updated = latest or datetime.fromtimestamp(path.stat().st_mtime, timezone.utc)
    # assistant.stop_reason=end_turn alone can precede later tool work / hook blocking;
    # only post-turn stop_hook_summary / last-prompt markers establish idle without hooks.
    proj_id = project_id_for_cwd(raw_cwd)
    task = _task("claude", session, title, inferred_status, updated, project, project_id=proj_id)
    if proj_id and raw_cwd:
        _record_workspace(workspace_sink, proj_id, raw_cwd, "claude", task["updated_at"])
    _add_final_preview(task, tail, "claude", include_output)
    return task, {
        "prompt_at": latest_prompt, "prompt_id": latest_prompt_id,
        "transcript_failure_code": transcript_failure_code,
        # This stays inside the collection call; raw evidence is never added to
        # the task snapshot. A failing current hook is required before use.
        "error_final": _current_turn_final(tail, "claude") if include_output else None,
    }


def _find_claude_session_file(projects_base: Path, session_id: str) -> Path | None:
    """Locate <projects>/<dir>/<session_id>.jsonl without directory-wide full scans."""
    if not session_id or "/" in session_id or "\\" in session_id or not projects_base.is_dir():
        return None
    reparse = getattr(stat, "FILE_ATTRIBUTE_REPARSE_POINT", 0x400)
    target_name = f"{session_id}.jsonl"
    try:
        base_info = projects_base.lstat()
        if not stat.S_ISDIR(base_info.st_mode) or getattr(base_info, "st_file_attributes", 0) & reparse:
            return None
        with os.scandir(projects_base) as entries:
            for idx, entry in enumerate(entries):
                if idx >= 512:
                    break
                try:
                    if entry.is_symlink() or not entry.is_dir(follow_symlinks=False):
                        continue
                    dinfo = entry.stat(follow_symlinks=False)
                    if getattr(dinfo, "st_file_attributes", 0) & reparse:
                        continue
                    candidate = Path(entry.path) / target_name
                    cinfo = candidate.lstat()
                    if stat.S_ISREG(cinfo.st_mode) and not (getattr(cinfo, "st_file_attributes", 0) & reparse):
                        return candidate
                except OSError:
                    continue
    except OSError:
        return None
    return None


def parse_claude_session(path: Path, *, include_output: bool = False) -> dict | None:
    return _claude_session(path, include_output=include_output)[0]


def _add_final_preview(task: dict, records: list[dict], tool: str, include_output: bool):
    # Import lazily so the final-output module may reuse our bounded log reader.
    from .task_results import extract_final
    final = extract_final(records, tool) if include_output else None
    task["output"] = final["text"][:OUTPUT_CHAR_LIMIT] if final else ""
    task["final_result_id"] = final["result_id"] if final else ""
    task["final_result_at"] = final["completed_at"] if final else ""


def _current_turn_final(records: list[dict], tool: str) -> dict | None:
    """Require the current turn's boundary and final within the existing window.

    The normal preview deliberately retains old answers. Error explanations
    must not interpret that old answer after a later turn has failed. If a
    boundary was cut out of the bounded window, report no diagnostic evidence.
    """
    from .task_results import extract_final
    start = None
    for index, record in enumerate(records):
        if record.get("isSidechain") or record.get("isMeta") or record.get("isCompactSummary"):
            continue
        if tool == "codex":
            payload = record.get("payload")
            if not isinstance(payload, dict):
                continue
            boundary = (record.get("type") == "event_msg" and payload.get("type") in {
                "task_started", "turn_started", "user_message"}) or (
                record.get("type") == "response_item" and payload.get("type") == "message"
                and payload.get("role") == "user")
        else:
            message = record.get("message")
            content = message.get("content") if isinstance(message, dict) else None
            boundary = record.get("type") == "user" and not record.get("toolUseResult") and (
                isinstance(content, str) or isinstance(content, list) and any(
                    isinstance(block, dict) and block.get("type") in {"text", "image"} for block in content)
                and not any(isinstance(block, dict) and block.get("type") == "tool_result" for block in content))
        if boundary:
            start = index
        elif tool == "codex" and record.get("type") == "event_msg" and payload.get("type") in {"task_complete", "turn_complete"} and not (payload.get("error") or payload.get("status") == "failed"):
            # A later failure with no new boundary cannot be attributed to a
            # successful turn's retained final answer.
            start = None
    if start is None:
        return None
    started_at = _timestamp(records[start].get("timestamp"))
    final = extract_final(records[start:], tool)
    # Ordered records can still contain delayed writes with an older timestamp.
    return final if started_at and final and _timestamp(final["completed_at"]) >= started_at else None


def _hook_tasks(limit: int, now: datetime) -> list[dict]:
    base = state_directory() / "claude-hooks"
    if not base.is_dir():
        return []
    directories = []
    try:
        for path in base.iterdir():
            if path.is_dir() and not path.is_symlink():
                directories.append((path.stat().st_mtime, str(path), path))
            if len(directories) >= MAX_DISCOVERED_FILES:
                break
    except OSError:
        return []
    tasks = []
    for _, _, directory in sorted(directories, reverse=True)[:limit]:
        try:
            files = sorted(directory.glob("state-*.json"), reverse=True)[:4]
            records = []
            for path in files:
                if path.is_symlink():
                    continue
                with path.open("rb") as handle:
                    data = json.loads(handle.read(4096))
                if not isinstance(data, dict) or data.get("schema") not in {1, 2}:
                    continue
                records.append(data)
            # An async Stop handler from the preceding prompt can start late.
            # Current prompt/tool lifecycle evidence takes precedence when IDs
            # conflict, even after UserPromptSubmit leaves the bounded window.
            activity_events = {"UserPromptSubmit", "PreToolUse", "PostToolUse", "PostToolUseFailure",
                               "PermissionRequest", "Elicitation", "ElicitationResult"}
            active_prompt = next((_text(record.get("prompt_id"), 160) for record in records
                                  if record.get("event") in activity_events and record.get("prompt_id")), "")
            for data in records:
                session = _text(data.get("session_id"), 160)
                status = data.get("status")
                stamp = _timestamp(data.get("updated_at"))
                if not session or status not in STATUS_PREVIEWS or stamp is None:
                    continue
                if data.get("event") in {"Stop", "StopFailure", "Notification"}:
                    prompt_id = _text(data.get("prompt_id"), 160)
                    if active_prompt and prompt_id and prompt_id != active_prompt:
                        continue
                if data.get("event") == "Stop":
                    # Older snapshots discarded the background registry. Do
                    # not preserve their unsupported claim of completion.
                    from .claude_hook import stop_state
                    def count(key):
                        value = data.get(key) if data.get("schema") == 2 else None
                        return value if type(value) is int and 0 <= value <= 4096 else None
                    status = stop_state(count("background_count"), count("scheduled_count"))
                elif data.get("event") == "Notification" and status == "completed":
                    # Legacy idle notifications do not prove background tasks
                    # have finished and must not replace a real lifecycle event.
                    continue
                if status in {"running", "waiting"} and ((now - stamp).total_seconds() > STALE_SECONDS
                                                        or (stamp - now).total_seconds() > 60):
                    status = "unknown"
                task = _task("claude", session, "", status, stamp,
                             project_name(data.get("project")), source="hook")
                if data.get("event") == "StopFailure" and status == "error":
                    from .failure_reasons import normalize_failure_code
                    task["failure_code"] = normalize_failure_code(data.get("failure_code"))
                task["_prompt_id"] = _text(data.get("prompt_id"), 160)
                tasks.append(task)
                break
        except (OSError, ValueError, TypeError, RecursionError):
            continue
    return tasks


def _published_tasks(tasks, limit, extra_codex=()):
    # Apply the provider reserve only after parsing and deduplication. It
    # cannot increase how many files are read or change lifecycle evidence.
    ordered = sorted(tasks.values(), key=lambda task: task["updated_at"], reverse=True)
    providers = ("codex", "claude")
    if any(task["tool"] == "antigravity" for task in ordered):
        providers += ("antigravity",)
    reserve = min(limit // len(providers), PUBLISHED_TASKS_PER_TOOL_RESERVE)
    if not reserve or len(ordered) <= limit:
        return ordered[:limit]
    remaining = dict.fromkeys(providers, reserve)
    selected = set()
    # Preserve live rows in the original recency cutoff. The parser, not this
    # ranking policy, is responsible for deciding whether those states are fresh.
    prior_cutoff = [task for task in ordered if task["id"] not in extra_codex][:limit]
    for task in prior_cutoff:
        if task["status"] in {"running", "waiting"}:
            selected.add(task["id"])
            tool = task["tool"]
            if remaining.get(tool, 0):
                remaining[tool] -= 1
    for task in ordered:
        if len(selected) == limit:
            break
        tool = task["tool"]
        if task["id"] not in selected and remaining.get(tool, 0):
            selected.add(task["id"])
            remaining[tool] -= 1
    for task in ordered:
        if len(selected) == limit:
            break
        selected.add(task["id"])
    return [task for task in ordered if task["id"] in selected]


def collect_snapshot(codex_home=None, claude_home=None, include_output=False, limit=50, *,
                     codex_growth: CodexGrowthTracker | None = None, codex_primary_backfill=False,
                     antigravity_home=None, include_runtime: bool = False,
                     public_url: str | None = None) -> dict:
    """Collect the existing recent candidates within one compressed-work budget."""
    from .compressed_logs import collection_budget
    with collection_budget():
        return _collect_snapshot(codex_home, claude_home, include_output=include_output, limit=limit,
                                 codex_growth=codex_growth, codex_primary_backfill=codex_primary_backfill,
                                 antigravity_home=antigravity_home, include_runtime=include_runtime,
                                 public_url=public_url)


def _collect_snapshot(codex_home=None, claude_home=None, include_output=False, limit=50, *,
                      codex_growth: CodexGrowthTracker | None = None, codex_primary_backfill=False,
                      antigravity_home=None, include_runtime: bool = False,
                      public_url: str | None = None) -> dict:
    """Return a serializable read-only snapshot; ``limit`` caps total tasks at 50.

    Each tool normally examines at most ``limit`` recent logs. Optional local
    Codex backfill checks up to 32 extra plain heads and reuses up to 16 window
    slots freed by confirmed plain subagents. Compressed candidates stay fixed.
    Codex plain/compressed siblings share one candidate (plain takes priority).
    Compressed reads also have fixed input, decoded-work and decoder limits.
    Claude hook state lives in this app's state directory, never in Claude's.
    Default output is empty; titles and project basenames remain visible.
    """
    limit = min(MAX_SESSION_FILES, max(0, int(limit)))
    use_antigravity = antigravity_home is not None or codex_home is None and claude_home is None
    codex_home = Path(codex_home).expanduser() if codex_home is not None else Path(os.environ.get("CODEX_HOME", str(Path.home() / ".codex")))
    claude_home = Path(claude_home).expanduser() if claude_home is not None else Path(os.environ.get("CLAUDE_CONFIG_DIR", str(Path.home() / ".claude")))
    now = utc_now()
    tasks: dict[str, dict] = {}
    task_paths: dict[str, Path] = {}
    extra_codex: set[str] = set()
    claude_prompts: dict[str, dict] = {}
    workspace_sink: dict = {}
    sink_token = _ACTIVE_WORKSPACE_SINK.set(workspace_sink)
    sources = []
    try:
        for tool, home in (("codex", codex_home), ("claude", claude_home)):
            base = home / ("sessions" if tool == "codex" else "projects")
            backup = [] if tool == "codex" and codex_primary_backfill else None
            discovery = {"_codex_backup": backup} if backup is not None else {}
            if codex_growth is not None:
                discovery["codex_growth"] = codex_growth
            files, count, capped = _recent_files(base, limit, claude=tool == "claude", **discovery)
            titles = _codex_titles(home) if tool == "codex" and limit else {}
            unreadable = 0
            diagnostics: dict[str, int] = {}
            vacated = 0
            for path in files:
                try:
                    if tool == "codex":
                        gate = {"_candidate": "ordinary"} if backup and path.name.endswith(".jsonl") else {}
                        task = parse_codex_session(path, titles=titles, include_output=include_output, now=now,
                                                   diagnostics=diagnostics, **gate)
                    else:
                        task, prompt = _claude_session(path, include_output=include_output)
                        if task:
                            claude_prompts[task["id"]] = prompt
                    if task and (task["id"] not in tasks or tasks[task["id"]]["updated_at"] < task["updated_at"]):
                        tasks[task["id"]] = task
                        task_paths[task["id"]] = path
                except _CodexCandidateSkipped as exc:
                    if exc.subagent:
                        vacated += 1
                except (OSError, ValueError, TypeError, RecursionError):
                    unreadable += 1
            # Only a confirmed plain subagent vacates a full-read slot. Extra
            # compressed files cannot enter this lane or spend its shared budget.
            remaining = min(vacated, CODEX_PRIMARY_BACKFILL_SLOTS)
            for path in backup or ():
                if not remaining:
                    break
                try:
                    identity = _plain_codex_identity(path, base)
                    if identity is None:
                        continue
                    task = parse_codex_session(path, titles=titles, include_output=include_output, now=now,
                                               diagnostics=diagnostics, _candidate="primary", _expected=identity)
                except _CodexCandidateSkipped:
                    continue  # This candidate's tail has not been opened.
                except (OSError, ValueError, TypeError, RecursionError):
                    remaining -= 1
                    unreadable += 1
                    continue
                remaining -= 1
                if task is not None and task["id"] not in tasks:
                    tasks[task["id"]] = task
                    task_paths[task["id"]] = path
                    extra_codex.add(task["id"])
            detail = f"发现 {count} 个日志；常规解析最近 {len(files)} 个，每个最多 256 KB。"
            if tool == "claude":
                detail += "普通日志不能确认当前运行状态；启用可选状态 hooks 后可补充。"
            else:
                detail += "仅依据明确生命周期事件；子代理不单列。"
                if backup is not None:
                    detail += f" 已从有限回填中识别 {len(extra_codex)} 个主会话。"
                detail += "近期窗口截断且状态未知时扩大到 1 MiB；普通日志单轮读取上限为 1.25 MiB。"
                detail += "支持 .jsonl.zst，同名普通日志优先；超出读取或耗时限制时，保留可识别的主任务为状态未知。"
                incomplete = diagnostics.get("compressed_incomplete", 0)
                if incomplete:
                    detail += f" {incomplete} 个压缩日志未能完整读取；可识别的主任务保留为状态未知。"
            if capped:
                detail += "目录枚举达到上限，可能未覆盖全部会话。"
            if unreadable:
                detail += f" {unreadable} 个日志暂时不可读。"
            sources.append({"tool": tool, "available": base.is_dir(), "mode": "local_log", "detail": detail})
        hooks = _hook_tasks(limit, now) if limit else []
        extra_hook_lookups = 0
        for hook in hooks:
            from .failure_reasons import runtime_analysis
            if include_output and hook["status"] == "error":
                hook["error_analysis"] = runtime_analysis(hook.get("failure_code"))
            else:
                hook["failure_code"] = ""
            hook_prompt = hook.pop("_prompt_id", "")
            existing = tasks.get(hook["id"])
            prompt = claude_prompts.get(hook["id"], {})
            if existing is None and hook["status"] == "error" and extra_hook_lookups < 6:
                sid = hook["id"].removeprefix("claude:")
                found_path = _find_claude_session_file(claude_home / "projects", sid)
                if found_path is not None:
                    extra_hook_lookups += 1
                    try:
                        existing, prompt = _claude_session(found_path, include_output=include_output)
                    except (OSError, ValueError, TypeError, RecursionError):
                        existing, prompt = None, {}
            if existing:
                prompt_time = prompt.get("prompt_at")
                hook_time = _timestamp(hook["updated_at"])
                same_prompt = bool(hook_prompt and hook_prompt == prompt.get("prompt_id"))
                if hook_prompt and prompt.get("prompt_id") and not same_prompt:
                    if hook["status"] not in {"running", "waiting"} or not prompt_time or not hook_time or prompt_time >= hook_time:
                        continue
                # New prompts invalidate missed hooks; late writes within the same
                # prompt and unrelated metadata must not erase authoritative state.
                if not same_prompt and prompt_time and hook_time and prompt_time > hook_time:
                    continue
                existing_time = _timestamp(existing.get("updated_at"))
                if (hook["status"] == "error" and existing["status"] == "idle"
                        and existing_time and hook_time and (existing_time - hook_time).total_seconds() > 2):
                    continue
                hook["title"] = existing["title"]
                hook["output"] = existing["output"]
                hook["final_result_id"] = existing.get("final_result_id", "")
                hook["final_result_at"] = existing.get("final_result_at", "")
                hook["project"] = existing["project"] or hook["project"]
                hook["project_id"] = existing.get("project_id", "") or hook.get("project_id", "")
                refined_code = prompt.get("transcript_failure_code", "")
                if (include_output and hook["status"] == "error" and refined_code
                        and (not hook["failure_code"] or hook["failure_code"] in {"invalid_request", "rate_limit"})):
                    hook["failure_code"] = refined_code
                    hook["error_analysis"] = runtime_analysis(refined_code)
                final = prompt.get("error_final")
                # Match the existing final identity as well as a fresh prompt. A
                # A hook-only failure may have a fixed runtime error enum; without
                # it, do not invent an explanation from unrelated old output.
                if include_output and hook["status"] == "error" and hook["error_analysis"] is None and prompt_time and final and final["result_id"] == hook["final_result_id"]:
                    from .error_analysis import analyze_final_text
                    hook["error_analysis"] = analyze_final_text(hook["output"])
            tasks[hook["id"]] = hook
        if hooks:
            sources[1]["mode"] = "local_log+hook"
            sources[1]["available"] = True
            sources[1]["detail"] += f" 已读到 {len(hooks)} 个会话的本地 hook 状态；超过 5 分钟无活动的运行/等待状态会转为未知。"
        if use_antigravity:
            from .antigravity import scan_antigravity
            antigravity = scan_antigravity(base=antigravity_home, limit=limit)
            if antigravity is not None:
                tasks.update((task["id"], task) for task in antigravity)
                sources.append({"tool": "antigravity", "available": True, "mode": "local_log",
                                "detail": f"已读取 {len(antigravity)} 个 Antigravity 会话；已登录官方 agy CLI 时支持手机续接与单次审批。"})
    finally:
        _ACTIVE_WORKSPACE_SINK.reset(sink_token)
    published = _published_tasks(tasks, limit, extra_codex)
    if include_output:
        from .antigravity import read_antigravity_result
        from .task_results import cached_extended_final
        # Bound the extra work on every heartbeat. Older local results are
        # still readable on demand without a prior discovery pass.
        desktop_results = [task for task in published
                           if task["tool"] == "antigravity" and task["status"] == "idle"][:24]
        if desktop_results:
            from .antigravity import _live_conversations
            ag_live = _live_conversations(antigravity_home)
            for task in desktop_results:
                final = read_antigravity_result(task["id"].removeprefix("antigravity:"),
                                                base=antigravity_home, _live=ag_live)
                if final:
                    task.update(final_result_id=final["result_id"], final_result_at=final["completed_at"])
        deep_candidates = [task for task in published
                           if task["tool"] in {"claude", "codex"} and not task.get("final_result_id")
                           and task["id"] in task_paths][:24]
        for task in deep_candidates:
            tpath = task_paths[task["id"]]
            try:
                if tpath.stat().st_size <= MAX_LOG_BYTES:
                    continue
            except OSError:
                continue
            final = cached_extended_final(tpath, task["tool"])
            if final:
                task.update(output=final["text"][:OUTPUT_CHAR_LIMIT],
                            final_result_id=final["result_id"],
                            final_result_at=final["completed_at"])
    projects, projects_by_path = _finalize_projects(workspace_sink)
    result = {
        "tasks": published,
        "sources": sources,
        "projects": projects,
        "collected_at": _iso(utc_now()),
    }
    if include_runtime:
        from .dev_previews import discover_dev_ports, discover_preview_hosts
        result["dev_ports"] = discover_dev_ports(projects_by_path)
        result["preview_hosts"] = discover_preview_hosts(public_url=public_url)
    return result
