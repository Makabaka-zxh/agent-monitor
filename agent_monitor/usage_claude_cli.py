"""Opt-in, pinned official Claude /usage reader; no credential-file access.

Claude 2.1.281 handles /usage as a built-in local command. Its documented
usage_report is an assistant wrapper field (SDK changelog 0.3.273/0.3.277).
This reader never submits other prompts, guesses endpoints, logs raw output,
changes Claude settings, or falls back to another executable/version.
"""
from __future__ import annotations

import hashlib
import math
import os
import re
import signal
import stat
import subprocess
import threading
import time
from dataclasses import dataclass, field
from datetime import datetime, timezone
from pathlib import Path
from typing import Callable

from .usage_statusline import decode, safe_path


SUPPORTED_VERSION = "2.1.281"
SUPPORTED_VERSIONS = frozenset({"2.1.220", "2.1.281", "2.1.330"})
MIN_SUPPORTED_PATCH = 220
_SUPPORTED_VERSION_RE = re.compile(r"2\.1\.(\d{1,4})")
_BUILD_HASH_RE = re.compile(r"[0-9a-f]{6,64}")
_ANTHROPIC_CN_RE = re.compile(r'(?:^|,\s*)CN="?Anthropic, PBC"?(?:,|$)')
_MAX_MANAGED_SCAN = 64
MIN_INTERVAL = 300
MAX_BACKOFF = 3600
TOTAL_TIMEOUT = 180
MAX_OUTPUT = 1024 * 1024
MAX_LINE = 256 * 1024
MAX_LIMITS = 64
WINDOWS = {"session": "five_hour", "weekly_all": "seven_day"}
WINDOW_MINUTES = {"session": 300, "weekly_all": 10080, "weekly_scoped": 10080}
SESSION_SAFETY_ARGS = ["--safe-mode", "--settings", '{"disableAllHooks":true}']


@dataclass(frozen=True)
class ClaudeQuotaRead:
    status: str
    snapshot: dict | None = None
    retry_after_seconds: int = 0


@dataclass(frozen=True)
class CommandResult:
    """Internal process transport. Raw stdout must never be logged/persisted."""
    returncode: int | None
    stdout: bytes = field(default=b"", repr=False)
    error: str | None = None


class _WindowsJob:
    """Kill only this command's process tree when its job handle is closed."""
    def __init__(self):
        import ctypes
        from ctypes import wintypes

        class Basic(ctypes.Structure):
            _fields_ = [("process_time", ctypes.c_int64), ("job_time", ctypes.c_int64),
                        ("flags", wintypes.DWORD), ("min_working", ctypes.c_size_t),
                        ("max_working", ctypes.c_size_t), ("process_limit", wintypes.DWORD),
                        ("affinity", ctypes.c_size_t), ("priority", wintypes.DWORD),
                        ("scheduling", wintypes.DWORD)]

        class Extended(ctypes.Structure):
            _fields_ = [("basic", Basic), ("io", ctypes.c_uint64 * 6),
                        ("process_memory", ctypes.c_size_t), ("job_memory", ctypes.c_size_t),
                        ("peak_process_memory", ctypes.c_size_t), ("peak_job_memory", ctypes.c_size_t)]

        kernel = ctypes.WinDLL("kernel32", use_last_error=True)
        kernel.CreateJobObjectW.argtypes = [ctypes.c_void_p, wintypes.LPCWSTR]
        kernel.CreateJobObjectW.restype = wintypes.HANDLE
        kernel.SetInformationJobObject.argtypes = [wintypes.HANDLE, ctypes.c_int, ctypes.c_void_p, wintypes.DWORD]
        kernel.SetInformationJobObject.restype = wintypes.BOOL
        kernel.AssignProcessToJobObject.argtypes = [wintypes.HANDLE, wintypes.HANDLE]
        kernel.AssignProcessToJobObject.restype = wintypes.BOOL
        kernel.CloseHandle.argtypes = [wintypes.HANDLE]
        kernel.CloseHandle.restype = wintypes.BOOL
        self.kernel = kernel
        self.handle = kernel.CreateJobObjectW(None, None)
        if not self.handle:
            raise OSError("job creation failed")
        info = Extended()
        info.basic.flags = 0x2000  # JOB_OBJECT_LIMIT_KILL_ON_JOB_CLOSE
        if not kernel.SetInformationJobObject(self.handle, 9, ctypes.byref(info), ctypes.sizeof(info)):
            self.close()
            raise OSError("job configuration failed")

    def assign(self, process):
        if not self.kernel.AssignProcessToJobObject(self.handle, int(process._handle)):
            raise OSError("job assignment failed")

    def resume(self, process):
        """Resume only this initially suspended child's threads, after assignment.

        Popen closes the primary thread handle. Use documented Toolhelp/OpenThread
        APIs to recover owned thread handles; verify ownership again on the handle
        before resuming, so a recycled thread id cannot target another process.
        """
        import ctypes
        from ctypes import wintypes

        class ThreadEntry(ctypes.Structure):
            _fields_ = [("size", wintypes.DWORD), ("usage", wintypes.DWORD),
                        ("thread_id", wintypes.DWORD), ("owner_pid", wintypes.DWORD),
                        ("base_priority", wintypes.LONG), ("delta_priority", wintypes.LONG),
                        ("flags", wintypes.DWORD)]

        kernel = self.kernel
        kernel.CreateToolhelp32Snapshot.argtypes = [wintypes.DWORD, wintypes.DWORD]
        kernel.CreateToolhelp32Snapshot.restype = wintypes.HANDLE
        kernel.Thread32First.argtypes = [wintypes.HANDLE, ctypes.POINTER(ThreadEntry)]
        kernel.Thread32First.restype = wintypes.BOOL
        kernel.Thread32Next.argtypes = [wintypes.HANDLE, ctypes.POINTER(ThreadEntry)]
        kernel.Thread32Next.restype = wintypes.BOOL
        kernel.OpenThread.argtypes = [wintypes.DWORD, wintypes.BOOL, wintypes.DWORD]
        kernel.OpenThread.restype = wintypes.HANDLE
        kernel.GetProcessIdOfThread.argtypes = [wintypes.HANDLE]
        kernel.GetProcessIdOfThread.restype = wintypes.DWORD
        kernel.ResumeThread.argtypes = [wintypes.HANDLE]
        kernel.ResumeThread.restype = wintypes.DWORD
        snapshot = kernel.CreateToolhelp32Snapshot(0x4, 0)  # TH32CS_SNAPTHREAD
        if not snapshot or snapshot == ctypes.c_void_p(-1).value:
            raise OSError("thread snapshot failed")
        owned = []
        try:
            entry = ThreadEntry()
            entry.size = ctypes.sizeof(entry)
            more = kernel.Thread32First(snapshot, ctypes.byref(entry))
            while more:
                if entry.owner_pid == process.pid:
                    owned.append(entry.thread_id)
                entry.size = ctypes.sizeof(entry)
                more = kernel.Thread32Next(snapshot, ctypes.byref(entry))
        finally:
            kernel.CloseHandle(snapshot)
        if not owned:
            raise OSError("owned thread missing")
        resumed = False
        for thread_id in owned:
            handle = kernel.OpenThread(0x0002 | 0x0800, False, thread_id)
            if not handle:
                raise OSError("owned thread unavailable")
            try:
                if kernel.GetProcessIdOfThread(handle) != process.pid:
                    raise OSError("thread ownership changed")
                count = kernel.ResumeThread(handle)
                if count == 0xFFFFFFFF:
                    raise OSError("owned thread resume failed")
                resumed = resumed or count > 0
            finally:
                kernel.CloseHandle(handle)
        if not resumed:
            raise OSError("child was not suspended")

    def close(self):
        if self.handle:
            self.kernel.CloseHandle(self.handle)
            self.handle = None

    def __del__(self):
        try:
            self.close()
        except Exception:
            pass


def _identity(value):
    # Reading can update access time; that must not invalidate a verified pin.
    return (value.st_dev, value.st_ino, value.st_size, value.st_mtime_ns, value.st_ctime_ns)


def _run_command(args: list[str], timeout: float) -> CommandResult:
    """Bound time and combined output; drain but never retain stderr."""
    if timeout <= 0:
        return CommandResult(None, error="timeout")
    timeout = min(TOTAL_TIMEOUT, timeout)
    deadline = time.monotonic() + timeout
    # CREATE_SUSPENDED closes the gap where an unassigned child could spawn an
    # uncontained descendant before AssignProcessToJobObject completes.
    flags = (subprocess.CREATE_NO_WINDOW | 0x00000004) if os.name == "nt" else 0
    job = None
    try:
        if os.name == "nt":
            job = _WindowsJob()
    except OSError:
        return CommandResult(None, error="containment_failed")
    try:
        process = subprocess.Popen(args, stdin=subprocess.DEVNULL,
                                   stdout=subprocess.PIPE, stderr=subprocess.PIPE,
                                   shell=False, creationflags=flags,
                                   start_new_session=os.name != "nt",
                                   cwd=str(Path(args[0]).parent))
    except OSError:
        if job:
            job.close()
        return CommandResult(None, error="launch_failed")
    containment_error = "containment_failed"
    try:
        if job:
            job.assign(process)
            if time.monotonic() >= deadline - .25:
                containment_error = "timeout"
                raise OSError("deadline before resume")
            job.resume(process)
    except OSError:
        try:
            process.kill()
        except OSError:
            pass
        if job:
            job.close()
        try:
            process.wait(timeout=max(.001, deadline - time.monotonic()))
        except subprocess.TimeoutExpired:
            pass
        process.stdout.close()
        process.stderr.close()
        return CommandResult(process.returncode, error=containment_error)

    def kill_tree():
        if job:
            job.close()
        else:
            try:
                os.killpg(process.pid, signal.SIGKILL)
            except OSError:
                pass
    output = bytearray()
    total = 0
    lock = threading.Lock()
    overflow = threading.Event()
    failed = threading.Event()

    def drain(pipe, retain):
        nonlocal total
        try:
            while True:
                chunk = pipe.read(8192)
                if not chunk:
                    return
                with lock:
                    total += len(chunk)
                    if total > MAX_OUTPUT:
                        overflow.set()
                    elif retain and not overflow.is_set():
                        output.extend(chunk)
        except (OSError, ValueError):
            failed.set()

    readers = [threading.Thread(target=drain, args=(process.stdout, True), daemon=True),
               threading.Thread(target=drain, args=(process.stderr, False), daemon=True)]
    for reader in readers:
        reader.start()
    timed_out = False
    while process.poll() is None:
        if overflow.is_set() or failed.is_set() or time.monotonic() >= deadline - .25:
            timed_out = not overflow.is_set() and not failed.is_set()
            kill_tree()
            break
        time.sleep(min(.02, max(.001, deadline - time.monotonic())))
    try:
        process.wait(timeout=max(.001, deadline - time.monotonic()))
    except subprocess.TimeoutExpired:
        timed_out = True
    kill_tree()  # Also remove any descendants left after an ordinary exit.
    for reader in readers:
        reader.join(timeout=max(0, (deadline - time.monotonic()) / 2))
    readers_alive = any(reader.is_alive() for reader in readers)
    if not readers_alive:
        process.stdout.close()
        process.stderr.close()
    if timed_out or readers_alive:
        return CommandResult(process.returncode, error="timeout")
    if overflow.is_set():
        return CommandResult(process.returncode, error="output_limit")
    if failed.is_set():
        return CommandResult(process.returncode, error="read_failed")
    return CommandResult(process.returncode, bytes(output))


def _auth_state(raw: bytes) -> str:
    """Allowlist official auth-status classes; discard all identity/path fields."""
    try:
        value = decode(raw)
    except (ValueError, UnicodeError, RecursionError):
        return "auth_unavailable"
    if not isinstance(value, dict) or type(value.get("loggedIn")) is not bool:
        return "auth_unavailable"
    if not value["loggedIn"]:
        return "not_logged_in"
    method = value.get("authMethod")
    if method in ("api_key", "api_key_helper"):
        return "api_key_only"
    if method == "third_party":
        return "unsupported_provider"
    if method in ("claude.ai", "oauth_token"):
        return "authenticated"
    return "unsupported_account"


def _numeric(value):
    if type(value) not in (int, float):
        return False
    try:
        return math.isfinite(value)
    except OverflowError:
        return False


def _model_scope(scope):
    """Keep recognized public model labels, never arbitrary server/account text.

    SDKUsageReport explicitly distinguishes model from surface scopes. A model
    family label stays a family: it does not establish a particular version.
    """
    if not isinstance(scope, dict) or set(scope) - {"model", "surface"} or scope.get("surface") is not None:
        return None
    model = scope.get("model")
    label = model.get("display_name") if isinstance(model, dict) else None
    if not isinstance(label, str) or len(label) > 64:
        return None
    match = re.fullmatch(r"(?:Claude )?(Sonnet|Opus|Haiku|Fable|Mythos)(?: ([0-9]{1,2}(?:\.[0-9]{1,2})?))?", label, re.I)
    if not match:
        return None
    family, version = match.groups()
    name = family.title() + (" " + version if version else "")
    identifier = "claude-" + family.lower() + ("-" + version.replace(".", "-") if version else "")
    return identifier, name


def _report_windows(report: dict) -> tuple[str, dict | None]:
    rate_limits = report.get("rate_limits")
    rows = rate_limits.get("limits") if isinstance(rate_limits, dict) else None
    if rows is None:
        return "no_live_limits", None
    if not isinstance(rows, list) or len(rows) > MAX_LIMITS:
        return "invalid_report", None
    windows, normalized, seen = {}, [], set()
    complete = True
    for row in rows:
        if not isinstance(row, dict):
            return "invalid_report", None
        kind = row.get("kind")
        scope = row.get("scope")
        model = _model_scope(scope) if kind == "weekly_scoped" else None
        unscoped = scope is None or (isinstance(scope, dict)
            and not set(scope) - {"model", "surface"} and all(value is None for value in scope.values()))
        if not isinstance(kind, str) or kind not in WINDOW_MINUTES or (kind == "weekly_scoped" and model is None) or (kind in WINDOWS and not unscoped):
            # An unrecognized/surface meter is not an account total or proof
            # that a previously understood meter has disappeared.
            complete = False
            continue
        bucket = model[0] if model else "account"
        identity = (kind, bucket)
        if identity in seen:
            # Even identical duplicate rows may represent different accounts.
            return "ambiguous_windows", None
        seen.add(identity)
        used, stamp = row.get("percent"), row.get("resets_at")
        if not _numeric(used) or not 0 <= used <= 100:
            return "invalid_report", None
        if "resets_at" not in row:
            return "invalid_report", None
        seconds = None
        if stamp is not None:  # Official schema is required-but-nullable.
            if not isinstance(stamp, str) or len(stamp) > 40:
                return "invalid_report", None
            try:
                reset = datetime.fromisoformat(stamp.replace("Z", "+00:00"))
                if reset.tzinfo is None:
                    raise ValueError("invalid reset")
                # The official ISO timestamp may include fractional seconds.
                # Ledger timestamps are integral; round up so its reset never
                # appears earlier than the observed server reset.
                seconds = math.ceil(reset.timestamp())
                if not 0 < seconds <= 253402300799:
                    raise ValueError("invalid reset")
            except (ValueError, OverflowError, OSError):
                return "invalid_report", None
        value = {"used_percentage": used, "resets_at": int(seconds) if seconds is not None else None}
        if kind in WINDOWS:
            windows[WINDOWS[kind]] = value
        normalized.append({"kind": kind, "bucket_id": bucket,
            "bucket_label": model[1] if model else "全部模型", "model": model[0] if model else None,
            "window_minutes": WINDOW_MINUTES[kind], **value})
    snapshot = {"rate_limits": windows, "quota_windows": normalized, "snapshot_complete": complete}
    # An explicit successful empty array means absence; a null/unknown shape
    # cannot retract last-known readings. Never manufacture zero-percent rows.
    return ("ok", snapshot) if normalized else ("no_numeric_windows", snapshot if complete else None)


def parse_usage_output(raw: bytes, observed_at: datetime) -> ClaudeQuotaRead:
    """Accept one official report and one successful zero-model-call result."""
    if len(raw) > MAX_OUTPUT:
        return ClaudeQuotaRead("output_limit")
    reports = []
    results = []
    for line in raw.splitlines():
        if not line.strip():
            continue
        if len(line) > MAX_LINE:
            return ClaudeQuotaRead("output_limit")
        try:
            event = decode(line)
        except (ValueError, UnicodeError, RecursionError):
            return ClaudeQuotaRead("invalid_output")
        if not isinstance(event, dict):
            return ClaudeQuotaRead("invalid_output")
        if event.get("type") == "assistant" and "usage_report" in event:
            reports.append(event["usage_report"])
        elif event.get("type") == "result":
            results.append(event)
        # All body, session/account identifiers and other event data are dropped.
    if len(results) != 1:
        return ClaudeQuotaRead("local_execution_unverified")
    result = results[0]
    if not (result.get("local_command") == "usage" and result.get("subtype") == "success"
            and result.get("is_error") is not True
            and type(result.get("num_turns")) is int and result["num_turns"] == 0
            and type(result.get("duration_api_ms")) is int and result["duration_api_ms"] == 0):
        return ClaudeQuotaRead("local_execution_unverified")
    if not reports:
        return ClaudeQuotaRead("no_usage_report")
    if len(reports) != 1 or not isinstance(reports[0], dict):
        return ClaudeQuotaRead("ambiguous_reports")
    status, snapshot = _report_windows(reports[0])
    if snapshot is None:
        return ClaudeQuotaRead(status)
    if not isinstance(observed_at, datetime) or observed_at.tzinfo is None:
        return ClaudeQuotaRead("invalid_observation_time")
    return ClaudeQuotaRead(status, {"observed_at": observed_at.astimezone(timezone.utc).isoformat(
        timespec="microseconds").replace("+00:00", "Z"), **snapshot})


def supported_version(value) -> bool:
    """Accept verified 2.1.x versions from MIN_SUPPORTED_PATCH onward."""
    if not isinstance(value, str):
        return False
    match = _SUPPORTED_VERSION_RE.fullmatch(value)
    return match is not None and int(match.group(1)) >= MIN_SUPPORTED_PATCH


def managed_install_root(executable: Path) -> Path | None:
    """Return the claude-code directory if executable matches Claude Desktop's managed layout."""
    try:
        path = Path(executable)
        if not path.is_absolute() or path.name.lower() != "claude.exe":
            return None
        build_dir = path.parent
        version_dir = build_dir.parent
        code_dir = version_dir.parent
        if code_dir == version_dir or code_dir.name.lower() != "claude-code":
            return None
        if not supported_version(version_dir.name) or not _BUILD_HASH_RE.fullmatch(build_dir.name):
            return None
        return code_dir
    except (OSError, TypeError, ValueError):
        return None


def find_managed_update(executable: Path, current_version: str) -> tuple[Path, str] | None:
    """Find the newest valid Claude Desktop managed claude.exe sibling without following links."""
    root = managed_install_root(executable)
    if root is None or not safe_path(root):
        return None
    best: tuple[tuple[int, int], Path, str] | None = None
    try:
        version_entries = []
        with os.scandir(root) as it:
            for idx, entry in enumerate(it):
                if idx >= _MAX_MANAGED_SCAN:
                    break
                version_entries.append(entry)
    except OSError:
        return None
    for ver_entry in version_entries:
        try:
            ver_name = ver_entry.name
            if not supported_version(ver_name) or not ver_entry.is_dir(follow_symlinks=False):
                continue
            ver_path = Path(ver_entry.path)
            if not safe_path(ver_path):
                continue
            patch = int(ver_name.split(".")[2])
            build_entries = []
            with os.scandir(ver_path) as bit:
                for bidx, bentry in enumerate(bit):
                    if bidx >= _MAX_MANAGED_SCAN:
                        break
                    build_entries.append(bentry)
            for build_entry in build_entries:
                try:
                    if not _BUILD_HASH_RE.fullmatch(build_entry.name) or not build_entry.is_dir(follow_symlinks=False):
                        continue
                    candidate = Path(build_entry.path) / "claude.exe"
                    if not safe_path(candidate):
                        continue
                    info = candidate.stat()
                    if not stat.S_ISREG(info.st_mode):
                        continue
                    rank = (patch, info.st_mtime_ns)
                    if best is None or rank > best[0]:
                        best = (rank, candidate, ver_name)
                except OSError:
                    continue
        except OSError:
            continue
    return (best[1], best[2]) if best is not None else None


def _verify_anthropic_signature(path: Path, timeout: float = 60) -> bool:
    """Verify Windows Authenticode signature is Valid and signed by Anthropic, PBC."""
    if os.name != "nt":
        return False
    try:
        system_root = os.environ.get("SystemRoot") or r"C:\Windows"
        powershell = Path(system_root) / "System32" / "WindowsPowerShell" / "v1.0" / "powershell.exe"
        if not powershell.is_file():
            return False
        env = os.environ.copy()
        env["AGENT_MONITOR_SIG_TARGET"] = str(path)
        command = (
            "$s=Get-AuthenticodeSignature -LiteralPath $env:AGENT_MONITOR_SIG_TARGET; "
            "[Console]::Out.Write($s.Status.ToString()+'|'+$s.SignerCertificate.Subject)"
        )
        result = subprocess.run(
            [str(powershell), "-NoProfile", "-NonInteractive", "-Command", command],
            stdin=subprocess.DEVNULL,
            capture_output=True,
            text=True,
            timeout=timeout,
            env=env,
            creationflags=subprocess.CREATE_NO_WINDOW,
        )
        if result.returncode != 0 or not result.stdout:
            return False
        parts = result.stdout.split("|", 1)
        if len(parts) != 2:
            return False
        status, subject = parts[0].strip(), parts[1].strip()
        return status == "Valid" and _ANTHROPIC_CN_RE.search(subject) is not None
    except Exception:
        return False


class ClaudeCliQuotaReader:
    """A service-owned reader; poll never refreshes a snapshot on failure.

    The service may call poll on its normal loop. This instance also enforces a
    five-minute floor and failure backoff (5, 10, 20, 40, 60 minutes). Reuse the
    instance across calls. Disabled is the default and starts no subprocess.
    """

    def __init__(self, executable: Path | str | None = None, expected_sha256: str = "", *,
                 enabled: bool = False, version: str = SUPPORTED_VERSION,
                 monotonic: Callable[[], float] = time.monotonic,
                 utcnow: Callable[[], datetime] = lambda: datetime.now(timezone.utc),
                 runner: Callable[[list[str], float], CommandResult] | None = None,
                 auto_follow: bool = False,
                 publisher_check: Callable[[Path], bool] | None = None,
                 on_repin: Callable[[Path, str, str], None] | None = None):
        self.executable = Path(executable) if executable is not None else None
        self.expected_sha256 = expected_sha256.lower() if isinstance(expected_sha256, str) else ""
        self.version = version
        self.enabled = enabled is True
        self._monotonic = monotonic
        self._utcnow = utcnow
        self._runner = runner or _run_command
        self.auto_follow = auto_follow is True
        self._publisher_check = publisher_check or _verify_anthropic_signature
        self._on_repin = on_repin
        self._next_attempt = 0.0
        self._failures = 0
        self._lock = threading.Lock()
        self._verified_identity = None
        self.last_phase = "idle"

    def _pin(self, deadline):
        path = self.executable
        if (path is None or not path.is_absolute() or path.suffix.lower() != ".exe"
                or not supported_version(self.version)
                or not re.fullmatch(r"[0-9a-f]{64}", self.expected_sha256)):
            return "invalid_pin", None
        if not safe_path(path):
            return "unsafe_executable", None
        try:
            before = path.stat()
            if not stat.S_ISREG(before.st_mode):
                return "invalid_pin", None
            before_identity = _identity(before)
            if self._verified_identity is not None and before_identity == self._verified_identity:
                return "ok", self._verified_identity
            digest = hashlib.sha256()
            with path.open("rb") as source:
                while chunk := source.read(1024 * 1024):
                    if self._monotonic() >= deadline:
                        return "timeout", None
                    digest.update(chunk)
            after = path.stat()
        except OSError:
            self._verified_identity = None
            return "executable_unavailable", None
        after_identity = _identity(after)
        if before_identity != after_identity or digest.hexdigest() != self.expected_sha256:
            self._verified_identity = None
            return "pin_mismatch", None
        self._verified_identity = after_identity
        return "ok", after_identity

    def _follow(self, deadline) -> bool:
        if self.executable is None:
            return False
        found = find_managed_update(self.executable, self.version)
        if found is None:
            return False
        candidate, new_version = found
        if os.path.normcase(str(candidate)) == os.path.normcase(str(self.executable)):
            return False
        if not safe_path(candidate):
            return False
        try:
            if not self._publisher_check(candidate):
                return False
        except Exception:
            return False
        hash_deadline = max(deadline, self._monotonic() + TOTAL_TIMEOUT)
        try:
            before = candidate.stat()
            if not stat.S_ISREG(before.st_mode):
                return False
            digest = hashlib.sha256()
            with candidate.open("rb") as source:
                while chunk := source.read(1024 * 1024):
                    if self._monotonic() >= hash_deadline:
                        return False
                    digest.update(chunk)
            after = candidate.stat()
        except OSError:
            return False
        if _identity(before) != _identity(after):
            return False
        hex_digest = digest.hexdigest()
        self.executable = candidate
        self.version = new_version
        self.expected_sha256 = hex_digest
        self._verified_identity = None
        if self._on_repin is not None:
            try:
                self._on_repin(candidate, new_version, hex_digest)
            except Exception:
                pass
        return True

    def _invoke(self, tail, deadline):
        remaining = deadline - self._monotonic()
        if remaining <= 0:
            return CommandResult(None, error="timeout")
        try:
            result = self._runner([str(self.executable), *tail], remaining)
        except Exception:
            # Exceptions can contain paths/credentials/raw child output.
            return CommandResult(None, error="runner_failed")
        if self._monotonic() >= deadline:
            return CommandResult(None, error="timeout")
        if not isinstance(result, CommandResult) or not isinstance(result.stdout, bytes):
            return CommandResult(None, error="invalid_runner_result")
        if len(result.stdout) > MAX_OUTPUT:
            return CommandResult(result.returncode, error="output_limit")
        if result.error not in (None, "timeout", "launch_failed", "output_limit", "read_failed", "containment_failed"):
            return CommandResult(result.returncode, error="runner_failed")
        return result

    def _read(self, deadline):
        self.last_phase = "pin"
        status, identity = self._pin(deadline)
        if status == "executable_unavailable" and self.auto_follow and self._follow(deadline):
            deadline = max(deadline, self._monotonic() + TOTAL_TIMEOUT)
            status, identity = self._pin(deadline)
        if status != "ok":
            return ClaudeQuotaRead(status)
        self.last_phase = "version"
        version = self._invoke(["--version"], deadline)
        if version.error:
            return ClaudeQuotaRead(version.error)
        expected_banner = f"{self.version} (Claude Code)".encode("ascii")
        if version.returncode != 0 or version.stdout.strip() != expected_banner:
            return ClaudeQuotaRead("version_mismatch")
        self.last_phase = "auth"
        auth = self._invoke([*SESSION_SAFETY_ARGS, "auth", "status", "--json"], deadline)
        if auth.error:
            return ClaudeQuotaRead(auth.error)
        auth_state = _auth_state(auth.stdout)
        if auth_state != "authenticated":
            return ClaudeQuotaRead(auth_state)
        if auth.returncode != 0:
            return ClaudeQuotaRead("auth_unavailable")
        try:
            if _identity(self.executable.stat()) != identity:
                return ClaudeQuotaRead("pin_mismatch")
        except OSError:
            return ClaudeQuotaRead("executable_unavailable")
        self.last_phase = "usage"
        command = self._invoke([*SESSION_SAFETY_ARGS, "--no-session-persistence", "--strict-mcp-config",
                                "--tools", "", "--permission-mode", "dontAsk", "--output-format",
                                "stream-json", "--verbose", "-p", "/usage"], deadline)
        if command.error:
            return ClaudeQuotaRead(command.error)
        if command.returncode != 0:
            return ClaudeQuotaRead("official_command_failed")
        result = parse_usage_output(command.stdout, self._utcnow())
        self.last_phase = "complete"
        return result

    def poll(self) -> ClaudeQuotaRead:
        if not self.enabled:
            return ClaudeQuotaRead("disabled")
        if not self._lock.acquire(blocking=False):
            return ClaudeQuotaRead("busy", retry_after_seconds=MIN_INTERVAL)
        try:
            now = self._monotonic()
            if now < self._next_attempt:
                return ClaudeQuotaRead("throttled", retry_after_seconds=math.ceil(self._next_attempt - now))
            try:
                result = self._read(now + TOTAL_TIMEOUT)
            except Exception:
                result = ClaudeQuotaRead("reader_failed")
            if result.status == "ok" or (result.status == "no_numeric_windows"
                    and isinstance(result.snapshot, dict) and result.snapshot.get("snapshot_complete") is True
                    and result.snapshot.get("quota_windows") == []):
                self._failures = 0
                delay = MIN_INTERVAL
            else:
                self._failures = min(5, self._failures + 1)
                delay = min(MAX_BACKOFF, MIN_INTERVAL * 2 ** (self._failures - 1))
            self._next_attempt = self._monotonic() + delay
            return ClaudeQuotaRead(result.status, result.snapshot, delay)
        finally:
            self._lock.release()
