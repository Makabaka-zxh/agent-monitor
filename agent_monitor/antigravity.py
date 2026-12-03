"""Read-only adapter for the Antigravity App index and opt-in final text.

The index path never queries previews, search, or protobuf blobs. Only an
explicit result request opens the one corresponding text transcript.
"""

from __future__ import annotations

import hashlib
import json
import os
import re
import sqlite3
import ssl
import stat
import threading
import time
import unicodedata
import urllib.request
from contextlib import closing
from datetime import datetime, timedelta
from pathlib import Path, PurePosixPath
from urllib.parse import unquote, urlsplit
from uuid import UUID

_MAX_TASKS = 100
_MAX_DB_BYTES = 96 * 1024 * 1024
_MAX_SIDE_BYTES = 64 * 1024 * 1024
_MAX_WORKSPACE_CHARS = 8192
_RESULT_FAST_TAIL = 64 * 1024
_MAX_RESULT_READ_BYTES = 2 * 1024 * 1024
_FULL_RESULT_TAILS = (256 * 1024, 2 * 1024 * 1024, 16 * 1024 * 1024)
_READ_TIMEOUT = 0.5
_LIVE_CONVERSATIONS_TTL = 4.0
_LIVE_CACHE_LOCK = threading.Lock()
_LIVE_CACHE: tuple[float, dict[str, dict] | None] = (-1.0, None)
_MAX_GEN_METADATA_BLOB = 256 * 1024
_MAX_GEN_METADATA_ROWS = 20_000
_SCHEMA = "conversation_summaries"
_FIELDS = frozenset({
    "conversation_id", "title", "last_modified_time", "workspace_uris", "status",
    "source", "parent_conversation_id", "nesting_depth", "not_fully_idle", "killed",
    "step_count", "last_user_input_step_index",
})
_LOCAL_SOURCES = frozenset({
    "", "TRAJECTORY_SOURCE_CASCADE_CLIENT", "TRAJECTORY_SOURCE_INTERACTIVE_CASCADE",
    "TRAJECTORY_SOURCE_CLI", "TRAJECTORY_SOURCE_VISUAL_STUDIO", "TRAJECTORY_SOURCE_VSCODE",
})
_SELECT = """
    SELECT substr(conversation_id, 1, 37), substr(title, 1, 360),
           substr(last_modified_time, 1, 80), substr(workspace_uris, 1, 8193),
           substr(status, 1, 80), substr(source, 1, 80), not_fully_idle, killed
    FROM main.conversation_summaries
    WHERE parent_conversation_id = '' AND nesting_depth = 0
    ORDER BY last_modified_time DESC
    LIMIT ?
"""
_SELECT_RESULT = """
    SELECT substr(last_modified_time, 1, 80), substr(status, 1, 80), substr(source, 1, 80),
           not_fully_idle, killed, step_count, last_user_input_step_index
    FROM main.conversation_summaries
    WHERE conversation_id = ? AND parent_conversation_id = '' AND nesting_depth = 0
    LIMIT 2
"""
_SELECT_SESSION = """
    SELECT substr(workspace_uris, 1, 8193), substr(source, 1, 80), killed
    FROM main.conversation_summaries
    WHERE conversation_id = ? AND parent_conversation_id = '' AND nesting_depth = 0
    LIMIT 2
"""
_TEXT_STEP_FIELDS = frozenset({
    "step_index", "source", "type", "status", "created_at", "content", "thinking", "tool_calls",
    "input_tokens", "cache_read_tokens", "output_tokens", "truncated_fields", "model",
})


def _file(path: Path, *, missing=False, size_limit=_MAX_DB_BYTES) -> os.stat_result | None:
    try:
        info = path.lstat()
    except FileNotFoundError:
        if missing:
            return None
        raise
    if (not stat.S_ISREG(info.st_mode) or info.st_nlink != 1
            or getattr(info, "st_file_attributes", 0) & 0x400 or info.st_size > size_limit):
        raise ValueError("unsupported local Antigravity file")
    return info


def _plain_directory(directory: Path) -> Path:
    if ".." in directory.parts:
        raise ValueError("invalid local Antigravity directory")
    directory = directory.absolute()
    if directory.anchor.startswith(("\\\\", "//")):
        raise ValueError("network Antigravity directory")
    for piece in (*reversed(directory.parents), directory):
        info = piece.lstat()
        if not stat.S_ISDIR(info.st_mode) or getattr(info, "st_file_attributes", 0) & 0x400:
            raise ValueError("linked Antigravity directory")
    return directory


def _base(base: Path | str | None) -> Path:
    return Path(base).expanduser() if base is not None else Path.home() / ".gemini" / "antigravity"


def _stamp(info: os.stat_result) -> tuple[int, int, int, int]:
    return info.st_dev, info.st_ino, info.st_size, info.st_mtime_ns


def _side(path: Path, suffix: str) -> os.stat_result | None:
    return _file(path.with_name(path.name + suffix), missing=True, size_limit=_MAX_SIDE_BYTES)


def _allow_index_columns(action, first, second, database, _origin):
    if action == sqlite3.SQLITE_SELECT:
        return sqlite3.SQLITE_OK
    if action == sqlite3.SQLITE_READ and database == "main" and first == _SCHEMA and second in _FIELDS:
        return sqlite3.SQLITE_OK
    if action == sqlite3.SQLITE_FUNCTION and second == "substr":
        return sqlite3.SQLITE_OK
    return sqlite3.SQLITE_DENY


def _read(base, limit: int, *, session_id: str | None = None, query: str | None = None) -> list[tuple]:
    path = _plain_directory(_base(base)) / "conversation_summaries.db"
    first = _file(path)
    with path.open("rb") as file:
        if not os.path.samestat(first, os.fstat(file.fileno())):
            raise ValueError("Antigravity index path changed")
        header = file.read(20)
    if header[:16] != b"SQLite format 3\0" or header[18:20] not in (b"\1\1", b"\2\2"):
        raise ValueError("unexpected Antigravity index header")
    wal, shm, journal = (_side(path, suffix) for suffix in ("-wal", "-shm", "-journal"))
    # Calling SQLite in read-only mode may still create WAL sidecars if one is
    # missing. For a WAL database with neither file, use its checkpointed copy
    # in place, and invalidate the scan if a writer appeared meanwhile.
    if (wal is None) != (shm is None) or journal is not None or (wal is not None and header[18] != 2):
        raise ValueError("unsupported Antigravity index sidecars")
    checkpointed = wal is None and header[18] == 2
    uri = path.as_uri() + "?mode=ro" + ("&immutable=1" if checkpointed else "")
    deadline = time.monotonic() + _READ_TIMEOUT
    with closing(sqlite3.connect(uri, uri=True, timeout=_READ_TIMEOUT)) as connection:
        connection.set_progress_handler(lambda: int(time.monotonic() >= deadline), 256)
        connection.execute("PRAGMA query_only=ON")
        connection.execute("PRAGMA trusted_schema=OFF")
        connection.execute("PRAGMA temp_store=MEMORY")
        # SQLite distinguishes ordinary tables from views and virtual tables.
        table = connection.execute("SELECT type FROM pragma_table_list(?) WHERE schema = 'main' AND name = ?",
                                   (_SCHEMA, _SCHEMA)).fetchone()
        if table != ("table",):
            raise ValueError("unexpected Antigravity index schema")
        connection.set_authorizer(_allow_index_columns)
        rows = connection.execute(_SELECT, (limit,)).fetchall() if session_id is None else (
            connection.execute(query or _SELECT_RESULT, (session_id,)).fetchall())
    after = _file(path)
    if not os.path.samestat(first, after):
        raise ValueError("Antigravity index replaced during scan")
    if checkpointed and (_side(path, "-wal") is not None or _side(path, "-shm") is not None
                         or _stamp(first) != _stamp(after)):
        raise ValueError("checkpointed Antigravity index changed during scan")
    return rows


def _display(value, cap: int) -> str:
    if not isinstance(value, str):
        return ""
    visible = "".join(" " if c.isspace() or unicodedata.category(c).startswith("C") else c for c in value)
    return " ".join(visible.split())[:cap]


def _single_workspace_posix(uri: str) -> PurePosixPath | None:
    if not isinstance(uri, str) or not uri.startswith("file:///") or any(ord(ch) < 32 for ch in uri):
        return None
    parts = urlsplit(uri)
    if parts.netloc or parts.query or parts.fragment or re.search(r"%(?:2f|5c)", parts.path, re.IGNORECASE):
        return None
    decoded = unquote(parts.path, errors="strict")
    if decoded.startswith("//") or "\\" in decoded or any(ord(ch) < 32 for ch in decoded):
        return None
    path = PurePosixPath(decoded)
    if ".." in path.parts or (len(path.parts) == 2 and re.fullmatch(r"[a-zA-Z]:", path.name)):
        return None
    return path


def _workspace_posix(raw) -> PurePosixPath | None:
    if not isinstance(raw, str) or len(raw) > _MAX_WORKSPACE_CHARS:
        return None
    try:
        values = json.loads(raw)
        if not isinstance(values, list) or not (1 <= len(values) <= 32):
            return None
        # Validate every local file:/// URI in multi-folder workspaces; remote URI
        # hosts, query data, decoded separators and ambiguous relative paths fail closed.
        parsed: list[PurePosixPath] = []
        for item in values:
            path = _single_workspace_posix(item)
            if path is None:
                return None
            parsed.append(path)
        return parsed[0]
    except (ValueError, UnicodeError, RecursionError):
        return None


def _fetch_live_conversations() -> dict[str, dict]:
    """Query local Antigravity 2.36+ ConversationService for live AGY Hub metadata."""
    try:
        from .antigravity_quota import _NoRedirect, discover_local_language_servers
        servers = discover_local_language_servers()
    except Exception:
        return {}
    if not servers:
        return {}
    tls = ssl.create_default_context()
    tls.check_hostname = False
    tls.verify_mode = ssl.CERT_NONE
    https_opener = urllib.request.build_opener(_NoRedirect(), urllib.request.HTTPSHandler(context=tls))
    http_opener = urllib.request.build_opener(_NoRedirect())
    payload = b'{"pageSize":100,"includeArchived":false}'
    for _pid, csrf, ports in servers[:4]:
        headers = {
            "Content-Type": "application/json",
            "Accept": "application/json",
            "Connect-Protocol-Version": "1",
            "X-Codeium-Csrf-Token": csrf,
            "x-antigravity-csrf-token": csrf,
        }
        # ConversationService is typically served on the HTTP daemon port (tail of ordered ports).
        for port in (*reversed(ports[:8]),):
            if not (0 < port <= 65535):
                continue
            for scheme, opener in (("http", http_opener), ("https", https_opener)):
                url = f"{scheme}://127.0.0.1:{port}/product.v1.ConversationService/ListConversations"
                req = urllib.request.Request(url, data=payload, headers=headers, method="POST")
                try:
                    with opener.open(req, timeout=0.45) as resp:
                        if resp.status != 200:
                            continue
                        raw = json.loads(resp.read(1024 * 1024))
                except Exception:
                    continue
                convs = raw.get("conversations") if isinstance(raw, dict) else None
                if not isinstance(convs, list):
                    continue
                mapped: dict[str, dict] = {}
                for item in convs[:200]:
                    if not isinstance(item, dict):
                        continue
                    cid = item.get("id")
                    if not isinstance(cid, str) or len(cid) != 36:
                        continue
                    try:
                        if str(UUID(cid)) != cid:
                            continue
                    except ValueError:
                        continue
                    st = item.get("state") if isinstance(item.get("state"), dict) else {}
                    ann = item.get("annotations") if isinstance(item.get("annotations"), dict) else {}
                    meta = item.get("metadata") if isinstance(item.get("metadata"), dict) else {}
                    title = ann.get("title") if isinstance(ann.get("title"), str) and ann.get("title") else (
                        st.get("summary") if isinstance(st.get("summary"), str) else ""
                    )
                    mapped[cid] = {
                        "run_state": st.get("runState") if isinstance(st.get("runState"), str) else "",
                        "update_time": st.get("updateTime") if isinstance(st.get("updateTime"), str) else "",
                        "title": title[:360],
                        "project_id": meta.get("projectId") if isinstance(meta.get("projectId"), str) else "",
                    }
                return mapped
    return {}


def _is_default_base(base: Path | str | None) -> bool:
    if base is None:
        return True
    try:
        target = os.path.normcase(os.path.abspath(str(Path(base).expanduser())))
        default = os.path.normcase(os.path.abspath(str(Path.home() / ".gemini" / "antigravity")))
        return target == default
    except OSError:
        return False


def _live_conversations(base: Path | str | None) -> dict[str, dict]:
    if not _is_default_base(base):
        return {}
    global _LIVE_CACHE
    now_mono = time.monotonic()
    with _LIVE_CACHE_LOCK:
        cached_at, cached = _LIVE_CACHE
        if cached is not None and 0 <= now_mono - cached_at < _LIVE_CONVERSATIONS_TTL:
            return cached
    fresh = _fetch_live_conversations()
    with _LIVE_CACHE_LOCK:
        _LIVE_CACHE = (time.monotonic(), fresh)
    return fresh


def _project(raw) -> str:
    path = _workspace_posix(raw)
    return _display(path.name, 80) if path is not None else ""


def resolve_antigravity_workspace(raw) -> Path | None:
    posix = _workspace_posix(raw)
    if posix is None:
        return None
    text = str(posix)
    if os.name == "nt":
        if not re.match(r"^/[a-zA-Z]:/.+", text):
            return None
        candidate = Path(text[1:])
    else:
        if not text.startswith("/") or len(posix.parts) < 2 or re.match(r"^/[a-zA-Z]:(?:/|$)", text):
            return None
        candidate = Path(text)
    if not candidate.is_absolute() or ".." in candidate.parts or candidate.anchor.startswith(("\\\\", "//")):
        return None
    return candidate


def resolve_antigravity_session(session_id: str, *, base: Path | str | None = None) -> tuple[Path, Path] | None:
    """Resolve an indexed, top-level local Antigravity trajectory and its workspace."""
    try:
        if not isinstance(session_id, str) or len(session_id) != 36 or str(UUID(session_id)) != session_id:
            return None
        root_base = _plain_directory(_base(base))
        rows = _read(base, 0, session_id=session_id, query=_SELECT_SESSION)
        live = _live_conversations(base)
        live_entry = live.get(session_id)
        cwd: Path | None = None
        is_default = _is_default_base(base)
        if len(rows) == 1:
            workspace, source, killed = rows[0]
            if source not in _LOCAL_SOURCES or type(killed) is not int or killed != 0:
                return None
            cwd = resolve_antigravity_workspace(workspace)
            if cwd is None and is_default and workspace in ("", "[]") and live_entry is not None:
                brain_fallback = root_base / "brain" / session_id
                if brain_fallback.is_dir():
                    cwd = _plain_directory(brain_fallback)
        elif len(rows) == 0 and is_default and live_entry is not None:
            brain_fallback = root_base / "brain" / session_id
            if brain_fallback.is_dir():
                cwd = _plain_directory(brain_fallback)
        else:
            return None
        if cwd is None:
            return None
        conversations = _plain_directory(root_base / "conversations")
        path = conversations / f"{session_id}.db"
        _file(path, size_limit=2**63 - 1)
        return path, cwd
    except (OSError, sqlite3.Error, ValueError, TypeError, OverflowError):
        return None


def resolve_antigravity_deliverable_roots(session_id: str, *,
                                          base: Path | str | None = None) -> tuple[Path | None, Path | None] | None:
    """Resolve verified brain and optional workspace roots for an indexed session."""
    try:
        if not isinstance(session_id, str) or len(session_id) != 36 or str(UUID(session_id)) != session_id:
            return None
        rows = _read(base, 0, session_id=session_id, query=_SELECT_SESSION)
        live = _live_conversations(base)
        workspace = "[]"
        if len(rows) == 1:
            workspace, source, killed = rows[0]
            if source not in _LOCAL_SOURCES or type(killed) is not int or killed != 0:
                return None
        elif not (len(rows) == 0 and base is None and session_id in live):
            return None
        brain_candidate = _base(base) / "brain" / session_id
        brain_dir = _plain_directory(brain_candidate) if brain_candidate.exists() else None
        cwd = resolve_antigravity_workspace(workspace)
        if cwd is not None and not cwd.is_dir():
            cwd = None
        return brain_dir, cwd
    except (OSError, sqlite3.Error, ValueError, TypeError, OverflowError):
        return None


def resolve_antigravity_transcript(
    session_id: str, *, base: Path | str | None = None, include_model: bool = True
) -> tuple[Path, Path, Path | None, str] | None:
    """Resolve verified transcript.jsonl, logs_dir, optional workspace cwd, and latest model ID."""
    try:
        if not isinstance(session_id, str) or len(session_id) != 36 or str(UUID(session_id)) != session_id:
            return None
        root_base = _plain_directory(_base(base))
        rows = _read(base, 0, session_id=session_id, query=_SELECT_SESSION)
        workspace = "[]"
        if len(rows) == 1:
            workspace, source, killed = rows[0]
            if source not in _LOCAL_SOURCES or type(killed) is not int or killed != 0:
                return None
        else:
            live = _live_conversations(base) if _is_default_base(base) else {}
            if not (len(rows) == 0 and _is_default_base(base) and session_id in live):
                return None
        logs = _plain_directory(root_base / "brain" / session_id / ".system_generated" / "logs")
        transcript = logs / "transcript.jsonl"
        _file(transcript, size_limit=2**63 - 1)
        cwd = resolve_antigravity_workspace(workspace)
        if cwd is not None and not cwd.is_dir():
            cwd = None
        model_name = ""
        if include_model:
            conv_db = root_base / "conversations" / f"{session_id}.db"
            if conv_db.exists():
                model_name = read_latest_antigravity_model(conv_db) or ""
        return transcript, logs, cwd, model_name
    except (OSError, sqlite3.Error, ValueError, TypeError, OverflowError):
        return None


def _status(native, not_idle, killed, updated, now, stale_seconds):
    if type(not_idle) is not int or not_idle not in (0, 1) or type(killed) is not int or killed != 0:
        return "unknown"
    if native == "CASCADE_RUN_STATUS_IDLE" and not_idle == 0:
        return "idle"
    if native == "CASCADE_RUN_STATUS_RUNNING" and now - updated <= timedelta(seconds=stale_seconds):
        return "running"
    # Busy/canceling and partially idle do not establish why progress stopped.
    return "unknown"


def _live_status_override(live_entry: dict | None, updated: datetime, now: datetime, stale_seconds: int) -> str | None:
    if not live_entry:
        return None
    run_state = live_entry.get("run_state")
    if run_state == "RUN_STATE_IDLE":
        return "idle"
    if run_state == "RUN_STATE_RUNNING" and now - updated <= timedelta(seconds=stale_seconds):
        return "running"
    return None


def scan_antigravity(*, base: Path | str | None = None, limit: int = 50,
                     now: datetime | None = None,
                     workspace_sink: dict | None = None) -> list[dict] | None:
    """Return bounded task metadata; None means the local index is unavailable."""
    from . import collector

    limit = max(0, min(limit, _MAX_TASKS))
    try:
        rows = _read(base, min(_MAX_TASKS * 3, max(limit * 3, 60)))
    except (OSError, sqlite3.Error, ValueError, OverflowError):
        return None
    if limit == 0:
        return []
    current = now if now is not None else collector.utc_now()
    live = _live_conversations(base)
    seen_ids: set[str] = set()
    candidates: list[tuple[datetime, dict, Path | None, str]] = []
    for raw_id, title, stamp, workspace, status, source, not_idle, killed in rows:
        if source not in _LOCAL_SOURCES or not isinstance(raw_id, str) or len(raw_id) != 36:
            continue
        try:
            identifier = str(UUID(raw_id))
        except ValueError:
            continue
        if raw_id != identifier:
            continue
        seen_ids.add(identifier)
        live_entry = live.get(identifier)
        updated = collector._timestamp(stamp)
        live_updated = collector._timestamp(live_entry.get("update_time")) if live_entry else None
        if live_updated is not None and live_updated <= current + timedelta(seconds=60):
            if updated is None or live_updated > updated:
                updated = live_updated
        if updated is None or updated > current + timedelta(seconds=60):
            continue
        resolved_status = _status(status, not_idle, killed, updated, current, collector.STALE_SECONDS)
        if type(killed) is int and killed == 0:
            override = _live_status_override(live_entry, updated, current, collector.STALE_SECONDS)
            if override is not None:
                resolved_status = override
        effective_title = (live_entry.get("title") if live_entry and live_entry.get("title") else title)
        label = _display(effective_title, 120) or f"Antigravity 会话 {identifier[:8]}"
        cwd = resolve_antigravity_workspace(workspace)
        proj_id = collector.project_id_for_cwd(cwd) if cwd is not None else ""
        task = collector._task("antigravity", identifier, label, resolved_status, updated, _project(workspace),
                               project_id=proj_id)
        candidates.append((updated, task, cwd, proj_id))
    if _is_default_base(base) and live:
        root_base = _base(base)
        for identifier, live_entry in live.items():
            if identifier in seen_ids:
                continue
            updated = collector._timestamp(live_entry.get("update_time"))
            if updated is None or updated > current + timedelta(seconds=60):
                continue
            if not (root_base / "brain" / identifier).is_dir() and not (root_base / "conversations" / f"{identifier}.db").is_file():
                continue
            resolved_status = _live_status_override(live_entry, updated, current, collector.STALE_SECONDS) or "unknown"
            label = _display(live_entry.get("title"), 120) or f"Antigravity 会话 {identifier[:8]}"
            task = collector._task("antigravity", identifier, label, resolved_status, updated, "", project_id="")
            candidates.append((updated, task, None, ""))
    candidates.sort(key=lambda item: item[0], reverse=True)
    tasks = []
    for _updated, task, cwd, proj_id in candidates[:limit]:
        if cwd is not None and proj_id:
            collector._record_workspace(workspace_sink, proj_id, cwd, "antigravity", task["updated_at"])
        tasks.append(task)
    return tasks


def antigravity_available(*, base: Path | str | None = None) -> bool:
    return scan_antigravity(base=base, limit=0) is not None


def _pb_varint(buf: bytes, pos: int, end: int) -> tuple[int | None, int]:
    val = shift = 0
    while pos < end and shift < 70:
        byte = buf[pos]
        pos += 1
        val |= (byte & 0x7F) << shift
        if not (byte & 0x80):
            return val, pos
        shift += 7
    return None, end


def _pb_fields(buf: bytes, pos: int = 0, end: int | None = None):
    if end is None:
        end = len(buf)
    while pos < end:
        tag, pos = _pb_varint(buf, pos, end)
        if tag is None or tag == 0:
            break
        field_no, wire = tag >> 3, tag & 7
        if wire == 0:
            val, pos = _pb_varint(buf, pos, end)
            if val is None:
                break
            yield field_no, wire, val
        elif wire == 1:
            if pos + 8 > end:
                break
            pos += 8
        elif wire == 2:
            length, pos = _pb_varint(buf, pos, end)
            if length is None or pos + length > end:
                break
            yield field_no, wire, (pos, pos + length)
            pos += length
        elif wire == 5:
            if pos + 4 > end:
                break
            pos += 4
        else:
            break


def parse_antigravity_gen_metadata_blob(blob: bytes) -> tuple[list[int], str | None]:
    """Extract (step_indices, model_id) from a GeneratorMetadata protobuf blob."""
    if not isinstance(blob, (bytes, bytearray, memoryview)) or not 0 < len(blob) <= _MAX_GEN_METADATA_BLOB:
        return [], None
    raw = bytes(blob)
    steps: list[int] = []
    model: str | None = None
    for field_no, wire, val in _pb_fields(raw):
        if field_no == 2:
            if wire == 0 and 0 <= val <= 10_000_000:
                steps.append(val)
            elif wire == 2:
                p, e = val
                while p < e and len(steps) < 512:
                    sv, p = _pb_varint(raw, p, e)
                    if sv is None:
                        break
                    if 0 <= sv <= 10_000_000:
                        steps.append(sv)
        elif field_no == 1 and wire == 2:
            p, e = val
            for sub_no, sub_wire, sub_val in _pb_fields(raw, p, e):
                if sub_no == 19 and sub_wire == 2:
                    sp, se = sub_val
                    if 0 < se - sp <= 96:
                        try:
                            decoded = raw[sp:se].decode("utf-8", errors="strict")
                            if decoded and not any(ord(c) < 32 for c in decoded):
                                model = decoded
                        except UnicodeDecodeError:
                            pass
    return steps, model


def _allow_gen_metadata_columns(action, first, second, database, _origin):
    if action == sqlite3.SQLITE_SELECT:
        return sqlite3.SQLITE_OK
    if action == sqlite3.SQLITE_READ and database == "main" and first == "gen_metadata" and second in {"idx", "data"}:
        return sqlite3.SQLITE_OK
    if action == sqlite3.SQLITE_FUNCTION and second == "length":
        return sqlite3.SQLITE_OK
    return sqlite3.SQLITE_DENY


def _read_gen_metadata_rows(conv_db: Path, *, latest_only: bool) -> list[tuple]:
    first = _file(conv_db, size_limit=2**63 - 1)
    with conv_db.open("rb") as handle:
        if not os.path.samestat(first, os.fstat(handle.fileno())):
            return []
        header = handle.read(20)
    if header[:16] != b"SQLite format 3\0" or header[18:20] not in (b"\1\1", b"\2\2"):
        return []
    wal, shm, journal = (_side(conv_db, suffix) for suffix in ("-wal", "-shm", "-journal"))
    if (wal is None) != (shm is None) or journal is not None or (wal is not None and header[18] != 2):
        return []
    checkpointed = wal is None and header[18] == 2
    uri = conv_db.as_uri() + "?mode=ro" + ("&immutable=1" if checkpointed else "")
    deadline = time.monotonic() + _READ_TIMEOUT
    query = (
        "SELECT data FROM main.gen_metadata WHERE length(data) <= ? ORDER BY idx DESC LIMIT 8"
        if latest_only else
        "SELECT data FROM main.gen_metadata WHERE length(data) <= ? ORDER BY idx ASC LIMIT ?"
    )
    params = (_MAX_GEN_METADATA_BLOB,) if latest_only else (_MAX_GEN_METADATA_BLOB, _MAX_GEN_METADATA_ROWS)
    with closing(sqlite3.connect(uri, uri=True, timeout=_READ_TIMEOUT)) as connection:
        connection.set_progress_handler(lambda: int(time.monotonic() >= deadline), 512)
        connection.execute("PRAGMA query_only=ON")
        connection.execute("PRAGMA trusted_schema=OFF")
        connection.execute("PRAGMA temp_store=MEMORY")
        table = connection.execute(
            "SELECT type FROM pragma_table_list('gen_metadata') WHERE schema = 'main' AND name = 'gen_metadata'"
        ).fetchone()
        if table != ("table",):
            return []
        connection.set_authorizer(_allow_gen_metadata_columns)
        return connection.execute(query, params).fetchall()


def read_antigravity_step_models(conv_db: Path) -> dict[int, str | None]:
    """Map step_index -> public model ID; conflicting retries map to None."""
    try:
        rows = _read_gen_metadata_rows(conv_db, latest_only=False)
    except (OSError, sqlite3.Error, ValueError, TypeError, OverflowError):
        return {}
    mapping: dict[int, str | None] = {}
    for (blob,) in rows:
        steps, model = parse_antigravity_gen_metadata_blob(blob)
        if not steps or not model:
            continue
        for step_idx in steps:
            if step_idx not in mapping:
                mapping[step_idx] = model
            elif mapping[step_idx] is not None and mapping[step_idx] != model:
                mapping[step_idx] = None
    return mapping


def read_latest_antigravity_model(conv_db: Path) -> str | None:
    """Return the most recent model ID recorded in gen_metadata for a conversation DB."""
    try:
        rows = _read_gen_metadata_rows(conv_db, latest_only=True)
    except (OSError, sqlite3.Error, ValueError, TypeError, OverflowError):
        return None
    for (blob,) in rows:
        _, model = parse_antigravity_gen_metadata_blob(blob)
        if model:
            return model
    return None


def _result_index(base, session_id, now, *, _live: dict[str, dict] | None = None):
    from . import collector

    rows = _read(base, 0, session_id=session_id)
    live = _live if _live is not None else _live_conversations(base)
    live_entry = live.get(session_id)
    if len(rows) == 1:
        stamp, status, source, not_idle, killed, count, user_step = rows[0]
        if source not in _LOCAL_SOURCES or type(killed) is not int or killed != 0:
            return None
        updated = collector._timestamp(stamp)
        live_updated = collector._timestamp(live_entry.get("update_time")) if live_entry else None
        has_live = False
        if live_updated is not None and live_updated <= now + timedelta(seconds=60):
            has_live = True
            if updated is None or live_updated > updated:
                updated = live_updated
        if not updated or updated > now + timedelta(seconds=60):
            return None
        resolved_status = _status(status, not_idle, killed, updated, now, collector.STALE_SECONDS)
        override = _live_status_override(live_entry, updated, now, collector.STALE_SECONDS)
        if override is not None:
            resolved_status = override
            has_live = True
        if resolved_status != "idle":
            return None
        if has_live:
            norm_count = count if type(count) is int and count >= 0 else 0
            norm_user = user_step if type(user_step) is int and -1 <= user_step < max(norm_count, 1) else -1
            return updated, norm_count, norm_user, True
        if (type(count) is not int or count < 2 or type(user_step) is not int
                or not -1 <= user_step < count - 1):
            return None
        return updated, count, user_step, False
    if len(rows) == 0 and _is_default_base(base) and live_entry is not None:
        live_updated = collector._timestamp(live_entry.get("update_time"))
        if (live_updated is not None and live_updated <= now + timedelta(seconds=60)
                and _live_status_override(live_entry, live_updated, now, collector.STALE_SECONDS) == "idle"):
            return live_updated, 0, -1, True
    return None


def _record_time(value):
    from . import collector

    if isinstance(value, str) and re.search(r"(?:Z|[+-][0-9]{2}:[0-9]{2})$", value):
        return collector._timestamp(value)
    return None


def _last_explicit_input(lines, final_index):
    # Projectless desktop sessions can leave the saved input index at -1.
    # Require a contiguous suffix back to a real user turn in that case.
    for offset, raw in enumerate(reversed(lines[-256:]), start=1):
        step = json.loads(raw)
        if (not isinstance(step, dict) or type(step.get("step_index")) is not int
                or step["step_index"] != final_index - offset or step["step_index"] < 0):
            return None
        if step.get("type") == "USER_INPUT" or step.get("source") == "USER_EXPLICIT":
            text = step.get("content")
            if (step.get("type") == "USER_INPUT" and step.get("source") == "USER_EXPLICIT"
                    and step.get("status") == "DONE" and isinstance(text, str) and text.strip()):
                return _record_time(step.get("created_at"))
            return None
    return None


def _drifted_explicit_input(lines, final_index):
    """Verify a monotonic suffix back to an explicit USER_INPUT when AGY Hub outgrew SQLite step_count."""
    upper = final_index
    for raw in reversed(lines[-512:]):
        if not raw:
            continue
        step = json.loads(raw)
        idx = step.get("step_index") if isinstance(step, dict) else None
        if type(idx) is not int or idx < 0 or idx >= upper:
            return None
        upper = idx
        if step.get("type") == "USER_INPUT" or step.get("source") == "USER_EXPLICIT":
            text = step.get("content")
            if (step.get("type") == "USER_INPUT" and step.get("source") == "USER_EXPLICIT"
                    and step.get("status") == "DONE" and isinstance(text, str) and text.strip()):
                return _record_time(step.get("created_at"))
            return None
    return None


def _indexed_explicit_input(lines, user_step):
    for raw in reversed(lines[-512:]):
        if not raw:
            continue
        step = json.loads(raw)
        if not isinstance(step, dict) or step.get("step_index") != user_step:
            continue
        text = step.get("content")
        if (step.get("type") == "USER_INPUT" and step.get("source") == "USER_EXPLICIT"
                and step.get("status") == "DONE" and isinstance(text, str) and text.strip()):
            return _record_time(step.get("created_at"))
        return None
    return False


def _last_complete_record(file, size: int, count: int, user_step: int, *,
                          include_turn_start: bool = False, has_live: bool = False):
    for cap in (_RESULT_FAST_TAIL, _MAX_RESULT_READ_BYTES):
        start = max(0, size - cap)
        file.seek(start)
        tail = file.read(cap)
        if not tail.endswith(b"\n"):
            return None
        raw_lines = tail[:-1].split(b"\n")
        complete = raw_lines[1:] if start > 0 else raw_lines
        if not complete:
            if start > 0:
                continue
            return None
        # Skip trailing system-injected notifications appended after an idle model response.
        target_pos = len(complete) - 1
        while target_pos > 0:
            candidate_obj = json.loads(complete[target_pos])
            if isinstance(candidate_obj, dict) and candidate_obj.get("type") == "SYSTEM_MESSAGE":
                target_pos -= 1
                continue
            break
        final = complete[target_pos]
        earlier = complete[:target_pos]
        final_obj = json.loads(final)
        final_idx = final_obj.get("step_index") if isinstance(final_obj, dict) else None
        if type(final_idx) is not int or final_idx < 1:
            return None
        drifted = (count >= 2 and final_idx > count - 1) or (has_live and count < 2)
        if drifted or (has_live and user_step < 0):
            prompt_at = _drifted_explicit_input(earlier, final_idx)
            if prompt_at is not None:
                return final, prompt_at, True
            if start > 0:
                continue
            return None
        if user_step >= 0:
            if not include_turn_start:
                return final, None, False
            if earlier:
                found = _indexed_explicit_input(earlier, user_step)
                if found is not False:
                    return final, found, False
                if start > 0:
                    continue
            return final, None, False
        if earlier:
            # For a truncated window never trust the first line, even if it
            # happens to look like JSON. Expand the bounded tail if necessary.
            prompt_at = _last_explicit_input(earlier, count - 1)
            if prompt_at is not None:
                return final, prompt_at, False
        if start == 0:
            return None
    return None


def _read_full_step_content(logs: Path, step_index: int) -> tuple[str, bool] | None:
    """Recover untruncated model text from transcript_full.jsonl for an exact verified step_index."""
    full_path = logs / "transcript_full.jsonl"
    info = _file(full_path, missing=True, size_limit=2**63 - 1)
    if info is None or info.st_size <= 0:
        return None
    with full_path.open("rb") as handle:
        before = os.fstat(handle.fileno())
        if _stamp(info) != _stamp(before):
            return None
        for cap in _FULL_RESULT_TAILS:
            start = max(0, before.st_size - cap)
            handle.seek(start)
            chunk = handle.read(cap)
            if _stamp(os.fstat(handle.fileno())) != _stamp(before):
                return None
            lines = chunk.splitlines()
            if start > 0 and lines:
                lines = lines[1:]
            for raw in reversed(lines):
                if not raw:
                    continue
                try:
                    row = json.loads(raw)
                except ValueError:
                    continue
                if not isinstance(row, dict) or row.get("step_index") != step_index:
                    continue
                if (row.get("type") != "PLANNER_RESPONSE" or row.get("source") != "MODEL"
                        or row.get("status") != "DONE" or row.get("tool_calls", []) != []):
                    return None
                content = row.get("content")
                trunc = row.get("truncated_fields", [])
                if not isinstance(content, str) or not isinstance(trunc, list):
                    return None
                cleaned = content.replace("\0", "")
                if not cleaned.strip():
                    return None
                return cleaned, ("content" in trunc)
            if start == 0:
                break
    return None


def read_antigravity_result(session_id: str, *, base: Path | str | None = None,
                            include_turn_start: bool = False,
                            _live: dict[str, dict] | None = None) -> dict | None:
    """Read only the final model text from a confirmed idle, identical trajectory."""
    from . import collector
    from .task_results import MAX_RESULT_CHARS

    try:
        if not isinstance(session_id, str) or len(session_id) != 36 or str(UUID(session_id)) != session_id:
            return None
        now = collector.utc_now()
        index = _result_index(base, session_id, now, _live=_live)
        if index is None:
            return None
        updated, count, user_step, has_live = index
        logs = _plain_directory(_base(base) / "brain" / session_id / ".system_generated" / "logs")
        path = logs / "transcript.jsonl"
        initial = _file(path, size_limit=2**63 - 1)
        with path.open("rb") as file:
            before = os.fstat(file.fileno())
            if _stamp(initial) != _stamp(before):
                return None
            latest = _last_complete_record(file, before.st_size, count, user_step,
                                           include_turn_start=include_turn_start, has_live=has_live)
            if _stamp(os.fstat(file.fileno())) != _stamp(before):
                return None
        if latest is None:
            return None
        raw_step, prompt_at, drifted = latest
        step = json.loads(raw_step)
        if (not isinstance(step, dict) or set(step) - _TEXT_STEP_FIELDS
                or step.get("type") != "PLANNER_RESPONSE" or step.get("source") != "MODEL"
                or step.get("status") != "DONE" or step.get("tool_calls", []) != []
                or ("model" in step and not isinstance(step["model"], str))
                or type(step.get("step_index")) is not int):
            return None
        step_idx = step["step_index"]
        if drifted:
            if count >= 2 and step_idx < count - 1:
                return None
            if step_idx <= user_step and not has_live:
                return None
        else:
            if step_idx != count - 1 or step_idx <= user_step:
                return None
        stamp = _record_time(step.get("created_at"))
        upper_bound = max(updated, now + timedelta(seconds=60)) if drifted else updated
        if not stamp or stamp > upper_bound or (prompt_at is not None and prompt_at > stamp):
            return None
        text = step.get("content")
        truncated_fields = step.get("truncated_fields", [])
        if (not isinstance(text, str) or not text.replace("\0", "").strip()
                or not isinstance(truncated_fields, list)
                or any(not isinstance(field, str) for field in truncated_fields)):
            return None
        content_truncated = "content" in truncated_fields
        if content_truncated:
            recovered = _read_full_step_content(logs, step_idx)
            if recovered is not None:
                text, content_truncated = recovered
        if (_stamp(_file(path, size_limit=2**63 - 1)) != _stamp(before)
                or _result_index(base, session_id, now) != index):
            return None
        text = text.replace("\0", "")
        truncated = len(text) > MAX_RESULT_CHARS or content_truncated
        text = text[:MAX_RESULT_CHARS]
        completed_at = collector._iso(stamp)
        started_at = collector._iso(prompt_at) if include_turn_start and prompt_at is not None else ""
        result_id = hashlib.sha256(f"antigravity\n{completed_at}\n{text}".encode()).hexdigest()
        return {"text": text, "completed_at": completed_at, "truncated": truncated,
                "result_id": result_id, "started_at": started_at, "files": []}
    except (OSError, sqlite3.Error, ValueError, TypeError, OverflowError, RecursionError):
        return None
