"""Bounded usage work, separate from the five-second task status collector."""
from __future__ import annotations

import asyncio
import copy
import json
import logging
import os
import re
import stat
import threading
import time
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timezone
from pathlib import Path

from .antigravity_quota import read_antigravity_quota
from .usage_claude_cli import MAX_LIMITS, ClaudeCliQuotaReader, supported_version
from .usage_ledger import SHANGHAI, UsageLedger, read_claude_quota_file
from .usage_statusline import atomic_write, decode, safe_path


_TOOL_DISPLAY_NAMES = {
    "codex": "Codex",
    "claude": "Claude Code",
    "antigravity": "Antigravity",
}
_TOOL_ORDER = ("codex", "claude", "antigravity")


def _clean_project_label(raw: object) -> str:
    if not isinstance(raw, str):
        return ""
    cleaned = "".join(ch for ch in raw.strip() if ord(ch) >= 32 and ch not in "\x7f\u202d\u202e")
    if not cleaned:
        return ""
    norm = cleaned.replace("\\", "/").rstrip("/")
    leaf = norm.rsplit("/", 1)[-1].strip() if "/" in norm else norm
    if not leaf or leaf in {".", ".."} or re.fullmatch(r"[A-Za-z]:", leaf):
        return ""
    return leaf[:64]


def build_project_attribution(snapshot: dict, window_totals: dict) -> dict:
    """Join numeric 7-day session totals with sanitized project names from active Store snapshot."""
    sessions_map: dict[tuple[str, str], dict[str, int]] = window_totals.get("sessions", {})
    total_week = int(window_totals.get("total_window_tokens") or 0)
    total_today = int(window_totals.get("total_today_tokens") or 0)
    base = {
        "window_days": int(window_totals.get("window_days") or 7),
        "start_day": window_totals.get("start_day", ""),
        "end_day": window_totals.get("end_day", ""),
        "total_week_tokens": total_week,
        "total_today_tokens": total_today,
        "attributed_week_tokens": 0,
        "projects": [],
    }
    if not sessions_map or not isinstance(snapshot, dict):
        return base

    device_projects: dict[tuple[str, str], str] = {}
    for dev in snapshot.get("devices", []):
        if not isinstance(dev, dict) or not isinstance(dev.get("id"), str):
            continue
        dev_id = dev["id"]
        for proj in dev.get("projects") or []:
            if isinstance(proj, dict) and isinstance(proj.get("id"), str):
                label = _clean_project_label(proj.get("name", ""))
                if label:
                    device_projects[(dev_id, proj["id"])] = label

    seen_session_keys: set[tuple[str, str]] = set()
    by_project: dict[str, dict] = {}
    for task in snapshot.get("tasks", []):
        if not isinstance(task, dict):
            continue
        tool = task.get("tool", "")
        if tool not in {"codex", "claude", "antigravity"}:
            continue
        dev_id = task.get("device_id", "")
        source_id = task.get("source_id") or (
            task["id"][len(dev_id) + 1:] if isinstance(task.get("id"), str) and task["id"].startswith(dev_id + ":") else ""
        )
        if not source_id:
            continue
        try:
            skey = UsageLedger.session_key_for(tool, source_id)
        except ValueError:
            continue
        pair = (tool, skey)
        if pair in seen_session_keys:
            continue
        proj_label = _clean_project_label(task.get("project", ""))
        if not proj_label and isinstance(task.get("project_id"), str):
            proj_label = device_projects.get((dev_id, task["project_id"]), "")
        if not proj_label:
            continue
        seen_session_keys.add(pair)
        totals = sessions_map.get(pair)
        if not totals:
            continue
        w_tok = int(totals.get("window_tokens") or 0)
        t_tok = int(totals.get("today_tokens") or 0)
        if w_tok <= 0 and t_tok <= 0:
            continue
        w_usd = float(totals.get("window_usd") or 0.0)
        t_usd = float(totals.get("today_usd") or 0.0)
        w_cached_in = int(totals.get("window_cached_input_tokens") or 0)
        w_total_in = int(totals.get("window_total_input_tokens") or 0)
        key_lower = proj_label.lower()
        bucket = by_project.get(key_lower)
        if bucket is None:
            bucket = {
                "project": proj_label,
                "week_tokens": 0,
                "today_tokens": 0,
                "week_usd": 0.0,
                "today_usd": 0.0,
                "week_cached_in": 0,
                "week_total_in": 0,
                "task_count": 0,
                "tools": {},
            }
            by_project[key_lower] = bucket
        bucket["week_tokens"] += w_tok
        bucket["today_tokens"] += t_tok
        bucket["week_usd"] += w_usd
        bucket["today_usd"] += t_usd
        bucket["week_cached_in"] += w_cached_in
        bucket["week_total_in"] += w_total_in
        bucket["task_count"] += 1
        tool_entry = bucket["tools"].setdefault(tool, {"week_tokens": 0, "today_tokens": 0, "week_usd": 0.0})
        tool_entry["week_tokens"] += w_tok
        tool_entry["today_tokens"] += t_tok
        tool_entry["week_usd"] += w_usd

    if not by_project:
        return base

    ranked = sorted(
        by_project.values(),
        key=lambda item: (-item["week_tokens"], -item["today_tokens"], item["project"].lower()),
    )
    attributed_week = sum(item["week_tokens"] for item in ranked)
    denom = max(total_week, attributed_week, 1)
    projects_out = []
    for item in ranked[:12]:
        by_tool = [
            {
                "tool": t,
                "week_tokens": item["tools"][t]["week_tokens"],
                "today_tokens": item["tools"][t]["today_tokens"],
                "week_usd": round(item["tools"][t]["week_usd"], 4),
            }
            for t in _TOOL_ORDER
            if t in item["tools"] and item["tools"][t]["week_tokens"] > 0
        ]
        by_tool.sort(key=lambda x: (-x["week_tokens"], _TOOL_ORDER.index(x["tool"])))
        share = round(min(100.0, max(0.0, item["week_tokens"] * 100.0 / denom)), 1)
        hit_pct = (
            round(min(100.0, max(0.0, item["week_cached_in"] * 100.0 / item["week_total_in"])), 1)
            if item["week_total_in"] > 0
            else None
        )
        projects_out.append({
            "project": item["project"],
            "week_tokens": item["week_tokens"],
            "today_tokens": item["today_tokens"],
            "week_usd": round(item["week_usd"], 4),
            "today_usd": round(item["today_usd"], 4),
            "cache_hit_percent": hit_pct,
            "share_percent": share,
            "task_count": item["task_count"],
            "by_tool": by_tool,
        })

    base["attributed_week_tokens"] = attributed_week
    base["projects"] = projects_out
    return base


def compute_tool_advisor(
    usage_summary: dict | None,
    device_id: str,
    supported_tools: list[str] | tuple[str, ...],
    *,
    project_tools: list[str] | tuple[str, ...] = (),
    exclude_tool: str = "",
    now_ts: float | None = None,
) -> dict:
    """Evaluate real-time quota headroom and pace for each supported tool on a device."""
    now = time.time() if now_ts is None else float(now_ts)
    ordered_tools = [t for t in _TOOL_ORDER if t in set(supported_tools or ())]
    if not ordered_tools:
        return {"recommended_tool": "", "advisor_summary": "", "tools": []}

    providers_by_tool: dict[str, dict] = {}
    if isinstance(usage_summary, dict):
        for p in usage_summary.get("providers") or []:
            if isinstance(p, dict) and isinstance(p.get("tool"), str):
                providers_by_tool[p["tool"]] = p

    proj_set = set(project_tools or ())
    evaluations: list[dict] = []
    scores: dict[str, float] = {}

    for idx, tool in enumerate(ordered_tools):
        prov = providers_by_tool.get(tool)
        quotas = prov.get("quotas") if isinstance(prov, dict) and isinstance(prov.get("quotas"), list) else []
        tightest = None
        tightest_overpace = False
        for q in quotas:
            if not isinstance(q, dict):
                continue
            src = str(q.get("source_device_id") or "")
            if src != device_id:
                continue
            if q.get("stale") is True or q.get("availability") == "expired":
                continue
            resets_at = q.get("resets_at")
            if isinstance(resets_at, (int, float)) and not isinstance(resets_at, bool) and resets_at <= now:
                continue
            rem = q.get("remaining_percent")
            used = q.get("used_percent")
            if not isinstance(rem, (int, float)) or isinstance(rem, bool):
                if isinstance(used, (int, float)) and not isinstance(used, bool):
                    rem = max(0, min(100, 100 - used))
                else:
                    continue
            rem_int = int(round(max(0.0, min(100.0, float(rem)))))
            used_num = float(used) if isinstance(used, (int, float)) and not isinstance(used, bool) else float(100 - rem_int)
            win_mins = q.get("window_minutes")
            overpace = rem_int <= 15
            if (
                not overpace
                and isinstance(win_mins, int)
                and win_mins > 0
                and isinstance(resets_at, (int, float))
                and not isinstance(resets_at, bool)
            ):
                win_sec = win_mins * 60.0
                left_sec = max(0.0, float(resets_at) - now)
                if left_sec <= win_sec:
                    elapsed_pct = max(0.0, min(100.0, 100.0 * (1.0 - left_sec / win_sec)))
                    if used_num >= 50.0 and (used_num - elapsed_pct) >= 18.0:
                        overpace = True
            rank_key = (0 if rem_int <= 2 else 1 if overpace else 2, rem_int)
            if tightest is None or rank_key < tightest[0]:
                tightest = (rank_key, rem_int, q.get("label") or "", overpace)
                tightest_overpace = overpace

        if tightest is None:
            state = "unobserved"
            rem_val = None
            badge = "就绪"
            score = 240.0
            window_label = ""
        else:
            _, rem_val, window_label, _ = tightest
            if rem_val <= 2:
                state = "exhausted"
                badge = "额度耗尽"
                score = 0.0
            elif tightest_overpace:
                state = "overpace"
                badge = f"超速 · 余 {rem_val}%"
                score = 100.0 + rem_val
            else:
                state = "healthy"
                badge = f"余 {rem_val}%"
                score = 300.0 + rem_val

        if tool in proj_set:
            score += 4.0
        score -= idx * 0.1
        scores[tool] = score
        evaluations.append({
            "tool": tool,
            "state": state,
            "remaining_percent": rem_val,
            "window_label": window_label,
            "badge": badge,
        })

    candidates = [e for e in evaluations if e["tool"] != exclude_tool]
    if not candidates:
        candidates = list(evaluations)

    best = max(candidates, key=lambda e: scores[e["tool"]])
    rec_tool = best["tool"]
    rec_name = _TOOL_DISPLAY_NAMES.get(rec_tool, rec_tool)

    warned = [
        e for e in evaluations
        if e["state"] in {"exhausted", "overpace"} and e["tool"] != rec_tool
    ]
    if best["state"] == "healthy":
        win_prefix = f"{best['window_label']}" if best["window_label"] else "额度"
        if warned:
            w0 = warned[0]
            w_name = _TOOL_DISPLAY_NAMES.get(w0["tool"], w0["tool"])
            w_reason = "额度已耗尽" if w0["state"] == "exhausted" else f"消耗超速（余 {w0['remaining_percent']}%）"
            summary = f"{w_name} {w_reason}，推荐优先调度 {rec_name}（{win_prefix}余 {best['remaining_percent']}%）"
        else:
            summary = f"推荐 {rec_name}（{win_prefix}余 {best['remaining_percent']}% · 配速充裕）"
    elif best["state"] == "unobserved":
        if warned:
            w0 = warned[0]
            w_name = _TOOL_DISPLAY_NAMES.get(w0["tool"], w0["tool"])
            w_reason = "额度已耗尽" if w0["state"] == "exhausted" else f"消耗超速（余 {w0['remaining_percent']}%）"
            summary = f"{w_name} {w_reason}，建议改用 {rec_name}"
        else:
            summary = f"推荐 {rec_name}（当前电脑在线就绪）"
    elif best["state"] == "overpace":
        summary = f"可用工具额度偏紧，{rec_name} 当前余 {best['remaining_percent']}%"
    else:
        summary = "当前电脑各工具额度均已接近上限，建议等待窗口重置"

    return {
        "recommended_tool": rec_tool,
        "advisor_summary": summary,
        "tools": evaluations,
    }


_CLAUDE_QUOTA_STATUSES = frozenset({
    "ok", "disabled", "busy", "throttled", "invalid_pin", "unsafe_executable",
    "executable_unavailable", "pin_mismatch", "version_mismatch", "timeout",
    "launch_failed", "containment_failed", "output_limit", "read_failed", "runner_failed",
    "invalid_runner_result", "auth_unavailable", "not_logged_in", "api_key_only",
    "unsupported_provider", "unsupported_account", "official_command_failed",
    "local_execution_unverified", "no_usage_report", "ambiguous_reports", "invalid_output",
    "invalid_observation_time", "no_live_limits", "invalid_report", "ambiguous_windows",
    "no_numeric_windows", "reader_failed", "ingest_failed", "refresh_failed",
})
_CLAUDE_QUOTA_PHASES = frozenset({"pin", "version", "auth", "usage", "complete"})


def _save_claude_pin(state_dir, path: Path, version: str, digest: str) -> None:
    pin_path = Path(state_dir) / "claude-quota-cli.json"
    payload = {
        "version": version,
        "executable": str(path).replace("\\", "/"),
        "expected_sha256": digest,
        "enabled": True,
    }
    atomic_write(pin_path, json.dumps(payload, allow_nan=False, separators=(",", ":")).encode("utf-8"))
    logging.getLogger("agent_monitor").info(
        "Claude quota reader followed managed Claude Code update to %s", version
    )


def _claude_quota_reader(state_dir, enabled):
    """Only this dedicated, explicit local config can opt in to the pinned CLI."""
    if enabled is not True:
        return None
    path = Path(state_dir) / "claude-quota-cli.json"
    try:
        if not safe_path(path):
            return None
        info = path.stat()
        if not stat.S_ISREG(info.st_mode) or info.st_size > 4096:
            return None
        descriptor = os.open(path, os.O_RDONLY | getattr(os, "O_BINARY", 0) | getattr(os, "O_NOFOLLOW", 0))
        with os.fdopen(descriptor, "rb") as handle:
            opened = os.fstat(handle.fileno())
            if (opened.st_dev, opened.st_ino) != (info.st_dev, info.st_ino) or not safe_path(path):
                return None
            raw = handle.read(4097)
        if len(raw) > 4096:
            return None
        data = decode(raw)
        allowed_keys = {"enabled", "executable", "expected_sha256"}
        has_version = isinstance(data, dict) and "version" in data
        if has_version:
            allowed_keys = allowed_keys | {"version"}
        if not isinstance(data, dict) or set(data) != allowed_keys or data["enabled"] is not True:
            return None
        executable, expected = data["executable"], data["expected_sha256"]
        if (not isinstance(executable, str) or not executable or len(executable) > 2048
                or any(ord(char) < 32 for char in executable) or not Path(executable).is_absolute()
                or not isinstance(expected, str) or not re.fullmatch(r"[0-9a-fA-F]{64}", expected)):
            return None
        repin = lambda p, v, d: _save_claude_pin(state_dir, p, v, d)
        if has_version:
            ver = data["version"]
            if not supported_version(ver):
                return None
            return ClaudeCliQuotaReader(
                Path(executable), expected.lower(), enabled=True, version=ver,
                auto_follow=True, on_repin=repin,
            )
        return ClaudeCliQuotaReader(
            Path(executable), expected.lower(), enabled=True,
            auto_follow=True, on_repin=repin,
        )
    except (OSError, ValueError, TypeError, UnicodeError, RecursionError):
        return None  # No inferred path, credentials, fallback executable or raw diagnostics.


class UsageService:
    def __init__(self, state_dir, store, enabled):
        self.ledger = UsageLedger(Path(state_dir) / "usage.sqlite3")
        self.store, self.enabled = store, enabled
        self.lock = threading.Lock()
        self._refresh_revision = 0
        # No ledger aggregation or task reads before the server can listen.
        # Incomplete history must not replace a client's previous full chart.
        self.cached = {"day": datetime.now(SHANGHAI).date().isoformat(), "timezone": "Asia/Shanghai",
                       "coverage": "unavailable", "providers": [], "scan": {}, "source": "local_logs",
                       "semantics": "observed_tokens_including_cache", "loading": True,
                       "history_included": False}
        self.tasks = {}
        self._project_attribution = {
            "window_days": 7,
            "start_day": "",
            "end_day": "",
            "total_week_tokens": 0,
            "total_today_tokens": 0,
            "attributed_week_tokens": 0,
            "projects": [],
        }
        self._token_analytics = {}
        # Public check metadata is independent of both numeric observations and
        # the private diagnostic file. Bind it only to a published local source.
        self._quota_source = None
        self._quota_source_identity = None
        self._quota_source_seen = False
        self._quota_source_generation = 0
        self._claude_check = None
        self.claude_quota_reader = _claude_quota_reader(state_dir, enabled)
        self._claude_status_path = Path(state_dir) / "claude-quota-status.json"
        # A potentially slow CLI never occupies the collector/API's executor.
        self._claude_executor = (ThreadPoolExecutor(max_workers=1, thread_name_prefix="monitor-claude-quota")
                                 if self.claude_quota_reader is not None else None)

    def refresh(self):
        # Compute without holding the cache lock. Some callers already hold
        # Store.lock (for example source removal), so a second long-lived
        # refresh mutex around Store.snapshot would invert those locks.
        with self.lock:
            self._refresh_revision += 1
            revision = self._refresh_revision
        snapshot = self.store.snapshot()
        names = {d["id"]: d["name"] for d in snapshot["devices"]}
        local_device = next((d for d in snapshot["devices"] if d.get("local")), None)
        local = local_device["id"] if local_device else "local"
        check_source = ({"source_device_id": local_device["id"], "source_name": local_device["name"]}
                        if local_device else None)
        with self.lock:
            if revision == self._refresh_revision:
                identity = local_device["id"] if local_device else None
                if self._quota_source_seen and identity != self._quota_source_identity:
                    self._quota_source_generation += 1
                    self._claude_check = None
                    # Source revocation must also take effect if the following
                    # aggregation fails; an earlier refresh cannot restore it.
                    self._quota_source = None
                self._quota_source_identity = identity
                self._quota_source_seen = self._quota_source_seen or local_device is not None
        summary = self.ledger.summary(device_ids=[*names, "local"])
        window_totals = self.ledger.session_window_totals(days=7, device_ids=[*names, "local"])
        token_analytics = window_totals.get("token_analytics") or {}
        project_attribution = build_project_attribution(snapshot, window_totals)
        for provider in summary.get("providers", []):
            for quota in provider.get("quotas", []):
                source = quota.get("source_device_id")
                if not source or source == "local":
                    quota["source_device_id"] = local
                    source = local
                quota["source_name"] = names.get(source, "电脑")
        tasks = {}
        for task in snapshot["tasks"]:
            source_id = task.get("source_id") or task["id"][len(task["device_id"]) + 1:]
            tasks[task["id"]] = self.ledger.task_usage(task["tool"], source_id,
                device_id="local" if task["device_id"] == local else task["device_id"])
        with self.lock:
            # A later refresh, including one that failed, invalidates earlier
            # in-flight builds. Never reintroduce a removed source or replace
            # a newer cache with a late result from another worker.
            if revision == self._refresh_revision:
                summary.update(loading=False, history_included=True)
                self.cached, self.tasks = summary, tasks
                self._project_attribution = project_attribution
                self._token_analytics = token_analytics
                self._quota_source = check_source

    def _refresh_safely(self):
        try:
            self.refresh()
        except Exception as exc:
            logging.getLogger("agent_monitor").warning("Usage refresh unavailable (%s)", type(exc).__name__)

    def collect(self):
        try:
            if self.enabled:
                self.ledger.scan(budget_bytes=8 * 1024 * 1024)
                quota = read_claude_quota_file()
                if quota is not None:
                    self.ledger.ingest_claude_quota(quota)
                ag_quota = read_antigravity_quota()
                if ag_quota is not None:
                    self.ledger.ingest_antigravity_quota(ag_quota)
        except Exception as exc:
            logging.getLogger("agent_monitor").warning("Usage collection unavailable (%s)", type(exc).__name__)
        # A failed log scan must not hide an existing persisted ledger.
        self._refresh_safely()

    async def run(self):
        initial = True
        while True:
            # Publish persisted statistics before spending time on the first
            # history scan. Both phases run off the event loop.
            operation = self._refresh_safely if initial else self.collect
            worker = asyncio.get_running_loop().run_in_executor(None, operation)
            cancelled = False
            while True:
                try:
                    await asyncio.shield(worker)
                except asyncio.CancelledError:
                    cancelled = True
                    if worker.cancelled():
                        raise
                    continue
                break
            if cancelled:
                raise asyncio.CancelledError
            if initial:
                initial = False
            else:
                await asyncio.sleep(30)

    def _record_claude_status(self, status, retry, accepted, completed_at=None):
        if not self.enabled or self.claude_quota_reader is None:
            return
        try:
            phase = getattr(self.claude_quota_reader, "last_phase", None)
            value = {"status": status if isinstance(status, str) and status in _CLAUDE_QUOTA_STATUSES else "reader_failed",
                     "phase": phase if isinstance(phase, str) and phase in _CLAUDE_QUOTA_PHASES else "unknown",
                     "completed_at": completed_at or datetime.now(timezone.utc).isoformat(timespec="milliseconds").replace("+00:00", "Z"),
                     "retry_after_seconds": min(3600, max(300, retry)) if type(retry) is int else 300,
                     "accepted": accepted if type(accepted) is int and 0 <= accepted <= MAX_LIMITS else 0}
            atomic_write(self._claude_status_path, json.dumps(value, allow_nan=False, separators=(",", ":")).encode("ascii"))
        except Exception:
            # Local diagnostics are best effort, never part of quota ingestion.
            pass

    def _collect_claude_quota(self):
        if not self.enabled or self.claude_quota_reader is None:
            return 300
        with self.lock:
            source_generation = self._quota_source_generation
        stage, accepted_count, completed_at = "reader_failed", 0, None
        try:
            result = self.claude_quota_reader.poll()
            completed_at = datetime.now(timezone.utc).isoformat(timespec="milliseconds").replace("+00:00", "Z")
            delay = result.retry_after_seconds
            delay = min(3600, max(300, delay)) if type(delay) is int else 300
            successful_empty = (result.status == "no_numeric_windows" and isinstance(result.snapshot, dict)
                                and result.snapshot.get("snapshot_complete") is True
                                and result.snapshot.get("quota_windows") == [])
            if (result.status == "ok" or successful_empty) and isinstance(result.snapshot, dict):
                stage = "ingest_failed"
                accepted = self.ledger.ingest_claude_quota(result.snapshot)
                accepted_count = accepted.get("accepted", 0)
            # Record before summary rebuilding, so a slow refresh cannot hide
            # whether the bounded CLI attempt completed and stored readings.
            self._record_claude_check(result.status, delay, accepted_count, completed_at, source_generation)
            self._record_claude_status(result.status, delay, accepted_count, completed_at)
            stage = "refresh_failed"
            if accepted_count > 0 or successful_empty:
                self.refresh()
            return delay
        except Exception as exc:
            self._record_claude_check(stage, 300, accepted_count, completed_at, source_generation)
            self._record_claude_status(stage, 300, accepted_count, completed_at)
            # Never log CLI output, local paths or provider authentication data.
            logging.getLogger("agent_monitor").warning("Claude quota collection unavailable (%s)", type(exc).__name__)
            return 300

    def _record_claude_check(self, status, retry, accepted, completed_at, source_generation):
        # A skipped poll is not a new attempt. Never promote raw diagnostics to
        # the API, including unrecognized strings or malformed result types.
        if isinstance(status, str) and status in {"busy", "throttled", "disabled"}:
            return
        state = "unavailable"
        if isinstance(status, str):
            if status == "ok" and type(accepted) is int and 0 < accepted <= MAX_LIMITS:
                state = "updated"
            elif status in {"no_live_limits", "no_numeric_windows"}:
                state = "no_live_data"
            elif status in {"not_logged_in", "api_key_only"}:
                state = "sign_in_required"
            elif status in {"invalid_pin", "pin_mismatch", "version_mismatch", "executable_unavailable"}:
                state = "update_required"
        value = {"state": state,
                 "last_attempt_at": completed_at or datetime.now(timezone.utc).isoformat(timespec="milliseconds").replace("+00:00", "Z"),
                 "retry_after_seconds": min(3600, max(300, retry)) if type(retry) is int else 300}
        with self.lock:
            if source_generation == self._quota_source_generation:
                self._claude_check = value

    async def run_claude_quota(self):
        while self.enabled and self.claude_quota_reader is not None:
            worker = asyncio.get_running_loop().run_in_executor(self._claude_executor, self._collect_claude_quota)
            cancelled = False
            while True:
                try:
                    delay = await asyncio.shield(worker)
                except asyncio.CancelledError:
                    # Cancelling the coroutine cannot stop its polling thread.
                    # Drain the reader's bounded attempt before ledger shutdown.
                    cancelled = True
                    if worker.cancelled():
                        raise
                    continue
                break
            if cancelled:
                raise asyncio.CancelledError
            await asyncio.sleep(delay)

    def summary(self):
        with self.lock:
            return copy.deepcopy(self.cached)

    def detail_summary(self):
        """Full-authority usage screen only; no private diagnostic-file reads."""
        with self.lock:
            result = copy.deepcopy(self.cached)
            if self._project_attribution.get("projects"):
                result["project_attribution"] = copy.deepcopy(self._project_attribution)
            if self._token_analytics.get("by_tool"):
                result["token_analytics"] = copy.deepcopy(self._token_analytics)
            result["quota_checks"] = []
            if self.enabled and self.claude_quota_reader is not None and self._quota_source is not None:
                check = self._claude_check or {"state": "waiting", "last_attempt_at": None,
                                                "retry_after_seconds": 300}
                result["quota_checks"].append({"tool": "claude", **self._quota_source, **check})
            return result

    def enrich(self, snapshot):
        with self.lock:
            # History belongs to the dedicated usage screen. Keep frequent
            # workspace/live snapshots small, including for older clients.
            compact = {key: value for key, value in self.cached.items() if key != "providers"}
            compact["providers"] = [{key: value for key, value in provider.items() if key != "history"}
                                    for provider in self.cached.get("providers", [])]
            compact["history_included"] = False
            snapshot["usage"] = copy.deepcopy(compact)
            for task in snapshot.get("tasks", []):
                if task["id"] in self.tasks:
                    task["usage"] = copy.deepcopy(self.tasks[task["id"]])
        return snapshot

    def clear_all(self) -> None:
        self.ledger.clear_all()
        with self.lock:
            self._claude_check = None
        self.refresh()

    def close(self):
        if self._claude_executor is not None:
            self._claude_executor.shutdown(wait=True)
        self.ledger.close()
