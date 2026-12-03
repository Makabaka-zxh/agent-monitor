"""Structured, privacy-redacted session stream parser (Phase 1: Claude Code).

Transforms append-only local agent transcripts into a normalized mobile-first
conversation and tool timeline, supporting both lightweight summaries and
full-depth output inspection without exposing raw filesystem paths or secrets.
"""
from __future__ import annotations

import hashlib
import json
import os
from pathlib import Path
import re
import stat
import threading
from typing import Any, Literal

from . import collector
from .workspace_diff import _is_sensitive_relpath

StreamDepth = Literal["light", "full"]

MAX_STREAM_SCAN_BYTES = 16 * 1024 * 1024
MAX_KEPT_JSONL_BYTES = 4 * 1024 * 1024
HEAD_KEEP_BYTES = 128 * 1024
MAX_STREAM_ITEMS = 240
MAX_EXPLORE_STEPS = 40
MAX_HUNK_LINES_LIGHT = 32
MAX_HUNK_LINES_FULL = 160
MAX_HUNKS_ITEM_DETAIL = 400
MAX_CMD_LINES_LIGHT = 40
MAX_CMD_CHARS_LIGHT = 3_600
MAX_CMD_LINES_FULL = 320
MAX_CMD_CHARS_FULL = 24_000
MAX_ITEM_DETAIL_CHARS = 120_000
MAX_THINKING_PREVIEW_CHARS = 6_000
MAX_TEXT_CHARS = 80_000

_SKIP_LINE_PREFIXES = (
    b'{"type":"api-request',
    b'{"type": "api-request',
    b'{"type":"data-flow',
    b'{"type": "data-flow',
    b'{"type":"file-history',
    b'{"type": "file-history',
    b'{"type":"cost-state',
    b'{"type": "cost-state',
    b'{"type":"atis-latch',
    b'{"type": "atis-latch',
    b'{"type":"bridge-session',
    b'{"type": "bridge-session',
)

_EXPLORE_READ_TOOLS = frozenset({"Read", "LS", "NotebookRead"})
_EXPLORE_SEARCH_TOOLS = frozenset({"Grep", "Glob", "ToolSearch", "WebSearch", "WebFetch"})
_EXPLORE_TOOLS = _EXPLORE_READ_TOOLS | _EXPLORE_SEARCH_TOOLS
_EDIT_TOOLS = frozenset({"Edit", "MultiEdit", "Write", "NotebookEdit"})
_SHELL_TOOLS = frozenset({"Bash", "PowerShell"})
_PLAN_TOOLS = frozenset({"TodoWrite", "mcp__ccd_turn__update_plan"})

_ANSI_ESCAPE_RE = re.compile(r"\x1b(?:\[[0-9;?]*[A-Za-z]|\][^\x07\x1b]*(?:\x07|\x1b\\))")
_USER_STRIP_TAGS_RE = re.compile(
    r"<(?:system-reminder|local-command-caveat|local-command-stdout|ide_opened_file|"
    r"ide_selection|user-prompt-submit-hook|antml:[^\s>]+)>[\s\S]*?"
    r"</(?:system-reminder|local-command-caveat|local-command-stdout|ide_opened_file|"
    r"ide_selection|user-prompt-submit-hook|antml:[^\s>]+)>",
    re.IGNORECASE,
)
_COMMAND_NAME_RE = re.compile(r"<command-name>\s*([^<]+?)\s*</command-name>", re.IGNORECASE)
_COMMAND_ARGS_RE = re.compile(r"<command-args>\s*([\s\S]*?)\s*</command-args>", re.IGNORECASE)
_COMMAND_WRAPPER_RE = re.compile(
    r"<(?:command-message|command-name|command-args)>[\s\S]*?</(?:command-message|command-name|command-args)>",
    re.IGNORECASE,
)
_TASK_NOTIFICATION_RE = re.compile(r"^\s*<task-notification>[\s\S]*?</task-notification>\s*$", re.IGNORECASE)

_PEM_BLOCK_RE = re.compile(
    r"-----BEGIN [A-Z0-9 _-]*PRIVATE KEY-----[\s\S]*?(?:-----END [A-Z0-9 _-]*PRIVATE KEY-----|$)"
)
_TOKEN_PREFIX_RE = re.compile(
    r"\b(?:"
    r"sk-ant-[A-Za-z0-9_-]{10,}|"
    r"sk-(?:proj-|svcacct-|live-|test-)?[A-Za-z0-9_-]{18,}|"
    r"(?:ghp|gho|ghu|ghs|ghr)_[A-Za-z0-9]{20,}|"
    r"github_pat_[A-Za-z0-9_]{20,}|"
    r"xox[baprs]-[A-Za-z0-9-]{16,}|"
    r"AKIA[0-9A-Z]{16}|"
    r"AIza[0-9A-Za-z_-]{30,}|"
    r"eyJ[A-Za-z0-9_-]{16,}\.eyJ[A-Za-z0-9_-]{16,}\.[A-Za-z0-9_-]{12,}|"
    r"(?:nrd|nwt)_[A-Za-z0-9_-]{32,}"
    r")\b"
)
_AUTH_HEADER_RE = re.compile(
    r"(?i)(\b(?:authorization|proxy-authorization)\s*[:=]\s*)(?:bearer|basic|token|digest)\s+[^\s\"'`,;]+"
)
_BEARER_RE = re.compile(r"(?i)\b(bearer)\s+[A-Za-z0-9._~+/=-]{16,}")
_URL_USERINFO_RE = re.compile(
    r"\b((?:https?|postgres(?:ql)?|mysql|mariadb|redis|rediss|mongodb(?:\+srv)?|amqp|amqps)://)"
    r"([^/\s:@\"'`]+):([^/\s@\"'`]+)@"
)
_ENV_SECRET_RE = re.compile(
    r"(?i)\b([A-Za-z0-9_]*(?:API[_-]?KEY|SECRET[_-]?KEY|CLIENT[_-]?SECRET|WEBHOOK[_-]?SECRET|"
    r"ACCESS[_-]?TOKEN|REFRESH[_-]?TOKEN|AUTH[_-]?TOKEN|BOT[_-]?TOKEN|PRIVATE[_-]?KEY|"
    r"PASSWORD|PASSWD|DB[_-]?PASS|REDIS[_-]?PASS|SECRET))"
    r"([ \t]*[:=][ \t]*)(['\"]?)([^\s'\"`,;\r\n]{6,})\3"
)
_SAFE_PLACEHOLDERS = frozenset({
    "none", "null", "true", "false", "undefined", "example", "changeme",
    "redacted", "your_api_key", "your-api-key", "[已脱敏]", "[redacted]",
})

_SENSITIVE_DIR_PARTS = frozenset({
    ".git", ".codex", ".claude", ".ssh", ".gnupg", ".aws", ".azure", ".kube",
    ".state", "secrets", "credentials",
})
_SENSITIVE_FILE_NAMES = frozenset({
    ".env", "credentials.json", "auth.json", "google-oauth.json", "kubeconfig",
    ".htpasswd", ".pgpass", ".npmrc", ".pypirc", ".netrc", "id_rsa", "id_ed25519",
    "known_hosts", "authorized_keys", "cookies.txt",
})
_SENSITIVE_ENDINGS = (
    ".pem", ".key", ".p12", ".pfx", ".keystore", ".jks", ".tfvars", ".tfstate", ".tfvars.json",
)


def _clean_terminal_text(raw: str) -> str:
    if not raw:
        return ""
    cleaned = raw.replace("\x00", "").replace("\r\n", "\n").replace("\r", "\n")
    cleaned = _ANSI_ESCAPE_RE.sub("", cleaned)
    return "".join(ch for ch in cleaned if ch in "\n\t" or (ord(ch) >= 32 and ch not in "\x7f\u202d\u202e"))


def redact_secrets(text: str, *, max_input_chars: int = MAX_ITEM_DETAIL_CHARS + 4096, from_tail: bool = False) -> str:
    """Scrub credentials, keys, tokens, and secret assignments locally before storage/transit."""
    if not text:
        return ""
    if len(text) > max_input_chars:
        text = text[-max_input_chars:] if from_tail else text[:max_input_chars]
    cleaned = _clean_terminal_text(text)
    cleaned = _PEM_BLOCK_RE.sub("[已脱敏私钥]", cleaned)
    cleaned = _URL_USERINFO_RE.sub(r"\1\2:[已脱敏]@", cleaned)
    cleaned = _AUTH_HEADER_RE.sub(r"\1[已脱敏凭据]", cleaned)
    cleaned = _BEARER_RE.sub(r"\1 [已脱敏凭据]", cleaned)
    cleaned = _TOKEN_PREFIX_RE.sub("[已脱敏密钥]", cleaned)

    def _replace_env(match: re.Match[str]) -> str:
        key, sep, quote, val = match.group(1), match.group(2), match.group(3), match.group(4)
        lowered = val.strip().lower()
        if (
            lowered in _SAFE_PLACEHOLDERS
            or lowered.startswith(("<", "${", "{{", "$("))
            or val.startswith("[已脱敏")
            or all(ch in "*xX." for ch in val)
        ):
            return match.group(0)
        return f"{key}{sep}{quote}[已脱敏]{quote}"

    return _ENV_SECRET_RE.sub(_replace_env, cleaned)


def is_sensitive_path(raw_path: str, cwd: Path | None = None) -> bool:
    """Return True if a file path points to credentials, keys, .env, or private config."""
    if not raw_path or not isinstance(raw_path, str):
        return False
    norm = raw_path.strip().replace("\\", "/")
    if not norm:
        return False
    if cwd is not None:
        try:
            rel = Path(os.path.abspath(raw_path)).relative_to(Path(os.path.abspath(cwd)))
            rel_str = str(rel).replace("\\", "/")
            if _is_sensitive_relpath(rel_str):
                return True
        except (OSError, ValueError):
            pass
    parts = [p.rstrip(" .").lower() for p in re.split(r"[/\\]+", norm) if p and p not in {".", ".."}]
    if not parts:
        return False
    for part in parts[:-1]:
        if part in _SENSITIVE_DIR_PARTS:
            return True
    leaf = parts[-1]
    if leaf in _SENSITIVE_FILE_NAMES or leaf in _SENSITIVE_DIR_PARTS:
        return True
    if leaf == ".env" or (leaf.startswith(".env.") and leaf not in {".env.example", ".env.sample", ".env.template"}):
        return True
    if leaf.endswith(_SENSITIVE_ENDINGS) or ".tfstate." in leaf:
        return True
    if leaf.startswith(("secret", "credentials")) and leaf.endswith((".json", ".yaml", ".yml", ".toml", ".ini", ".txt")):
        return True
    return False


def _is_temp_scratch_path(raw_path: str, disp_path: str) -> bool:
    """Exclude OS temp/scratch files from the aggregated project Code Changes tab."""
    for candidate in (raw_path, disp_path):
        norm = (candidate or "").replace("\\", "/").lower()
        if (
            "/appdata/local/temp/" in norm
            or norm.startswith(("/tmp/", "/private/tmp/", "/var/folders/", "~/appdata/local/temp/"))
            or "/.claude/" in norm
            or "/temp/claude/" in norm
        ):
            return True
    return False


def display_path(raw_path: str, cwd: Path | None = None) -> str:
    """Format a local path relative to the workspace or home directory without leaking OS user paths."""
    if not raw_path or not isinstance(raw_path, str):
        return ""
    cleaned = raw_path.strip().strip("\"'")
    if not cleaned:
        return ""
    if cwd is not None:
        try:
            abs_cwd = Path(os.path.abspath(cwd))
            cand = Path(cleaned)
            if cand.is_absolute():
                rel = Path(os.path.abspath(cand)).relative_to(abs_cwd)
                rel_s = str(rel).replace("\\", "/")
                if rel_s and rel_s != ".":
                    return rel_s[:200]
        except (OSError, ValueError):
            pass
    try:
        home = str(Path.home()).replace("\\", "/").rstrip("/")
        norm = cleaned.replace("\\", "/")
        if home and (norm.lower() == home.lower() or norm.lower().startswith(home.lower() + "/")):
            return ("~" + norm[len(home):])[:200]
    except Exception:
        pass
    norm = cleaned.replace("\\", "/")
    # Strip Windows/macOS/Linux user profile prefix if from another machine/path
    norm = re.sub(r"^(?:[A-Za-z]:)?/(?:Users|home)/[^/]+/", "~/", norm)
    return norm[:200]


def shorten_command(cmd: str, cwd: Path | None = None) -> str:
    """Redact secrets and strip redundant leading workspace cd prefixes for crisp mobile display."""
    if not cmd:
        return ""
    clean = redact_secrets(cmd).strip()
    if cwd is not None:
        cwd_fwd = str(cwd).replace("\\", "/").rstrip("/")
        cwd_win = str(cwd).rstrip("\\")
        for prefix in (f'cd "{cwd_win}" && ', f"cd '{cwd_win}' && ", f"cd {cwd_win} && ",
                       f'cd "{cwd_fwd}" && ', f"cd '{cwd_fwd}' && ", f"cd {cwd_fwd} && ",
                       f'cd "{cwd_win}"; ', f'cd "{cwd_fwd}"; '):
            if clean.startswith(prefix):
                clean = clean[len(prefix):].lstrip()
                break
    try:
        home = str(Path.home())
        if home:
            clean = clean.replace(home, "~").replace(home.replace("\\", "/"), "~")
    except Exception:
        pass
    clean = re.sub(r"(?:[A-Za-z]:)?[\\/](?:Users|home)[\\/][^\\/\s\"']+", "~", clean)
    return clean[:1200]


def _filter_kept_lines(chunk: bytes) -> list[bytes]:
    kept: list[bytes] = []
    for raw_line in chunk.splitlines():
        line = raw_line.strip()
        if not line or line.startswith(_SKIP_LINE_PREFIXES):
            continue
        kept.append(line)
    return kept


def _decode_lines(lines: list[bytes]) -> list[dict]:
    records: list[dict] = []
    for line in lines:
        try:
            parsed = json.loads(line)
        except (ValueError, UnicodeDecodeError, RecursionError):
            continue
        if isinstance(parsed, dict):
            records.append(parsed)
    return records


def _read_claude_records(path: Path) -> tuple[list[dict], bool]:
    """Read verified Claude JSONL records, fast-skipping multi-MB diagnostic request blobs."""
    with path.open("rb") as handle:
        info = os.fstat(handle.fileno())
        if not stat.S_ISREG(info.st_mode):
            return [], False
        size = info.st_size
        if size <= MAX_KEPT_JSONL_BYTES:
            return _decode_lines(_filter_kept_lines(handle.read(size))), False

        head_raw = handle.read(HEAD_KEEP_BYTES)
        last_nl = head_raw.rfind(b"\n")
        if last_nl >= 0:
            head_raw = head_raw[:last_nl]
        head_lines = _filter_kept_lines(head_raw)[:16]

        tail_start = max(len(head_raw), size - MAX_STREAM_SCAN_BYTES)
        history_truncated = tail_start > len(head_raw)
        handle.seek(tail_start)
        tail_raw = handle.read(size - tail_start)
        if tail_start > 0:
            first_nl = tail_raw.find(b"\n")
            tail_raw = tail_raw[first_nl + 1:] if first_nl >= 0 else b""
        tail_lines = _filter_kept_lines(tail_raw)

        # Bound json.loads work to the newest MAX_KEPT_JSONL_BYTES of actual conversation lines
        kept_tail: list[bytes] = []
        budget = 0
        for line in reversed(tail_lines):
            if budget + len(line) > MAX_KEPT_JSONL_BYTES and len(kept_tail) >= 80:
                history_truncated = True
                break
            kept_tail.append(line)
            budget += len(line)
        kept_tail.reverse()
        return _decode_lines(head_lines) + _decode_lines(kept_tail), history_truncated


def _extract_user_prompt(record: dict) -> tuple[str, int] | None:
    if record.get("isMeta") or record.get("isCompactSummary") or record.get("isVisibleInTranscriptOnly"):
        return None
    if record.get("toolUseResult") is not None:
        return None
    message = record.get("message")
    if not isinstance(message, dict):
        return None
    content = message.get("content")
    image_count = 0
    raw_parts: list[str] = []
    if isinstance(content, str):
        raw_parts.append(content)
    elif isinstance(content, list):
        if any(isinstance(b, dict) and b.get("type") == "tool_result" for b in content):
            return None
        for block in content:
            if not isinstance(block, dict):
                continue
            btype = block.get("type")
            if btype == "image":
                image_count += 1
            elif btype in {"text", "input_text"} and isinstance(block.get("text"), str):
                raw_parts.append(block["text"])
    else:
        return None

    joined = "\n".join(raw_parts)
    if _TASK_NOTIFICATION_RE.match(joined):
        return None
    # Handle explicit user slash commands cleanly (e.g. <command-name>/compact</command-name>)
    cmd_match = _COMMAND_NAME_RE.search(joined)
    cleaned = _USER_STRIP_TAGS_RE.sub("", joined)
    cleaned = _COMMAND_WRAPPER_RE.sub("", cleaned).strip()
    if not cleaned and cmd_match:
        cmd_name = cmd_match.group(1).strip()
        args_match = _COMMAND_ARGS_RE.search(joined)
        cmd_args = args_match.group(1).strip() if args_match else ""
        if cmd_name and not cmd_name.startswith("/_"):
            cleaned = f"{cmd_name} {cmd_args}".strip()
    cleaned = redact_secrets(cleaned).strip()
    if not cleaned and image_count > 0:
        cleaned = "[附带图片]"
    if not cleaned:
        return None
    return cleaned[:MAX_TEXT_CHARS], image_count


def _tool_result_text(block_content: Any) -> str:
    if isinstance(block_content, str):
        return block_content
    if isinstance(block_content, list):
        parts: list[str] = []
        for entry in block_content:
            if isinstance(entry, dict) and entry.get("type") in {"text", "output_text"} and isinstance(entry.get("text"), str):
                parts.append(entry["text"])
        return "\n".join(parts)
    return ""


def _tail_lines(text: str, max_lines: int, max_chars: int) -> tuple[str, int, bool]:
    if not text:
        return "", 0, False
    lines = text.splitlines()
    total = len(lines)
    truncated = False
    if total > max_lines:
        lines = lines[-max_lines:]
        truncated = True
    joined = "\n".join(lines)
    if len(joined) > max_chars:
        joined = "…" + joined[-(max_chars - 1):]
        truncated = True
    return joined, total, truncated


def _head_lines(text: str, max_lines: int, max_chars: int) -> tuple[str, int, bool]:
    if not text:
        return "", 0, False
    lines = text.splitlines()
    total = len(lines)
    truncated = False
    if total > max_lines:
        lines = lines[:max_lines]
        truncated = True
    joined = "\n".join(lines)
    if len(joined) > max_chars:
        joined = joined[:max_chars] + "\n…"
        truncated = True
    return joined, total, truncated


def _parse_structured_patch(
    structured_patch: Any,
    *,
    max_lines: int,
) -> tuple[list[dict], int, int, bool]:
    hunks: list[dict] = []
    additions = 0
    deletions = 0
    emitted_lines = 0
    truncated = False
    if not isinstance(structured_patch, list):
        return hunks, 0, 0, False
    for raw_hunk in structured_patch:
        if not isinstance(raw_hunk, dict):
            continue
        raw_lines = raw_hunk.get("lines")
        if not isinstance(raw_lines, list):
            continue
        old_start = raw_hunk.get("oldStart") if isinstance(raw_hunk.get("oldStart"), int) else 1
        old_count = raw_hunk.get("oldLines") if isinstance(raw_hunk.get("oldLines"), int) else 0
        new_start = raw_hunk.get("newStart") if isinstance(raw_hunk.get("newStart"), int) else 1
        new_count = raw_hunk.get("newLines") if isinstance(raw_hunk.get("newLines"), int) else 0
        old_no = max(1, old_start)
        new_no = max(1, new_start)
        parsed_lines: list[dict] = []
        for entry in raw_lines:
            if not isinstance(entry, str):
                continue
            prefix = entry[0] if entry else " "
            body = redact_secrets(entry[1:] if entry else "")[:200]
            if prefix == "+":
                additions += 1
                kind = "add"
                o_num, n_num = None, new_no
                new_no += 1
            elif prefix == "-":
                deletions += 1
                kind = "del"
                o_num, n_num = old_no, None
                old_no += 1
            elif prefix == "\\":
                continue
            else:
                kind = "ctx"
                o_num, n_num = old_no, new_no
                old_no += 1
                new_no += 1
            if emitted_lines < max_lines:
                parsed_lines.append({
                    "kind": kind,
                    "old_line": o_num,
                    "new_line": n_num,
                    "text": body,
                })
                emitted_lines += 1
            else:
                truncated = True
        if parsed_lines:
            hunks.append({
                "header": f"@@ -{old_start},{old_count} +{new_start},{new_count} @@",
                "lines": parsed_lines,
            })
    return hunks, additions, deletions, truncated


def _fallback_patch_from_input(
    tool_name: str,
    tool_input: dict,
    tur: dict | None,
    *,
    max_lines: int,
) -> tuple[list[dict], int, int, bool]:
    if tool_name == "Write":
        raw_content = ""
        if isinstance(tur, dict) and isinstance(tur.get("content"), str):
            raw_content = tur["content"]
        elif isinstance(tool_input.get("content"), str):
            raw_content = tool_input["content"]
        if not raw_content:
            return [], 0, 0, False
        all_lines = redact_secrets(raw_content).splitlines()
        total = len(all_lines)
        shown = all_lines[:max_lines]
        truncated = total > max_lines
        hunk_lines = [
            {"kind": "add", "old_line": None, "new_line": idx + 1, "text": ln[:200]}
            for idx, ln in enumerate(shown)
        ]
        hunks = [{"header": f"@@ -0,0 +1,{total} @@", "lines": hunk_lines}] if hunk_lines else []
        return hunks, total, 0, truncated

    edits: list[tuple[str, str]] = []
    if tool_name == "MultiEdit" and isinstance(tool_input.get("edits"), list):
        for item in tool_input["edits"][:12]:
            if isinstance(item, dict):
                edits.append((
                    item.get("old_string") if isinstance(item.get("old_string"), str) else "",
                    item.get("new_string") if isinstance(item.get("new_string"), str) else "",
                ))
    else:
        old_s = tool_input.get("old_string") if isinstance(tool_input.get("old_string"), str) else ""
        new_s = tool_input.get("new_string") if isinstance(tool_input.get("new_string"), str) else ""
        if old_s or new_s:
            edits.append((old_s, new_s))

    hunks: list[dict] = []
    additions = 0
    deletions = 0
    emitted = 0
    truncated = False
    for old_s, new_s in edits:
        old_lines = redact_secrets(old_s).splitlines() if old_s else []
        new_lines = redact_secrets(new_s).splitlines() if new_s else []
        deletions += len(old_lines)
        additions += len(new_lines)
        hunk_lines = []
        for idx, ln in enumerate(old_lines):
            if emitted < max_lines:
                hunk_lines.append({"kind": "del", "old_line": idx + 1, "new_line": None, "text": ln[:200]})
                emitted += 1
            else:
                truncated = True
        for idx, ln in enumerate(new_lines):
            if emitted < max_lines:
                hunk_lines.append({"kind": "add", "old_line": None, "new_line": idx + 1, "text": ln[:200]})
                emitted += 1
            else:
                truncated = True
        if hunk_lines:
            hunks.append({
                "header": f"@@ -1,{len(old_lines)} +1,{len(new_lines)} @@",
                "lines": hunk_lines,
            })
    return hunks, additions, deletions, truncated


def _format_mcp_name(tool_name: str) -> tuple[str, str]:
    rest = tool_name[len("mcp__"):]
    server, sep, action = rest.partition("__")
    if not sep:
        return "MCP", rest
    clean_server = server.replace("_", " ").replace("-", " ").strip()
    if clean_server.lower() == "claude in chrome":
        clean_server = "Chrome"
    elif clean_server.lower() == "claude browser":
        clean_server = "Browser"
    elif clean_server.lower() == "ccd turn":
        clean_server = "会话流转"
    clean_action = action.replace("_mcp", "").replace("_", " ").strip()
    return clean_server or "MCP", clean_action or action


def _explore_group_title(read_count: int, search_count: int, status: str, last_label: str) -> str:
    if status == "running":
        return f"正在查阅 {last_label}…" if last_label else "正在查阅代码与上下文…"
    parts: list[str] = []
    if read_count > 0:
        parts.append(f"已查阅 {read_count} 个文件")
    if search_count > 0:
        parts.append(f"搜索 {search_count} 次")
    return " · ".join(parts) if parts else "已查阅上下文"


def _iso_or_empty(raw_ts: Any) -> str:
    dt = collector._timestamp(raw_ts)
    return collector._iso(dt) if dt is not None else ""


def parse_claude_stream(
    records: list[dict],
    *,
    cwd: Path | None = None,
    depth: StreamDepth = "light",
    history_truncated: bool = False,
) -> tuple[dict, dict[str, dict]]:
    """Parse Claude JSONL records into a normalized stream payload and item-detail index."""
    # First pass: index all tool_result blocks by tool_use_id
    results_by_id: dict[str, dict] = {}
    for rec in records:
        if rec.get("isSidechain") is True or rec.get("type") != "user":
            continue
        msg = rec.get("message")
        if not isinstance(msg, dict) or not isinstance(msg.get("content"), list):
            continue
        tur = rec.get("toolUseResult")
        res_ts = _iso_or_empty(rec.get("timestamp"))
        for block in msg["content"]:
            if isinstance(block, dict) and block.get("type") == "tool_result":
                tid = block.get("tool_use_id")
                if isinstance(tid, str) and tid:
                    results_by_id[tid] = {
                        "is_error": bool(block.get("is_error")),
                        "text": _tool_result_text(block.get("content")),
                        "tur": tur,
                        "timestamp": res_ts,
                    }

    raw_events: list[dict] = []
    detail_index: dict[str, dict] = {}
    session_edits: dict[str, dict] = {}
    model_name = ""

    for rec_idx, rec in enumerate(records):
        if rec.get("isSidechain") is True:
            continue
        rtype = rec.get("type")
        ts = _iso_or_empty(rec.get("timestamp"))
        msg = rec.get("message")

        if rtype == "user":
            prompt = _extract_user_prompt(rec)
            if prompt is not None:
                text, image_count = prompt
                uid = str(rec.get("uuid") or f"u-{rec_idx}")[:48]
                raw_events.append({
                    "id": f"user:{uid}",
                    "kind": "user_turn",
                    "timestamp": ts,
                    "text": text,
                    "image_count": image_count,
                })
            continue

        if rtype != "assistant" or not isinstance(msg, dict):
            continue

        if isinstance(msg.get("model"), str) and msg["model"] and not msg["model"].startswith("<"):
            model_name = msg["model"]

        content = msg.get("content")
        if rec.get("isApiErrorMessage") is True:
            err_text = redact_secrets(collector._assistant_text(content)).strip()
            code = collector._claude_api_error_code(rec, msg)
            uid = str(rec.get("uuid") or f"err-{rec_idx}")[:48]
            raw_events.append({
                "id": f"err:{uid}",
                "kind": "error_banner",
                "timestamp": ts,
                "failure_code": code,
                "text": err_text[:1200] or "本轮请求被上游接口中断",
            })
            continue

        if not isinstance(content, list):
            continue

        stop_reason = msg.get("stop_reason")
        has_tool_call = any(
            isinstance(b, dict) and (
                b.get("type") in {"tool_use", "server_tool_use", "mcp_tool_use"}
                or str(b.get("type", "")).endswith("_tool_use")
            )
            for b in content
        )
        rec_uuid = str(rec.get("uuid") or f"a-{rec_idx}")[:40]

        for b_idx, block in enumerate(content):
            if not isinstance(block, dict):
                continue
            btype = block.get("type")

            if btype == "thinking":
                raw_thinking = block.get("thinking") if isinstance(block.get("thinking"), str) else ""
                cleaned_thinking = redact_secrets(raw_thinking).strip()
                raw_events.append({
                    "id": f"think:{rec_uuid}:{b_idx}",
                    "kind": "thinking",
                    "timestamp": ts,
                    "text": cleaned_thinking[:MAX_THINKING_PREVIEW_CHARS],
                    "redacted": not bool(cleaned_thinking),
                    "has_full": len(cleaned_thinking) > MAX_THINKING_PREVIEW_CHARS,
                })
                if len(cleaned_thinking) > MAX_THINKING_PREVIEW_CHARS:
                    detail_index[f"think:{rec_uuid}:{b_idx}"] = {
                        "item_id": f"think:{rec_uuid}:{b_idx}",
                        "kind": "thinking",
                        "title": "完整思考过程",
                        "content": cleaned_thinking[:MAX_ITEM_DETAIL_CHARS],
                        "truncated": len(cleaned_thinking) > MAX_ITEM_DETAIL_CHARS,
                    }

            elif btype in {"text", "output_text"} and isinstance(block.get("text"), str):
                cleaned_text = redact_secrets(block["text"]).strip()
                if not cleaned_text:
                    continue
                is_final = stop_reason in {"end_turn", "stop_sequence"} and not has_tool_call
                raw_events.append({
                    "id": f"txt:{rec_uuid}:{b_idx}",
                    "kind": "assistant_text",
                    "timestamp": ts,
                    "phase": "final" if is_final else "commentary",
                    "text": cleaned_text[:MAX_TEXT_CHARS],
                    "truncated": len(cleaned_text) > MAX_TEXT_CHARS,
                })

            elif btype in {"tool_use", "server_tool_use", "mcp_tool_use"} or str(btype or "").endswith("_tool_use"):
                tid = str(block.get("id") or f"{rec_uuid}-{b_idx}")[:64]
                tname = str(block.get("name") or "Tool")[:120]
                tinput = block.get("input") if isinstance(block.get("input"), dict) else {}
                matched = results_by_id.get(tid)
                item_ev = _build_tool_event(
                    tid, tname, tinput, matched, ts=ts, cwd=cwd, depth=depth,
                    detail_index=detail_index, session_edits=session_edits,
                )
                if item_ev is not None:
                    raw_events.append(item_ev)

    # Mark any unclosed "running" tool calls that precede a later user_turn or final answer as "interrupted"
    seen_later_boundary = False
    for ev in reversed(raw_events):
        kind = ev["kind"]
        if kind in {"user_turn", "error_banner"} or (kind == "assistant_text" and ev.get("phase") == "final"):
            seen_later_boundary = True
        elif seen_later_boundary and ev.get("status") == "running":
            ev["status"] = "interrupted"

    trailing_redacted_thinking = bool(raw_events and raw_events[-1]["kind"] == "thinking" and raw_events[-1].get("redacted"))

    # Second pass: coalesce consecutive thinking & consecutive explore steps
    timeline = _coalesce_timeline(raw_events)
    if len(timeline) > MAX_STREAM_ITEMS:
        timeline = timeline[-MAX_STREAM_ITEMS:]
        history_truncated = True

    kept_ids: set[str] = set()
    for idx, item in enumerate(timeline, start=1):
        item["seq"] = idx
        kept_ids.add(item["id"])
        if item["kind"] == "explore_group":
            for st in item.get("steps") or ():
                if isinstance(st, dict) and isinstance(st.get("id"), str):
                    kept_ids.add(st["id"])
    detail_index = {k: v for k, v in detail_index.items() if k in kept_ids}

    live_activity = _compute_live_activity(timeline, trailing_thinking=trailing_redacted_thinking)
    session_diff = _build_session_diff_summary(session_edits)
    stream_sig_src = json.dumps(
        [(it["id"], it["kind"], it.get("status", ""), len(str(it.get("text", "") or it.get("preview_output", ""))))
         for it in timeline],
        ensure_ascii=False,
        separators=(",", ":"),
    )
    stream_id = hashlib.sha256(f"{depth}:{history_truncated}:{stream_sig_src}".encode("utf-8")).hexdigest()

    return {
        "tool": "claude",
        "depth": depth,
        "stream_id": stream_id,
        "model": model_name,
        "total_items": len(timeline),
        "history_truncated": history_truncated,
        "live_activity": live_activity,
        "session_diff": session_diff,
        "items": timeline,
    }, detail_index


def _build_tool_event(
    tid: str,
    tname: str,
    tinput: dict,
    matched: dict | None,
    *,
    ts: str,
    cwd: Path | None,
    depth: StreamDepth,
    detail_index: dict[str, dict],
    session_edits: dict[str, dict],
) -> dict | None:
    item_id = f"tool:{tid}"
    tur = matched["tur"] if matched is not None else None
    is_error = bool(matched and matched["is_error"])
    res_text = matched["text"] if matched is not None else ""

    if tname == "mcp__ccd_turn__wrap_up":
        # Internal Claude wrap-up bookkeeping; assistant_text already carries user-visible summary
        return None

    # 1. Exploration tools (Read, Grep, Glob, LS, ToolSearch, WebSearch, WebFetch)
    if tname in _EXPLORE_TOOLS:
        is_read = tname in _EXPLORE_READ_TOOLS
        status = "running" if matched is None else ("error" if is_error else "done")
        label = tname
        detail = ""
        full_body = ""
        sensitive = False

        if tname in {"Read", "NotebookRead", "LS"}:
            raw_fp = str(tinput.get("file_path") or tinput.get("notebook_path") or tinput.get("path") or "")
            if isinstance(tur, dict) and isinstance(tur.get("file"), dict):
                fmeta = tur["file"]
                raw_fp = str(fmeta.get("filePath") or raw_fp)
                num_lines = fmeta.get("numLines")
                total_lines = fmeta.get("totalLines")
                start_line = fmeta.get("startLine")
                if isinstance(num_lines, int) and isinstance(total_lines, int):
                    if isinstance(start_line, int) and start_line > 1:
                        detail = f"第 {start_line}–{start_line + max(0, num_lines - 1)} 行 / 共 {total_lines} 行"
                    else:
                        detail = f"{num_lines} / {total_lines} 行"
                if isinstance(fmeta.get("content"), str):
                    full_body = fmeta["content"]
            label = display_path(raw_fp, cwd) or raw_fp or "文件"
            sensitive = is_sensitive_path(raw_fp, cwd)
            if not full_body and res_text:
                full_body = res_text
        elif tname == "Grep":
            pat = redact_secrets(str(tinput.get("pattern") or ""))[:80]
            scope = display_path(str(tinput.get("path") or tinput.get("glob") or ""), cwd)
            label = f"搜索 “{pat}”" + (f" ({scope})" if scope else "")
            if isinstance(tur, dict):
                nf = tur.get("numFiles")
                nl = tur.get("numLines")
                if isinstance(nf, int) and nf > 0:
                    detail = f"{nf} 个文件" + (f" · {nl} 行" if isinstance(nl, int) and nl > 0 else "")
                elif matched is not None:
                    detail = "无匹配"
                if isinstance(tur.get("content"), str) and tur["content"]:
                    full_body = tur["content"]
                elif isinstance(tur.get("filenames"), list) and tur["filenames"]:
                    full_body = "\n".join(display_path(str(fn), cwd) for fn in tur["filenames"][:80])
            if not full_body and res_text:
                full_body = res_text
        elif tname == "Glob":
            pat = str(tinput.get("pattern") or "")[:80]
            label = f"查找文件 {pat}"
            if isinstance(tur, dict) and isinstance(tur.get("filenames"), list):
                detail = f"{len(tur['filenames'])} 个文件"
                full_body = "\n".join(display_path(str(fn), cwd) for fn in tur["filenames"][:100])
            elif res_text:
                full_body = res_text
        elif tname == "ToolSearch":
            q = redact_secrets(str(tinput.get("query") or ""))[:60]
            label = f"检索工具 {q}".strip()
            if isinstance(tur, dict) and isinstance(tur.get("matches"), list):
                detail = f"匹配 {len(tur['matches'])} 项"
                full_body = "\n".join(str(m) for m in tur["matches"][:40])
        elif tname in {"WebSearch", "WebFetch"}:
            q = redact_secrets(str(tinput.get("query") or tinput.get("url") or ""))[:100]
            label = ("网页搜索 " if tname == "WebSearch" else "读取网页 ") + q
            full_body = res_text

        if sensitive:
            preview = "[已按本地隐私规则隐藏敏感文件内容]"
            has_full = False
        else:
            redacted_body = redact_secrets(full_body).strip()
            if redacted_body:
                preview_lines = 24 if depth == "full" else 0
                preview_chars = 2_400 if depth == "full" else 0
                preview = _head_lines(redacted_body, preview_lines, preview_chars)[0] if preview_lines else ""
                has_full = True
                detail_index[item_id] = {
                    "item_id": item_id,
                    "kind": "explore_step",
                    "title": label,
                    "subtitle": detail,
                    "content": redacted_body[:MAX_ITEM_DETAIL_CHARS],
                    "truncated": len(redacted_body) > MAX_ITEM_DETAIL_CHARS,
                }
            else:
                preview = ""
                has_full = False

        return {
            "id": item_id,
            "kind": "_explore_step",
            "timestamp": ts,
            "tool": tname,
            "is_read": is_read,
            "label": label[:180],
            "detail": detail[:80],
            "status": status,
            "sensitive": sensitive,
            "preview": preview,
            "has_full": has_full,
        }

    # 2. File modification tools (Edit, MultiEdit, Write, NotebookEdit)
    if tname in _EDIT_TOOLS:
        raw_fp = str(
            (tur.get("filePath") if isinstance(tur, dict) and isinstance(tur.get("filePath"), str) else "")
            or tinput.get("file_path")
            or tinput.get("notebook_path")
            or ""
        )
        disp_path = display_path(raw_fp, cwd) or raw_fp or "未命名文件"
        sensitive = is_sensitive_path(raw_fp, cwd)
        is_create = (
            (isinstance(tur, dict) and tur.get("type") == "create")
            or (tname == "Write" and not (isinstance(tur, dict) and tur.get("structuredPatch")))
        )
        status = "running" if matched is None else ("error" if is_error else "done")
        max_inline = MAX_HUNK_LINES_FULL if depth == "full" else MAX_HUNK_LINES_LIGHT

        if sensitive:
            hunks, add_cnt, del_cnt, patch_trunc = [], 0, 0, False
            has_full = False
        else:
            raw_patch = tur.get("structuredPatch") if isinstance(tur, dict) else None
            if isinstance(raw_patch, list) and raw_patch:
                hunks, add_cnt, del_cnt, patch_trunc = _parse_structured_patch(raw_patch, max_lines=max_inline)
                if patch_trunc:
                    full_hunks, _, _, full_trunc = _parse_structured_patch(raw_patch, max_lines=MAX_HUNKS_ITEM_DETAIL)
                    detail_index[item_id] = {
                        "item_id": item_id,
                        "kind": "file_edit",
                        "title": disp_path,
                        "subtitle": f"+{add_cnt} -{del_cnt}",
                        "hunks": full_hunks,
                        "content": "",
                        "truncated": full_trunc,
                    }
            else:
                hunks, add_cnt, del_cnt, patch_trunc = _fallback_patch_from_input(
                    tname, tinput, tur if isinstance(tur, dict) else None, max_lines=max_inline,
                )
                if patch_trunc:
                    full_hunks, _, _, full_trunc = _fallback_patch_from_input(
                        tname, tinput, tur if isinstance(tur, dict) else None, max_lines=MAX_HUNKS_ITEM_DETAIL,
                    )
                    detail_index[item_id] = {
                        "item_id": item_id,
                        "kind": "file_edit",
                        "title": disp_path,
                        "subtitle": f"+{add_cnt} -{del_cnt}",
                        "hunks": full_hunks,
                        "content": "",
                        "truncated": full_trunc,
                    }
            has_full = item_id in detail_index

            if (
                status == "done"
                and (add_cnt > 0 or del_cnt > 0 or is_create)
                and not _is_temp_scratch_path(raw_fp, disp_path)
            ):
                existing = session_edits.get(disp_path)
                full_rec_hunks = detail_index[item_id]["hunks"] if item_id in detail_index else hunks
                if existing is None:
                    session_edits[disp_path] = {
                        "path": disp_path,
                        "status": "added" if is_create else "modified",
                        "additions": add_cnt,
                        "deletions": del_cnt,
                        "hunks": list(full_rec_hunks[:6]),
                        "truncated": patch_trunc or len(full_rec_hunks) > 6,
                    }
                else:
                    existing["additions"] += add_cnt
                    existing["deletions"] += del_cnt
                    combined = existing["hunks"] + list(full_rec_hunks)
                    existing["hunks"] = combined[-6:]
                    existing["truncated"] = existing["truncated"] or patch_trunc or len(combined) > 6

        err_msg = redact_secrets(res_text).strip()[:400] if is_error else ""
        return {
            "id": item_id,
            "kind": "file_edit",
            "timestamp": ts,
            "tool": tname,
            "path": disp_path,
            "action": "create" if is_create else "edit",
            "status": status,
            "sensitive": sensitive,
            "additions": add_cnt,
            "deletions": del_cnt,
            "hunks": hunks,
            "truncated": patch_trunc,
            "has_full": has_full,
            "error_text": err_msg,
        }

    # 3. Shell execution tools (Bash, PowerShell)
    if tname in _SHELL_TOOLS:
        raw_cmd = str(tinput.get("command") or "")
        desc = redact_secrets(str(tinput.get("description") or "")).strip()[:160]
        clean_cmd = shorten_command(raw_cmd, cwd)
        stdout = ""
        stderr = ""
        interrupted = False
        bg_id = ""
        if isinstance(tur, dict):
            stdout = tur.get("stdout") if isinstance(tur.get("stdout"), str) else ""
            stderr = tur.get("stderr") if isinstance(tur.get("stderr"), str) else ""
            interrupted = bool(tur.get("interrupted"))
            bg_id = str(tur.get("backgroundTaskId") or "")
        combined_raw = ""
        if stdout and stderr:
            combined_raw = stdout.rstrip("\n") + "\n" + stderr
        elif stdout or stderr:
            combined_raw = stdout or stderr
        elif res_text:
            combined_raw = res_text
        raw_line_count = combined_raw.count("\n") + 1 if combined_raw.strip() else 0
        was_pre_sliced = len(combined_raw) > MAX_ITEM_DETAIL_CHARS
        redacted_out = redact_secrets(combined_raw, max_input_chars=MAX_ITEM_DETAIL_CHARS, from_tail=True).strip("\n")

        if matched is None:
            status = "running"
        elif interrupted:
            status = "interrupted"
        elif is_error:
            status = "error"
        elif bg_id:
            status = "background"
        else:
            status = "done"

        max_lines = MAX_CMD_LINES_FULL if depth == "full" else MAX_CMD_LINES_LIGHT
        max_chars = MAX_CMD_CHARS_FULL if depth == "full" else MAX_CMD_CHARS_LIGHT
        preview_out, sliced_lines, out_truncated = _tail_lines(redacted_out, max_lines, max_chars)
        total_lines = max(raw_line_count, sliced_lines)
        out_truncated = out_truncated or was_pre_sliced
        has_full = False
        if redacted_out and out_truncated:
            has_full = True
            detail_index[item_id] = {
                "item_id": item_id,
                "kind": "command_run",
                "title": desc or tname,
                "subtitle": clean_cmd,
                "content": redacted_out[:MAX_ITEM_DETAIL_CHARS],
                "total_lines": total_lines,
                "truncated": was_pre_sliced,
            }

        return {
            "id": item_id,
            "kind": "command_run",
            "timestamp": ts,
            "tool": tname,
            "command": clean_cmd,
            "description": desc,
            "status": status,
            "preview_output": preview_out,
            "total_lines": total_lines,
            "truncated": out_truncated,
            "has_full": has_full,
        }

    # 4. Plan / Checklist tools (TodoWrite, update_plan)
    if tname in _PLAN_TOOLS:
        raw_items = tinput.get("todos") if isinstance(tinput.get("todos"), list) else (
            tinput.get("items") if isinstance(tinput.get("items"), list) else []
        )
        plan_items: list[dict] = []
        done_cnt = 0
        for entry in raw_items[:24]:
            if not isinstance(entry, dict):
                continue
            label = redact_secrets(str(entry.get("content") or entry.get("title") or entry.get("text") or "")).strip()
            if not label:
                continue
            raw_st = str(entry.get("status") or "pending").lower()
            norm_st = "done" if raw_st in {"completed", "done"} else (
                "in_progress" if raw_st in {"in_progress", "running", "active"} else "pending"
            )
            if norm_st == "done":
                done_cnt += 1
            plan_items.append({"title": label[:180], "status": norm_st})
        if not plan_items:
            return None
        return {
            "id": item_id,
            "kind": "plan_update",
            "timestamp": ts,
            "status": "running" if matched is None else "done",
            "completed_count": done_cnt,
            "total_count": len(plan_items),
            "items": plan_items,
        }

    # 5. AskUserQuestion / Agent / Skill / Workflow / MCP tools
    status = "running" if matched is None else ("error" if is_error else "done")
    category = "tool"
    title = tname
    subtitle = ""
    if tname == "AskUserQuestion":
        category = "question"
        qs = tinput.get("questions") if isinstance(tinput.get("questions"), list) else []
        first_q = qs[0].get("question", "") if qs and isinstance(qs[0], dict) else ""
        title = "向你确认问题"
        subtitle = redact_secrets(str(first_q)).strip()[:160]
    elif tname in {"Agent", "Task"}:
        category = "subagent"
        desc = str(tinput.get("description") or tinput.get("subagent_type") or "子任务")
        title = f"子智能体 · {redact_secrets(desc).strip()[:80]}"
        subtitle = redact_secrets(str(tinput.get("prompt") or "")).strip().splitlines()[0][:140] if tinput.get("prompt") else ""
    elif tname in {"Skill", "Workflow"}:
        category = "skill"
        sk = str(tinput.get("skill") or tinput.get("name") or tname)
        title = f"{'技能' if tname == 'Skill' else '工作流'} · {redact_secrets(sk)[:80]}"
    elif tname.startswith("mcp__"):
        category = "mcp"
        srv, act = _format_mcp_name(tname)
        title = f"{srv} · {act}"
        for hint_key in ("url", "query", "action", "path"):
            if isinstance(tinput.get(hint_key), str) and tinput[hint_key]:
                subtitle = redact_secrets(tinput[hint_key]).strip()[:140]
                break
    else:
        for hint_key in ("description", "path", "file_path", "query", "task_id"):
            if isinstance(tinput.get(hint_key), str) and tinput[hint_key]:
                subtitle = redact_secrets(tinput[hint_key]).strip()[:140]
                break

    redacted_res = redact_secrets(res_text).strip()
    preview_res, _, res_trunc = _head_lines(
        redacted_res,
        24 if depth == "full" else 6,
        2_000 if depth == "full" else 360,
    )
    has_full = False
    if redacted_res and res_trunc:
        has_full = True
        detail_index[item_id] = {
            "item_id": item_id,
            "kind": "tool_call",
            "title": title,
            "subtitle": subtitle,
            "content": redacted_res[:MAX_ITEM_DETAIL_CHARS],
            "truncated": len(redacted_res) > MAX_ITEM_DETAIL_CHARS,
        }

    return {
        "id": item_id,
        "kind": "tool_call",
        "timestamp": ts,
        "tool": tname,
        "category": category,
        "title": title[:140],
        "subtitle": subtitle[:180],
        "status": status,
        "preview_output": preview_res,
        "has_full": has_full,
    }


def _coalesce_timeline(raw_events: list[dict]) -> list[dict]:
    """Merge consecutive exploration steps and collapse empty/duplicate thinking blocks."""
    out: list[dict] = []

    for ev in raw_events:
        kind = ev["kind"]
        if kind == "thinking":
            # Signature-only redacted thinking blocks have zero readable text; skip them in timeline
            # so consecutive tool calls group naturally and mobile viewports stay free of empty rows.
            if ev.get("redacted"):
                continue
            # Merge back-to-back non-empty thinking blocks
            if out and out[-1]["kind"] == "thinking":
                prev = out[-1]
                combined = (prev["text"] + "\n\n" + ev["text"]).strip() if prev["text"] else ev["text"]
                prev["text"] = combined[:MAX_THINKING_PREVIEW_CHARS]
                prev["redacted"] = False
                prev["has_full"] = bool(prev.get("has_full") or ev.get("has_full"))
                first_line = combined.splitlines()[0].strip()[:64] if combined else "思考过程"
                prev["summary"] = first_line or "思考过程"
                continue
            first_line = ev["text"].splitlines()[0].strip()[:64] if ev["text"] else "思考过程"
            out.append({
                "id": ev["id"],
                "kind": "thinking",
                "timestamp": ev["timestamp"],
                "summary": first_line or "思考过程",
                "text": ev["text"],
                "redacted": False,
                "has_full": bool(ev.get("has_full")),
            })
            continue

        if kind == "_explore_step":
            step = {
                "id": ev["id"],
                "tool": ev["tool"],
                "is_read": ev["is_read"],
                "label": ev["label"],
                "detail": ev["detail"],
                "status": ev["status"],
                "sensitive": ev["sensitive"],
                "preview": ev["preview"],
                "has_full": ev["has_full"],
            }
            if out and out[-1]["kind"] == "explore_group" and len(out[-1]["steps"]) < MAX_EXPLORE_STEPS:
                grp = out[-1]
                grp["steps"].append(step)
                if step["is_read"]:
                    grp["read_count"] += 1
                else:
                    grp["search_count"] += 1
                if step["status"] == "running":
                    grp["status"] = "running"
                elif step["status"] == "error" and grp["status"] != "running":
                    grp["status"] = "error"
                grp["title"] = _explore_group_title(
                    grp["read_count"], grp["search_count"], grp["status"], step["label"]
                )
            else:
                rc = 1 if step["is_read"] else 0
                sc = 0 if step["is_read"] else 1
                st = step["status"]
                out.append({
                    "id": f"grp:{ev['id']}",
                    "kind": "explore_group",
                    "timestamp": ev["timestamp"],
                    "status": st,
                    "read_count": rc,
                    "search_count": sc,
                    "title": _explore_group_title(rc, sc, st, step["label"]) if (rc + sc) > 1 or st == "running" else (
                        f"查阅 {step['label']}" if step["is_read"] else step["label"]
                    ),
                    "steps": [step],
                })
            continue

        # Merge consecutive assistant commentary blocks within the same flow
        if (
            kind == "assistant_text"
            and ev.get("phase") == "commentary"
            and out
            and out[-1]["kind"] == "assistant_text"
            and out[-1].get("phase") == "commentary"
        ):
            merged = (out[-1]["text"] + "\n\n" + ev["text"])[:MAX_TEXT_CHARS]
            out[-1]["text"] = merged
            continue

        # Remove trailing empty redacted thinking right before substantive prose if desired? Keep if sole indicator,
        # otherwise drop pure empty redacted thinking right before non-empty thinking.
        out.append(ev)

    # Final polish: update single-item explore_group titles cleanly
    for item in out:
        if item["kind"] == "explore_group" and len(item["steps"]) > 1:
            last_lbl = item["steps"][-1]["label"]
            item["title"] = _explore_group_title(
                item["read_count"], item["search_count"], item["status"], last_lbl
            )
    return out


def _compute_live_activity(timeline: list[dict], *, trailing_thinking: bool = False) -> str:
    if trailing_thinking:
        return "正在思考推理…"
    if not timeline:
        return ""
    last = timeline[-1]
    kind = last["kind"]
    st = last.get("status", "")
    if st == "running":
        if kind == "explore_group":
            return last.get("title") or "正在查阅文件…"
        if kind == "file_edit":
            return f"正在编辑 {last.get('path', '文件')}…"
        if kind == "command_run":
            desc = last.get("description") or last.get("command") or "命令"
            return f"正在执行 {desc[:48]}…"
        if kind == "tool_call":
            return f"正在调用 {last.get('title', '工具')}…"
        if kind == "plan_update":
            return "正在更新任务清单…"
    if kind == "thinking":
        return "正在思考推理…"
    if kind == "user_turn":
        return "已收到指令，准备响应…"
    return ""


def _build_session_diff_summary(session_edits: dict[str, dict]) -> dict | None:
    if not session_edits:
        return None
    all_files = list(session_edits.values())
    total_files = len(all_files)
    total_add = sum(f["additions"] for f in all_files)
    total_del = sum(f["deletions"] for f in all_files)
    shown = all_files[-16:]
    truncated = total_files > 16 or any(f.get("truncated") for f in shown)
    return {
        "source": "working_tree",
        "commit_title": None,
        "total_files": total_files,
        "additions": total_add,
        "deletions": total_del,
        "truncated": truncated,
        "files": [
            {
                "path": f["path"],
                "status": f["status"],
                "additions": f["additions"],
                "deletions": f["deletions"],
                "binary": False,
                "truncated": bool(f.get("truncated")),
                "hunks": f["hunks"],
            }
            for f in shown
        ],
    }


def slice_stream_payload(stream: dict, *, after_seq: int = 0, known_stream_id: str = "") -> dict:
    """Return a minimal delta or unchanged envelope for bandwidth-free mobile polling."""
    if known_stream_id and known_stream_id == stream["stream_id"]:
        return {
            "unchanged": True,
            "tool": stream["tool"],
            "depth": stream["depth"],
            "stream_id": stream["stream_id"],
            "model": stream["model"],
            "total_items": stream["total_items"],
            "history_truncated": stream["history_truncated"],
            "live_activity": stream["live_activity"],
            "session_diff": None,
            "reset": False,
            "items": [],
        }
    items = stream["items"]
    if after_seq > 0 and after_seq <= len(items):
        # Re-send from max(1, after_seq - 1) so an in-place status update on the previous tail item
        # (e.g. "running" -> "done" or explore_group gaining another Read) reconciles cleanly by id!
        start_idx = max(0, after_seq - 2)
        delta_items = items[start_idx:]
        reset = False
    else:
        delta_items = items
        reset = True
    return {
        "unchanged": False,
        "tool": stream["tool"],
        "depth": stream["depth"],
        "stream_id": stream["stream_id"],
        "model": stream["model"],
        "total_items": stream["total_items"],
        "history_truncated": stream["history_truncated"],
        "live_activity": stream["live_activity"],
        "session_diff": stream["session_diff"],
        "reset": reset,
        "items": delta_items,
    }


class LocalSessionStreams:
    """Thread-safe, stat-fingerprint cached reader for local agent session streams."""

    def __init__(self, local_results=None):
        self._local = local_results
        self._lock = threading.RLock()
        self._cache: dict[tuple[str, str], tuple[tuple, dict, dict[str, dict]]] = {}

    def _fingerprint(self, info) -> tuple:
        return info.st_dev, info.st_ino, info.st_size, info.st_mtime_ns

    def read_full_state(self, source_id: str, *, depth: StreamDepth = "light") -> tuple[dict, dict[str, dict]] | None:
        if not isinstance(source_id, str) or not source_id.startswith("claude:"):
            return None
        from .task_results import _unlinked, resolve_local_session
        session = (
            self._local.resolve(source_id)
            if self._local is not None
            else resolve_local_session(source_id, require_workspace=False)
        )
        if session is None or session.tool != "claude" or not _unlinked(session.path):
            return None
        try:
            fp = self._fingerprint(session.path.stat())
        except OSError:
            return None
        cache_key = (source_id, depth)
        with self._lock:
            cached = self._cache.get(cache_key)
            if cached is not None and cached[0] == fp:
                return cached[1], cached[2]
        try:
            records, history_truncated = _read_claude_records(session.path)
        except OSError:
            return None
        if not records:
            return None
        cwd = session.cwd if (session.cwd and session.cwd.is_dir() and _unlinked(session.cwd)) else None
        stream, details = parse_claude_stream(
            records, cwd=cwd, depth=depth, history_truncated=history_truncated
        )
        with self._lock:
            if len(self._cache) >= 96 and cache_key not in self._cache:
                self._cache.pop(next(iter(self._cache)))
            self._cache[cache_key] = (fp, stream, details)
        return stream, details

    def read_stream(
        self,
        source_id: str,
        *,
        depth: StreamDepth = "light",
        after_seq: int = 0,
        known_stream_id: str = "",
    ) -> dict | None:
        state = self.read_full_state(source_id, depth=depth)
        if state is None:
            return None
        return slice_stream_payload(state[0], after_seq=after_seq, known_stream_id=known_stream_id)

    def read_item_detail(self, source_id: str, item_id: str) -> dict | None:
        state = self.read_full_state(source_id, depth="light")
        if state is None:
            return None
        return state[1].get(item_id)
