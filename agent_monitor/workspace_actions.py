"""Allowlisted mobile verification (test runner) and safe local Git checkpoints.

Mobile callers submit opaque task IDs and fixed action enums only. Never accepts
arbitrary shell commands, raw filesystem paths, or remote git push operations.
"""
from __future__ import annotations

import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import threading
import time
from typing import Any, Callable, Literal

from fastapi import HTTPException, Request
from pydantic import BaseModel, ConfigDict, Field, field_validator

from .session_stream import is_sensitive_path, redact_secrets
from .store import ONLINE_SECONDS, iso
from .task_results import _unlinked, resolve_local_session

ActionKind = Literal["git_status", "run_tests", "git_checkpoint", "git_stash"]
ACTION_TTL_SECONDS = 120
MAX_ACTION_OUTPUT_CHARS = 3600
TEST_TIMEOUT_SECONDS = 90.0
GIT_TIMEOUT_SECONDS = 20.0
UUID_RE = re.compile(r"^[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}\Z")

ACTION_LABELS = {
    "git_status": "工作区状态检查",
    "run_tests": "一键跑测验证",
    "git_checkpoint": "本地 Git 检查点",
    "git_stash": "安全暂存回退",
}


class WorkspaceActionInput(BaseModel):
    model_config = ConfigDict(extra="forbid")
    task_id: str = Field(min_length=1, max_length=500)
    request_id: str = Field(pattern=r"^[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}$")
    action: ActionKind
    label: str = Field(default="", max_length=60)

    @field_validator("label")
    @classmethod
    def valid_label(cls, value: str) -> str:
        if any(ord(ch) < 32 or ord(ch) == 127 for ch in value):
            raise ValueError("备注包含无效控制字符")
        return " ".join(value.strip().split())[:60]


class AgentActionUpdate(BaseModel):
    model_config = ConfigDict(extra="forbid")
    id: str = Field(pattern=r"^[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}$")
    state: Literal["running", "succeeded", "failed", "blocked", "uncertain"]
    passed: bool = False
    exit_code: int | None = Field(default=None, ge=-1024, le=1024)
    runner_label: str = Field(default="", max_length=80)
    summary: str = Field(default="", max_length=320)
    output: str = Field(default="", max_length=MAX_ACTION_OUTPUT_CHARS)


_ALLOWED_WORKSPACE_ENV = {
    "PATH", "PATHEXT", "SYSTEMROOT", "WINDIR", "COMSPEC",
    "USERPROFILE", "HOMEDRIVE", "HOMEPATH", "HOME",
    "APPDATA", "LOCALAPPDATA", "PROGRAMFILES", "PROGRAMFILES(X86)", "PROGRAMDATA",
    "TEMP", "TMP", "TMPDIR", "LANG", "LC_ALL", "LC_CTYPE", "TZ",
    "CARGO_HOME", "RUSTUP_HOME", "GOPATH", "GOMODCACHE", "GOROOT",
    "DOTNET_ROOT", "DOTNET_CLI_HOME", "NUGET_PACKAGES",
    "NVM_DIR", "FNM_DIR", "VOLTA_HOME", "PNPM_HOME",
    "HTTP_PROXY", "HTTPS_PROXY", "ALL_PROXY", "NO_PROXY",
}


def _sanitized_env() -> dict[str, str]:
    env = {k: v for k, v in os.environ.items() if k.upper() in _ALLOWED_WORKSPACE_ENV}
    env["GIT_TERMINAL_PROMPT"] = "0"
    env["GCM_INTERACTIVE"] = "never"
    env["CI"] = "true"
    env["PYTHONDONTWRITEBYTECODE"] = "1"
    env["NO_COLOR"] = "1"
    env["DOTNET_NOLOGO"] = "1"
    env["DOTNET_CLI_TELEMETRY_OPTOUT"] = "1"
    return env


def _which_outside_workspace(binary: str, cwd: Path) -> str | None:
    raw_path = os.environ.get("PATH", "")
    try:
        resolved_cwd = cwd.resolve()
    except OSError:
        resolved_cwd = cwd
    safe_dirs: list[str] = []
    for entry in raw_path.split(os.pathsep):
        cleaned = entry.strip().strip('"')
        if not cleaned or cleaned in {".", "./", ".\\"}:
            continue
        try:
            p = Path(cleaned)
            if not p.is_absolute():
                continue
            rp = p.resolve()
            if rp == resolved_cwd or resolved_cwd in rp.parents:
                continue
            safe_dirs.append(str(p))
        except OSError:
            continue
    found = shutil.which(binary, path=os.pathsep.join(safe_dirs))
    if not found:
        return None
    try:
        fp = Path(found).resolve()
        if fp == resolved_cwd or resolved_cwd in fp.parents:
            return None
    except OSError:
        return None
    return found


def _scrub_workspace_output(raw: str, cwd: Path) -> str:
    if not raw:
        return ""
    text = raw.replace("\r\n", "\n").replace("\r", "\n")
    candidates = {str(cwd), str(cwd).replace("\\", "/")}
    try:
        resolved = cwd.resolve()
        candidates.add(str(resolved))
        candidates.add(str(resolved).replace("\\", "/"))
    except OSError:
        pass
    for prefix in sorted((c for c in candidates if len(c) > 3), key=len, reverse=True):
        pattern = re.compile(re.escape(prefix), re.IGNORECASE if os.name == "nt" else 0)
        text = pattern.sub("<workspace>", text)
    try:
        home = str(Path.home())
        for h in sorted({home, home.replace("\\", "/")}, key=len, reverse=True):
            if len(h) > 3:
                hp = re.compile(re.escape(h), re.IGNORECASE if os.name == "nt" else 0)
                text = hp.sub("~", text)
    except Exception:
        pass
    cleaned = redact_secrets(text, max_input_chars=MAX_ACTION_OUTPUT_CHARS * 4).strip()
    if len(cleaned) > MAX_ACTION_OUTPUT_CHARS:
        head = cleaned[:1200].rstrip()
        tail = cleaned[-(MAX_ACTION_OUTPUT_CHARS - 1240):].lstrip()
        return f"{head}\n…[中间输出已折叠]…\n{tail}"
    return cleaned


def detect_test_runner(cwd: Path) -> tuple[str, list[str]] | None:
    """Detect an allowlisted, non-shell test runner argv in the verified project directory."""
    if not cwd.is_dir() or not _unlinked(cwd):
        return None

    # 1. Python / pytest
    has_python_tests = (
        (cwd / "pytest.ini").is_file()
        or (cwd / "pyproject.toml").is_file()
        or (cwd / "setup.cfg").is_file()
        or (cwd / "tests").is_dir()
    )
    if has_python_tests:
        venv_candidates = (
            [cwd / ".venv" / "Scripts" / "python.exe", cwd / "venv" / "Scripts" / "python.exe"]
            if os.name == "nt"
            else [cwd / ".venv" / "bin" / "python", cwd / "venv" / "bin" / "python"]
        )
        for py in venv_candidates:
            if py.is_file() and _unlinked(py):
                return ("pytest -q", [str(py), "-m", "pytest", "-q", "--maxfail=5"])
        import importlib.util
        if sys.executable and Path(sys.executable).is_file() and importlib.util.find_spec("pytest") is not None:
            return ("pytest -q", [sys.executable, "-m", "pytest", "-q", "--maxfail=5"])
        pytest_bin = _which_outside_workspace("pytest", cwd)
        if pytest_bin:
            return ("pytest -q", [pytest_bin, "-q", "--maxfail=5"])

    # 2. Rust / Cargo
    if (cwd / "Cargo.toml").is_file():
        cargo_bin = _which_outside_workspace("cargo", cwd)
        if cargo_bin:
            return ("cargo test", [cargo_bin, "test", "--quiet"])

    # 3. Node.js / npm test (only when package.json defines a real test script)
    pkg_json = cwd / "package.json"
    if pkg_json.is_file() and _unlinked(pkg_json) and pkg_json.stat().st_size <= 256 * 1024:
        try:
            pkg = json.loads(pkg_json.read_text(encoding="utf-8", errors="replace"))
            scripts = pkg.get("scripts") if isinstance(pkg, dict) else None
            test_script = scripts.get("test") if isinstance(scripts, dict) else None
            if isinstance(test_script, str) and test_script.strip() and "no test specified" not in test_script.lower():
                npm_bin = _which_outside_workspace("npm.cmd" if os.name == "nt" else "npm", cwd) or _which_outside_workspace("npm", cwd)
                if npm_bin:
                    return ("npm test", [npm_bin, "test", "--silent"])
        except (OSError, ValueError):
            pass

    # 4. .NET / dotnet test
    dotnet_bin = _which_outside_workspace("dotnet", cwd)
    if dotnet_bin:
        try:
            has_dotnet = any(
                p.suffix.lower() in {".sln", ".csproj"} and p.is_file()
                for p in cwd.iterdir()
            )
            if has_dotnet:
                return ("dotnet test", [dotnet_bin, "test", "--nologo", "-v", "minimal"])
        except OSError:
            pass

    # 5. Swift Package
    if (cwd / "Package.swift").is_file():
        swift_bin = _which_outside_workspace("swift", cwd)
        if swift_bin:
            return ("swift test", [swift_bin, "test"])

    # 6. Go module
    if (cwd / "go.mod").is_file():
        go_bin = _which_outside_workspace("go", cwd)
        if go_bin:
            return ("go test", [go_bin, "test", "./..."])

    return None


def _run_argv(argv: list[str], cwd: Path, *, timeout: float) -> tuple[int, str, float]:
    started = time.monotonic()
    completed = subprocess.run(
        argv,
        cwd=str(cwd),
        shell=False,
        stdin=subprocess.DEVNULL,
        capture_output=True,
        text=True,
        encoding="utf-8",
        errors="replace",
        timeout=timeout,
        env=_sanitized_env(),
    )
    elapsed = max(0.0, time.monotonic() - started)
    combined = (completed.stdout or "")
    if completed.stderr:
        combined = (combined + "\n" + completed.stderr).strip() if combined else completed.stderr
    return completed.returncode, combined, elapsed


def _parse_porcelain_z(raw: str) -> list[tuple[str, str]]:
    """Parse `git status --porcelain=v1 -z` entries into (xy_code, rel_path)."""
    if not raw:
        return []
    parts = raw.split("\x00")
    entries: list[tuple[str, str]] = []
    idx = 0
    while idx < len(parts):
        item = parts[idx]
        idx += 1
        if len(item) < 4:
            continue
        xy = item[:2]
        path = item[3:]
        # Rename/copy in -z format emits an extra NUL-terminated source path next.
        if ("R" in xy or "C" in xy) and idx < len(parts):
            idx += 1
        if path:
            entries.append((xy, path))
    return entries


def execute_workspace_action(
    source_id: str,
    action: str,
    label: str = "",
    *,
    workspace_resolver: Callable[[str], Any] | None = None,
    test_detector: Callable[[Path], tuple[str, list[str]] | None] | None = None,
) -> dict[str, Any]:
    """Execute one allowlisted workspace verification or Git checkpoint action locally."""
    if action not in {"git_status", "run_tests", "git_checkpoint", "git_stash"}:
        return {
            "state": "blocked",
            "passed": False,
            "exit_code": None,
            "runner_label": "",
            "summary": "不支持的操作类型",
            "output": "",
        }
    resolver = workspace_resolver or (lambda sid: resolve_local_session(sid, require_workspace=True))
    session = resolver(source_id)
    cwd = getattr(session, "cwd", None) if session is not None else None
    if not isinstance(cwd, Path) or not cwd.is_dir() or not _unlinked(cwd):
        return {
            "state": "blocked",
            "passed": False,
            "exit_code": None,
            "runner_label": "",
            "summary": "未找到该会话关联的本地有效项目目录",
            "output": "",
        }

    detector = test_detector or detect_test_runner
    clean_label = " ".join(ch for ch in (label or "").split() if not any(ord(c) < 32 for c in ch))[:60]

    if action == "run_tests":
        detected = detector(cwd)
        if detected is None:
            return {
                "state": "blocked",
                "passed": False,
                "exit_code": None,
                "runner_label": "",
                "summary": "未在项目目录识别到受支持的测试框架（pytest / npm / cargo / dotnet / swift / go）",
                "output": "",
            }
        runner_label, argv = detected
        try:
            rc, raw_out, elapsed = _run_argv(argv, cwd, timeout=TEST_TIMEOUT_SECONDS)
        except subprocess.TimeoutExpired as exc:
            partial = ((exc.stdout or "") + "\n" + (exc.stderr or "")).strip() if isinstance(exc.stdout, str) else ""
            return {
                "state": "failed",
                "passed": False,
                "exit_code": -1,
                "runner_label": runner_label,
                "summary": f"{runner_label} 执行超时（超过 {int(TEST_TIMEOUT_SECONDS)} 秒上限）",
                "output": _scrub_workspace_output(partial, cwd),
            }
        except OSError:
            return {
                "state": "blocked",
                "passed": False,
                "exit_code": None,
                "runner_label": runner_label,
                "summary": f"电脑端未能启动测试程序（{runner_label}）",
                "output": "",
            }
        passed = rc == 0
        summary = (
            f"{runner_label} 测试通过（{elapsed:.1f}s）"
            if passed
            else f"{runner_label} 测试未通过（退出码 {rc} · {elapsed:.1f}s）"
        )
        return {
            "state": "succeeded" if passed else "failed",
            "passed": passed,
            "exit_code": rc,
            "runner_label": runner_label,
            "summary": summary,
            "output": _scrub_workspace_output(raw_out, cwd),
        }

    # Git actions require git CLI and an active worktree.
    git_bin = _which_outside_workspace("git", cwd)
    if not git_bin:
        return {
            "state": "blocked",
            "passed": False,
            "exit_code": None,
            "runner_label": "git",
            "summary": "电脑端未安装 Git 命令行工具",
            "output": "",
        }

    def _git(*git_args: str) -> list[str]:
        return [git_bin, "-c", "core.fsmonitor=false", *git_args]

    try:
        rc_wt, out_wt, _ = _run_argv(_git("rev-parse", "--is-inside-work-tree"), cwd, timeout=GIT_TIMEOUT_SECONDS)
    except (OSError, subprocess.TimeoutExpired):
        rc_wt, out_wt = 1, ""
    if rc_wt != 0 or out_wt.strip().lower() != "true":
        return {
            "state": "blocked",
            "passed": False,
            "exit_code": rc_wt,
            "runner_label": "git",
            "summary": "当前项目目录不是 Git 仓库，无法执行 Git 检查点操作",
            "output": "",
        }

    if action == "git_status":
        try:
            rc_b, branch_out, _ = _run_argv(_git("symbolic-ref", "--quiet", "--short", "HEAD"), cwd, timeout=GIT_TIMEOUT_SECONDS)
            if rc_b != 0 or not branch_out.strip():
                _, branch_out, _ = _run_argv(_git("rev-parse", "--short", "HEAD"), cwd, timeout=GIT_TIMEOUT_SECONDS)
            branch = branch_out.strip() or "HEAD"
            _, head_log, _ = _run_argv(_git("log", "-1", "--pretty=format:%h %s"), cwd, timeout=GIT_TIMEOUT_SECONDS)
            _, status_z, _ = _run_argv(_git("status", "--porcelain=v1", "-z", "-uall"), cwd, timeout=GIT_TIMEOUT_SECONDS)
            _, stash_out, _ = _run_argv(_git("stash", "list", "-n", "2"), cwd, timeout=GIT_TIMEOUT_SECONDS)
        except (OSError, subprocess.TimeoutExpired):
            return {
                "state": "failed",
                "passed": False,
                "exit_code": -1,
                "runner_label": "git status",
                "summary": "读取 Git 工作区状态失败",
                "output": "",
            }
        entries = _parse_porcelain_z(status_z)
        safe_entries = [(xy, p) for xy, p in entries if not is_sensitive_path(p, cwd)]
        skipped_count = len(entries) - len(safe_entries)
        detected = detector(cwd)
        runner_hint = f" · 可跑测 {detected[0]}" if detected else ""
        summary = (
            f"分支 {branch} · 工作区干净{runner_hint}"
            if not safe_entries
            else f"分支 {branch} · {len(safe_entries)} 个未提交文件{runner_hint}"
        )
        lines = [f"分支：{branch}"]
        if head_log.strip():
            lines.append(f"最近提交：{head_log.strip()}")
        if detected:
            lines.append(f"检测测试套件：{detected[0]}")
        if safe_entries:
            lines.append(f"未提交文件（共 {len(safe_entries)} 项）：")
            for xy, p in safe_entries[:24]:
                lines.append(f"  {xy} {p}")
            if len(safe_entries) > 24:
                lines.append(f"  …其余 {len(safe_entries) - 24} 个文件已折叠")
        else:
            lines.append("工作区状态：干净（无未提交修改）")
        if skipped_count > 0:
            lines.append(f"隐私保护：已隐藏 {skipped_count} 个敏感凭据文件")
        if stash_out.strip():
            lines.append("最近暂存栈：\n" + stash_out.strip())
        return {
            "state": "succeeded",
            "passed": True,
            "exit_code": 0,
            "runner_label": detected[0] if detected else "git status",
            "summary": summary[:320],
            "output": _scrub_workspace_output("\n".join(lines), cwd),
        }

    if action == "git_checkpoint":
        try:
            _, status_z, _ = _run_argv(_git("status", "--porcelain=v1", "-z", "-uall"), cwd, timeout=GIT_TIMEOUT_SECONDS)
            entries = _parse_porcelain_z(status_z)
            safe_paths = [p for _, p in entries if not is_sensitive_path(p, cwd)]
            skipped_sensitive = len(entries) - len(safe_paths)
            if not safe_paths:
                if skipped_sensitive > 0:
                    return {
                        "state": "blocked",
                        "passed": False,
                        "exit_code": None,
                        "runner_label": "git commit",
                        "summary": "仅检测到敏感凭据相关文件变更，已自动拦截提交",
                        "output": "",
                    }
                return {
                    "state": "succeeded",
                    "passed": True,
                    "exit_code": 0,
                    "runner_label": "git commit",
                    "summary": "当前工作区没有未提交变更，无需生成检查点",
                    "output": "",
                }
            # Stage only verified non-sensitive paths in bounded argv chunks.
            for offset in range(0, len(safe_paths), 40):
                chunk = safe_paths[offset:offset + 40]
                rc_add, out_add, _ = _run_argv(_git("add", "-A", "--", *chunk), cwd, timeout=GIT_TIMEOUT_SECONDS)
                if rc_add != 0:
                    return {
                        "state": "failed",
                        "passed": False,
                        "exit_code": rc_add,
                        "runner_label": "git add",
                        "summary": "暂存文件准备检查点失败",
                        "output": _scrub_workspace_output(out_add, cwd),
                    }
            rc_cached, _, _ = _run_argv(_git("diff", "--cached", "--quiet"), cwd, timeout=GIT_TIMEOUT_SECONDS)
            if rc_cached == 0:
                return {
                    "state": "succeeded",
                    "passed": True,
                    "exit_code": 0,
                    "runner_label": "git commit",
                    "summary": "当前没有可提交的代码差异",
                    "output": "",
                }
            _, u_name, _ = _run_argv(_git("config", "user.name"), cwd, timeout=GIT_TIMEOUT_SECONDS)
            _, u_mail, _ = _run_argv(_git("config", "user.email"), cwd, timeout=GIT_TIMEOUT_SECONDS)
            commit_cmd = _git()
            if not u_name.strip():
                commit_cmd.extend(["-c", "user.name=Monitor Checkpoint"])
            if not u_mail.strip():
                commit_cmd.extend(["-c", "user.email=checkpoint@monitor.local"])
            note = clean_label or "手机端安全检查点"
            commit_cmd.extend(["commit", "--no-gpg-sign", "--no-verify", "-m", f"checkpoint(monitor): {note}"])
            rc_c, out_c, _ = _run_argv(commit_cmd, cwd, timeout=GIT_TIMEOUT_SECONDS)
            if rc_c != 0:
                return {
                    "state": "failed",
                    "passed": False,
                    "exit_code": rc_c,
                    "runner_label": "git commit",
                    "summary": "生成本地 Git 检查点失败",
                    "output": _scrub_workspace_output(out_c, cwd),
                }
            _, sha_out, _ = _run_argv(_git("rev-parse", "--short", "HEAD"), cwd, timeout=GIT_TIMEOUT_SECONDS)
            _, stat_out, _ = _run_argv(_git("show", "--stat", "--oneline", "-1", "HEAD"), cwd, timeout=GIT_TIMEOUT_SECONDS)
            sha = sha_out.strip() or "HEAD"
            skip_note = f"（已自动跳过 {skipped_sensitive} 个敏感文件）" if skipped_sensitive > 0 else ""
            return {
                "state": "succeeded",
                "passed": True,
                "exit_code": 0,
                "runner_label": "git commit",
                "summary": f"已保存本地 Git 检查点 {sha} · {len(safe_paths)} 个文件{skip_note}",
                "output": _scrub_workspace_output(stat_out or out_c, cwd),
            }
        except (OSError, subprocess.TimeoutExpired):
            return {
                "state": "failed",
                "passed": False,
                "exit_code": -1,
                "runner_label": "git commit",
                "summary": "执行本地 Git 检查点超时或出错",
                "output": "",
            }

    # action == "git_stash"
    try:
        _, status_z, _ = _run_argv(_git("status", "--porcelain=v1", "-z", "-uall"), cwd, timeout=GIT_TIMEOUT_SECONDS)
        entries = _parse_porcelain_z(status_z)
        if not entries:
            return {
                "state": "succeeded",
                "passed": True,
                "exit_code": 0,
                "runner_label": "git stash",
                "summary": "当前工作区干净，无需暂存回退",
                "output": "",
            }
        safe_paths = [p for _, p in entries if not is_sensitive_path(p, cwd)]
        skipped_sensitive = len(entries) - len(safe_paths)
        if not safe_paths:
            return {
                "state": "blocked",
                "passed": False,
                "exit_code": None,
                "runner_label": "git stash",
                "summary": "仅检测到敏感凭据相关文件变更，为保护本地凭据已跳过暂存",
                "output": "",
            }
        if skipped_sensitive > 0 and len(safe_paths) > 80:
            return {
                "state": "blocked",
                "passed": False,
                "exit_code": None,
                "runner_label": "git stash",
                "summary": "工作区同时包含未忽略敏感文件与大量变更，请先将敏感文件加入 .gitignore 后再远程暂存",
                "output": "",
            }
        note = clean_label or "手机端安全暂存回退"
        stash_cmd = _git("stash", "push", "-u", "-m", f"monitor-mobile: {note}")
        if skipped_sensitive > 0:
            stash_cmd.extend(["--", *safe_paths])
        rc_s, out_s, _ = _run_argv(
            stash_cmd,
            cwd,
            timeout=GIT_TIMEOUT_SECONDS,
        )
        if rc_s != 0:
            return {
                "state": "failed",
                "passed": False,
                "exit_code": rc_s,
                "runner_label": "git stash",
                "summary": "执行 git stash 暂存回退失败",
                "output": _scrub_workspace_output(out_s, cwd),
            }
        _, top_stash, _ = _run_argv(_git("stash", "list", "-n", "1"), cwd, timeout=GIT_TIMEOUT_SECONDS)
        combined_out = (out_s.strip() + ("\n" + top_stash.strip() if top_stash.strip() else "")).strip()
        return {
            "state": "succeeded",
            "passed": True,
            "exit_code": 0,
            "runner_label": "git stash",
            "summary": f"已将 {len(entries)} 个未提交文件安全收起至 git stash（可在电脑端 git stash pop 恢复）",
            "output": _scrub_workspace_output(combined_out, cwd),
        }
    except (OSError, subprocess.TimeoutExpired):
        return {
            "state": "failed",
            "passed": False,
            "exit_code": -1,
            "runner_label": "git stash",
            "summary": "执行 git stash 超时或出错",
            "output": "",
        }


class WorkspaceActions:
    """Hub-side coordinator for mobile workspace verification and Git checkpoint actions."""

    def __init__(self, store, *, replies=None, local_enabled: bool = False, action_runner=None):
        self.store = store
        self.replies = replies
        self.local_enabled = local_enabled
        self.action_runner = action_runner or execute_workspace_action
        self.stopping = threading.Event()
        self._threads: set[threading.Thread] = set()
        self._threads_lock = threading.Lock()
        with store.lock, store.db:
            store.db.executescript("""
                CREATE TABLE IF NOT EXISTS workspace_actions (
                    id TEXT PRIMARY KEY,
                    reader_id TEXT NOT NULL,
                    device_id TEXT NOT NULL,
                    source_id TEXT NOT NULL,
                    task_id TEXT NOT NULL,
                    action TEXT NOT NULL,
                    label TEXT NOT NULL DEFAULT '',
                    state TEXT NOT NULL,
                    passed INTEGER NOT NULL DEFAULT 0,
                    exit_code INTEGER,
                    runner_label TEXT NOT NULL DEFAULT '',
                    summary TEXT NOT NULL DEFAULT '',
                    output TEXT NOT NULL DEFAULT '',
                    queued_at REAL NOT NULL,
                    finished_at REAL,
                    expires_at REAL NOT NULL
                );
                CREATE INDEX IF NOT EXISTS workspace_actions_pending ON workspace_actions(device_id, state);
                CREATE INDEX IF NOT EXISTS workspace_actions_task_reader ON workspace_actions(reader_id, task_id, queued_at DESC);
            """)
            store.db.execute(
                "UPDATE workspace_actions SET state='uncertain',summary='服务曾重启，请核对工作区状态后再操作',"
                "label='',finished_at=? WHERE state IN ('queued','dispatching','running')",
                (time.time(),),
            )

    def _public(self, row, *, include_output: bool) -> dict[str, Any]:
        return {
            "id": row["id"],
            "task_id": row["task_id"],
            "action": row["action"],
            "action_label": ACTION_LABELS.get(row["action"], row["action"]),
            "state": row["state"],
            "passed": bool(row["passed"]),
            "exit_code": row["exit_code"],
            "runner_label": row["runner_label"],
            "summary": row["summary"] or (
                "正在电脑端执行…" if row["state"] in ("queued", "dispatching", "running") else ""
            ),
            "output": row["output"] if include_output else "",
            "queued_at": iso(row["queued_at"]) if row["queued_at"] else None,
            "finished_at": iso(row["finished_at"]) if row["finished_at"] else None,
        }

    def _expire_stale(self, now: float, device_id: str | None = None) -> None:
        if device_id:
            self.store.db.execute(
                "UPDATE workspace_actions SET state='blocked',summary='等待电脑接收超时',label='',finished_at=? "
                "WHERE device_id=? AND state='queued' AND expires_at<?",
                (now, device_id, now),
            )
            self.store.db.execute(
                "UPDATE workspace_actions SET state='uncertain',summary='执行超时，请核对工作区状态',label='',finished_at=? "
                "WHERE device_id=? AND state IN ('dispatching','running') AND expires_at<?",
                (now, device_id, now),
            )
        else:
            self.store.db.execute(
                "UPDATE workspace_actions SET state='blocked',summary='等待电脑接收超时',label='',finished_at=? "
                "WHERE state='queued' AND expires_at<?",
                (now, now),
            )
            self.store.db.execute(
                "UPDATE workspace_actions SET state='uncertain',summary='执行超时，请核对工作区状态',label='',finished_at=? "
                "WHERE state IN ('dispatching','running') AND expires_at<?",
                (now, now),
            )

    def _prune_tombstones(self, now: float) -> None:
        self.store.db.execute(
            "DELETE FROM workspace_actions WHERE state NOT IN ('queued','dispatching','running') AND queued_at < ?",
            (now - 14 * 86400,),
        )
        total = self.store.db.execute("SELECT COUNT(*) FROM workspace_actions").fetchone()[0]
        if total >= 45000:
            self.store.db.execute(
                "DELETE FROM workspace_actions WHERE id IN ("
                "SELECT id FROM workspace_actions WHERE state NOT IN ('queued','dispatching','running') "
                "ORDER BY queued_at ASC LIMIT 5000)"
            )

    def reset_for_account_delete(self) -> None:
        with self.store.lock, self.store.db:
            self.store.db.execute("DELETE FROM workspace_actions")

    def _capability(self, task_id: str, *, mutating: bool = True):
        if self.replies is None:
            raise HTTPException(503, "操作通道尚未就绪")
        device_id, source_id, device_row, task = self.replies._task(task_id)
        if source_id.startswith(("codex:new_", "claude:new_", "antigravity:new_")):
            return device_id, source_id, device_row, task, "新建任务尚未创建完成"
        if device_row["archived"]:
            return device_id, source_id, device_row, task, "任务已归档，请先恢复后再操作"
        now = time.time()
        self._expire_stale(now, device_id)
        if now - device_row["last_seen"] >= ONLINE_SECONDS:
            return device_id, source_id, device_row, task, "所属电脑当前离线"
        if device_row["local"]:
            if not self.local_enabled:
                return device_id, source_id, device_row, task, "这台电脑尚未启用远程操作"
        else:
            _, stamp = self.replies._capabilities.get(device_id, ([], 0))
            if now - stamp >= ONLINE_SECONDS:
                return device_id, source_id, device_row, task, "电脑端远程连接通道尚未就绪"
        if self.store.db.execute(
            "SELECT 1 FROM workspace_actions WHERE device_id=? AND state IN ('queued','dispatching','running')",
            (device_id,),
        ).fetchone():
            return device_id, source_id, device_row, task, "当前电脑正在执行另一项检查或测试，请稍候"
        if mutating:
            if task.get("status") not in {"completed", "idle", "error"}:
                return device_id, source_id, device_row, task, "代理正在运行或等待确认，请待本轮停稳后再跑测或创建检查点"
            if self.store.db.execute(
                "SELECT 1 FROM task_replies WHERE device_id=? AND state IN ('queued','dispatching','running')",
                (device_id,),
            ).fetchone():
                return device_id, source_id, device_row, task, "当前电脑有回复正在执行，请稍候再操作"
        return device_id, source_id, device_row, task, ""

    def get(self, reader: dict, task_id: str, request_id: str | None = None) -> dict[str, Any]:
        sync_out = bool(self.store.preferences().get("sync_output"))
        if request_id:
            if not UUID_RE.fullmatch(request_id):
                raise HTTPException(422, "请求编号格式无效")
            row = self.store.db.execute(
                "SELECT * FROM workspace_actions WHERE id=? AND reader_id=? AND task_id=?",
                (request_id, reader["id"], task_id),
            ).fetchone()
            if not row:
                return {"found": False, "state": "not_found"}
            return {"found": True, **self._public(row, include_output=sync_out)}

        _, _, _, _, reason = self._capability(task_id, mutating=True)
        _, _, _, _, status_reason = self._capability(task_id, mutating=False)
        latest = self.store.db.execute(
            "SELECT * FROM workspace_actions WHERE reader_id=? AND task_id=? ORDER BY queued_at DESC LIMIT 1",
            (reader["id"], task_id),
        ).fetchone()
        return {
            "available": not reason,
            "status_available": not status_reason,
            "reason": reason or status_reason,
            "sync_output": sync_out,
            "latest": self._public(latest, include_output=sync_out) if latest else None,
        }

    def enqueue(self, reader: dict, data: WorkspaceActionInput) -> tuple[dict[str, Any], tuple[str, str, str, str] | None]:
        sync_out = bool(self.store.preferences().get("sync_output"))
        existing = self.store.db.execute("SELECT * FROM workspace_actions WHERE id=?", (data.request_id,)).fetchone()
        if existing:
            if existing["reader_id"] != reader["id"] or existing["task_id"] != data.task_id or existing["action"] != data.action:
                raise HTTPException(409, "操作编号已使用")
            return self._public(existing, include_output=sync_out), None

        mutating = data.action != "git_status"
        device_id, source_id, device_row, _, reason = self._capability(data.task_id, mutating=mutating)
        if reason:
            raise HTTPException(409, reason)
        now = time.time()
        self._prune_tombstones(now)
        if self.store.db.execute("SELECT COUNT(*) FROM workspace_actions").fetchone()[0] >= 50000:
            raise HTTPException(429, "操作记录较多，请稍后再试")

        is_local = bool(device_row["local"])
        initial_state = "running" if is_local else "queued"
        ttl = (TEST_TIMEOUT_SECONDS + 60) if is_local else ACTION_TTL_SECONDS
        self.store.db.execute(
            """INSERT INTO workspace_actions
               (id,reader_id,device_id,source_id,task_id,action,label,state,summary,queued_at,expires_at)
               VALUES (?,?,?,?,?,?,?,?,?,?,?)""",
            (
                data.request_id,
                reader["id"],
                device_id,
                source_id,
                data.task_id,
                data.action,
                data.label,
                initial_state,
                f"正在执行{ACTION_LABELS.get(data.action, '操作')}…",
                now,
                now + ttl,
            ),
        )
        row = self.store.db.execute("SELECT * FROM workspace_actions WHERE id=?", (data.request_id,)).fetchone()
        local_job = (data.request_id, source_id, data.action, data.label) if is_local else None
        return self._public(row, include_output=sync_out), local_job

    def spawn_local(self, job: tuple[str, str, str, str]) -> None:
        if self.stopping.is_set():
            return
        cmd_id, source_id, action, label = job

        def _worker():
            try:
                outcome = self.action_runner(source_id, action, label)
            except Exception:
                outcome = {
                    "state": "failed",
                    "passed": False,
                    "exit_code": -1,
                    "runner_label": "",
                    "summary": "执行工作区操作时发生异常",
                    "output": "",
                }
            try:
                self.complete(
                    cmd_id,
                    state=outcome.get("state", "failed"),
                    passed=bool(outcome.get("passed")),
                    exit_code=outcome.get("exit_code"),
                    runner_label=str(outcome.get("runner_label") or "")[:80],
                    summary=str(outcome.get("summary") or "")[:320],
                    output=str(outcome.get("output") or "")[:MAX_ACTION_OUTPUT_CHARS],
                )
            finally:
                with self._threads_lock:
                    self._threads.discard(threading.current_thread())

        t = threading.Thread(target=_worker, name="monitor-workspace-action", daemon=True)
        with self._threads_lock:
            self._threads.add(t)
        t.start()

    def claim_for_agent(self, device_id: str) -> dict[str, Any] | None:
        """Called under Store.lock + Store.db during /api/agent/replies/poll."""
        now = time.time()
        self._expire_stale(now, device_id)
        if self.store.db.execute(
            "SELECT 1 FROM workspace_actions WHERE device_id=? AND state IN ('dispatching','running')",
            (device_id,),
        ).fetchone():
            return None
        row = self.store.db.execute(
            "SELECT * FROM workspace_actions WHERE device_id=? AND state='queued' ORDER BY queued_at ASC LIMIT 1",
            (device_id,),
        ).fetchone()
        if not row:
            return None
        if not self.store.valid_full_reader(row["reader_id"]):
            self.store.db.execute(
                "UPDATE workspace_actions SET state='blocked',summary='连接授权已失效',label='',finished_at=? WHERE id=?",
                (now, row["id"]),
            )
            return None
        self.store.db.execute(
            "UPDATE workspace_actions SET state='running',label='',expires_at=? WHERE id=?",
            (now + TEST_TIMEOUT_SECONDS + 60, row["id"]),
        )
        return {
            "id": row["id"],
            "source_id": row["source_id"],
            "action": row["action"],
            "label": row["label"],
        }

    def complete(
        self,
        action_id: str,
        *,
        state: str,
        passed: bool = False,
        exit_code: int | None = None,
        runner_label: str = "",
        summary: str = "",
        output: str = "",
        device_id: str | None = None,
    ) -> dict[str, Any]:
        with self.store.lock, self.store.db:
            row = self.store.db.execute("SELECT * FROM workspace_actions WHERE id=?", (action_id,)).fetchone()
            if not row or (device_id and row["device_id"] != device_id):
                raise HTTPException(404, "操作记录不存在")
            if row["state"] not in ("queued", "dispatching", "running"):
                return self._public(row, include_output=True)
            if state == "running":
                self.store.db.execute(
                    "UPDATE workspace_actions SET state='running',summary=COALESCE(NULLIF(?,''),summary) WHERE id=?",
                    (summary[:320], action_id),
                )
            else:
                final_state = state if state in {"succeeded", "failed", "blocked", "uncertain"} else "uncertain"
                clean_out = redact_secrets(output, max_input_chars=MAX_ACTION_OUTPUT_CHARS * 2)[:MAX_ACTION_OUTPUT_CHARS]
                clean_sum = redact_secrets(summary, max_input_chars=600)[:320]
                self.store.db.execute(
                    """UPDATE workspace_actions
                       SET state=?,passed=?,exit_code=?,runner_label=?,summary=?,output=?,label='',finished_at=?
                       WHERE id=?""",
                    (
                        final_state,
                        1 if passed else 0,
                        exit_code,
                        runner_label[:80],
                        clean_sum,
                        clean_out,
                        time.time(),
                        action_id,
                    ),
                )
            updated = self.store.db.execute("SELECT * FROM workspace_actions WHERE id=?", (action_id,)).fetchone()
            pub = self._public(updated, include_output=True)
            tid = updated["task_id"]
        self.store.notify_event("action", task_id=tid)
        return pub

    def close(self) -> None:
        self.stopping.set()
        with self._threads_lock:
            active = list(self._threads)
        deadline = time.monotonic() + 3.0
        for t in active:
            if t is not threading.current_thread():
                t.join(timeout=max(0.0, deadline - time.monotonic()))


def install_workspace_action_routes(app, perform) -> None:
    service: WorkspaceActions = app.state.workspace_actions

    @app.get("/api/native/tasks/actions")
    def get_workspace_actions(request: Request, task_id: str, request_id: str | None = None):
        return perform(request, lambda reader: service.get(reader, task_id, request_id))

    @app.post("/api/native/tasks/actions")
    def run_workspace_action(data: WorkspaceActionInput, request: Request):
        public_row, local_job = perform(request, lambda reader: service.enqueue(reader, data), write=True)
        if local_job is not None:
            service.spawn_local(local_job)
        return public_row

    @app.post("/api/agent/actions/update")
    def update_agent_action(data: AgentActionUpdate, request: Request):
        return app.state.agent_operation(
            request,
            lambda device_id: service.complete(
                data.id,
                state=data.state,
                passed=data.passed,
                exit_code=data.exit_code,
                runner_label=data.runner_label,
                summary=data.summary,
                output=data.output,
                device_id=device_id,
            ),
        )
