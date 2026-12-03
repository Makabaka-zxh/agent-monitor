"""Structured, privacy-redacted session stream parser (Claude Code, Codex, Antigravity).

Transforms append-only local agent transcripts into a normalized mobile-first
conversation and tool timeline, supporting both lightweight summaries and
full-depth output inspection without exposing raw filesystem paths or secrets.
"""
from __future__ import annotations

import difflib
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
MAX_HUNK_LINES_LIGHT = 24
MAX_HUNK_LINES_FULL = 160
MAX_HUNKS_ITEM_DETAIL = 400
MAX_CMD_LINES_LIGHT = 10
MAX_CMD_CHARS_LIGHT = 1_200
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
    if "PRIVATE KEY-----" in cleaned:
        cleaned = _PEM_BLOCK_RE.sub("[已脱敏私钥]", cleaned)
    if "://" in cleaned and "@" in cleaned:
        cleaned = _URL_USERINFO_RE.sub(r"\1\2:[已脱敏]@", cleaned)
    lower_probe = cleaned.lower()
    if "authorization" in lower_probe:
        cleaned = _AUTH_HEADER_RE.sub(r"\1[已脱敏凭据]", cleaned)
    if "bearer" in lower_probe:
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
    """Exclude OS temp/scratch/brain internal files from the aggregated project Code Changes tab."""
    disp_norm = (disp_path or "").replace("\\", "/").strip()
    is_workspace_rel = bool(
        disp_norm
        and not disp_norm.startswith(("/", "~"))
        and not re.match(r"^[A-Za-z]:/", disp_norm)
    )
    if is_workspace_rel:
        low_rel = disp_norm.lower()
        return (
            low_rel.startswith((".claude/", ".codex/", ".gemini/"))
            or "/.claude/" in low_rel
            or "/.codex/" in low_rel
            or "/.gemini/antigravity/brain/" in low_rel
        )
    for candidate in (raw_path, disp_path):
        norm = (candidate or "").replace("\\", "/").lower()
        if (
            "/appdata/local/temp/" in norm
            or norm.startswith(("/tmp/", "/private/tmp/", "/var/folders/", "~/appdata/local/temp/"))
            or "/.claude/" in norm
            or "/.codex/" in norm
            or "/.gemini/antigravity/brain/" in norm
            or norm.startswith("~/.gemini/antigravity/brain/")
            or "/temp/claude/" in norm
            or bool(re.search(r"/brain/[0-9a-f]{8}-[0-9a-f-]{27}/", norm))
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

        # Deduplicate back-to-back identical user turns (e.g. Codex event_msg + response_item)
        if (
            kind == "user_turn"
            and out
            and out[-1]["kind"] == "user_turn"
            and out[-1]["text"] == ev["text"]
        ):
            out[-1]["image_count"] = max(out[-1].get("image_count", 0), ev.get("image_count", 0))
            continue

        # Replace back-to-back plan_update cards with the newest checklist snapshot
        if kind == "plan_update" and out and out[-1]["kind"] == "plan_update":
            out[-1] = ev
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

        out.append(ev)

    # Final polish: update single-item explore_group titles cleanly
    for item in out:
        if item["kind"] == "explore_group" and len(item["steps"]) > 1:
            last_lbl = item["steps"][-1]["label"]
            item["title"] = _explore_group_title(
                item["read_count"], item["search_count"], item["status"], last_lbl
            )
    return out


def _compute_live_activity(
    timeline: list[dict], *, trailing_thinking: bool = False, focus_hint: str = ""
) -> str:
    if trailing_thinking:
        return "正在思考推理…"
    if focus_hint:
        return focus_hint[:80]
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


def _record_session_edit(
    session_edits: dict[str, dict],
    *,
    raw_fp: str,
    disp_path: str,
    action: str,
    add_cnt: int,
    del_cnt: int,
    full_rec_hunks: list[dict],
    patch_trunc: bool,
) -> None:
    if _is_temp_scratch_path(raw_fp, disp_path):
        return
    if add_cnt <= 0 and del_cnt <= 0 and action not in {"create", "delete"}:
        return
    existing = session_edits.get(disp_path)
    file_status = "added" if action == "create" else ("deleted" if action == "delete" else "modified")
    if existing is None:
        session_edits[disp_path] = {
            "path": disp_path,
            "status": file_status,
            "additions": add_cnt,
            "deletions": del_cnt,
            "hunks": list(full_rec_hunks[:6]),
            "truncated": patch_trunc or len(full_rec_hunks) > 6,
        }
    else:
        existing["additions"] += add_cnt
        existing["deletions"] += del_cnt
        if file_status == "deleted":
            existing["status"] = "deleted"
        combined = existing["hunks"] + list(full_rec_hunks)
        existing["hunks"] = combined[-6:]
        existing["truncated"] = existing["truncated"] or patch_trunc or len(combined) > 6


def _finalize_stream_payload(
    tool: str,
    raw_events: list[dict],
    detail_index: dict[str, dict],
    session_edits: dict[str, dict],
    *,
    depth: StreamDepth,
    model_name: str,
    history_truncated: bool,
    trailing_thinking: bool = False,
    focus_hint: str = "",
) -> tuple[dict, dict[str, dict]]:
    seen_later_boundary = False
    for ev in reversed(raw_events):
        kind = ev["kind"]
        if kind in {"user_turn", "error_banner"} or (kind == "assistant_text" and ev.get("phase") == "final"):
            seen_later_boundary = True
        elif seen_later_boundary and ev.get("status") == "running":
            ev["status"] = "interrupted"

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
    pruned_details = {k: v for k, v in detail_index.items() if k in kept_ids}

    live_activity = _compute_live_activity(
        timeline, trailing_thinking=trailing_thinking, focus_hint=focus_hint
    )
    session_diff = _build_session_diff_summary(session_edits)
    stream_sig_src = json.dumps(
        [(it["id"], it["kind"], it.get("status", ""), len(str(it.get("text", "") or it.get("preview_output", ""))))
         for it in timeline],
        ensure_ascii=False,
        separators=(",", ":"),
    )
    stream_id = hashlib.sha256(
        f"{tool}:{depth}:{history_truncated}:{stream_sig_src}".encode("utf-8")
    ).hexdigest()
    return {
        "tool": tool,
        "depth": depth,
        "stream_id": stream_id,
        "model": model_name,
        "total_items": len(timeline),
        "history_truncated": history_truncated,
        "live_activity": live_activity,
        "session_diff": session_diff,
        "items": timeline,
    }, pruned_details


# ==============================================================================
# Codex Session Stream Parser
# ==============================================================================

_CODEX_SKIP_SUBSTRINGS = (
    b'"type":"world_state"',
    b'"type": "world_state"',
    b'"type":"token_usage_record"',
    b'"type": "token_usage_record"',
    b'"type":"token_count"',
    b'"type": "token_count"',
)

_CODEX_USER_SYSTEM_BLOCK_RE = re.compile(
    r"^\s*(?:#\s*AGENTS\.md instructions\b|"
    r"<(?:INSTRUCTIONS|environment_context|permissions instructions|collaboration_mode|"
    r"app-context|subagent_notification|turn_aborted|system-reminder)\b[\s\S]*$)",
    re.IGNORECASE,
)
_CODEX_INLINE_SYS_TAGS_RE = re.compile(
    r"<(?:environment_context|permissions instructions|collaboration_mode|app-context|"
    r"subagent_notification|system-reminder)>[\s\S]*?"
    r"</(?:environment_context|permissions instructions|collaboration_mode|app-context|"
    r"subagent_notification|system-reminder)>",
    re.IGNORECASE,
)
_APPLY_PATCH_BLOCK_RE = re.compile(r"\*\*\* Begin Patch\r?\n([\s\S]*?)(?:\*\*\* End Patch|$)")
_JS_EXEC_CMD_RE = re.compile(
    r"exec_command\s*\(\s*\{\s*cmd\s*:\s*(?:`([^`]+)`|\"((?:\\.|[^\"\\])+)\"|'((?:\\.|[^'\\])+)')",
    re.DOTALL,
)
_JS_WEB_SEARCH_RE = re.compile(
    r"web_search\s*\(\s*\{\s*(?:query|q)\s*:\s*(?:`([^`]+)`|\"((?:\\.|[^\"\\])+)\"|'((?:\\.|[^'\\])+)')",
    re.DOTALL,
)
_CODEX_NOISY_WAIT_TOOLS = frozenset({"sleep", "wait", "wait_agent", "list_agents"})


def _filter_codex_lines(chunk: bytes) -> list[bytes]:
    kept: list[bytes] = []
    for raw_line in chunk.splitlines():
        line = raw_line.strip()
        if not line:
            continue
        head_probe = line[:180]
        if any(tok in head_probe for tok in _CODEX_SKIP_SUBSTRINGS):
            continue
        kept.append(line)
    return kept


def _read_codex_records(path: Path) -> tuple[list[dict], bool]:
    """Read verified Codex JSONL or .jsonl.zst records, fast-skipping world_state blobs."""
    if path.name.endswith(".jsonl.zst"):
        from .compressed_logs import ZstdReadError, read_zstd_window
        try:
            head_b, tail_b, gap = read_zstd_window(
                path, head_bytes=HEAD_KEEP_BYTES, max_bytes=MAX_KEPT_JSONL_BYTES
            )
        except ZstdReadError:
            return [], False
        lines = (_filter_codex_lines(head_b)[:20] + _filter_codex_lines(tail_b)) if gap else _filter_codex_lines(tail_b)
        return _decode_lines(lines), bool(gap)

    with path.open("rb") as handle:
        info = os.fstat(handle.fileno())
        if not stat.S_ISREG(info.st_mode):
            return [], False
        size = info.st_size
        if size <= MAX_KEPT_JSONL_BYTES:
            return _decode_lines(_filter_codex_lines(handle.read(size))), False

        head_raw = handle.read(HEAD_KEEP_BYTES)
        last_nl = head_raw.rfind(b"\n")
        if last_nl >= 0:
            head_raw = head_raw[:last_nl]
        head_lines = _filter_codex_lines(head_raw)[:20]

        tail_start = max(len(head_raw), size - MAX_STREAM_SCAN_BYTES)
        history_truncated = tail_start > len(head_raw)
        handle.seek(tail_start)
        tail_raw = handle.read(size - tail_start)
        if tail_start > 0:
            first_nl = tail_raw.find(b"\n")
            tail_raw = tail_raw[first_nl + 1:] if first_nl >= 0 else b""
        tail_lines = _filter_codex_lines(tail_raw)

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


def _parse_codex_tool_output(raw_output: Any) -> tuple[str, int | None, bool]:
    """Unwrap Codex function_call_output / custom_tool_call_output into (clean_text, exit_code, is_error)."""
    text = ""
    exit_code: int | None = None
    is_error = False

    if isinstance(raw_output, list):
        parts: list[str] = []
        for entry in raw_output:
            if isinstance(entry, dict):
                if isinstance(entry.get("text"), str):
                    parts.append(entry["text"])
                elif isinstance(entry.get("content"), str):
                    parts.append(entry["content"])
        text = "\n".join(parts)
    elif isinstance(raw_output, str):
        stripped = raw_output.strip()
        if stripped.startswith("{") and stripped.endswith("}"):
            try:
                parsed = json.loads(stripped)
                if isinstance(parsed, dict):
                    meta = parsed.get("metadata") if isinstance(parsed.get("metadata"), dict) else {}
                    if isinstance(meta.get("exit_code"), int):
                        exit_code = meta["exit_code"]
                    if isinstance(parsed.get("output"), str):
                        text = parsed["output"]
                    elif isinstance(parsed.get("error"), str):
                        text = parsed["error"]
                        is_error = True
                    else:
                        text = raw_output
                else:
                    text = raw_output
            except ValueError:
                text = raw_output
        else:
            text = raw_output
    elif isinstance(raw_output, dict):
        text = str(raw_output.get("output") or raw_output.get("text") or "")

    norm = text.replace("\r\n", "\n")
    if norm.startswith("aborted before dispatch"):
        return norm, exit_code, True

    m_exit = re.match(
        r"^(?:Exit code:\s*(-?\d+)\n)?(?:Wall time:[^\n]*\n)?(?:Total output lines:[^\n]*\n)?Output:\n([\s\S]*)$",
        norm,
    )
    if m_exit:
        if m_exit.group(1) is not None:
            try:
                exit_code = int(m_exit.group(1))
            except ValueError:
                pass
        norm = m_exit.group(2)
    else:
        m_repl = re.match(
            r"^Script (completed|failed)[^\n]*\n(?:Wall time[^\n]*\n)?Output:\n([\s\S]*)$",
            norm,
        )
        if m_repl:
            if m_repl.group(1) == "failed":
                is_error = True
            norm = m_repl.group(2)

    m_proc = re.search(r"^Process exited with code (-?\d+)\b", norm, re.MULTILINE)
    if m_proc and exit_code is None:
        try:
            exit_code = int(m_proc.group(1))
        except ValueError:
            pass

    if exit_code is not None and exit_code != 0:
        is_error = True
    return norm, exit_code, is_error


def _extract_codex_user_prompt(payload: dict) -> tuple[str, int] | None:
    content = payload.get("content")
    image_count = 0
    kept_parts: list[str] = []
    if isinstance(content, str):
        if _CODEX_USER_SYSTEM_BLOCK_RE.match(content):
            return None
        kept_parts.append(content)
    elif isinstance(content, list):
        for block in content:
            if not isinstance(block, dict):
                continue
            btype = str(block.get("type") or "")
            if btype in {"input_image", "image", "image_url"}:
                image_count += 1
            elif btype in {"input_text", "text"} and isinstance(block.get("text"), str):
                txt = block["text"]
                if _CODEX_USER_SYSTEM_BLOCK_RE.match(txt):
                    continue
                kept_parts.append(txt)
    else:
        return None

    joined = "\n".join(kept_parts)
    cleaned = _CODEX_INLINE_SYS_TAGS_RE.sub("", joined)
    cleaned = _USER_STRIP_TAGS_RE.sub("", cleaned)
    cleaned = redact_secrets(cleaned).strip()
    if not cleaned and image_count > 0:
        cleaned = "[附带图片]"
    if not cleaned:
        return None
    return cleaned[:MAX_TEXT_CHARS], image_count


def _parse_codex_apply_patch_section(
    raw_lines: list[str], *, max_lines: int
) -> tuple[list[dict], int, int, bool]:
    hunks: list[dict] = []
    add_cnt = 0
    del_cnt = 0
    emitted = 0
    truncated = False
    cur_header = "@@ -1 +1 @@"
    cur_lines: list[dict] = []
    old_no = 1
    new_no = 1

    def _flush() -> None:
        nonlocal cur_lines
        if cur_lines:
            hunks.append({"header": cur_header, "lines": cur_lines})
            cur_lines = []

    for raw in raw_lines:
        if raw.startswith("*** "):
            continue
        if raw.startswith("@@"):
            _flush()
            cur_header = redact_secrets(raw.strip())[:100] or "@@ -1 +1 @@"
            m_nums = re.search(r"-(\d+)(?:,\d+)?\s+\+(\d+)", cur_header)
            if m_nums:
                old_no = max(1, int(m_nums.group(1)))
                new_no = max(1, int(m_nums.group(2)))
            continue
        prefix = raw[0] if raw else " "
        body = redact_secrets(raw[1:] if raw else "")[:200]
        if prefix == "+":
            add_cnt += 1
            kind = "add"
            o_num, n_num = None, new_no
            new_no += 1
        elif prefix == "-":
            del_cnt += 1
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
        if emitted < max_lines:
            cur_lines.append({"kind": kind, "old_line": o_num, "new_line": n_num, "text": body})
            emitted += 1
        else:
            truncated = True
    _flush()
    return hunks, add_cnt, del_cnt, truncated


def _emit_codex_patch_events(
    patch_body: str,
    *,
    base_id: str,
    ts: str,
    status: str,
    err_text: str,
    cwd: Path | None,
    depth: StreamDepth,
    detail_index: dict[str, dict],
    session_edits: dict[str, dict],
) -> list[dict]:
    events: list[dict] = []
    sections: list[tuple[str, str, list[str]]] = []
    cur_op = ""
    cur_path = ""
    cur_buf: list[str] = []

    for line in patch_body.splitlines():
        m_hdr = re.match(r"^\*\*\*\s+(Update|Add|Delete)\s+File:\s*(.+?)\s*$", line)
        if m_hdr:
            if cur_path:
                sections.append((cur_op, cur_path, cur_buf))
            cur_op = m_hdr.group(1).lower()
            cur_path = m_hdr.group(2).strip()
            cur_buf = []
        elif cur_path:
            cur_buf.append(line)
    if cur_path:
        sections.append((cur_op, cur_path, cur_buf))

    max_inline = MAX_HUNK_LINES_FULL if depth == "full" else MAX_HUNK_LINES_LIGHT
    for idx, (op, raw_fp, buf) in enumerate(sections):
        item_id = f"tool:{base_id}:p{idx}"
        disp_path = display_path(raw_fp, cwd) or raw_fp or "未命名文件"
        sensitive = is_sensitive_path(raw_fp, cwd)
        action = "create" if op == "add" else ("delete" if op == "delete" else "edit")

        if sensitive:
            hunks, add_cnt, del_cnt, patch_trunc, has_full = [], 0, 0, False, False
        else:
            hunks, add_cnt, del_cnt, patch_trunc = _parse_codex_apply_patch_section(buf, max_lines=max_inline)
            if patch_trunc:
                full_hunks, _, _, full_trunc = _parse_codex_apply_patch_section(buf, max_lines=MAX_HUNKS_ITEM_DETAIL)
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
            if status == "done":
                full_rec = detail_index[item_id]["hunks"] if has_full else hunks
                _record_session_edit(
                    session_edits,
                    raw_fp=raw_fp,
                    disp_path=disp_path,
                    action=action,
                    add_cnt=add_cnt,
                    del_cnt=del_cnt,
                    full_rec_hunks=full_rec,
                    patch_trunc=patch_trunc,
                )

        events.append({
            "id": item_id,
            "kind": "file_edit",
            "timestamp": ts,
            "tool": "apply_patch",
            "path": disp_path,
            "action": action,
            "status": status,
            "sensitive": sensitive,
            "additions": add_cnt,
            "deletions": del_cnt,
            "hunks": hunks,
            "truncated": patch_trunc,
            "has_full": has_full,
            "error_text": err_text[:400] if status == "error" else "",
        })
    return events


_CODEX_MUTATION_RE = re.compile(
    r"(?:>>|(?:^|\s)\d*>\s*[^\s&]|"
    r"(?:^|[;&|]\s*)(?:Set-Content|Add-Content|Out-File|Remove-Item|Move-Item|Copy-Item|New-Item|"
    r"rm|mv|cp|mkdir|touch|chmod|pytest|python|python3|npm|pnpm|yarn|cargo|gradle|javac|dotnet)\b|"
    r"\bsed\s+-i\b|"
    r"(?:^|[;&|]\s*)git\s+(?:add|commit|push|checkout|reset|merge|rebase|cherry-pick|stash)\b)",
    re.IGNORECASE,
)


def _classify_codex_explore_cmd(cmd: str, cwd: Path | None) -> tuple[bool, str, str] | None:
    """If cmd is a single read-only inspection/search command, return (is_read, label, raw_target)."""
    s = cmd.strip()
    if not s or "\n" in s or _CODEX_MUTATION_RE.search(s):
        return None
    # Strip harmless leading PowerShell / UTF-8 preamble
    s_clean = re.sub(r"^\$[A-Za-z0-9_:]+\s*=\s*[^;]+;\s*", "", s).strip()
    # Ripgrep / Select-String / Get-ChildItem / find
    if re.match(r"^(?:rg|grep|Select-String)\b", s_clean, re.IGNORECASE):
        if "--files" in s_clean:
            return False, f"查找文件 ({shorten_command(s_clean, cwd)[:64]})", ""
        return False, f"搜索代码 ({shorten_command(s_clean, cwd)[:68]})", ""
    if re.match(r"^(?:Get-ChildItem|ls|dir|find)\b", s_clean, re.IGNORECASE):
        return True, f"浏览目录 ({shorten_command(s_clean, cwd)[:64]})", ""
    # Get-Content / cat / head / tail / sed -n
    m_gc = re.match(
        r"^(?:Get-Content|cat|head|tail)\b(?:\s+-[A-Za-z0-9]+(?:\s+\d+)?)*\s+['\"]?([^'\"|;]+)['\"]?",
        s_clean,
        re.IGNORECASE,
    )
    if m_gc:
        raw_fp = m_gc.group(1).strip()
        return True, display_path(raw_fp, cwd) or shorten_command(s_clean, cwd)[:72], raw_fp
    if re.match(r"^git\s+(?:status|diff|log|show)\b", s_clean, re.IGNORECASE):
        return True, shorten_command(s_clean, cwd)[:72], ""
    return None


def parse_codex_stream(
    records: list[dict],
    *,
    cwd: Path | None = None,
    depth: StreamDepth = "light",
    history_truncated: bool = False,
) -> tuple[dict, dict[str, dict]]:
    """Parse Codex JSONL records into the normalized mobile session stream schema."""
    from .failure_reasons import failure_code_for_codex

    results_by_id: dict[str, dict] = {}
    model_name = ""
    resolved_cwd = cwd

    for rec in records:
        rtype = rec.get("type")
        pl = rec.get("payload") if isinstance(rec.get("payload"), dict) else {}
        if rtype == "session_meta" and resolved_cwd is None and isinstance(pl.get("cwd"), str):
            try:
                resolved_cwd = Path(pl["cwd"])
            except Exception:
                pass
        elif rtype == "turn_context":
            if isinstance(pl.get("model"), str) and pl["model"]:
                model_name = pl["model"]
            if resolved_cwd is None and isinstance(pl.get("cwd"), str):
                try:
                    resolved_cwd = Path(pl["cwd"])
                except Exception:
                    pass
        elif rtype == "response_item" and pl.get("type") in {"function_call_output", "custom_tool_call_output"}:
            cid = str(pl.get("call_id") or pl.get("id") or "")
            if cid:
                out_text, exit_code, is_err = _parse_codex_tool_output(pl.get("output"))
                results_by_id[cid] = {
                    "text": out_text,
                    "exit_code": exit_code,
                    "is_error": is_err,
                    "timestamp": _iso_or_empty(rec.get("timestamp")),
                }

    raw_events: list[dict] = []
    detail_index: dict[str, dict] = {}
    session_edits: dict[str, dict] = {}

    for rec_idx, rec in enumerate(records):
        rtype = rec.get("type")
        ts = _iso_or_empty(rec.get("timestamp"))
        pl = rec.get("payload") if isinstance(rec.get("payload"), dict) else {}
        ptype = pl.get("type")

        if rtype == "event_msg":
            if ptype == "user_message" and isinstance(pl.get("message"), str):
                cleaned_u = redact_secrets(_CODEX_INLINE_SYS_TAGS_RE.sub("", pl["message"])).strip()
                if cleaned_u and not _CODEX_USER_SYSTEM_BLOCK_RE.match(cleaned_u):
                    raw_events.append({
                        "id": f"user:ev-{rec_idx}",
                        "kind": "user_turn",
                        "timestamp": ts,
                        "text": cleaned_u[:MAX_TEXT_CHARS],
                        "image_count": len(pl.get("images") or ()) if isinstance(pl.get("images"), list) else 0,
                    })
            elif ptype in {"error", "turn_failed", "task_failed"}:
                if ptype == "error" and (pl.get("will_retry") is True or pl.get("retrying") is True):
                    continue
                code = failure_code_for_codex(pl)
                err_msg = redact_secrets(str(pl.get("message") or pl.get("error") or "")).strip()
                raw_events.append({
                    "id": f"err:ev-{rec_idx}",
                    "kind": "error_banner",
                    "timestamp": ts,
                    "failure_code": code,
                    "text": err_msg[:1200] or "本轮 Codex 执行异常中断",
                })
            continue

        if rtype != "response_item":
            continue

        if ptype == "message":
            role = pl.get("role")
            if role == "user":
                prompt = _extract_codex_user_prompt(pl)
                if prompt is not None:
                    text, img_cnt = prompt
                    mid = str(pl.get("id") or f"u-{rec_idx}")[:48]
                    raw_events.append({
                        "id": f"user:{mid}",
                        "kind": "user_turn",
                        "timestamp": ts,
                        "text": text,
                        "image_count": img_cnt,
                    })
            elif role == "assistant":
                raw_txt = collector._assistant_text(pl.get("content"))
                cleaned_txt = redact_secrets(raw_txt).strip()
                if cleaned_txt:
                    is_final = pl.get("phase") in {"final", "final_answer"}
                    mid = str(pl.get("id") or f"a-{rec_idx}")[:48]
                    raw_events.append({
                        "id": f"txt:{mid}",
                        "kind": "assistant_text",
                        "timestamp": ts,
                        "phase": "final" if is_final else "commentary",
                        "text": cleaned_txt[:MAX_TEXT_CHARS],
                        "truncated": len(cleaned_txt) > MAX_TEXT_CHARS,
                    })
            continue

        if ptype == "reasoning":
            summary_list = pl.get("summary") if isinstance(pl.get("summary"), list) else []
            s_parts = [
                b["text"] for b in summary_list
                if isinstance(b, dict) and isinstance(b.get("text"), str)
            ]
            cleaned_think = redact_secrets("\n\n".join(s_parts)).strip()
            rid = str(pl.get("id") or f"r-{rec_idx}")[:48]
            t_id = f"think:{rid}"
            raw_events.append({
                "id": t_id,
                "kind": "thinking",
                "timestamp": ts,
                "text": cleaned_think[:MAX_THINKING_PREVIEW_CHARS],
                "redacted": not bool(cleaned_think),
                "has_full": len(cleaned_think) > MAX_THINKING_PREVIEW_CHARS,
            })
            if len(cleaned_think) > MAX_THINKING_PREVIEW_CHARS:
                detail_index[t_id] = {
                    "item_id": t_id,
                    "kind": "thinking",
                    "title": "完整思考摘要",
                    "content": cleaned_think[:MAX_ITEM_DETAIL_CHARS],
                    "truncated": len(cleaned_think) > MAX_ITEM_DETAIL_CHARS,
                }
            continue

        if ptype == "web_search_call":
            wid = str(pl.get("id") or pl.get("call_id") or f"ws-{rec_idx}")[:48]
            act = pl.get("action") if isinstance(pl.get("action"), dict) else {}
            q = redact_secrets(str(act.get("query") or pl.get("query") or ""))[:100]
            raw_events.append({
                "id": f"tool:{wid}",
                "kind": "_explore_step",
                "timestamp": ts,
                "tool": "web_search",
                "is_read": False,
                "label": f"网页搜索 {q}".strip(),
                "detail": "",
                "status": "done" if pl.get("status") == "completed" else "running",
                "sensitive": False,
                "preview": "",
                "has_full": False,
            })
            continue

        if ptype in {"function_call", "custom_tool_call", "mcp_tool_call"}:
            cid = str(pl.get("call_id") or pl.get("id") or f"c-{rec_idx}")[:56]
            tname = str(pl.get("name") or "tool")[:120]
            if tname in _CODEX_NOISY_WAIT_TOOLS:
                continue
            matched = results_by_id.get(cid)
            res_text = matched["text"] if matched is not None else ""
            is_err = bool(matched and matched["is_error"])
            status = "running" if matched is None else ("error" if is_err else "done")

            raw_args_str = ""
            targs: dict[str, Any] = {}
            if ptype == "custom_tool_call":
                raw_inp = pl.get("input")
                if isinstance(raw_inp, str):
                    raw_args_str = raw_inp
                    if raw_inp.lstrip().startswith("{"):
                        try:
                            parsed_in = json.loads(raw_inp)
                            if isinstance(parsed_in, dict):
                                targs = parsed_in
                        except ValueError:
                            pass
                elif isinstance(raw_inp, dict):
                    targs = raw_inp
            else:
                raw_arg_field = pl.get("arguments")
                if isinstance(raw_arg_field, str):
                    raw_args_str = raw_arg_field
                    try:
                        parsed_arg = json.loads(raw_arg_field)
                        if isinstance(parsed_arg, dict):
                            targs = parsed_arg
                    except ValueError:
                        pass
                elif isinstance(raw_arg_field, dict):
                    targs = raw_arg_field

            # 1. Check for apply_patch (direct tool OR inside JS REPL exec)
            patch_src = str(targs.get("patch") or raw_args_str or "")
            patch_blocks = _APPLY_PATCH_BLOCK_RE.findall(patch_src)
            if tname == "apply_patch" or patch_blocks:
                for b_i, p_body in enumerate(patch_blocks):
                    raw_events.extend(
                        _emit_codex_patch_events(
                            p_body,
                            base_id=f"{cid}-{b_i}",
                            ts=ts,
                            status=status,
                            err_text=redact_secrets(res_text).strip(),
                            cwd=resolved_cwd,
                            depth=depth,
                            detail_index=detail_index,
                            session_edits=session_edits,
                        )
                    )
                if patch_blocks:
                    continue

            # 2. Plan checklist (update_plan)
            if tname == "update_plan":
                raw_plan = targs.get("plan") if isinstance(targs.get("plan"), list) else []
                plan_items: list[dict] = []
                done_cnt = 0
                for entry in raw_plan[:24]:
                    if not isinstance(entry, dict):
                        continue
                    lbl = redact_secrets(str(entry.get("step") or entry.get("title") or "")).strip()
                    if not lbl:
                        continue
                    rst = str(entry.get("status") or "pending").lower()
                    nst = "done" if rst in {"completed", "done"} else (
                        "in_progress" if rst in {"in_progress", "running", "active"} else "pending"
                    )
                    if nst == "done":
                        done_cnt += 1
                    plan_items.append({"title": lbl[:180], "status": nst})
                if plan_items:
                    raw_events.append({
                        "id": f"tool:{cid}",
                        "kind": "plan_update",
                        "timestamp": ts,
                        "status": status,
                        "completed_count": done_cnt,
                        "total_count": len(plan_items),
                        "items": plan_items,
                    })
                continue

            # 3. Async user message tool -> commentary text
            if tname == "send_message_to_user_async":
                u_note = redact_secrets(str(targs.get("message") or targs.get("text") or raw_args_str)).strip()
                if u_note:
                    raw_events.append({
                        "id": f"txt:{cid}",
                        "kind": "assistant_text",
                        "timestamp": ts,
                        "phase": "commentary",
                        "text": u_note[:MAX_TEXT_CHARS],
                        "truncated": len(u_note) > MAX_TEXT_CHARS,
                    })
                continue

            # 4. Shell & JS REPL execution
            if tname in {"exec_command", "shell_command", "shell", "local_shell_call", "exec", "js", "write_stdin"}:
                extracted_cmds: list[str] = []
                if tname in {"exec", "js"} and raw_args_str:
                    ws_matches = _JS_WEB_SEARCH_RE.findall(raw_args_str)
                    if ws_matches and not _JS_EXEC_CMD_RE.search(raw_args_str):
                        for wm_i, grp in enumerate(ws_matches[:6]):
                            q_str = redact_secrets(next((g for g in grp if g), ""))[:100]
                            raw_events.append({
                                "id": f"tool:{cid}:ws{wm_i}",
                                "kind": "_explore_step",
                                "timestamp": ts,
                                "tool": "web_search",
                                "is_read": False,
                                "label": f"网页搜索 {q_str}".strip(),
                                "detail": "",
                                "status": status,
                                "sensitive": False,
                                "preview": "",
                                "has_full": False,
                            })
                        continue
                    for grp in _JS_EXEC_CMD_RE.findall(raw_args_str):
                        c_found = next((g for g in grp if g), "").strip()
                        if c_found:
                            extracted_cmds.append(c_found)
                elif isinstance(targs.get("cmd"), str):
                    extracted_cmds.append(targs["cmd"])
                elif isinstance(targs.get("command"), list):
                    extracted_cmds.append(" ".join(str(x) for x in targs["command"]))
                elif isinstance(targs.get("command"), str):
                    extracted_cmds.append(targs["command"])

                # If all extracted commands are pure read/search inspections, emit explore steps
                if extracted_cmds and len(extracted_cmds) <= 6:
                    classified = [_classify_codex_explore_cmd(c, resolved_cwd) for c in extracted_cmds]
                    if all(c is not None for c in classified) and status != "error":
                        redacted_body = redact_secrets(res_text).strip()
                        for c_idx, c_info in enumerate(classified):
                            assert c_info is not None
                            is_read, lbl, raw_target = c_info
                            step_id = f"tool:{cid}" if len(classified) == 1 else f"tool:{cid}:e{c_idx}"
                            sens = is_sensitive_path(raw_target, resolved_cwd) if raw_target else False
                            has_f = False
                            prev_s = ""
                            if not sens and redacted_body and c_idx == len(classified) - 1:
                                has_f = True
                                if depth == "full":
                                    prev_s = _head_lines(redacted_body, 20, 2_000)[0]
                                detail_index[step_id] = {
                                    "item_id": step_id,
                                    "kind": "explore_step",
                                    "title": lbl,
                                    "subtitle": "",
                                    "content": redacted_body[:MAX_ITEM_DETAIL_CHARS],
                                    "truncated": len(redacted_body) > MAX_ITEM_DETAIL_CHARS,
                                }
                            raw_events.append({
                                "id": step_id,
                                "kind": "_explore_step",
                                "timestamp": ts,
                                "tool": "Read" if is_read else "Grep",
                                "is_read": is_read,
                                "label": lbl[:180],
                                "detail": "",
                                "status": status,
                                "sensitive": sens,
                                "preview": "[已按本地隐私规则隐藏敏感文件内容]" if sens else prev_s,
                                "has_full": has_f,
                            })
                        continue

                if extracted_cmds:
                    shown_cmd = shorten_command(extracted_cmds[0], resolved_cwd)
                    if len(extracted_cmds) > 1:
                        shown_cmd = f"{shown_cmd}  (+{len(extracted_cmds) - 1} 条命令)"
                elif tname == "write_stdin":
                    shown_cmd = f"输入交互终端: {redact_secrets(str(targs.get('chars') or '')).strip()[:80]}"
                else:
                    clean_js = re.sub(r"^//\s*@exec:[^\n]*\n?", "", raw_args_str).strip()
                    first_js = clean_js.splitlines()[0] if clean_js else tname
                    shown_cmd = shorten_command(first_js, resolved_cwd)

                item_id = f"tool:{cid}"
                raw_line_count = res_text.count("\n") + 1 if res_text.strip() else 0
                was_pre_sliced = len(res_text) > MAX_ITEM_DETAIL_CHARS
                redacted_out = redact_secrets(res_text, max_input_chars=MAX_ITEM_DETAIL_CHARS, from_tail=True).strip("\n")
                max_l = MAX_CMD_LINES_FULL if depth == "full" else MAX_CMD_LINES_LIGHT
                max_c = MAX_CMD_CHARS_FULL if depth == "full" else MAX_CMD_CHARS_LIGHT
                preview_out, sliced_l, out_trunc = _tail_lines(redacted_out, max_l, max_c)
                total_l = max(raw_line_count, sliced_l)
                out_trunc = out_trunc or was_pre_sliced
                has_full = False
                if redacted_out and out_trunc:
                    has_full = True
                    detail_index[item_id] = {
                        "item_id": item_id,
                        "kind": "command_run",
                        "title": "终端执行",
                        "subtitle": shown_cmd,
                        "content": redacted_out[:MAX_ITEM_DETAIL_CHARS],
                        "total_lines": total_l,
                        "truncated": was_pre_sliced,
                    }
                exit_c = matched["exit_code"] if matched is not None else None
                desc = f"退出码 {exit_c}" if (exit_c is not None and exit_c != 0) else ""
                raw_events.append({
                    "id": item_id,
                    "kind": "command_run",
                    "timestamp": ts,
                    "tool": tname,
                    "command": shown_cmd or tname,
                    "description": desc,
                    "status": status,
                    "preview_output": preview_out,
                    "total_lines": total_l,
                    "truncated": out_trunc,
                    "has_full": has_full,
                })
                continue

            # 5. Subagents / Questions / MCP / Generic tools
            item_id = f"tool:{cid}"
            category = "tool"
            title = tname
            subtitle = ""
            if tname in {"request_user_input", "request_user_input_async"}:
                category = "question"
                qs = targs.get("questions") if isinstance(targs.get("questions"), list) else []
                first_q = qs[0].get("title") or qs[0].get("question") or "" if (qs and isinstance(qs[0], dict)) else ""
                title = "等待你的确认"
                subtitle = redact_secrets(str(first_q)).strip()[:160]
            elif tname in {"spawn_agent", "followup_task", "send_message"}:
                category = "subagent"
                role = str(targs.get("agent_type") or targs.get("role") or targs.get("recipient") or "协作智能体")
                title = f"子智能体 · {redact_secrets(role)[:64]}"
                msg_p = str(targs.get("message") or targs.get("prompt") or "")
                subtitle = redact_secrets(msg_p).strip().splitlines()[0][:140] if msg_p.strip() else ""
            elif ptype == "mcp_tool_call" or tname.startswith("mcp__"):
                category = "mcp"
                srv, act = _format_mcp_name(tname) if tname.startswith("mcp__") else (str(pl.get("server") or "MCP"), tname)
                title = f"{srv} · {act}"

            redacted_res = redact_secrets(res_text).strip()
            preview_res, _, res_trunc = _head_lines(
                redacted_res, 24 if depth == "full" else 6, 2_000 if depth == "full" else 360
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
            raw_events.append({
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
            })

    trailing_redacted = bool(
        raw_events and raw_events[-1]["kind"] == "thinking" and raw_events[-1].get("redacted")
    )
    return _finalize_stream_payload(
        "codex",
        raw_events,
        detail_index,
        session_edits,
        depth=depth,
        model_name=model_name,
        history_truncated=history_truncated,
        trailing_thinking=trailing_redacted,
    )


# ==============================================================================
# Antigravity Session Stream Parser
# ==============================================================================

_AGY_USER_REQ_RE = re.compile(r"<USER_REQUEST>\s*([\s\S]*?)\s*</USER_REQUEST>", re.IGNORECASE)
_AGY_STRIP_META_RE = re.compile(
    r"<(?:CONTEXT_SUMMARY|ADDITIONAL_METADATA|USER_SETTINGS_CHANGE|SYSTEM_MESSAGE|"
    r"EPHEMERAL_MESSAGE|IDE_CONTEXT)>[\s\S]*?"
    r"</(?:CONTEXT_SUMMARY|ADDITIONAL_METADATA|USER_SETTINGS_CHANGE|SYSTEM_MESSAGE|"
    r"EPHEMERAL_MESSAGE|IDE_CONTEXT)>",
    re.IGNORECASE,
)
_AGY_ATTACHMENT_RE = re.compile(r"(?:^[ \t]*-\s*)?\[Attachment:\s*([^\]]+)\]", re.MULTILINE)
_AGY_GENERIC_STAMP_RE = re.compile(r"^(?:Created At|Completed At):\s*[^\n]+\n")
_AGY_SYS_TAIL_RE = re.compile(
    r"\n*The following is a <SYSTEM_MESSAGE>[\s\S]*$", re.IGNORECASE
)
_AGY_EXPLORE_READ = frozenset({"read_file", "view_file", "view_file_outline", "view_code_item", "list_dir"})
_AGY_EXPLORE_SEARCH = frozenset({"find_by_name", "grep_search", "search_web", "read_url_content"})
_AGY_EXPLORE_ALL = _AGY_EXPLORE_READ | _AGY_EXPLORE_SEARCH
_AGY_EDIT_TOOLS = frozenset({"edit_file", "replace_file_content", "multi_replace_file_content", "write_file"})
_AGY_TRANSIENT_ERR_RE = re.compile(r"API error \(attempt \d+\):", re.IGNORECASE)


def _read_antigravity_records(path: Path) -> tuple[list[dict], bool]:
    max_agy_bytes = 2 * 1024 * 1024
    max_agy_lines = 720
    with path.open("rb") as handle:
        info = os.fstat(handle.fileno())
        if not stat.S_ISREG(info.st_mode):
            return [], False
        size = info.st_size
        tail_start = max(0, size - max_agy_bytes)
        if tail_start > 0:
            handle.seek(tail_start)
        chunk = handle.read(size - tail_start)
        if tail_start > 0:
            nl = chunk.find(b"\n")
            chunk = chunk[nl + 1:] if nl >= 0 else b""
        lines = [ln.strip() for ln in chunk.splitlines() if ln.strip()]
        history_truncated = tail_start > 0
        if len(lines) > max_agy_lines:
            lines = lines[-max_agy_lines:]
            history_truncated = True
        return _decode_lines(lines), history_truncated


def _clean_antigravity_generic_text(raw: str) -> str:
    if not raw:
        return ""
    s = raw.replace("\r\n", "\n")
    while s.startswith(("Created At:", "Completed At:")):
        nl = s.find("\n")
        if nl < 0:
            s = ""
            break
        s = s[nl + 1:]
    if "<SYSTEM_MESSAGE>" in s:
        marker = s.find("The following is a <SYSTEM_MESSAGE>")
        if marker >= 0:
            s = s[:marker].rstrip("\n")
        else:
            s = _AGY_SYS_TAIL_RE.sub("", s)
    return s.strip("\n")


def _unified_hunks_from_pair(
    edits: list[tuple[str, str]], *, max_lines: int
) -> tuple[list[dict], int, int, bool]:
    hunks: list[dict] = []
    additions = 0
    deletions = 0
    emitted = 0
    truncated = False

    for old_s, new_s in edits:
        old_lines = redact_secrets(old_s).splitlines() if old_s else []
        new_lines = redact_secrets(new_s).splitlines() if new_s else []
        if len(old_lines) + len(new_lines) > 260:
            deletions += len(old_lines)
            additions += len(new_lines)
            h_lines: list[dict] = []
            for idx, ln in enumerate(old_lines):
                if emitted < max_lines:
                    h_lines.append({"kind": "del", "old_line": idx + 1, "new_line": None, "text": ln[:200]})
                    emitted += 1
                else:
                    truncated = True
            for idx, ln in enumerate(new_lines):
                if emitted < max_lines:
                    h_lines.append({"kind": "add", "old_line": None, "new_line": idx + 1, "text": ln[:200]})
                    emitted += 1
                else:
                    truncated = True
            if h_lines:
                hunks.append({"header": f"@@ -1,{len(old_lines)} +1,{len(new_lines)} @@", "lines": h_lines})
            continue
        matcher = difflib.SequenceMatcher(a=old_lines, b=new_lines, autojunk=False)
        for group in matcher.get_grouped_opcodes(n=2):
            if not group:
                continue
            i1, i2 = group[0][1], group[-1][2]
            j1, j2 = group[0][3], group[-1][4]
            h_lines: list[dict] = []
            for tag, a0, a1, b0, b1 in group:
                if tag == "equal":
                    for offset in range(a1 - a0):
                        if emitted < max_lines:
                            h_lines.append({
                                "kind": "ctx",
                                "old_line": a0 + offset + 1,
                                "new_line": b0 + offset + 1,
                                "text": old_lines[a0 + offset][:200],
                            })
                            emitted += 1
                        else:
                            truncated = True
                else:
                    if tag in {"replace", "delete"}:
                        for idx in range(a0, a1):
                            deletions += 1
                            if emitted < max_lines:
                                h_lines.append({
                                    "kind": "del",
                                    "old_line": idx + 1,
                                    "new_line": None,
                                    "text": old_lines[idx][:200],
                                })
                                emitted += 1
                            else:
                                truncated = True
                    if tag in {"replace", "insert"}:
                        for idx in range(b0, b1):
                            additions += 1
                            if emitted < max_lines:
                                h_lines.append({
                                    "kind": "add",
                                    "old_line": None,
                                    "new_line": idx + 1,
                                    "text": new_lines[idx][:200],
                                })
                                emitted += 1
                            else:
                                truncated = True
            if h_lines:
                hunks.append({
                    "header": f"@@ -{i1 + 1},{max(0, i2 - i1)} +{j1 + 1},{max(0, j2 - j1)} @@",
                    "lines": h_lines,
                })
    return hunks, additions, deletions, truncated


def _classify_agy_error_code(err_text: str) -> str:
    lower = err_text.lower()
    if "quota" in lower or "resource_exhausted" in lower or "exhausted your capacity" in lower:
        return "quota_exhausted"
    if "rate limit" in lower or "too many requests" in lower or "429" in lower:
        return "rate_limited"
    if "context" in lower and ("limit" in lower or "exceeded" in lower or "too long" in lower):
        return "context_limit"
    if "unauthenticated" in lower or "401" in lower or "auth" in lower and "expired" in lower:
        return "auth_expired"
    if "safety" in lower or "recitation" in lower or "blocked" in lower:
        return "safety_refusal"
    if "connection" in lower or "request failed" in lower or "timeout" in lower or "eof" in lower:
        return "network_error"
    return ""


def _unwrap_agy_args(raw_args: Any) -> dict[str, Any]:
    """Decode JSON-stringified arg values emitted in compact Antigravity transcript.jsonl."""
    if not isinstance(raw_args, dict):
        return {}
    out: dict[str, Any] = {}
    for k, v in raw_args.items():
        if isinstance(v, str) and len(v) >= 2 and v[0] in ('"', "[", "{", "t", "f", "n", "-", "0", "1", "2", "3", "4", "5", "6", "7", "8", "9"):
            try:
                out[k] = json.loads(v)
                continue
            except ValueError:
                if v.startswith('"'):
                    out[k] = (
                        v[1:]
                        .replace("\\\\", "\x00")
                        .replace('\\"', '"')
                        .replace("\\n", "\n")
                        .replace("\\r", "")
                        .replace("\\t", "\t")
                        .replace("\x00", "\\")
                    )
                    continue
        out[k] = v
    return out


def parse_antigravity_stream(
    records: list[dict],
    *,
    cwd: Path | None = None,
    depth: StreamDepth = "light",
    history_truncated: bool = False,
    model_name: str = "",
    logs_dir: Path | None = None,
) -> tuple[dict, dict[str, dict]]:
    """Parse Antigravity transcript.jsonl steps into the normalized mobile session stream schema."""
    raw_events: list[dict] = []
    detail_index: dict[str, dict] = {}
    session_edits: dict[str, dict] = {}
    resolved_model = model_name
    last_focus_hint = ""

    # Precompute index of last PLANNER_RESPONSE so transient retry errors before it can be suppressed
    last_planner_idx = -1
    for i, r in enumerate(records):
        if r.get("type") == "PLANNER_RESPONSE":
            last_planner_idx = i
            if isinstance(r.get("model"), str) and r["model"]:
                resolved_model = r["model"]

    idx = 0
    total_recs = len(records)
    while idx < total_recs:
        rec = records[idx]
        rtype = rec.get("type")
        step_no = rec.get("step_index") if isinstance(rec.get("step_index"), int) else idx
        ts = _iso_or_empty(rec.get("created_at"))

        if rtype == "USER_INPUT" and rec.get("source") == "USER_EXPLICIT":
            raw_c = rec.get("content") if isinstance(rec.get("content"), str) else ""
            attachments = _AGY_ATTACHMENT_RE.findall(raw_c)
            img_count = sum(1 for a in attachments if "image/" in a.lower() or a.lower().endswith((".png", ".jpg", ".jpeg", ".webp", ".gif")))
            m_req = _AGY_USER_REQ_RE.search(raw_c)
            extracted = m_req.group(1) if m_req else _AGY_STRIP_META_RE.sub("", raw_c)
            extracted = _AGY_ATTACHMENT_RE.sub("", extracted)
            cleaned_u = redact_secrets(extracted).strip()
            if not cleaned_u and img_count > 0:
                cleaned_u = "[附带图片]"
            if cleaned_u:
                last_focus_hint = ""
                raw_events.append({
                    "id": f"user:s{step_no}",
                    "kind": "user_turn",
                    "timestamp": ts,
                    "text": cleaned_u[:MAX_TEXT_CHARS],
                    "image_count": img_count,
                })
            idx += 1
            continue

        if rtype == "ERROR_MESSAGE":
            err_raw = str(rec.get("error") or rec.get("content") or "").strip()
            if idx < last_planner_idx and _AGY_TRANSIENT_ERR_RE.search(err_raw):
                idx += 1
                continue
            cleaned_err = redact_secrets(err_raw).strip()
            if cleaned_err:
                raw_events.append({
                    "id": f"err:s{step_no}",
                    "kind": "error_banner",
                    "timestamp": ts,
                    "failure_code": _classify_agy_error_code(err_raw),
                    "text": cleaned_err[:1200],
                })
            idx += 1
            continue

        if rtype == "PLANNER_RESPONSE" and rec.get("source") == "MODEL":
            # Collect immediately following GENERIC tool-result steps
            tool_calls = [tc for tc in (rec.get("tool_calls") or ()) if isinstance(tc, dict)]
            generics: list[dict] = []
            look = idx + 1
            while look < total_recs and len(generics) < len(tool_calls):
                cand = records[look]
                ctype = cand.get("type")
                if ctype == "GENERIC":
                    generics.append(cand)
                    look += 1
                elif ctype == "SYSTEM_MESSAGE":
                    look += 1
                else:
                    break

            # 1. Thinking block
            raw_think = rec.get("thinking") if isinstance(rec.get("thinking"), str) else ""
            cleaned_think = redact_secrets(raw_think).strip()
            if cleaned_think:
                t_id = f"think:s{step_no}"
                raw_events.append({
                    "id": t_id,
                    "kind": "thinking",
                    "timestamp": ts,
                    "text": cleaned_think[:MAX_THINKING_PREVIEW_CHARS],
                    "redacted": False,
                    "has_full": len(cleaned_think) > MAX_THINKING_PREVIEW_CHARS,
                })
                if len(cleaned_think) > MAX_THINKING_PREVIEW_CHARS:
                    detail_index[t_id] = {
                        "item_id": t_id,
                        "kind": "thinking",
                        "title": "完整思考过程",
                        "content": cleaned_think[:MAX_ITEM_DETAIL_CHARS],
                        "truncated": len(cleaned_think) > MAX_ITEM_DETAIL_CHARS,
                    }

            # 2. Assistant prose content
            raw_prose = rec.get("content") if isinstance(rec.get("content"), str) else ""
            trunc_fields = rec.get("truncated_fields") if isinstance(rec.get("truncated_fields"), list) else []
            if "content" in trunc_fields and logs_dir is not None and not tool_calls and rec.get("status") == "DONE":
                from .antigravity import _read_full_step_content
                recovered = _read_full_step_content(logs_dir, step_no)
                if recovered is not None:
                    raw_prose = recovered[0]
            cleaned_prose = redact_secrets(raw_prose).strip()
            if cleaned_prose:
                is_final = (not tool_calls) and rec.get("status") == "DONE"
                if is_final:
                    last_focus_hint = ""
                raw_events.append({
                    "id": f"txt:s{step_no}",
                    "kind": "assistant_text",
                    "timestamp": ts,
                    "phase": "final" if is_final else "commentary",
                    "text": cleaned_prose[:MAX_TEXT_CHARS],
                    "truncated": len(cleaned_prose) > MAX_TEXT_CHARS,
                })

            # 3. Tool calls paired with GENERIC outputs
            for tc_i, tc in enumerate(tool_calls):
                tname = str(tc.get("name") or "tool")[:120]
                targs = _unwrap_agy_args(tc.get("args"))
                gen = generics[tc_i] if tc_i < len(generics) else None
                g_status_raw = str(gen.get("status") or "") if gen is not None else "RUNNING"
                status = (
                    "running" if g_status_raw == "RUNNING"
                    else ("error" if g_status_raw in {"ERROR", "INVALID"} else "done")
                )
                g_text = _clean_antigravity_generic_text(
                    gen.get("content") if (gen is not None and isinstance(gen.get("content"), str)) else ""
                )
                item_id = f"tool:s{step_no}-{tc_i}"

                if tname == "update_focus":
                    focus_val = redact_secrets(str(targs.get("focus") or "")).strip()
                    if focus_val:
                        last_focus_hint = focus_val
                    continue

                if tname in {"enter_plan_mode", "exit_plan_mode"}:
                    continue

                if tname == "manage_task":
                    act = str(targs.get("Action") or "").lower()
                    if act in {"list", "kill"}:
                        continue
                    if act == "status" and "Status: RUNNING" in g_text:
                        continue

                # Exploration tools
                if tname in _AGY_EXPLORE_ALL:
                    is_read = tname in _AGY_EXPLORE_READ
                    raw_fp = str(
                        targs.get("Path") or targs.get("AbsolutePath") or targs.get("TargetFile")
                        or targs.get("File") or targs.get("DirectoryPath") or targs.get("SearchPath") or ""
                    )
                    detail = ""
                    sensitive = False
                    if is_read:
                        label = display_path(raw_fp, cwd) or raw_fp or tname
                        sensitive = is_sensitive_path(raw_fp, cwd)
                        m_lines = re.match(r"^Showing lines (\d+)-(\d+) of (\d+)\n([\s\S]*)$", g_text)
                        if m_lines:
                            detail = f"第 {m_lines.group(1)}–{m_lines.group(2)} 行 / 共 {m_lines.group(3)} 行"
                            g_text = m_lines.group(4)
                    elif tname in {"search_web", "read_url_content"}:
                        q = redact_secrets(str(targs.get("query") or targs.get("Url") or ""))[:100]
                        label = ("网页搜索 " if tname == "search_web" else "读取网页 ") + q
                    elif tname == "find_by_name":
                        pat = str(targs.get("Pattern") or "")[:80]
                        label = f"查找文件 {pat}".strip()
                    else:
                        q = redact_secrets(str(targs.get("Query") or ""))[:80]
                        scope = display_path(raw_fp, cwd)
                        label = f"搜索 “{q}”" + (f" ({scope})" if scope else "")

                    if sensitive:
                        preview_s = "[已按本地隐私规则隐藏敏感文件内容]"
                        has_f = False
                    else:
                        red_body = redact_secrets(g_text).strip()
                        has_f = bool(red_body)
                        preview_s = _head_lines(red_body, 20, 2_000)[0] if (has_f and depth == "full") else ""
                        if has_f:
                            detail_index[item_id] = {
                                "item_id": item_id,
                                "kind": "explore_step",
                                "title": label,
                                "subtitle": detail,
                                "content": red_body[:MAX_ITEM_DETAIL_CHARS],
                                "truncated": len(red_body) > MAX_ITEM_DETAIL_CHARS,
                            }
                    raw_events.append({
                        "id": item_id,
                        "kind": "_explore_step",
                        "timestamp": ts,
                        "tool": tname,
                        "is_read": is_read,
                        "label": label[:180],
                        "detail": detail[:80],
                        "status": status,
                        "sensitive": sensitive,
                        "preview": preview_s,
                        "has_full": has_f,
                    })
                    continue

                # File edit tools
                if tname in _AGY_EDIT_TOOLS:
                    raw_fp = str(targs.get("Path") or targs.get("TargetFile") or "")
                    disp_path = display_path(raw_fp, cwd) or raw_fp or "未命名文件"
                    sensitive = is_sensitive_path(raw_fp, cwd)
                    is_create = tname == "write_file" and not bool(targs.get("Append"))
                    max_inline = MAX_HUNK_LINES_FULL if depth == "full" else MAX_HUNK_LINES_LIGHT

                    if sensitive:
                        hunks, add_cnt, del_cnt, patch_trunc, has_f = [], 0, 0, False, False
                    elif tname == "write_file":
                        content_s = str(targs.get("Content") or "")
                        hunks, add_cnt, del_cnt, patch_trunc = _fallback_patch_from_input(
                            "Write", {"content": content_s}, None, max_lines=max_inline
                        )
                        if patch_trunc:
                            full_h, _, _, full_t = _fallback_patch_from_input(
                                "Write", {"content": content_s}, None, max_lines=MAX_HUNKS_ITEM_DETAIL
                            )
                            detail_index[item_id] = {
                                "item_id": item_id,
                                "kind": "file_edit",
                                "title": disp_path,
                                "subtitle": f"+{add_cnt} -{del_cnt}",
                                "hunks": full_h,
                                "content": "",
                                "truncated": full_t,
                            }
                        has_f = item_id in detail_index
                    else:
                        pairs: list[tuple[str, str]] = []
                        if tname == "multi_replace_file_content" and isinstance(targs.get("ReplacementChunks"), list):
                            for ch in targs["ReplacementChunks"][:16]:
                                if isinstance(ch, dict):
                                    pairs.append((
                                        str(ch.get("TargetContent") or ""),
                                        str(ch.get("ReplacementContent") or ""),
                                    ))
                        else:
                            old_s = str(targs.get("Target") or targs.get("TargetContent") or "")
                            new_s = str(targs.get("Replacement") or targs.get("ReplacementContent") or "")
                            pairs.append((old_s, new_s))
                        hunks, add_cnt, del_cnt, patch_trunc = _unified_hunks_from_pair(pairs, max_lines=max_inline)
                        if patch_trunc:
                            full_h, _, _, full_t = _unified_hunks_from_pair(pairs, max_lines=MAX_HUNKS_ITEM_DETAIL)
                            detail_index[item_id] = {
                                "item_id": item_id,
                                "kind": "file_edit",
                                "title": disp_path,
                                "subtitle": f"+{add_cnt} -{del_cnt}",
                                "hunks": full_h,
                                "content": "",
                                "truncated": full_t,
                            }
                        has_f = item_id in detail_index

                    if not sensitive and status == "done":
                        full_rec = detail_index[item_id]["hunks"] if has_f else hunks
                        _record_session_edit(
                            session_edits,
                            raw_fp=raw_fp,
                            disp_path=disp_path,
                            action="create" if is_create else "edit",
                            add_cnt=add_cnt,
                            del_cnt=del_cnt,
                            full_rec_hunks=full_rec,
                            patch_trunc=patch_trunc,
                        )

                    raw_events.append({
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
                        "has_full": has_f,
                        "error_text": redact_secrets(g_text).strip()[:400] if status == "error" else "",
                    })
                    continue

                # Command execution
                if tname in {"run_command", "manage_task"}:
                    raw_cmd = str(targs.get("CommandLine") or targs.get("Command") or targs.get("TaskId") or "")
                    desc = redact_secrets(str(targs.get("toolSummary") or "")).strip()[:160]
                    clean_cmd = shorten_command(raw_cmd, cwd) if tname == "run_command" else f"后台任务结果 ({raw_cmd[-12:]})"

                    cmd_out = g_text
                    cmd_status = status
                    if cmd_out.startswith("Tool is running as a background task"):
                        if cmd_status == "done":
                            cmd_status = "background"
                        m_bg_log = re.search(r"Log output:\n([\s\S]*?)(?:\nYOU MUST TAKE ONE OF|$)", cmd_out)
                        cmd_out = m_bg_log.group(1).strip() if m_bg_log else ""
                    else:
                        m_cmd = re.match(r"^Command exited with code (-?\d+)\.\s*(?:Command output:\n)?([\s\S]*)$", cmd_out)
                        if m_cmd:
                            try:
                                ec = int(m_cmd.group(1))
                                if ec != 0 and cmd_status == "done":
                                    cmd_status = "error"
                            except ValueError:
                                pass
                            cmd_out = m_cmd.group(2)
                        elif tname == "manage_task":
                            m_mt = re.search(r"Log output:\n([\s\S]*?)(?:\nLast progress:|$)", cmd_out)
                            if m_mt:
                                cmd_out = m_mt.group(1)

                    raw_l = cmd_out.count("\n") + 1 if cmd_out.strip() else 0
                    was_pre = len(cmd_out) > MAX_ITEM_DETAIL_CHARS
                    red_out = redact_secrets(cmd_out, max_input_chars=MAX_ITEM_DETAIL_CHARS, from_tail=True).strip("\n")
                    max_l = MAX_CMD_LINES_FULL if depth == "full" else MAX_CMD_LINES_LIGHT
                    max_c = MAX_CMD_CHARS_FULL if depth == "full" else MAX_CMD_CHARS_LIGHT
                    preview_out, sl_l, out_tr = _tail_lines(red_out, max_l, max_c)
                    tot_l = max(raw_l, sl_l)
                    out_tr = out_tr or was_pre
                    has_f = False
                    if red_out and out_tr:
                        has_f = True
                        detail_index[item_id] = {
                            "item_id": item_id,
                            "kind": "command_run",
                            "title": desc or "命令输出",
                            "subtitle": clean_cmd,
                            "content": red_out[:MAX_ITEM_DETAIL_CHARS],
                            "total_lines": tot_l,
                            "truncated": was_pre,
                        }
                    raw_events.append({
                        "id": item_id,
                        "kind": "command_run",
                        "timestamp": ts,
                        "tool": tname,
                        "command": clean_cmd,
                        "description": desc,
                        "status": cmd_status,
                        "preview_output": preview_out,
                        "total_lines": tot_l,
                        "truncated": out_tr,
                        "has_full": has_f,
                    })
                    continue

                # Plan checklist
                if tname in {"update_steps", "task_boundary"}:
                    if tname == "update_steps" and isinstance(targs.get("steps"), list):
                        p_items: list[dict] = []
                        d_cnt = 0
                        for entry in targs["steps"][:20]:
                            if not isinstance(entry, dict):
                                continue
                            lbl = redact_secrets(str(entry.get("title") or "")).strip()
                            if not lbl:
                                continue
                            rst = str(entry.get("status") or "pending").lower()
                            nst = "done" if rst in {"done", "completed"} else (
                                "in_progress" if rst == "in_progress" else "pending"
                            )
                            if nst == "done":
                                d_cnt += 1
                            p_items.append({"title": lbl[:180], "status": nst})
                        if p_items:
                            raw_events.append({
                                "id": item_id,
                                "kind": "plan_update",
                                "timestamp": ts,
                                "status": status,
                                "completed_count": d_cnt,
                                "total_count": len(p_items),
                                "items": p_items,
                            })
                    continue

                # Generic / Subagent / Question / Browser / MCP
                category = "tool"
                title = tname
                subtitle = ""
                if tname == "ask_question":
                    category = "question"
                    qs = targs.get("questions") if isinstance(targs.get("questions"), list) else []
                    fq = qs[0].get("question") or "" if (qs and isinstance(qs[0], dict)) else ""
                    title = "向你确认问题"
                    subtitle = redact_secrets(str(fq)).strip()[:160]
                elif tname in {"invoke_subagent", "send_message", "run_workflow"}:
                    category = "subagent"
                    role = str(targs.get("Role") or targs.get("TypeName") or targs.get("Description") or "子智能体")
                    title = f"子智能体 · {redact_secrets(role)[:64]}"
                    pr = str(targs.get("Prompt") or targs.get("Message") or "")
                    subtitle = redact_secrets(pr).strip().splitlines()[0][:140] if pr.strip() else ""
                elif tname == "webview_browser":
                    category = "mcp"
                    title = "内置浏览器操作"
                elif tname.startswith("mcp_"):
                    category = "mcp"
                    title = tname.replace("mcp_", "MCP · ").replace("_", " ")

                red_res = redact_secrets(g_text).strip()
                prev_res, _, r_trunc = _head_lines(
                    red_res, 24 if depth == "full" else 6, 2_000 if depth == "full" else 360
                )
                has_f = False
                if red_res and r_trunc:
                    has_f = True
                    detail_index[item_id] = {
                        "item_id": item_id,
                        "kind": "tool_call",
                        "title": title,
                        "subtitle": subtitle,
                        "content": red_res[:MAX_ITEM_DETAIL_CHARS],
                        "truncated": len(red_res) > MAX_ITEM_DETAIL_CHARS,
                    }
                raw_events.append({
                    "id": item_id,
                    "kind": "tool_call",
                    "timestamp": ts,
                    "tool": tname,
                    "category": category,
                    "title": title[:140],
                    "subtitle": subtitle[:180],
                    "status": status,
                    "preview_output": prev_res,
                    "has_full": has_f,
                })

            idx += 1 + len(generics)
            continue

        idx += 1

    return _finalize_stream_payload(
        "antigravity",
        raw_events,
        detail_index,
        session_edits,
        depth=depth,
        model_name=resolved_model,
        history_truncated=history_truncated,
        focus_hint=last_focus_hint,
    )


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
        self._resolved: dict[str, tuple[float, Path, Path | None, Path | None, str]] = {}

    def _fingerprint(self, info) -> tuple:
        return info.st_dev, info.st_ino, info.st_size, info.st_mtime_ns

    def _resolve_target(self, source_id: str, tool: str, wanted: str) -> tuple[Path, Path | None, Path | None, str] | None:
        import time as _time
        from .task_results import _unlinked, resolve_local_session

        now = _time.monotonic()
        with self._lock:
            hit = self._resolved.get(source_id)
        if hit is not None and (now - hit[0]) < 20.0 and _unlinked(hit[1]):
            return hit[1], hit[2], hit[3], hit[4]

        if tool == "antigravity":
            from .antigravity import resolve_antigravity_transcript
            agy_base = getattr(self._local, "antigravity_home", None) if self._local is not None else None
            prev_model = hit[4] if hit is not None else ""
            resolved = resolve_antigravity_transcript(wanted, base=agy_base, include_model=not bool(prev_model))
            if resolved is None:
                with self._lock:
                    self._resolved.pop(source_id, None)
                return None
            transcript_path, logs_dir, cwd, model_name = resolved
            if not _unlinked(transcript_path):
                return None
            valid_cwd = cwd if (cwd and cwd.is_dir() and _unlinked(cwd)) else None
            eff_model = model_name or prev_model
            with self._lock:
                if len(self._resolved) >= 128 and source_id not in self._resolved:
                    self._resolved.pop(next(iter(self._resolved)))
                self._resolved[source_id] = (now, transcript_path, logs_dir, valid_cwd, eff_model)
            return transcript_path, logs_dir, valid_cwd, eff_model

        session = (
            self._local.resolve(source_id)
            if self._local is not None
            else resolve_local_session(source_id, require_workspace=False)
        )
        if session is None or session.tool != tool or not _unlinked(session.path):
            with self._lock:
                self._resolved.pop(source_id, None)
            return None
        valid_cwd = session.cwd if (session.cwd and session.cwd.is_dir() and _unlinked(session.cwd)) else None
        with self._lock:
            if len(self._resolved) >= 128 and source_id not in self._resolved:
                self._resolved.pop(next(iter(self._resolved)))
            self._resolved[source_id] = (now, session.path, None, valid_cwd, "")
        return session.path, None, valid_cwd, ""

    def read_full_state(self, source_id: str, *, depth: StreamDepth = "light") -> tuple[dict, dict[str, dict]] | None:
        if not isinstance(source_id, str):
            return None
        tool, sep, wanted = source_id.partition(":")
        if not sep or tool not in {"claude", "codex", "antigravity"} or not wanted:
            return None

        target = self._resolve_target(source_id, tool, wanted)
        if target is None:
            return None
        target_path, logs_dir, cwd, model_name = target

        try:
            fp = self._fingerprint(target_path.stat())
        except OSError:
            return None
        cache_key = (source_id, depth)
        with self._lock:
            cached = self._cache.get(cache_key)
            if cached is not None and cached[0] == fp:
                return cached[1], cached[2]

        try:
            if tool == "antigravity":
                records, history_truncated = _read_antigravity_records(target_path)
            elif tool == "claude":
                records, history_truncated = _read_claude_records(target_path)
            else:
                records, history_truncated = _read_codex_records(target_path)
        except OSError:
            return None
        if not records:
            return None

        if tool == "antigravity":
            stream, details = parse_antigravity_stream(
                records,
                cwd=cwd,
                depth=depth,
                history_truncated=history_truncated,
                model_name=model_name,
                logs_dir=logs_dir,
            )
        elif tool == "claude":
            stream, details = parse_claude_stream(
                records, cwd=cwd, depth=depth, history_truncated=history_truncated
            )
        else:
            stream, details = parse_codex_stream(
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
