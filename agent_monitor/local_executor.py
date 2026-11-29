"""Bounded local continuation of an explicitly selected, inactive agent session.

Prompts travel only over child stdin. No shell, credential parsing, permission
grants, retries, forks, global settings changes, or tool-output forwarding.
"""
from __future__ import annotations

from dataclasses import dataclass, field, replace
import hashlib
import json
import os
from pathlib import Path
import queue
import re
import shutil
import signal
import stat
import struct
import subprocess
import sys
import tempfile
import threading
import time
from typing import Callable
import uuid

from . import collector
from .codex_async_questions import CodexAsyncQuestions
from .task_results import LocalSession, resolve_local_project, resolve_local_session, _unlinked
from .failure_reasons import (
    FAILURE_LABELS, failure_code_for_antigravity, failure_code_for_claude,
    failure_code_for_codex, has_codex_error_info,
)
from .model_capabilities import antigravity_catalog_rows, normalize_catalog, selected_settings
from .provider_controls import normalize_request, UnsupportedControl
from .session_controls import ImageAttachment, MAX_REPLY_IMAGES, ModelSelection, reply_fingerprint

NEW_SOURCE_RE = re.compile(r"^(codex|claude|antigravity):new_([0-9a-f]{24})\Z")

MAX_PROMPT_CHARS = 8_000
MAX_LINE_BYTES = 1024 * 1024
MAX_STREAM_BYTES = 32 * 1024 * 1024
MAX_COMMANDS = 512
RESUME_JOURNAL_SAMPLE_BYTES = 64 * 1024
RESUME_JOURNAL_EVENT_BYTES = 32 * 1024
INACTIVE = frozenset({"idle", "completed", "error"})
REASONS = {
    "unavailable": "这台电脑暂时无法续接这个会话",
    "busy": "任务正在执行或等待处理，请先在电脑上完成当前操作",
    "unknown": "当前任务状态尚未确认，请稍后刷新",
    "changed": "任务状态已变化，请刷新后重新发送",
    "permissions": "暂时无法完整保留这个会话的权限设置，请在电脑上继续",
    "approval": "这一步需要在电脑上确认权限或补充信息",
    "cli": "这台电脑尚未找到可用的代理程序",
    "invalid": "回复内容或任务标识无效",
    "closed": "电脑端服务正在关闭",
    "duplicate": "这条回复已经处理过，请刷新查看结果",
    "declined": "已拒绝本次操作，本轮已停止",
    "cancelled": "本次回复已停止，部分操作可能已经执行",
    "timeout": "等待执行结果超时，请在电脑上确认后再继续",
    "protocol": "未能确认这轮回复的执行结果，请在电脑上查看",
    "failed": "代理未能完成本轮回复，请在电脑上查看",
}
REASONS.update(FAILURE_LABELS)


class ExecutionIssue(Exception):
    def __init__(self, code: str, state: str = "blocked"):
        self.code, self.state = code, state
        super().__init__(code)


def _same_path(a, b) -> bool:
    return os.path.normcase(os.path.abspath(a)) == os.path.normcase(os.path.abspath(b))


def _codex_approval_path(value, cwd):
    return (isinstance(value, str) and bool(value) and "\x00" not in value
            and Path(value).is_absolute() and ".." not in Path(value).parts and _same_path(value, cwd))


def _codex_local_approval_environment(environments, cwd):
    # Codex reserves "local"; a registered remote environment cannot use it.
    # Only the selection reported by this owned child on the verified resume
    # is authority. Neither a request field nor a matching path is enough alone.
    if not isinstance(environments, list) or len(environments) != 1:
        return False
    env = environments[0]
    if not isinstance(env, dict) or set(env) != {"environmentId", "cwd", "runtimeWorkspaceRoots"}:
        return False
    roots = env.get("runtimeWorkspaceRoots")
    return (
        env.get("environmentId") == "local"
        and _codex_approval_path(env.get("cwd"), cwd)
        and isinstance(roots, list)
        and 1 <= len(roots) <= 16
        and all(
            isinstance(r, str) and bool(r) and "\x00" not in r
            and Path(r).is_absolute() and ".." not in Path(r).parts
            for r in roots
        )
        and any(_codex_approval_path(r, cwd) for r in roots)
    )


def _stamp(path: Path) -> tuple:
    return _stat_stamp(path.stat())


def _stat_stamp(value):
    return value.st_dev, value.st_ino, value.st_size, value.st_mtime_ns


def _codex_store_cli() -> str | None:
    """Resolve the console CLI in the current user's registered Codex Store package."""
    import ctypes
    from ctypes import wintypes as w

    try:
        # Use AppModel's current-user registration, including non-default install
        # volumes. Do not search WindowsApps, executable aliases, or user caches.
        api = ctypes.WinDLL("kernelbase.dll", winmode=0x800)  # LOAD_LIBRARY_SEARCH_SYSTEM32
        packages = api.GetPackagesByPackageFamily
        packages.argtypes = [w.LPCWSTR, ctypes.POINTER(w.UINT), ctypes.POINTER(w.LPWSTR),
                             ctypes.POINTER(w.UINT), w.LPWSTR]
        names = (w.LPWSTR * 32)()
        buffer = ctypes.create_unicode_buffer(8192)
        count, length = w.UINT(len(names)), w.UINT(len(buffer))
        if packages("OpenAI.Codex_2p2nqsd0c76g0", ctypes.byref(count), names,
                    ctypes.byref(length), buffer) != 0:
            return None
        main_packages = [name for name in names[:count.value] if name and re.fullmatch(
            r"OpenAI\.Codex_(?:[0-9]{1,5}\.){3}[0-9]{1,5}_(?:x64|arm64)__2p2nqsd0c76g0", name)]
        if len(main_packages) != 1:
            return None
        name = main_packages[0]
        origin = w.UINT()
        get_origin = api.GetStagedPackageOrigin
        get_origin.argtypes = [w.LPCWSTR, ctypes.POINTER(w.UINT)]
        if get_origin(name, ctypes.byref(origin)) != 0 or origin.value != 3:  # PackageOrigin_Store
            return None
        location = ctypes.create_unicode_buffer(32768)
        length = w.UINT(len(location))
        get_path = api.GetPackagePathByFullName
        get_path.argtypes = [w.LPCWSTR, ctypes.POINTER(w.UINT), w.LPWSTR]
        if get_path(name, ctypes.byref(length), location) != 0:
            return None
        root = Path(location.value)
        cli = root / "app" / "resources" / "codex.exe"
        if (not root.is_absolute() or root.drive.startswith("\\\\") or ".." in root.parts
                or root.name.casefold() != name.casefold()
                or not _unlinked(cli) or not cli.is_file()):
            return None
        # The package also contains the similarly named Electron GUI. Verify the
        # fixed resource really is a console PE for the registered architecture.
        with cli.open("rb") as stream:
            dos = stream.read(64)
            if len(dos) != 64 or dos[:2] != b"MZ":
                return None
            stream.seek(int.from_bytes(dos[60:64], "little"))
            pe = stream.read(94)
        machine = 0x8664 if "_x64__" in name else 0xAA64
        flags = int.from_bytes(pe[22:24], "little")
        if (len(pe) == 94 and pe[:4] == b"PE\0\0" and int.from_bytes(pe[4:6], "little") == machine
                and flags & 0x0002 and not flags & 0x2000  # executable image, not a DLL
                and int.from_bytes(pe[20:22], "little") >= 70
                and pe[24:26] == b"\x0b\x02" and pe[92:94] == b"\x03\x00"):
            return str(cli)
    except (AttributeError, OSError, ValueError):
        pass  # Missing/unsupported AppModel, inaccessible package, or a concurrent update.
    return None


def _windows_exe(path: Path) -> str | None:
    try:
        if path.is_file():
            target = path.resolve(strict=True)
            if target.suffix.casefold() == ".exe" and not _same_path(target.parent, Path.cwd()):
                return str(target)
    except (OSError, RuntimeError):
        pass
    return None


def _parse_semver_tuple(raw: object) -> tuple[int, int, int] | None:
    if not isinstance(raw, str):
        return None
    m = re.fullmatch(r"([0-9]{1,4})\.([0-9]{1,4})\.([0-9]{1,5})", raw.strip())
    return (int(m.group(1)), int(m.group(2)), int(m.group(3))) if m else None


def _claude_desktop_cli_entry() -> tuple[tuple[int, int, int], str] | None:
    """Resolve Claude Desktop's newest bundled Claude Code console binary."""
    appdata = os.environ.get("APPDATA", "")
    if not appdata or not Path(appdata).is_absolute():
        return None
    base = Path(appdata) / "Claude" / "claude-code"
    if not _unlinked(base) or not base.is_dir():
        return None
    best: tuple[tuple[int, int, int], str] | None = None
    try:
        for ver_dir in base.iterdir():
            if not ver_dir.is_dir() or not _unlinked(ver_dir):
                continue
            ver_tuple = _parse_semver_tuple(ver_dir.name)
            if ver_tuple is None:
                continue
            direct = _windows_exe(ver_dir / "claude.exe")
            if direct and _unlinked(Path(direct)):
                if best is None or ver_tuple > best[0]:
                    best = (ver_tuple, direct)
                continue
            for sub in ver_dir.iterdir():
                if not sub.is_dir() or not _unlinked(sub) or not re.fullmatch(r"[0-9a-f]{8,40}", sub.name):
                    continue
                found = _windows_exe(sub / "claude.exe")
                if found and _unlinked(Path(found)) and (best is None or ver_tuple > best[0]):
                    best = (ver_tuple, found)
    except OSError:
        return None
    return best


def _claude_desktop_cli() -> str | None:
    entry = _claude_desktop_cli_entry()
    return entry[1] if entry else None


def find_executable(tool: str) -> str | None:
    """Resolve native executables, never execute a Windows shell/npm shim."""
    if tool not in {"codex", "claude", "antigravity"}:
        return None
    binary = "agy" if tool == "antigravity" else tool
    entries = [p for p in os.environ.get("PATH", "").split(os.pathsep)
               if p and Path(p).is_absolute() and not _same_path(p, Path.cwd())]
    search = os.pathsep.join(entries)
    if os.name != "nt":
        found = shutil.which(binary, path=search)
        if found and Path(found).is_file():
            return str(Path(found).resolve())
        if tool == "antigravity":
            local_bin = Path.home() / ".local" / "bin" / "agy"
            if _unlinked(local_bin) and local_bin.is_file() and os.access(local_bin, os.X_OK):
                return str(local_bin.resolve())
        return None
    # shutil.which("codex.exe") on Windows may append PATHEXT and return
    # codex.exe.cmd, or prepend the current directory. Only probe exact names.
    for directory in entries:
        found = _windows_exe(Path(directory) / (binary + ".exe"))
        if found:
            return found
    if tool == "antigravity":
        appdata = os.environ.get("LOCALAPPDATA", "")
        if appdata and Path(appdata).is_absolute() and _unlinked(Path(appdata)):
            return _windows_exe(Path(appdata) / "agy" / "bin" / "agy.exe")
        return None
    shim = shutil.which(tool, path=search)
    if shim and Path(shim).is_absolute() and not _same_path(Path(shim).parent, Path.cwd()):
        base = Path(shim).parent
        if tool == "claude":
            candidates = [base / "node_modules/@anthropic-ai/claude-code/bin/claude.exe"]
        else:
            candidates = [base / ("node_modules/@openai/" + package + "/vendor/" + arch + "/codex/codex.exe")
                          for package in ("codex", "codex-win32-x64", "codex-win32-arm64")
                          for arch in ("x86_64-pc-windows-msvc", "aarch64-pc-windows-msvc")]
        for candidate in candidates:
            found = _windows_exe(candidate)
            if found:
                if tool == "claude":
                    try:
                        pkg = base / "node_modules/@anthropic-ai/claude-code/package.json"
                        npm_ver = _parse_semver_tuple(json.loads(pkg.read_text(encoding="utf-8")).get("version")) if pkg.is_file() else None
                        desktop_entry = _claude_desktop_cli_entry()
                        if npm_ver is not None and desktop_entry is not None and desktop_entry[0] > npm_ver:
                            return desktop_entry[1]
                    except (OSError, ValueError, TypeError):
                        pass
                return found
    if tool == "codex":
        return _codex_store_cli()
    if tool == "claude":
        return _claude_desktop_cli()
    return None


def supported_tools() -> list[str]:
    return [tool for tool in ("codex", "claude", "antigravity") if find_executable(tool)]


def _workspace_write_filesystem(cwd: Path, extra_roots=()) -> dict:
    filesystem = {":root": "read"}
    for root in (str(cwd), *extra_roots):
        if not isinstance(root, str) or not Path(root).is_absolute() or any(c in root for c in "*?\x00\r\n"):
            raise ExecutionIssue("permissions")
        if root.startswith(("\\\\", "//")):
            raise ExecutionIssue("permissions")
        filesystem[root] = "write"
        for protected in (".git", ".agents", ".codex"):
            filesystem[str(Path(root) / protected)] = "read"
    filesystem[":tmpdir"] = "write"
    filesystem[":slash_tmp"] = "write"
    return filesystem


def _permission_profile(context: dict, cwd: Path) -> dict:
    """Translate only understood local access entries; narrow full-access desktop sessions to workspace-write."""
    profile = context.get("permission_profile")
    filesystem = {}
    if isinstance(profile, dict):
        if profile.get("type") == "disabled":
            if set(profile) - {"type"}:
                raise ExecutionIssue("permissions")
            filesystem = _workspace_write_filesystem(cwd)
            return {"filesystem": filesystem, "network": {"enabled": False}}
        if profile.get("type") != "managed" or profile.get("network") not in {"restricted", "enabled"}:
            raise ExecutionIssue("permissions")
        fs = profile.get("file_system")
        if not isinstance(fs, dict) or fs.get("type") != "restricted" or not isinstance(fs.get("entries"), list):
            raise ExecutionIssue("permissions")
        entries = fs["entries"]
        actual = context.get("file_system_sandbox_policy")
        if actual is not None and (not isinstance(actual, dict) or actual.get("kind") != "restricted"
                                   or actual.get("entries") != entries):
            raise ExecutionIssue("permissions")
        if not entries or len(entries) > 256:
            raise ExecutionIssue("permissions")
        for entry in entries:
            if not isinstance(entry, dict) or set(entry) - {"path", "access", "missing_path_behavior"}:
                raise ExecutionIssue("permissions")
            access, path = entry.get("access"), entry.get("path")
            if access not in {"read", "write", "deny"} or not isinstance(path, dict):
                raise ExecutionIssue("permissions")
            if entry.get("missing_path_behavior") not in {None, "skip"}:
                raise ExecutionIssue("permissions")
            if path.get("type") == "path" and set(path) == {"type", "path"}:
                key = path["path"]
                if not isinstance(key, str) or not Path(key).is_absolute() or any(c in key for c in "*?\x00\n\r"):
                    raise ExecutionIssue("permissions")
                if key.startswith(("\\\\", "//")):
                    raise ExecutionIssue("permissions")
            elif path.get("type") == "special" and set(path) == {"type", "value"}:
                value = path["value"]
                if not isinstance(value, dict) or set(value) != {"kind"} or value["kind"] not in {"root", "slash_tmp", "tmpdir"}:
                    raise ExecutionIssue("permissions")
                key = ":" + value["kind"]
                if key == ":root" and access != "read":
                    raise ExecutionIssue("permissions")
            else:
                raise ExecutionIssue("permissions")
            previous = filesystem.get(key)
            # Conflicting duplicates are reduced, never broadened.
            rank = {"deny": 0, "read": 1, "write": 2}
            filesystem[key] = min((previous, access), key=lambda x: rank[x]) if previous else access
    else:
        policy = context.get("sandbox_policy")
        if not isinstance(policy, dict) or policy.get("type") not in {"read-only", "workspace-write", "danger-full-access"}:
            raise ExecutionIssue("permissions")
        if set(policy) - {"type", "writable_roots", "network_access", "exclude_tmpdir_env_var", "exclude_slash_tmp"}:
            raise ExecutionIssue("permissions")
        if policy["type"] == "danger-full-access":
            filesystem = _workspace_write_filesystem(cwd)
        else:
            filesystem[":root"] = "read"
            if policy["type"] == "workspace-write":
                roots = [str(cwd), *policy.get("writable_roots", [])]
                for root in roots:
                    if not isinstance(root, str) or not Path(root).is_absolute() or any(c in root for c in "*?\x00\r\n"):
                        raise ExecutionIssue("permissions")
                    filesystem[root] = "write"
                    for protected in (".git", ".agents", ".codex"):
                        filesystem[str(Path(root) / protected)] = "read"
                if not policy.get("exclude_tmpdir_env_var", False):
                    filesystem[":tmpdir"] = "write"
                if not policy.get("exclude_slash_tmp", False):
                    filesystem[":slash_tmp"] = "write"
    if not filesystem:
        raise ExecutionIssue("permissions")
    return {"filesystem": filesystem, "network": {"enabled": False}}


@dataclass(frozen=True)
class _Target:
    source_id: str
    tool: str
    session_id: str
    path: Path
    cwd: Path
    stamp: tuple
    executable: str
    profile: dict | None = None
    model: str | None = None
    effort: str | None = None
    claude_mode: str | None = None
    claude_original_mode: str | None = None
    directory_identity: tuple = ()
    status: str = ""
    is_new: bool = False


def _codex_resume_checkpoint(target):
    """Remember the existing end of an already verified, plain Codex journal."""
    if target.path.suffix != ".jsonl" or not _unlinked(target.path):
        return None
    size = target.stamp[2]
    offset = max(0, size - RESUME_JOURNAL_SAMPLE_BYTES)
    if size <= 0:
        return None
    try:
        with target.path.open("rb") as handle:
            info = os.fstat(handle.fileno())
            if not stat.S_ISREG(info.st_mode) or _stat_stamp(info) != target.stamp:
                return None
            handle.seek(offset)
            tail = handle.read(size - offset)
            if len(tail) != size - offset or not tail.endswith(b"\n") or _stamp(target.path) != target.stamp:
                return None
        return offset, hashlib.sha256(tail).digest()
    except (OSError, ValueError):
        return None


def _no_duplicate_json_fields(pairs):
    value = dict(pairs)
    if len(value) != len(pairs):
        raise ValueError("duplicate journal fields")
    return value


def _codex_resume_metadata(target, fresh, checkpoint, resumed):
    """Accept one event written by the particular owned app-server resume."""
    size, new_size = target.stamp[2], fresh.stamp[2]
    if (checkpoint is None or target.stamp[:2] != fresh.stamp[:2]
            or not 0 < new_size - size <= RESUME_JOURNAL_EVENT_BYTES):
        return False
    offset, digest = checkpoint
    try:
        if not _unlinked(target.path):
            return False
        with target.path.open("rb") as handle:
            info = os.fstat(handle.fileno())
            if not stat.S_ISREG(info.st_mode) or _stat_stamp(info) != fresh.stamp:
                return False
            handle.seek(offset)
            previous = handle.read(size - offset)
            data = handle.read(new_size - size + 1)
            if (_stat_stamp(os.fstat(handle.fileno())) != fresh.stamp or _stamp(target.path) != fresh.stamp
                    or len(previous) != size - offset or hashlib.sha256(previous).digest() != digest
                    or len(data) != new_size - size or not data.endswith(b"\n") or data.count(b"\n") != 1):
                return False
        event = json.loads(data, object_pairs_hook=_no_duplicate_json_fields)
        if (not isinstance(event, dict) or set(event) != {"type", "timestamp", "ordinal", "payload"}
                or event["type"] != "event_msg" or type(event["ordinal"]) is not int or event["ordinal"] < 0
                or not isinstance(event["timestamp"], str)
                or not re.fullmatch(r"\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d(?:\.\d{1,9})?Z", event["timestamp"])):
            return False
        payload = event["payload"]
        if (not isinstance(payload, dict) or set(payload) != {"type", "thread_id", "thread_settings"}
                or payload["type"] != "thread_settings_applied" or payload["thread_id"] != target.session_id):
            return False
        settings = payload["thread_settings"]
        bindings = {"model": "model", "model_provider_id": "modelProvider",
                    "approval_policy": "approvalPolicy", "approvals_reviewer": "approvalsReviewer",
                    "reasoning_effort": "reasoningEffort", "disabled_plugin_ids": "disabledPluginIds"}
        required_keys = set(bindings) | {
            "service_tier", "collaboration_mode", "cwd", "runtime_workspace_roots",
            "permission_profile", "requested_approvals_reviewer", "active_permission_profile",
        }
        optional_bindings = {"personality": "personality", "reasoning_summary": "reasoningSummary"}
        if (not isinstance(settings, dict)
                or not (required_keys <= set(settings) <= (required_keys | set(optional_bindings)))
                or any(settings[k] != resumed.get(v) for k, v in bindings.items())
                or settings["requested_approvals_reviewer"] != "user" or settings["approval_policy"] != "untrusted"
                or settings["approvals_reviewer"] != "user" or not isinstance(settings["cwd"], str)
                or not _same_path(settings["cwd"], target.cwd)):
            return False
        tier, echo_tier = settings["service_tier"], resumed.get("serviceTier")
        if tier != echo_tier and not (tier == "default" and echo_tier is None):
            return False
        cm, echo_cm = settings["collaboration_mode"], resumed.get("collaborationMode")
        if cm != echo_cm:
            if not (isinstance(cm, dict) and isinstance(echo_cm, dict)
                    and cm.get("mode") == echo_cm.get("mode") == "default"
                    and isinstance(cm.get("settings"), dict) and isinstance(echo_cm.get("settings"), dict)
                    and cm["settings"].get("model") == echo_cm["settings"].get("model")
                    and cm["settings"].get("reasoning_effort") == echo_cm["settings"].get("reasoning_effort")
                    and echo_cm["settings"].get("developer_instructions") is None):
                return False
        for opt_k, opt_rk in optional_bindings.items():
            if opt_k in settings:
                opt_val = settings[opt_k]
                if opt_val is not None and not isinstance(opt_val, str):
                    return False
                if opt_rk in resumed and resumed[opt_rk] is not None and opt_val != resumed[opt_rk]:
                    return False
        # The app-server response can serialize `extends: null`; the journal
        # omits it. This child uses a fresh profile with no inherited settings.
        active = resumed.get("activePermissionProfile")
        marker = active.get("id") if isinstance(active, dict) else None
        if (not isinstance(marker, str) or not re.fullmatch(r"monitor_reply_[0-9a-f]{24}", marker)
                or set(active) - {"id", "extends"} or active.get("extends") is not None
                or settings["active_permission_profile"] != {"id": marker}):
            return False
        roots, echo_roots = settings["runtime_workspace_roots"], resumed.get("runtimeWorkspaceRoots")
        if (not isinstance(roots, list) or not isinstance(echo_roots, list) or len(roots) != len(echo_roots)
                or not all(isinstance(a, str) and isinstance(b, str) and _same_path(a, b)
                           for a, b in zip(roots, echo_roots))):
            return False
        profile = settings["permission_profile"]
        return (isinstance(profile, dict) and set(profile) == {"type", "file_system", "network"}
                and profile["network"] == "restricted"
                and _permission_profile({"permission_profile": profile}, target.cwd) == target.profile)
    except (OSError, ValueError, TypeError, RecursionError, ExecutionIssue):
        return False


def _antigravity_base_dir(path: Path) -> Path:
    return path.parents[1] if len(path.parents) >= 2 and path.parent.name == "conversations" else path.parent


def _win_file_in_use(path: Path) -> bool:
    import ctypes
    from ctypes import wintypes as w
    kernel32 = ctypes.WinDLL("kernel32", use_last_error=True)
    kernel32.CreateFileW.argtypes = [w.LPCWSTR, w.DWORD, w.DWORD, ctypes.c_void_p, w.DWORD, w.DWORD, w.HANDLE]
    kernel32.CreateFileW.restype = w.HANDLE
    kernel32.CloseHandle.argtypes = [w.HANDLE]
    kernel32.CloseHandle.restype = w.BOOL
    invalid = w.HANDLE(-1).value
    for attempt in range(4):
        if not path.exists():
            return False
        handle = kernel32.CreateFileW(str(path), 0x80000000, 0, None, 3, 0x80, None)
        if handle != invalid and handle is not None:
            kernel32.CloseHandle(handle)
            return False
        err = ctypes.get_last_error()
        if err == 2:
            return False
        if err != 32:
            return True
        if attempt < 3:
            time.sleep(0.02)
    return True


def _posix_sqlite_locked(path: Path, offset: int, length: int) -> bool:
    import fcntl
    if not path.exists():
        return False
    if not _unlinked(path) or not path.is_file():
        return True
    try:
        with path.open("rb") as handle:
            try:
                fcntl.flock(handle.fileno(), fcntl.LOCK_EX | fcntl.LOCK_NB)
                fcntl.flock(handle.fileno(), fcntl.LOCK_UN)
            except OSError:
                return True
            if sys.platform == "darwin":
                probe = struct.pack("qqihh", offset, length, 0, fcntl.F_WRLCK, os.SEEK_SET)
                res = fcntl.fcntl(handle.fileno(), fcntl.F_GETLK, probe)
                _, _, _, lock_type, _ = struct.unpack("qqihh", res)
            else:
                probe = struct.pack("hhqqI", fcntl.F_WRLCK, os.SEEK_SET, offset, length, 0)
                res = fcntl.fcntl(handle.fileno(), fcntl.F_GETLK, probe)
                lock_type, _, _, _, _ = struct.unpack("hhqqI", res)
            return lock_type != fcntl.F_UNLCK
    except OSError:
        return True


def _antigravity_locked(base_dir: Path, session_id: str, conv_db: Path) -> bool:
    """Detect active Desktop/CLI writers via ConversationService runState, SQLite locks, or presence lock."""
    if conv_db.with_name(conv_db.name + "-journal").exists():
        return True
    live_idle = False
    try:
        from .antigravity import _live_conversations
        live_entry = _live_conversations(base_dir).get(session_id)
        if live_entry:
            run_state = live_entry.get("run_state")
            if run_state == "RUN_STATE_IDLE":
                live_idle = True
            elif run_state:
                return True
    except Exception:
        pass
    if not live_idle:
        if os.name == "nt":
            for candidate in (conv_db, conv_db.with_name(conv_db.name + "-wal"), conv_db.with_name(conv_db.name + "-shm")):
                if _win_file_in_use(candidate):
                    return True
        else:
            if (_posix_sqlite_locked(conv_db, 1073741824, 512)
                    or _posix_sqlite_locked(conv_db.with_name(conv_db.name + "-shm"), 0, 128)):
                return True
    lock_path = base_dir / "presence" / f"{session_id}.lock"
    if not lock_path.exists():
        return False
    if not _unlinked(lock_path) or not lock_path.is_file():
        return True
    try:
        with lock_path.open("r+b") as handle:
            if os.name == "nt":
                import msvcrt
                msvcrt.locking(handle.fileno(), msvcrt.LK_NBLCK, 1)
                msvcrt.locking(handle.fileno(), msvcrt.LK_UNLCK, 1)
            else:
                import fcntl
                fcntl.flock(handle.fileno(), fcntl.LOCK_EX | fcntl.LOCK_NB)
                fcntl.flock(handle.fileno(), fcntl.LOCK_UN)
        return False
    except OSError:
        return True


def _resolve_target(source_id, resolver, *, project_resolver=resolve_local_project):
    if not isinstance(source_id, str) or len(source_id) > 200:
        raise ExecutionIssue("invalid")
    new_match = NEW_SOURCE_RE.fullmatch(source_id)
    if new_match is not None:
        tool, project_id = new_match.group(1), new_match.group(2)
        cwd = project_resolver(project_id) if project_resolver else None
        if cwd is None:
            raise ExecutionIssue("unavailable")
        try:
            if not _unlinked(cwd) or not cwd.is_dir():
                raise ExecutionIssue("unavailable")
            if tool == "antigravity":
                agy_base = Path.home() / ".gemini" / "antigravity"
                agy_index = agy_base / "conversation_summaries.db"
                if not _unlinked(agy_base) or not agy_base.is_dir():
                    raise ExecutionIssue("unavailable")
                path = agy_index if (agy_index.exists() and _unlinked(agy_index)) else agy_index
            else:
                path = cwd
            return LocalSession(path, cwd, "new_" + project_id, tool, source_id)
        except OSError as exc:
            raise ExecutionIssue("unavailable") from exc
    resolved = resolver(source_id)
    if resolved is None or resolved.source_id != source_id or resolved.tool not in {"codex", "claude", "antigravity"}:
        raise ExecutionIssue("unavailable")
    try:
        if str(uuid.UUID(resolved.session_id)) != resolved.session_id.lower() or source_id != resolved.tool + ":" + resolved.session_id:
            raise ExecutionIssue("invalid")
        if not _unlinked(resolved.path) or not _unlinked(resolved.cwd) or not resolved.cwd.is_dir():
            raise ExecutionIssue("unavailable")
        return resolved
    except (OSError, ValueError, TypeError) as exc:
        raise ExecutionIssue("unavailable") from exc


def _inspect(source_id, *, resolver=resolve_local_session, project_resolver=resolve_local_project,
             status_reader=None, executable_finder=find_executable) -> _Target:
    resolved = _resolve_target(source_id, resolver, project_resolver=project_resolver)
    if NEW_SOURCE_RE.fullmatch(source_id):
        try:
            executable = executable_finder(resolved.tool)
            if not executable:
                raise ExecutionIssue("cli")
            directory = resolved.cwd.stat()
            dir_id = (directory.st_dev, directory.st_ino)
            profile = _permission_profile({"sandbox_policy": {"type": "workspace-write"}}, resolved.cwd) if resolved.tool == "codex" else None
            claude_mode = "dontAsk" if resolved.tool == "claude" else None
            original_mode = "default" if resolved.tool == "claude" else None
            return _Target(
                source_id, resolved.tool, resolved.session_id, resolved.path, resolved.cwd, dir_id, executable,
                profile, None, None, claude_mode, original_mode, dir_id, "idle", is_new=True,
            )
        except (OSError, ValueError, TypeError) as exc:
            raise ExecutionIssue("unavailable") from exc
    try:
        before = _stamp(resolved.path)
        if resolved.tool == "antigravity":
            base_dir = _antigravity_base_dir(resolved.path)
            if _antigravity_locked(base_dir, resolved.session_id, resolved.path):
                raise ExecutionIssue("busy")
        if status_reader:
            task = status_reader(resolved)
        elif resolved.tool == "codex":
            task = collector.parse_codex_session(resolved.path, include_output=False)
        elif resolved.tool == "antigravity":
            from .antigravity import scan_antigravity
            scanned = scan_antigravity(base=_antigravity_base_dir(resolved.path), limit=100)
            task = next((t for t in (scanned or []) if t.get("id") == source_id), None)
        else:
            snapshot = collector.collect_snapshot(include_output=False)
            task = next(
                (t for t in snapshot["tasks"]
                 if t["id"] == source_id and (t.get("status_source") == "hook" or t.get("status") in INACTIVE)),
                None,
            )
        if not task or task.get("id") != source_id or task.get("tool") != resolved.tool:
            raise ExecutionIssue("unknown")
        if task.get("status") not in INACTIVE:
            raise ExecutionIssue("busy" if task.get("status") in {"running", "waiting"} else "unknown")
        profile = model = effort = claude_mode = original_mode = None
        if resolved.tool == "codex":
            _, rows, _ = collector._read_window(resolved.path, max_bytes=1024 * 1024)
            contexts = [r["payload"] for r in rows if r.get("type") == "turn_context" and isinstance(r.get("payload"), dict)]
            if not contexts or not isinstance(contexts[-1].get("cwd"), str) or not _same_path(contexts[-1]["cwd"], resolved.cwd):
                raise ExecutionIssue("permissions")
            profile = _permission_profile(contexts[-1], resolved.cwd)
            model = contexts[-1].get("model")
            if model is not None and (not isinstance(model, str) or not re.fullmatch(r"[A-Za-z0-9._:/-]{1,120}", model)):
                raise ExecutionIssue("permissions")
            effort = contexts[-1].get("effort")
            if effort not in {None, "none", "minimal", "low", "medium", "high", "xhigh", "max", "ultra"}:
                raise ExecutionIssue("permissions")
        elif resolved.tool == "antigravity":
            model, effort = _catalog_observation(resolved)
            if _antigravity_locked(_antigravity_base_dir(resolved.path), resolved.session_id, resolved.path):
                raise ExecutionIssue("busy")
        else:
            head, rows, gap = collector._read_window(resolved.path, max_bytes=1024 * 1024)
            scan_rows = (head + rows) if gap else rows
            modes = [row["permissionMode"] for row in scan_rows if "permissionMode" in row]
            if not modes or modes[-1] not in {"plan", "manual", "default", "dontAsk", "auto", "acceptEdits", "bypassPermissions"}:
                raise ExecutionIssue("permissions")
            claude_mode = "plan" if modes[-1] == "plan" else "dontAsk"
            original_mode = modes[-1]
            observed_models = [r.get("message", {}).get("model") for r in scan_rows
                               if isinstance(r.get("message"), dict)]
            model = next((m for m in reversed(observed_models) if isinstance(m, str) and
                          re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9._:/-]{0,119}", m)), None)
        if before != _stamp(resolved.path):
            raise ExecutionIssue("changed")
        executable = executable_finder(resolved.tool)
        if not executable:
            raise ExecutionIssue("cli")
        directory = resolved.cwd.stat()
        return _Target(source_id, resolved.tool, resolved.session_id, resolved.path, resolved.cwd, before, executable,
                       profile, model, effort, claude_mode, original_mode, (directory.st_dev, directory.st_ino), task["status"])
    except (OSError, ValueError, TypeError, RecursionError) as exc:
        raise ExecutionIssue("unavailable") from exc


def inspect_reply_target(source_id: str) -> dict:
    try:
        target = _inspect(source_id)
        return {"available": True, "reason": "", "tool": target.tool, "session_id": target.session_id, "cwd": str(target.cwd)}
    except ExecutionIssue as exc:
        return {"available": False, "reason": REASONS[exc.code]}


def _child_environment() -> dict:
    # Do not forward parent agent IDs, API keys, bearer tokens or nested-Claude flags.
    # Preserve the user's inherited proxy routing exactly, including lowercase
    # precedence and NO_PROXY exclusions; a continuation must not switch exits.
    allowed = {"PATH", "PATHEXT", "SYSTEMROOT", "WINDIR", "COMSPEC", "USERPROFILE", "HOMEDRIVE", "HOMEPATH",
               "HOME", "APPDATA", "LOCALAPPDATA", "PROGRAMFILES", "PROGRAMFILES(X86)", "PROGRAMDATA",
               "TEMP", "TMP", "TMPDIR", "LANG", "LC_ALL", "LC_CTYPE", "TZ", "CODEX_HOME", "CLAUDE_CONFIG_DIR",
               "HTTP_PROXY", "HTTPS_PROXY", "ALL_PROXY", "NO_PROXY"}
    result = {k: v for k, v in os.environ.items() if k.upper() in allowed}
    result["PYTHONUNBUFFERED"] = "1"
    return result


def _toml(value) -> str:
    if isinstance(value, bool):
        return "true" if value else "false"
    if isinstance(value, str):
        return json.dumps(value, ensure_ascii=True)
    if isinstance(value, dict):
        return "{ " + ", ".join(_toml(k) + " = " + _toml(v) for k, v in value.items()) + " }"
    raise ValueError("Unsupported profile value")


def _effective_claude_interactive_mode(original_mode: str | None) -> str | None:
    # Safely narrow unattended desktop modes (auto / bypassPermissions) to default
    # so interactive continuations route every dangerous tool approval to phone/desktop.
    if original_mode in {"auto", "bypassPermissions"}:
        return "default"
    return original_mode


def _command(target: _Target, *, interactive=False, settings=None) -> tuple[list[str], str | None]:
    if target.tool == "antigravity":
        base_dir = _antigravity_base_dir(target.path)
        return [target.executable, "acp", "--gemini-dir", str(base_dir.parent),
                "--app-data-dir", base_dir.name, "--cli_dir_name", "antigravity-cli", "--disable-telemetry"], None
    if target.tool == "claude":
        mode = _effective_claude_interactive_mode(target.claude_original_mode) if interactive else target.claude_mode
        if mode not in ({"default", "plan", "dontAsk", "acceptEdits"} if interactive else {"plan", "dontAsk"}):
            raise ExecutionIssue("permissions")
        session_flag = "--session-id" if target.is_new else "--resume"
        argv = [target.executable, "--print", session_flag, target.session_id, "--output-format", "stream-json",
                "--verbose", "--permission-mode", mode]
        if mode == "plan":
            argv += ["--disallowedTools", "ExitPlanMode"]
        if interactive:
            argv += ["--input-format", "stream-json", "--permission-prompt-tool", "stdio"]
        if settings:
            argv += ["--model", settings["model"]]
            if settings.get("effort"): argv += ["--effort", settings["effort"]]
        return argv, None
    # Unique to the owned child. Another process using the same effective
    # permissions cannot produce matching resume metadata for this attempt.
    name = "monitor_reply_" + uuid.uuid4().hex[:24]
    return [target.executable, "-c", "permissions." + name + "=" + _toml(target.profile),
            "-c", "default_permissions=" + _toml(name), "app-server", "--stdio"], name


class _WindowsJob:
    """A kill-on-close job is attached before the suspended child can execute."""
    def __init__(self):
        import ctypes
        from ctypes import wintypes as w
        self.c = ctypes
        self.k = ctypes.WinDLL("kernel32", use_last_error=True)
        class Basic(ctypes.Structure):
            _fields_ = [("process_time", ctypes.c_longlong), ("job_time", ctypes.c_longlong),
                        ("flags", w.DWORD), ("min_ws", ctypes.c_size_t), ("max_ws", ctypes.c_size_t),
                        ("active_limit", w.DWORD), ("affinity", ctypes.c_size_t), ("priority", w.DWORD), ("scheduling", w.DWORD)]
        class Io(ctypes.Structure):
            _fields_ = [(name, ctypes.c_ulonglong) for name in ("read_ops", "write_ops", "other_ops", "read_bytes", "write_bytes", "other_bytes")]
        class Extended(ctypes.Structure):
            _fields_ = [("basic", Basic), ("io", Io), ("process_memory", ctypes.c_size_t),
                        ("job_memory", ctypes.c_size_t), ("peak_process", ctypes.c_size_t), ("peak_job", ctypes.c_size_t)]
        self.k.CreateJobObjectW.argtypes = [ctypes.c_void_p, w.LPCWSTR]
        self.k.CreateJobObjectW.restype = w.HANDLE
        self.k.SetInformationJobObject.argtypes = [w.HANDLE, ctypes.c_int, ctypes.c_void_p, w.DWORD]
        self.k.SetInformationJobObject.restype = w.BOOL
        self.k.AssignProcessToJobObject.argtypes = [w.HANDLE, w.HANDLE]
        self.k.AssignProcessToJobObject.restype = w.BOOL
        self.k.CloseHandle.argtypes = [w.HANDLE]
        self.handle = self.k.CreateJobObjectW(None, None)
        if not self.handle:
            raise OSError("Cannot create child ownership job")
        limits = Extended(); limits.basic.flags = 0x2000  # JOB_OBJECT_LIMIT_KILL_ON_JOB_CLOSE
        if not self.k.SetInformationJobObject(self.handle, 9, ctypes.byref(limits), ctypes.sizeof(limits)):
            self.close(); raise OSError("Cannot limit child ownership job")

    def attach_and_resume(self, proc):
        from ctypes import wintypes as w
        if not self.k.AssignProcessToJobObject(self.handle, w.HANDLE(int(proc._handle))):
            raise OSError("Cannot own child process tree")
        # Popen closes the primary thread handle. Resume the owned, suspended process
        # only after assignment; this avoids a child escaping the job before attach.
        ntdll = self.c.WinDLL("ntdll")
        ntdll.NtResumeProcess.argtypes = [w.HANDLE]
        ntdll.NtResumeProcess.restype = self.c.c_long
        if ntdll.NtResumeProcess(w.HANDLE(int(proc._handle))) != 0:
            raise OSError("Cannot resume owned child")

    def close(self):
        if self.handle:
            self.k.CloseHandle(self.handle)
            self.handle = None


class _Process:
    def __init__(self, argv, cwd, *, popen=subprocess.Popen):
        self.job = _WindowsJob() if os.name == "nt" else None
        self.proc = None
        self.closed = False
        try:
            options = {"cwd": str(cwd), "env": _child_environment(), "shell": False,
                       "stdin": subprocess.PIPE, "stdout": subprocess.PIPE, "stderr": subprocess.PIPE, "bufsize": 0}
            if os.name == "nt":
                options["creationflags"] = subprocess.CREATE_NO_WINDOW | 0x4  # CREATE_SUSPENDED
            else:
                options["start_new_session"] = True
            self.proc = popen(argv, **options)
            if self.job:
                self.job.attach_and_resume(self.proc)
        except BaseException:
            self.close()
            raise

    def close(self, *, graceful=False):
        if self.closed:
            return
        self.closed = True
        proc = self.proc
        if proc is None:
            if self.job: self.job.close()
            return
        if graceful:
            try:
                proc.stdin.close()
                proc.wait(timeout=2)
            except (OSError, ValueError, subprocess.TimeoutExpired):
                pass
        if self.job:
            self.job.close()
        else:
            # A group can outlive its leader (for example an MCP subprocess).
            try: os.killpg(proc.pid, signal.SIGTERM)
            except (ProcessLookupError, PermissionError, OSError):
                if proc.poll() is None: proc.terminate()
        if proc.poll() is None:
            try: proc.wait(timeout=2)
            except subprocess.TimeoutExpired:
                if not self.job:
                    try: os.killpg(proc.pid, signal.SIGKILL)
                    except (ProcessLookupError, PermissionError, OSError): pass
                proc.kill(); proc.wait(timeout=2)
        if not self.job:
            try: os.killpg(proc.pid, signal.SIGKILL)
            except (ProcessLookupError, PermissionError, OSError): pass
        for stream in (proc.stdin, proc.stdout, proc.stderr):
            try: stream.close()
            except (OSError, ValueError): pass


class _Transport:
    def __init__(self, process, cancelled, timeout):
        self.process, self.cancelled = process, cancelled
        self.deadline = time.monotonic() + timeout
        self.events = queue.Queue(maxsize=64)
        self.done = threading.Event()
        self.over_limit = threading.Event()
        self.count = 0
        self.count_lock = threading.Lock()
        for stream, stdout in ((process.proc.stdout, True), (process.proc.stderr, False)):
            threading.Thread(target=self._read, args=(stream, stdout), daemon=True).start()

    def _read(self, stream, stdout):
        try:
            while not self.done.is_set():
                line = stream.readline(MAX_LINE_BYTES + 1)
                if not line:
                    if stdout: self._put(None)
                    return
                with self.count_lock:
                    self.count += len(line)
                    excessive = self.count > MAX_STREAM_BYTES or len(line) > MAX_LINE_BYTES
                if excessive:
                    self.over_limit.set(); return
                if stdout: self._put(line)
        except (OSError, ValueError):
            if stdout: self._put(None)

    def _put(self, value):
        while not self.done.is_set():
            try: self.events.put(value, timeout=.1); return
            except queue.Full: pass

    def check(self):
        if self.cancelled.is_set(): raise ExecutionIssue("cancelled", "uncertain")
        if time.monotonic() >= self.deadline: raise ExecutionIssue("timeout", "uncertain")
        if self.over_limit.is_set(): raise ExecutionIssue("protocol", "uncertain")

    def send_bytes(self, data, *, close=False):
        result = queue.Queue(maxsize=1)
        def write():
            try:
                stream = self.process.proc.stdin
                remaining = memoryview(data)
                while remaining:
                    count = stream.write(remaining)
                    if not count: raise BrokenPipeError()
                    remaining = remaining[count:]
                stream.flush()
                if close: stream.close()
                result.put(None)
            except (OSError, ValueError) as exc: result.put(exc)
        threading.Thread(target=write, daemon=True).start()
        while True:
            self.check()
            try:
                if result.get(timeout=.1) is not None: raise ExecutionIssue("protocol", "uncertain")
                return
            except queue.Empty: pass

    def send(self, message):
        self.send_bytes((json.dumps(message, separators=(",", ":"), ensure_ascii=False) + "\n").encode())

    def queued_count(self):
        return self.events.qsize()

    def next(self, *, wait=True):
        while True:
            self.check()
            try: line = self.events.get(timeout=.1)
            except queue.Empty:
                if not wait: return None
                continue
            if line is None: raise ExecutionIssue("protocol", "uncertain")
            try: value = json.loads(line)
            except (ValueError, UnicodeError, RecursionError): raise ExecutionIssue("protocol", "uncertain")
            if not isinstance(value, dict): raise ExecutionIssue("protocol", "uncertain")
            return value


def _reject_request(transport, message):
    method = message.get("method", "")
    if "id" not in message or not isinstance(method, str) or not method:
        return False
    response = {"id": message["id"]}
    if "jsonrpc" in message:
        response["jsonrpc"] = "2.0"
    if method in {"item/commandExecution/requestApproval", "item/fileChange/requestApproval"}:
        response["result"] = {"decision": "cancel"}
    elif method == "item/permissions/requestApproval":
        response["result"] = {"permissions": {}, "scope": "turn"}
    elif method == "mcpServer/elicitation/request":
        response["result"] = {"action": "cancel", "content": None}
    elif method == "session/request_permission":
        response["result"] = {"outcome": {"outcome": "cancelled"}}
    elif method == "elicitation/create":
        response["result"] = {"action": "cancel"}
    else:
        response["error"] = {"code": -32601, "message": "Interactive requests require the desktop client"}
    transport.send(response)
    raise ExecutionIssue("approval")


_AGY_AUTH_REFRESH_DELAYS = (1.0, 1.8, 2.5, 3.5)


def _antigravity_session_rpc(transport, start_id: int, method: str, params: dict, *, error_mapper=None) -> tuple[dict, int]:
    """Send session/resume or session/new, retrying transient -32000 while keyringAuth refreshes OAuth."""
    rpc_id = start_id
    for attempt in range(len(_AGY_AUTH_REFRESH_DELAYS) + 1):
        transport.send({"jsonrpc": "2.0", "id": rpc_id, "method": method, "params": params})
        while True:
            message = transport.next()
            _reject_request(transport, message)
            if message.get("id") != rpc_id:
                continue
            if "error" in message:
                err = message.get("error")
                code = error_mapper(err) if error_mapper else failure_code_for_antigravity(err)
                is_auth_race = isinstance(err, dict) and err.get("code") == -32000
                if is_auth_race and attempt < len(_AGY_AUTH_REFRESH_DELAYS):
                    wait_until = time.monotonic() + _AGY_AUTH_REFRESH_DELAYS[attempt]
                    while time.monotonic() < wait_until:
                        transport.check()
                        time.sleep(min(0.1, max(0.0, wait_until - time.monotonic())))
                    rpc_id += 1
                    break
                raise ExecutionIssue(code or "failed", "failed")
            if not isinstance(message.get("result"), dict):
                raise ExecutionIssue("protocol", "uncertain")
            return message["result"], rpc_id + 1
    raise ExecutionIssue("authentication_failed", "failed")


def _rpc_response(transport, wanted, pending=None, *, error_mapper=None):
    while True:
        message = transport.next()
        if pending is not None and "id" in message and isinstance(message.get("method"), str):
            if len(pending) >= 64: raise ExecutionIssue("protocol", "uncertain")
            pending.append(message)
            continue
        _reject_request(transport, message)
        if message.get("id") == wanted:
            if "error" in message:
                code = error_mapper(message.get("error")) if error_mapper else ""
                raise ExecutionIssue(code or "failed", "failed")
            if not isinstance(message.get("result"), dict): raise ExecutionIssue("protocol", "uncertain")
            return message["result"]
        if pending is not None and isinstance(message.get("method"), str):
            if len(pending) >= 64: raise ExecutionIssue("protocol", "uncertain")
            pending.append(message)


@dataclass
class _Run:
    command_id: str
    source_id: str
    cancelled: threading.Event = field(default_factory=threading.Event)
    thread: threading.Thread | None = None
    state: str = "running"
    reason: str = ""
    error_code: str = ""
    fingerprint: str = ""
    selection: dict | None = None
    images: list[ImageAttachment] = field(default_factory=list)
    applied: dict | None = None
    created_source_id: str = ""


def _stage_reply_images(cwd: Path, command_id: str, images: list[ImageAttachment]) -> tuple[Path | None, list[Path]]:
    """Materialize verified image bytes into a git-ignored private folder inside cwd (or temp fallback)."""
    if not images:
        return None, []
    safe_id = re.sub(r"[^A-Za-z0-9_-]", "", command_id)[:48] or uuid.uuid4().hex
    stage_dir: Path | None = None
    git_dir = cwd / ".git"
    try:
        if git_dir.is_dir() and _unlinked(git_dir):
            base = git_dir / "monitor-uploads"
            base.mkdir(parents=True, exist_ok=True, mode=0o700)
            if _unlinked(base):
                candidate = base / safe_id
                candidate.mkdir(parents=True, exist_ok=True, mode=0o700)
                if _unlinked(candidate):
                    stage_dir = candidate
    except OSError:
        stage_dir = None
    if stage_dir is None:
        stage_dir = Path(tempfile.mkdtemp(prefix=f"monitor-img-{safe_id[:12]}-"))
    written: list[Path] = []
    for idx, img in enumerate(images, start=1):
        target = stage_dir / f"attachment-{idx}{img.extension()}"
        raw = img.decoded_bytes()
        flags = os.O_WRONLY | os.O_CREAT | os.O_TRUNC | getattr(os, "O_BINARY", 0)
        fd = os.open(str(target), flags, 0o600)
        try:
            os.write(fd, raw)
        finally:
            os.close(fd)
        written.append(target)
    return stage_dir, written


def _catalog_session_id(run, target) -> str:
    raw = getattr(run, "source_id", "")
    return raw.partition(":")[2] if isinstance(raw, str) and ":" in raw else target.session_id


def _build_applied(model=None, effort=None, service_tier=None, collaboration_mode=None) -> dict | None:
    result = {}
    if isinstance(model, str) and 1 <= len(model) <= 120 and re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9._:/-]*(?:\[[A-Za-z0-9._-]+\])?", model):
        result["model"] = model
    if isinstance(effort, str) and re.fullmatch(r"[a-z0-9_]{1,32}", effort):
        result["effort"] = effort
    if service_tier == "priority":
        result["service_tier"] = "priority"
    if collaboration_mode == "plan":
        result["collaboration_mode"] = "plan"
    return result or None


def _record_claude_hook(event_name: str, session_id: str, cwd: Path, *, error_code: str = "") -> None:
    try:
        from .claude_hook import record_event
        payload: dict = {"hook_event_name": event_name, "session_id": session_id, "cwd": str(cwd)}
        if event_name == "Stop":
            payload["background_tasks"] = []
            payload["session_crons"] = []
        elif event_name == "StopFailure" and error_code:
            payload["error"] = error_code
        record_event(payload)
    except Exception:
        pass


class LocalReplyExecutor:
    def __init__(self, emit: Callable[[dict], None], *, timeout_seconds=1800, resolver=resolve_local_session,
                 project_resolver=resolve_local_project, status_reader=None, executable_finder=find_executable,
                 process_factory=_Process, interaction_handler=None, catalog_provider=None, report_applied: bool = False):
        self.emit = emit
        self.timeout = max(.05, min(float(timeout_seconds), 3600))
        self.inspect_options = {
            "resolver": resolver,
            "project_resolver": project_resolver,
            "status_reader": status_reader,
            "executable_finder": executable_finder,
        }
        self.process_factory = process_factory
        self.interaction_handler, self.catalog_provider = interaction_handler, catalog_provider
        self.report_applied = bool(report_applied)
        self.lock = threading.Lock()
        self.runs = {}
        self.closed = False

    def _result(self, run):
        res = {"command_id": run.command_id, "state": run.state, "reason": run.reason, "error_code": run.error_code}
        if self.report_applied and run.applied:
            res["applied"] = dict(run.applied)
        if run.created_source_id:
            res["created_source_id"] = run.created_source_id
        return res

    def _record_applied(self, run, applied):
        if not applied or not isinstance(run, _Run):
            return
        with self.lock:
            run.applied = applied
        if self.report_applied:
            self._emit(self._result(run))

    def _record_created(self, run, created_source_id: str):
        if not created_source_id or not isinstance(run, _Run):
            return
        with self.lock:
            run.created_source_id = created_source_id
        self._emit(self._result(run))

    def _emit(self, value):
        try: self.emit(dict(value))
        except Exception: pass  # A UI/store callback cannot grant permissions or restart work.

    def start(self, command_id: str, source_id: str, prompt: str, *, selection=None, images=None) -> dict:
        if not isinstance(command_id, str) or not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9_-]{0,127}", command_id):
            return {"command_id": "", "state": "blocked", "reason": REASONS["invalid"]}
        if not isinstance(prompt, str) or not prompt.strip() or len(prompt) > MAX_PROMPT_CHARS or "\x00" in prompt:
            return {"command_id": command_id, "state": "blocked", "reason": REASONS["invalid"]}
        try:
            chosen = ModelSelection.model_validate(selection) if selection is not None else None
            validated_images: list[ImageAttachment] = []
            if images is not None:
                if not isinstance(images, (list, tuple)) or len(images) > MAX_REPLY_IMAGES:
                    raise ValueError("invalid images")
                validated_images = [
                    item if isinstance(item, ImageAttachment) else ImageAttachment.model_validate(item)
                    for item in images
                ]
            fingerprint = hashlib.sha256(
                (str(source_id) + "\0" + reply_fingerprint(prompt, chosen, validated_images)).encode()
            ).hexdigest()
        except (ValueError, TypeError):
            return {"command_id": command_id, "state": "blocked", "reason": REASONS["invalid"], "error_code": "invalid"}
        with self.lock:
            if command_id in self.runs:
                if self.runs[command_id].fingerprint != fingerprint:
                    return {"command_id": command_id, "state": "blocked", "reason": REASONS["duplicate"], "error_code": "duplicate"}
                return self._result(self.runs[command_id])
            if self.closed or len(self.runs) >= MAX_COMMANDS:
                return {"command_id": command_id, "state": "blocked", "reason": REASONS["closed" if self.closed else "duplicate"]}
            if any(r.source_id == source_id and r.state == "running" for r in self.runs.values()):
                return {"command_id": command_id, "state": "blocked", "reason": REASONS["busy"]}
            run = _Run(
                command_id,
                source_id,
                fingerprint=fingerprint,
                selection=chosen.model_dump() if chosen else None,
                images=validated_images,
            )
            self.runs[command_id] = run
        try: target = _inspect(source_id, **self.inspect_options)
        except ExecutionIssue as exc:
            with self.lock: run.state, run.reason, run.error_code = exc.state, REASONS[exc.code], exc.code
            return self._result(run)
        with self.lock:
            if self.closed or run.cancelled.is_set():
                run.state, run.reason, run.error_code = "blocked", REASONS["closed"], "closed"
                return self._result(run)
            run.thread = threading.Thread(target=self._execute, args=(run, target, prompt), daemon=True,
                                          name="monitor-reply-" + command_id[:12])
            run.thread.start()
            return self._result(run)

    def _fresh(self, target):
        fresh = _inspect(target.source_id, **self.inspect_options)
        if fresh != target: raise ExecutionIssue("changed")

    def _fresh_after_codex_resume(self, target, checkpoint, resumed):
        if checkpoint is not None:
            try:
                changed = _stamp(target.path) != target.stamp
            except (OSError, ValueError):
                raise ExecutionIssue("changed") from None
            if changed:
                fresh = _inspect(target.source_id, **self.inspect_options)
                if (replace(fresh, stamp=target.stamp) != target
                        or not _codex_resume_metadata(target, fresh, checkpoint, resumed)):
                    raise ExecutionIssue("changed")
                target = fresh
        self._fresh(target)
        return target

    def _fresh_after_antigravity_resume(self, target, transcript_stamp):
        """Verify workspace and session identity while our owned ACP process holds conv_db."""
        self._directory_current(target)
        try:
            if not _unlinked(target.path) or _stamp(target.path)[:2] != target.stamp[:2]:
                raise ExecutionIssue("changed")
            transcript = (_antigravity_base_dir(target.path) / "brain" / target.session_id
                          / ".system_generated" / "logs" / "transcript.jsonl")
            current_tr = _stamp(transcript) if transcript.exists() else None
            if current_tr != transcript_stamp:
                raise ExecutionIssue("changed")
        except OSError:
            raise ExecutionIssue("changed") from None

    def _execute(self, run, target, prompt):
        process = transport = None
        staged_dir: Path | None = None
        state, reason, code = "uncertain", REASONS["protocol"], "protocol"
        try:
            self._fresh(target)
            if run.cancelled.is_set(): raise ExecutionIssue("cancelled", "uncertain")
            settings = None
            catalog_session = _catalog_session_id(run, target)
            if run.selection and (self.catalog_provider is not None or target.tool != "antigravity"):
                catalog = (self.catalog_provider(target.source_id) if self.catalog_provider else
                           discover_reply_catalog(target.source_id, process_factory=self.process_factory, **self.inspect_options))
                try: settings = selected_settings(run.selection, catalog, provider=target.tool, session_id=catalog_session)
                except (ValueError, TypeError, KeyError): raise ExecutionIssue("changed")
                self._fresh(target)
                if run.cancelled.is_set(): raise ExecutionIssue("cancelled", "uncertain")
            interactive = self.interaction_handler is not None
            exec_target = target
            if target.tool == "claude" and getattr(target, "is_new", False):
                new_sid = str(uuid.uuid4())
                exec_target = replace(target, session_id=new_sid, source_id="claude:" + new_sid)
            staged_paths: list[Path] = []
            if run.images:
                staged_dir, staged_paths = _stage_reply_images(exec_target.cwd, run.command_id, run.images)
            argv, profile_name = _command(exec_target, interactive=interactive, settings=settings)
            process = self.process_factory(argv, exec_target.cwd)
            transport = _Transport(process, run.cancelled, self.timeout)
            self._emit(self._result(run))
            if exec_target.tool == "codex":
                self._codex(transport, exec_target, profile_name, prompt, run, settings, staged_paths=staged_paths)
            elif exec_target.tool == "antigravity":
                self._antigravity(transport, exec_target, prompt, run, settings, staged_paths=staged_paths)
            elif interactive:
                self._claude_controlled(transport, exec_target, prompt, run, settings, staged_paths=staged_paths)
            else:
                self._claude(transport, exec_target, prompt, run, staged_paths=staged_paths)
            state, reason, code = "succeeded", "", ""
        except ExecutionIssue as exc:
            state, reason, code = exc.state, REASONS[exc.code], exc.code
        except Exception:
            state, code = ("uncertain", "protocol") if process else ("blocked", "unavailable")
            reason = REASONS[code]
        finally:
            if transport: transport.done.set()
            if process:
                try: process.close(graceful=state == "succeeded" or target.tool == "antigravity")
                except (OSError, ValueError, subprocess.TimeoutExpired): state, reason, code = "uncertain", REASONS["protocol"], "protocol"
            if staged_dir is not None:
                shutil.rmtree(staged_dir, ignore_errors=True)
            with self.lock: run.state, run.reason, run.error_code = state, reason, code
            self._emit(self._result(run))

    def _codex(self, transport, target, profile, prompt, run, settings=None, *, staged_paths=None):
        transport.send({"id": 1, "method": "initialize", "params": {
            "clientInfo": {"name": "agent_monitor_local_reply", "version": "1"}, "capabilities": {"experimentalApi": True}}})
        _rpc_response(transport, 1)
        transport.send({"method": "initialized", "params": {}})
        collaboration_modes = None
        is_new = bool(getattr(target, "is_new", False))
        catalog_session = _catalog_session_id(run, target)
        if settings:
            try:
                rows = _codex_model_rows(transport)
                collaboration_modes = _codex_collaboration_modes(transport)
                current = normalize_catalog("codex", rows, collaboration_modes=collaboration_modes)
                settings = selected_settings(run.selection, current, provider="codex", session_id=catalog_session)
            except (ValueError, KeyError, TypeError): raise ExecutionIssue("changed")
        if is_new:
            self._directory_current(target)
            start_params = {
                "cwd": str(target.cwd),
                "approvalPolicy": "untrusted",
                "approvalsReviewer": "user",
            }
            if settings and settings.get("model"):
                start_params["model"] = settings["model"]
            transport.send({"id": 2, "method": "thread/start", "params": start_params})
            resumed = _rpc_response(transport, 2)
            thread = resumed.get("thread", {})
            new_sid = thread.get("id")
            try:
                valid_sid = isinstance(new_sid, str) and str(uuid.UUID(new_sid)) == new_sid.lower()
            except ValueError:
                valid_sid = False
            if not valid_sid or not isinstance(resumed.get("cwd"), str) or not _same_path(resumed["cwd"], target.cwd):
                raise ExecutionIssue("protocol", "uncertain")
            if resumed.get("activePermissionProfile", {}).get("id") != profile or resumed.get("approvalPolicy") != "untrusted" or resumed.get("approvalsReviewer") != "user":
                raise ExecutionIssue("permissions")
            if resumed.get("sandbox", {}).get("networkAccess", True) is not False:
                raise ExecutionIssue("permissions")
            self._directory_current(target)
            target = replace(target, session_id=new_sid, source_id="codex:" + new_sid)
            self._record_created(run, target.source_id)
        else:
            params = {"threadId": target.session_id, "cwd": str(target.cwd), "permissions": profile,
                      "approvalPolicy": "untrusted", "approvalsReviewer": "user", "excludeTurns": True}
            if target.model: params["model"] = target.model
            checkpoint = _codex_resume_checkpoint(target)
            transport.send({"id": 2, "method": "thread/resume", "params": params})
            resumed = _rpc_response(transport, 2)
            thread = resumed.get("thread", {})
            if thread.get("id") != target.session_id or not isinstance(resumed.get("cwd"), str) or not _same_path(resumed["cwd"], target.cwd):
                raise ExecutionIssue("protocol", "uncertain")
            if thread.get("status", {}).get("type") != "idle": raise ExecutionIssue("busy")
            if resumed.get("activePermissionProfile", {}).get("id") != profile or resumed.get("approvalPolicy") != "untrusted" or resumed.get("approvalsReviewer") != "user":
                raise ExecutionIssue("permissions")
            if resumed.get("sandbox", {}).get("networkAccess", True) is not False:
                raise ExecutionIssue("permissions")
            target = self._fresh_after_codex_resume(target, checkpoint, resumed)
        environments = thread.get("environments")
        local_approval_environment = _codex_local_approval_environment(environments, target.cwd)
        input_items = [{"type": "text", "text": prompt}]
        if staged_paths:
            for img_path in staged_paths:
                input_items.append({"type": "localImage", "path": str(img_path)})
        params = {"threadId": target.session_id, "input": input_items,
                  "cwd": str(target.cwd), "permissions": profile, "approvalPolicy": "untrusted", "approvalsReviewer": "user",
                  "clientUserMessageId": run.command_id}
        # next_message is the application time, not a promised expiry. The
        # provider may retain these settings for subsequent turns in this thread.
        if settings:
            params["model"] = settings["model"]
            if "effort" in settings: params["effort"] = settings["effort"]
            if "service_tier" in settings: params["serviceTierForTurn"] = settings["service_tier"]
        elif target.effort: params["effort"] = target.effort
        mode = settings.get("collaboration_mode") if settings else None
        active_mode = resumed.get("collaborationMode")
        if mode is None and isinstance(active_mode, dict) and active_mode.get("mode") == "plan":
            # Some provider versions restore the prior Plan. Limit Monitor's
            # opt-in to one turn; ordinary replies retain the verified profile.
            if collaboration_modes is None:
                collaboration_modes = _codex_collaboration_modes(transport)
            if "plan" not in collaboration_modes:
                raise ExecutionIssue("changed")
            mode = "default"
        if mode is not None:
            active_settings = active_mode.get("settings") if isinstance(active_mode, dict) else None
            active_settings = active_settings if isinstance(active_settings, dict) else {}
            model = params.get("model") or resumed.get("model") or target.model or active_settings.get("model")
            effort = params.get("effort")
            if not settings:
                effort = effort or resumed.get("reasoningEffort") or active_settings.get("reasoning_effort")
            if not isinstance(model, str) or len(model) > 120 or not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9._:/-]*(?:\[[A-Za-z0-9._-]+\])?", model):
                raise ExecutionIssue("changed")
            if effort is not None and (not isinstance(effort, str) or not re.fullmatch(r"[a-z0-9_]{1,32}", effort)):
                raise ExecutionIssue("changed")
            # Codex gives collaborationMode precedence over top-level model
            # and effort. Repeat the validated choice here without custom instructions.
            params["collaborationMode"] = {"mode": mode, "settings": {
                "model": model, "reasoning_effort": effort, "developer_instructions": None}}
            if is_new:
                self._directory_current(target)
            else:
                self._fresh(target)
        transport.send({"id": 3, "method": "turn/start", "params": params})
        pending = []
        started = _rpc_response(transport, 3, pending)
        turn_id = started.get("turn", {}).get("id")
        if not isinstance(turn_id, str) or not turn_id: raise ExecutionIssue("protocol", "uncertain")
        cm_dict = params.get("collaborationMode") if isinstance(params.get("collaborationMode"), dict) else None
        cm_settings = cm_dict.get("settings") if cm_dict and isinstance(cm_dict.get("settings"), dict) else {}
        applied = _build_applied(
            model=cm_settings.get("model") or params.get("model") or resumed.get("model") or target.model,
            effort=cm_settings.get("reasoning_effort") or params.get("effort") or resumed.get("reasoningEffort") or target.effort,
            service_tier=params.get("serviceTierForTurn"),
            collaboration_mode="plan" if cm_dict and cm_dict.get("mode") == "plan" else None,
        )
        self._record_applied(run, applied)
        with CodexAsyncQuestions(run.command_id, target.session_id, turn_id, self.interaction_handler) as questions:
            return self._codex_turn(transport, target, run, turn_id, pending, environments, local_approval_environment, questions)

    def _codex_turn(self, transport, target, run, turn_id, pending, environments, local_approval_environment, questions):
        seen, previews, forwarded_wires = {}, {}, {}
        failure_code = ""
        stopped_by_phone = False
        while True:
            message = questions.next(transport, pending)
            if "id" in message and isinstance(message.get("method"), str):
                if not self.interaction_handler: _reject_request(transport, message)
                control_params = message.get("params")
                if not isinstance(control_params, dict): _reject_request(transport, message)
                local_command = False
                if message["method"] == "item/commandExecution/requestApproval" and environments is not None:
                    local_command = (local_approval_environment and control_params.get("environmentId") == "local"
                                     and _codex_approval_path(control_params.get("cwd"), target.cwd))
                    if not local_command: _reject_request(transport, message)
                item_id = control_params.get("itemId")
                preview = previews.get(item_id) if isinstance(item_id, str) else None
                stopped_by_phone = self._interactive(transport, target, run, turn_id, message, pending, seen,
                    file_preview=preview, codex_local_command=local_command, forwarded_wires=forwarded_wires) or stopped_by_phone
                continue
            mp = message.get("params", {})
            if message.get("method") == "serverRequest/resolved" and mp.get("threadId") == target.session_id:
                resolved_req = forwarded_wires.pop(mp.get("requestId"), None)
                if resolved_req and getattr(self.interaction_handler, "supports_adoption_upgrade", False):
                    self._resolve_control_by_id(resolved_req[0], resolved_req[1], "acknowledged", outcome="adopted")
            if message.get("method") == "item/started" and mp.get("threadId") == target.session_id and mp.get("turnId") == turn_id:
                item = mp.get("item", {})
                if item.get("type") == "fileChange" and isinstance(item.get("id"), str):
                    changes = item.get("changes")
                    if isinstance(changes, list) and 0 < len(changes) <= 64:
                        preview = json.dumps(changes, ensure_ascii=False)
                        if len(preview) <= 8000: previews[item["id"]] = preview
            if message.get("method") == "error" and mp.get("threadId") == target.session_id and mp.get("turnId") == turn_id:
                failure_code = failure_code_for_codex(mp.get("error")) or ""
            if message.get("method") != "turn/completed": continue
            params = message.get("params", {})
            turn = params.get("turn", {})
            if params.get("threadId") != target.session_id or turn.get("id") != turn_id:
                raise ExecutionIssue("protocol", "uncertain")
            if turn.get("status") == "completed" and not turn.get("error"): return
            final_error = turn.get("error")
            if stopped_by_phone and turn.get("status") == "interrupted" and not final_error:
                raise ExecutionIssue("declined", "failed")
            final_code = failure_code_for_codex(final_error)
            if has_codex_error_info(final_error): failure_code = final_code
            raise ExecutionIssue(final_code or failure_code or "failed",
                                 "failed" if turn.get("status") == "failed" else "uncertain")

    def _claude(self, transport, target, prompt, run=None, *, staged_paths=None):
        is_new = bool(getattr(target, "is_new", False))
        if is_new:
            self._directory_current(target)
        else:
            self._fresh(target)
        effective_prompt = prompt
        if staged_paths:
            effective_prompt = prompt + "\n\n[附带本地图片文件: " + ", ".join(str(p) for p in staged_paths) + "]"
        transport.send_bytes(effective_prompt.encode("utf-8"), close=True)
        initialized = False
        while True:
            message = transport.next()
            session = message.get("session_id")
            if session is not None and session != target.session_id: raise ExecutionIssue("protocol", "uncertain")
            if message.get("type") == "system" and message.get("subtype") == "init":
                if session != target.session_id: raise ExecutionIssue("protocol", "uncertain")
                if message.get("permissionMode") != target.claude_mode: raise ExecutionIssue("permissions")
                initialized = True
                if is_new:
                    if run is not None:
                        self._record_created(run, target.source_id)
                    _record_claude_hook("UserPromptSubmit", target.session_id, target.cwd)
                if run is not None:
                    applied = _build_applied(model=message.get("model") or target.model)
                    self._record_applied(run, applied)
            if message.get("type") != "result": continue
            if not initialized or session != target.session_id: raise ExecutionIssue("protocol", "uncertain")
            if message.get("permission_denials"): raise ExecutionIssue("approval")
            if message.get("subtype") == "success" and message.get("is_error") is False:
                if is_new:
                    _record_claude_hook("Stop", target.session_id, target.cwd)
                return
            err_code = failure_code_for_claude(message.get("error_type")) or "failed"
            if is_new:
                _record_claude_hook("StopFailure", target.session_id, target.cwd, error_code=err_code)
            raise ExecutionIssue(err_code, "failed")

    def _directory_current(self, target):
        if not _unlinked(target.cwd) or not target.cwd.is_dir(): raise ExecutionIssue("changed")
        value = target.cwd.stat()
        if (value.st_dev, value.st_ino) != target.directory_identity: raise ExecutionIssue("changed")

    def _resolve_control_by_id(self, request_id, revision, state, *, outcome=""):
        callback = getattr(self.interaction_handler, "resolve", None)
        if callback:
            try:
                if outcome:
                    try:
                        callback(request_id, revision, state, outcome=outcome)
                        return
                    except TypeError:
                        pass
                callback(request_id, revision, state)
            except Exception: pass  # A lost acknowledgement must not replay an action.

    def _resolve_control(self, request, state, *, outcome=""):
        self._resolve_control_by_id(request.public["id"], request.public["revision"], state, outcome=outcome)

    def _interactive(self, transport, target, run, turn_id, message, pending, seen, *, file_preview=None,
                     codex_local_command=False, prompt_rpc_id=None, forwarded_wires=None):
        request = None
        canceled = threading.Event()
        acknowledged = False
        desktop_handled = False
        try:
            request = normalize_request(target.tool, message, command_id=run.command_id,
                source_id=target.source_id, session_id=target.session_id, turn_id=turn_id, file_preview=file_preview,
                codex_local_command=codex_local_command)
            key = (type(request.wire_id), request.wire_id)
            if key in seen or len(seen) >= 128: raise UnsupportedControl("duplicate provider request")
            seen[key] = request.public["revision"]
        except (UnsupportedControl, ValueError, TypeError):
            if target.tool in {"codex", "antigravity"}: _reject_request(transport, message)
            transport.send({"type": "control_response", "response": {"subtype": "error",
                "request_id": message.get("request_id"), "error": "Request requires the desktop client"}})
            raise ExecutionIssue("approval")
        completed = queue.Queue(maxsize=1)
        queued = list(pending)
        pending.clear()
        def ask():
            try: completed.put(self.interaction_handler(dict(request.public), canceled))
            except Exception: completed.put(None)
        threading.Thread(target=ask, daemon=True, name="monitor-decision").start()
        try:
            while True:
                transport.check()
                if time.time() >= request.public["expires_at"]: raise ExecutionIssue("approval")
                # Consume provider resolution/cancellation before accepting a phone reply.
                incoming = queued.pop(0) if queued else transport.next(wait=False)
                if incoming is not None:
                    params = incoming.get("params", {})
                    resolved = (target.tool == "codex" and incoming.get("method") == "serverRequest/resolved"
                        and params.get("threadId") == target.session_id and params.get("requestId") == request.wire_id)
                    resolved = resolved or (target.tool == "claude" and incoming.get("type") == "control_cancel_request"
                        and incoming.get("request_id") == request.wire_id)
                    ended = ((target.tool == "codex" and incoming.get("method") == "turn/completed") or
                             (target.tool == "claude" and incoming.get("type") == "result") or
                             (target.tool == "antigravity" and prompt_rpc_id is not None
                              and incoming.get("id") == prompt_rpc_id and "method" not in incoming))
                    if resolved:
                        desktop_handled = True
                        return
                    if len(pending) >= 64: raise ExecutionIssue("protocol", "uncertain")
                    pending.append(incoming)
                    if ended: return
                    continue
                try: decision = completed.get_nowait()
                except queue.Empty: continue
                if canceled.is_set() or run.cancelled.is_set(): raise ExecutionIssue("cancelled", "uncertain")
                if decision is None: raise ExecutionIssue("approval")
                self._directory_current(target)
                try: response = request.response(decision)
                except UnsupportedControl: raise ExecutionIssue("approval")
                if time.time() >= request.public["expires_at"]: raise ExecutionIssue("approval")
                transport.send(response)
                acknowledged = True
                is_deny = decision.get("decision") == "deny"
                # Writing the original channel proves forwarding, not provider
                # acceptance and certainly not successful tool execution.
                self._resolve_control(request, "forwarded", outcome="rejected" if is_deny else "")
                if not is_deny and forwarded_wires is not None:
                    forwarded_wires[request.wire_id] = (request.public["id"], request.public["revision"])
                return ((target.tool == "codex" and response.get("result", {}).get("decision") == "cancel") or
                        (target.tool == "antigravity" and is_deny))
        finally:
            pending.extend(queued)
            canceled.set()
            if not acknowledged:
                self._resolve_control(request, "cancelled", outcome="handled_on_desktop" if desktop_handled else "")

    def _antigravity(self, transport, target, prompt, run, settings=None, *, staged_paths=None):
        is_new = bool(getattr(target, "is_new", False))
        base_dir = _antigravity_base_dir(target.path)
        transcript = (base_dir / "brain" / target.session_id / ".system_generated" / "logs" / "transcript.jsonl")
        if not is_new:
            try:
                transcript_stamp = _stamp(transcript) if transcript.exists() else None
            except OSError:
                raise ExecutionIssue("changed") from None
        else:
            transcript_stamp = None
        capabilities = {"fs": {"readTextFile": False, "writeTextFile": False}, "terminal": False}
        if self.interaction_handler:
            capabilities["elicitation"] = {"form": {}}
        transport.send({"jsonrpc": "2.0", "id": 1, "method": "initialize", "params": {
            "protocolVersion": 1, "clientInfo": {"name": "agent_monitor_local_reply", "version": "1"},
            "clientCapabilities": capabilities}})
        _rpc_response(transport, 1, error_mapper=failure_code_for_antigravity)
        if is_new:
            self._directory_current(target)
            resumed, next_rpc_id = _antigravity_session_rpc(
                transport, 2, "session/new", {"cwd": str(target.cwd), "mcpServers": []},
                error_mapper=failure_code_for_antigravity,
            )
            new_sid = resumed.get("sessionId")
            try:
                valid_sid = isinstance(new_sid, str) and str(uuid.UUID(new_sid)) == new_sid.lower()
            except ValueError:
                valid_sid = False
            if not valid_sid:
                raise ExecutionIssue("protocol", "uncertain")
            target = replace(target, session_id=new_sid, source_id="antigravity:" + new_sid)
            transcript = (base_dir / "brain" / target.session_id / ".system_generated" / "logs" / "transcript.jsonl")
            self._record_created(run, target.source_id)
        else:
            resumed, next_rpc_id = _antigravity_session_rpc(
                transport, 2, "session/resume",
                {"sessionId": target.session_id, "cwd": str(target.cwd), "mcpServers": []},
                error_mapper=failure_code_for_antigravity,
            )
            if resumed.get("sessionId") != target.session_id:
                raise ExecutionIssue("protocol", "uncertain")
        modes = resumed.get("modes")
        mode = modes.get("currentModeId") if isinstance(modes, dict) else None
        if mode not in {"default", "accept-edits", "plan"}:
            raise ExecutionIssue("permissions")
        obs_model = obs_effort = None
        try:
            _, obs_model, obs_effort = antigravity_catalog_rows(resumed)
        except Exception:
            pass
        if run.selection:
            try:
                rows, cur_model, cur_effort = antigravity_catalog_rows(resumed)
                current = normalize_catalog("antigravity", rows, current_model=cur_model, current_effort=cur_effort)
                settings = selected_settings(
                    run.selection, current, provider="antigravity", session_id=_catalog_session_id(run, target)
                )
            except (ValueError, KeyError, TypeError):
                raise ExecutionIssue("changed")
        if is_new:
            self._directory_current(target)
        else:
            self._fresh_after_antigravity_resume(target, transcript_stamp)
        rpc_id = next_rpc_id
        if not self.interaction_handler and mode == "accept-edits":
            _antigravity_set_config(transport, rpc_id, target.session_id, "mode", "default")
            rpc_id += 1
        if settings:
            _antigravity_set_config(transport, rpc_id, target.session_id, "model", settings["model"])
            rpc_id += 1
            if "effort" in settings:
                _antigravity_set_config(transport, rpc_id, target.session_id, "thought_level", settings["effort"])
                rpc_id += 1
        applied_ag = _build_applied(
            model=(settings or {}).get("model") or obs_model or target.model,
            effort=(settings or {}).get("effort") or obs_effort or target.effort,
        )
        self._record_applied(run, applied_ag)
        self._directory_current(target)
        prompt_id = rpc_id
        prompt_blocks = []
        if getattr(run, "images", None):
            for img in run.images:
                prompt_blocks.append({"type": "image", "mimeType": img.mime, "data": img.data})
        ag_text = prompt
        if staged_paths:
            ag_text = prompt + "\n\n[附带图片本地路径: " + ", ".join(str(p) for p in staged_paths) + "]"
        prompt_blocks.append({"type": "text", "text": ag_text})
        transport.send({"jsonrpc": "2.0", "id": prompt_id, "method": "session/prompt", "params": {
            "sessionId": target.session_id, "prompt": prompt_blocks}})
        pending, seen = [], {}
        stopped_by_phone = False
        session_closed = False
        try:
            while True:
                message = pending.pop(0) if pending else transport.next()
                if "id" in message and isinstance(message.get("method"), str):
                    if not self.interaction_handler:
                        _reject_request(transport, message)
                    stopped_by_phone = self._interactive(transport, target, run, run.command_id, message, pending, seen,
                        prompt_rpc_id=prompt_id) or stopped_by_phone
                    continue
                if isinstance(message.get("method"), str):
                    mp = message.get("params")
                    if isinstance(mp, dict) and mp.get("sessionId") not in {None, target.session_id}:
                        raise ExecutionIssue("protocol", "uncertain")
                    continue
                if message.get("id") != prompt_id:
                    continue
                if "error" in message:
                    code = failure_code_for_antigravity(message.get("error"))
                    raise ExecutionIssue(code or "failed", "failed")
                result = message.get("result")
                if not isinstance(result, dict):
                    raise ExecutionIssue("protocol", "uncertain")
                stop_reason = result.get("stopReason")
                try:
                    transport.send({"jsonrpc": "2.0", "id": prompt_id + 1, "method": "session/close",
                                    "params": {"sessionId": target.session_id}})
                    _rpc_response(transport, prompt_id + 1)
                    session_closed = True
                except ExecutionIssue:
                    pass
                if stop_reason == "end_turn":
                    if stopped_by_phone and _antigravity_ended_on_denial(transcript):
                        raise ExecutionIssue("declined", "failed")
                    return
                if stopped_by_phone and stop_reason in {"cancelled", "refusal"}:
                    raise ExecutionIssue("declined", "failed")
                raise ExecutionIssue("failed", "failed")
        finally:
            if not session_closed:
                _antigravity_abort_session(transport, target.session_id, prompt_id + 2)

    def _claude_controlled(self, transport, target, prompt, run, settings, *, staged_paths=None):
        is_new = bool(getattr(target, "is_new", False))
        initialized = _claude_initialize(transport)
        if settings:
            try:
                current = normalize_catalog("claude", initialized.get("models"))
                selected_settings(run.selection, current, provider="claude", session_id=_catalog_session_id(run, target))
            except (ValueError, KeyError, TypeError): raise ExecutionIssue("changed")
        if is_new:
            self._directory_current(target)
        else:
            self._fresh(target)
        if getattr(run, "images", None):
            content_blocks = [
                {"type": "image", "source": {"type": "base64", "media_type": img.mime, "data": img.data}}
                for img in run.images
            ]
            cl_text = prompt
            if staged_paths:
                cl_text = prompt + "\n\n[附带图片本地路径: " + ", ".join(str(p) for p in staged_paths) + "]"
            content_blocks.append({"type": "text", "text": cl_text})
            user_content: str | list = content_blocks
        else:
            user_content = prompt
        transport.send({"type": "user", "session_id": target.session_id, "uuid": run.command_id,
                        "message": {"role": "user", "content": user_content}})
        pending, seen = [], {}
        session_initialized = False
        failure_code = ""
        while True:
            message = pending.pop(0) if pending else transport.next()
            session = message.get("session_id")
            if session is not None and session != target.session_id: raise ExecutionIssue("protocol", "uncertain")
            if message.get("type") == "system" and message.get("subtype") == "init":
                if session != target.session_id: raise ExecutionIssue("protocol", "uncertain")
                expected_mode = _effective_claude_interactive_mode(target.claude_original_mode)
                if message.get("permissionMode") != expected_mode: raise ExecutionIssue("permissions")
                # init.model is an observation, not an echo of the CLI's model
                # alias. Do not abort an already-started turn for a valid alias
                # resolution, or infer a mapping/applied effort from this field.
                session_initialized = True
                if is_new:
                    self._record_created(run, target.source_id)
                    _record_claude_hook("UserPromptSubmit", target.session_id, target.cwd)
                applied_cl = _build_applied(
                    model=message.get("model") or (settings or {}).get("model") or target.model,
                    effort=(settings or {}).get("effort"),
                )
                self._record_applied(run, applied_cl)
            if message.get("type") == "control_request":
                if not session_initialized: raise ExecutionIssue("protocol", "uncertain")
                self._interactive(transport, target, run, run.command_id, message, pending, seen)
                continue
            if message.get("type") == "assistant":
                if "error" in message: failure_code = failure_code_for_claude(message.get("error"))
            if message.get("type") != "result": continue
            if not session_initialized or session != target.session_id: raise ExecutionIssue("protocol", "uncertain")
            if message.get("permission_denials"):
                if is_new:
                    _record_claude_hook("Stop", target.session_id, target.cwd)
                raise ExecutionIssue("approval")
            if message.get("subtype") == "success" and message.get("is_error") is False:
                if is_new:
                    _record_claude_hook("Stop", target.session_id, target.cwd)
                return
            if "error_type" in message: failure_code = failure_code_for_claude(message.get("error_type"))
            if is_new:
                _record_claude_hook("StopFailure", target.session_id, target.cwd, error_code=failure_code or "failed")
            raise ExecutionIssue(failure_code or "failed", "failed")

    def cancel(self, command_id: str) -> bool:
        with self.lock:
            run = self.runs.get(command_id)
            if run is None or run.state != "running": return False
            run.cancelled.set()
            return True

    def close(self):
        with self.lock:
            self.closed = True
            active = [run for run in self.runs.values() if run.state == "running"]
            for run in active: run.cancelled.set()
        for run in active:
            if run.thread is not None and run.thread is not threading.current_thread(): run.thread.join(timeout=5)


def _claude_initialize(transport):
    transport.send({"type": "control_request", "request_id": "monitor-initialize",
                    "request": {"subtype": "initialize", "hooks": None}})
    for _ in range(64):
        message = transport.next()
        if message.get("type") == "control_request": raise ExecutionIssue("approval")
        if message.get("type") != "control_response": continue
        response = message.get("response", {})
        if response.get("request_id") != "monitor-initialize": raise ExecutionIssue("protocol", "uncertain")
        if response.get("subtype") != "success" or response.get("pending_permission_requests"):
            raise ExecutionIssue("protocol", "uncertain")
        if not isinstance(response.get("response"), dict): raise ExecutionIssue("protocol", "uncertain")
        return response["response"]
    raise ExecutionIssue("protocol", "uncertain")


def _codex_model_rows(transport):
    rows, cursor, cursors = [], None, set()
    for page in range(8):
        transport.send({"id": 20 + page, "method": "model/list", "params": {"cursor": cursor, "limit": 64}})
        response = _rpc_response(transport, 20 + page)
        if not isinstance(response.get("data"), list): raise ValueError("invalid catalog")
        rows.extend(response["data"])
        if len(rows) > 256: raise ValueError("catalog too large")
        cursor = response.get("nextCursor")
        if cursor is None: return rows
        if not isinstance(cursor, str) or not cursor or cursor in cursors: raise ValueError("invalid cursor")
        cursors.add(cursor)
    raise ValueError("catalog too large")


def _codex_collaboration_modes(transport):
    """Require a native Plan preset and a native way back to ordinary replies."""
    transport.send({"id": 31, "method": "collaborationMode/list", "params": {}})
    # A CLI missing the optional method may return an RPC error or no result.
    # Preserve that CLI's legacy model catalog and ordinary replies either way.
    deadline = time.monotonic() + 1
    while time.monotonic() < deadline:
        event = transport.next(wait=False)
        if event is None: continue
        _reject_request(transport, event)
        if event.get("id") != 31: continue
        value = event.get("result")
        rows = value.get("data") if isinstance(value, dict) and "error" not in event else None
        if not isinstance(rows, list) or len(rows) > 32:
            return ()
        modes = {row.get("mode") for row in rows if isinstance(row, dict) and isinstance(row.get("mode"), str)}
        return ("plan",) if {"plan", "default"} <= modes else ()
    return ()


def _antigravity_ended_on_denial(transcript: Path) -> bool:
    """Return True when ACP ended a turn after phone denial without a new planner text reply."""
    try:
        if not _unlinked(transcript) or not transcript.is_file():
            return False
        _, rows, _ = collector._read_window(transcript, max_bytes=64 * 1024)
        if not rows:
            return False
        last = rows[-1]
        has_final_text = (
            last.get("type") == "PLANNER_RESPONSE"
            and last.get("status") == "DONE"
            and not last.get("tool_calls")
            and isinstance(last.get("content"), str)
            and bool(last.get("content").strip())
        )
        return not has_final_text
    except (OSError, ValueError, TypeError):
        return False


def _antigravity_abort_session(transport, session_id: str, close_id: int) -> None:
    """Best-effort session/cancel + session/close so index.sqlite returns to IDLE."""
    orig_cancelled, orig_deadline = transport.cancelled, transport.deadline
    transport.cancelled = threading.Event()
    transport.deadline = time.monotonic() + 2.5
    try:
        transport.send({"jsonrpc": "2.0", "method": "session/cancel", "params": {"sessionId": session_id}})
        transport.send({"jsonrpc": "2.0", "id": close_id, "method": "session/close", "params": {"sessionId": session_id}})
        while True:
            msg = transport.next()
            if msg.get("id") == close_id:
                break
    except Exception:
        pass
    finally:
        transport.cancelled, transport.deadline = orig_cancelled, orig_deadline


def _antigravity_set_config(transport, rpc_id, session_id, config_id, value):
    transport.send({"jsonrpc": "2.0", "id": rpc_id, "method": "session/set_config_option",
                    "params": {"sessionId": session_id, "configId": config_id, "value": value}})
    result = _rpc_response(transport, rpc_id, error_mapper=failure_code_for_antigravity)
    options = result.get("configOptions")
    if not isinstance(options, list):
        raise ExecutionIssue("protocol", "uncertain")
    matched = next((o for o in options if isinstance(o, dict) and o.get("id") == config_id), None)
    if not isinstance(matched, dict) or matched.get("currentValue") != value:
        raise ExecutionIssue("changed")


def _catalog_observation(resolved):
    """A missing or changing observation cannot invalidate the provider's list."""
    if NEW_SOURCE_RE.fullmatch(getattr(resolved, "source_id", "")):
        return None, None
    try:
        model = effort = None
        if resolved.tool == "antigravity":
            transcript = (_antigravity_base_dir(resolved.path) / "brain" / resolved.session_id
                          / ".system_generated" / "logs" / "transcript.jsonl")
            if _unlinked(transcript) and transcript.is_file():
                before = _stamp(transcript)
                _, rows, _ = collector._read_window(transcript, max_bytes=256 * 1024)
                for row in reversed(rows):
                    if row.get("type") == "PLANNER_RESPONSE" and row.get("source") == "MODEL" and isinstance(row.get("model"), str):
                        model = row["model"]
                        break
                if before != _stamp(transcript):
                    return None, None
            if model is None and _unlinked(resolved.path) and resolved.path.is_file():
                from .antigravity import read_latest_antigravity_model
                model = read_latest_antigravity_model(resolved.path)
        else:
            before = _stamp(resolved.path)
            head, rows, gap = collector._read_window(resolved.path, max_bytes=1024 * 1024)
            if resolved.tool == "codex":
                for row in reversed(rows):
                    context = row.get("payload")
                    if row.get("type") == "turn_context" and isinstance(context, dict):
                        if isinstance(context.get("cwd"), str) and _same_path(context["cwd"], resolved.cwd):
                            model, effort = context.get("model"), context.get("effort")
                        break
            else:
                scan_rows = (head + rows) if gap else rows
                for row in reversed(scan_rows):
                    message = row.get("message")
                    if row.get("sessionId") == resolved.session_id and not row.get("isSidechain") and isinstance(message, dict) and message.get("model"):
                        model = message["model"]
                        break
            if before != _stamp(resolved.path):
                return None, None
        valid_model = isinstance(model, str) and len(model) <= 120 and re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9._:/-]*(?:\[[A-Za-z0-9._-]+\])?", model)
        valid_effort = isinstance(effort, str) and re.fullmatch(r"[a-z0-9_]{1,32}", effort)
        return model if valid_model else None, effort if valid_model and valid_effort else None
    except (OSError, ValueError, TypeError):
        pass
    return None, None


def _cleanup_antigravity_probe(cli_root: Path, session_id: str | None) -> None:
    if not session_id or not re.fullmatch(r"[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}", session_id):
        return
    for candidate in (
        cli_root / "conversations" / f"{session_id}.db",
        cli_root / "conversations" / f"{session_id}.db-wal",
        cli_root / "conversations" / f"{session_id}.db-shm",
        cli_root / "conversations" / f"{session_id}.db-journal",
        cli_root / "presence" / f"{session_id}.lock",
    ):
        try:
            candidate.unlink(missing_ok=True)
        except OSError:
            pass
    brain = cli_root / "brain" / session_id
    if brain.exists():
        shutil.rmtree(brain, ignore_errors=True)


def discover_reply_catalog(source_id, *, resolver=resolve_local_session, project_resolver=resolve_local_project,
                           status_reader=None, executable_finder=find_executable, process_factory=_Process,
                           timeout_seconds=15, cancelled=None):
    """Capability handshake only. No user message, turn/start, or config read/write.

    An unavailable/unsupported catalog is represented as None, never synthesized.
    The subprocess is owned and closed even when its handshake fails.
    """
    process = transport = probe_tmp = None
    probe_cli_root = None
    probe_session_id = None
    graceful_close = False
    try:
        target = _resolve_target(source_id, resolver, project_resolver=project_resolver)
        executable = executable_finder(target.tool)
        if not executable:
            return None
        if (target.tool == "antigravity" and process_factory is _Process
                and _same_path(_antigravity_base_dir(target.path), Path.home() / ".gemini" / "antigravity")):
            from .antigravity_quota import antigravity_fast_catalog_rows, fetch_antigravity_user_status
            fast_status = fetch_antigravity_user_status()
            if fast_status is not None:
                try:
                    fast_rows, default_model, default_effort = antigravity_fast_catalog_rows(fast_status)
                    obs_model, obs_effort = _catalog_observation(target)
                    if obs_model is None:
                        obs_model, obs_effort = default_model, default_effort
                    return normalize_catalog("antigravity", fast_rows, current_model=obs_model, current_effort=obs_effort)
                except Exception:
                    pass
        # Listing capabilities does not open the live session or send a turn.
        spawn_cwd = target.cwd
        budget = timeout_seconds
        if target.tool == "codex":
            argv = [executable, "app-server", "--stdio"]
        elif target.tool == "antigravity":
            base_dir = _antigravity_base_dir(target.path)
            probe_cli_root = base_dir.parent / "antigravity-cli"
            probe_tmp = tempfile.TemporaryDirectory(prefix="monitor-agy-cap-")
            spawn_cwd = Path(probe_tmp.name)
            budget = max(timeout_seconds, 45)
            argv = [executable, "acp", "--gemini-dir", str(base_dir.parent),
                    "--cli_dir_name", "antigravity-cli", "--disable-telemetry"]
        else:
            argv = [executable, "--print", "--input-format", "stream-json", "--output-format", "stream-json",
                    "--verbose", "--no-session-persistence", "--permission-mode", "dontAsk", "--tools", "",
                    "--strict-mcp-config", "--settings", '{"disableAllHooks":true}']
        process = process_factory(argv, spawn_cwd)
        transport = _Transport(process, cancelled or threading.Event(), min(60, max(.05, budget)))
        modes = ()
        reported_model = reported_effort = None
        if target.tool == "codex":
            transport.send({"id": 1, "method": "initialize", "params": {
                "clientInfo": {"name": "agent_monitor_capabilities", "version": "1"}, "capabilities": {"experimentalApi": True}}})
            _rpc_response(transport, 1)
            transport.send({"method": "initialized", "params": {}})
            rows = _codex_model_rows(transport)
            modes = _codex_collaboration_modes(transport)
        elif target.tool == "antigravity":
            transport.send({"jsonrpc": "2.0", "id": 1, "method": "initialize", "params": {
                "protocolVersion": 1, "clientInfo": {"name": "agent_monitor_capabilities", "version": "1"},
                "clientCapabilities": {"fs": {"readTextFile": False, "writeTextFile": False}, "terminal": False}}})
            _rpc_response(transport, 1)
            created, close_rpc_id = _antigravity_session_rpc(
                transport, 2, "session/new", {"cwd": str(spawn_cwd), "mcpServers": []},
            )
            probe_session_id = created.get("sessionId") if isinstance(created.get("sessionId"), str) else None
            if not probe_session_id:
                return None
            rows, reported_model, reported_effort = antigravity_catalog_rows(created)
            try:
                transport.send({"jsonrpc": "2.0", "id": close_rpc_id, "method": "session/close",
                                "params": {"sessionId": probe_session_id}})
                _rpc_response(transport, close_rpc_id)
                graceful_close = True
            except ExecutionIssue:
                pass
        else:
            rows = _claude_initialize(transport).get("models")
        model, effort = _catalog_observation(target)
        if target.tool == "antigravity" and model is None:
            model, effort = reported_model, reported_effort
        return normalize_catalog(target.tool, rows, current_model=model, current_effort=effort,
                                 collaboration_modes=modes)
    except Exception:
        return None
    finally:
        if transport: transport.done.set()
        if process:
            try: process.close(graceful=graceful_close)
            except (OSError, ValueError, subprocess.TimeoutExpired): pass
        if probe_cli_root and probe_session_id:
            _cleanup_antigravity_probe(probe_cli_root, probe_session_id)
        if probe_tmp is not None:
            try: probe_tmp.cleanup()
            except OSError: pass
