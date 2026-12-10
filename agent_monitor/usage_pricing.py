"""Official API list-price estimation and cache-efficiency metrics for observed local token usage."""
from __future__ import annotations

from typing import Any


# Rates are USD per 1,000,000 tokens: (uncached_input, cache_read, cache_write, output).
# These public list rates estimate equivalent pay-as-you-go API value for subscription users.
_DEFAULT_TOOL_RATES: dict[str, tuple[float, float, float, float]] = {
    "claude": (3.00, 0.30, 3.75, 15.00),       # Claude Sonnet 4 / 4.5 / 4.6 list price
    "codex": (1.25, 0.125, 1.25, 10.00),       # GPT-5 / Codex list price
    "antigravity": (1.25, 0.125, 1.25, 10.00), # Gemini 2.5 / 3 Pro list price
}


def model_rates_per_million(tool: str, model: str | None) -> tuple[float, float, float, float]:
    """Return (uncached_input, cache_read, cache_write, output) USD per 1M tokens."""
    norm_tool = tool if tool in _DEFAULT_TOOL_RATES else "claude"
    if not isinstance(model, str) or not model.strip():
        return _DEFAULT_TOOL_RATES[norm_tool]
    m = model.strip().lower()
    if "/" in m:
        m = m.rsplit("/", 1)[-1]

    # 1. Claude model family (used in both Claude Code and Antigravity)
    if "claude" in m or any(k in m for k in ("opus", "sonnet", "haiku", "fable", "mythos")):
        if "opus" in m:
            if any(v in m for v in ("opus-4-5", "opus-4.5", "opus-4-6", "opus-4.6", "opus-4-7", "opus-4.7", "opus-5")):
                return (5.00, 0.50, 6.25, 25.00)
            return (15.00, 1.50, 18.75, 75.00)
        if "haiku" in m:
            if any(v in m for v in ("haiku-4-5", "haiku-4.5", "haiku-4-6", "haiku-4.6", "haiku-5")):
                return (1.00, 0.10, 1.25, 5.00)
            return (0.80, 0.08, 1.00, 4.00)
        return (3.00, 0.30, 3.75, 15.00)

    # 2. Gemini / Antigravity model family
    if "gemini" in m or norm_tool == "antigravity":
        if "lite" in m or "nano" in m:
            return (0.10, 0.01, 0.10, 0.40)
        if "flash" in m:
            return (0.30, 0.03, 0.30, 2.50)
        if any(k in m for k in ("pro", "ultra", "carbon", "neon", "hydrogen", "argon", "gemini")):
            return (1.25, 0.125, 1.25, 10.00)

    # 3. OpenAI / GPT / Codex / o-series model family
    if "nano" in m:
        return (0.05, 0.005, 0.05, 0.40)
    if "mini" in m:
        if m.startswith(("o1", "o3", "o4")):
            return (1.10, 0.275, 1.10, 4.40)
        return (0.25, 0.025, 0.25, 2.00)
    if m.startswith(("o1", "o3", "o4")):
        return (2.00, 0.50, 2.00, 8.00)
    if any(v in m for v in ("gpt-5.2", "gpt-5.3", "gpt-5.4", "gpt-5-pro")):
        return (1.75, 0.175, 1.75, 14.00)
    if "gpt-4o" in m or "gpt-4.1" in m:
        return (2.00, 0.50, 2.00, 8.00)
    if "gpt" in m or "codex" in m:
        return (1.25, 0.125, 1.25, 10.00)

    return _DEFAULT_TOOL_RATES[norm_tool]


def estimate_cost_usd(
    tool: str,
    model: str | None,
    *,
    uncached_input: int,
    cache_read: int,
    cache_write: int,
    output: int,
) -> tuple[float, float]:
    """Return (estimated_usd, uncached_equivalent_usd) for a non-negative token delta vector."""
    u_in = max(0, int(uncached_input))
    c_rd = max(0, int(cache_read))
    c_wr = max(0, int(cache_write))
    out = max(0, int(output))
    r_in, r_read, r_write, r_out = model_rates_per_million(tool, model)
    actual = (u_in * r_in + c_rd * r_read + c_wr * r_write + out * r_out) / 1_000_000.0
    without_cache = ((u_in + c_rd + c_wr) * r_in + out * r_out) / 1_000_000.0
    return actual, max(actual, without_cache)


def empty_bucket() -> dict[str, Any]:
    return {
        "total_tokens": 0,
        "uncached_input_tokens": 0,
        "cached_input_tokens": 0,
        "cache_write_tokens": 0,
        "total_input_tokens": 0,
        "output_tokens": 0,
        "estimated_usd": 0.0,
        "uncached_usd": 0.0,
        "cache_saved_usd": 0.0,
        "cache_hit_percent": None,
    }


def accumulate_bucket(
    bucket: dict[str, Any],
    *,
    total_tokens: int,
    uncached_input: int,
    cache_read: int,
    cache_write: int,
    output: int,
    actual_usd: float,
    uncached_usd: float,
) -> None:
    u_in = max(0, int(uncached_input))
    c_rd = max(0, int(cache_read))
    c_wr = max(0, int(cache_write))
    out = max(0, int(output))
    tot = max(0, int(total_tokens))
    bucket["total_tokens"] += tot
    bucket["uncached_input_tokens"] += u_in
    bucket["cached_input_tokens"] += c_rd
    bucket["cache_write_tokens"] += c_wr
    bucket["total_input_tokens"] += u_in + c_rd + c_wr
    bucket["output_tokens"] += out
    bucket["estimated_usd"] += actual_usd
    bucket["uncached_usd"] += uncached_usd


def finalize_bucket(bucket: dict[str, Any]) -> dict[str, Any]:
    total_in = int(bucket["total_input_tokens"])
    cached_in = int(bucket["cached_input_tokens"])
    est = round(max(0.0, float(bucket["estimated_usd"])), 4)
    uncached = round(max(est, float(bucket["uncached_usd"])), 4)
    saved = round(max(0.0, uncached - est), 4)
    hit_pct = round(min(100.0, max(0.0, cached_in * 100.0 / total_in)), 1) if total_in > 0 else None
    return {
        "total_tokens": int(bucket["total_tokens"]),
        "uncached_input_tokens": int(bucket["uncached_input_tokens"]),
        "cached_input_tokens": cached_in,
        "cache_write_tokens": int(bucket["cache_write_tokens"]),
        "total_input_tokens": total_in,
        "output_tokens": int(bucket["output_tokens"]),
        "cache_hit_percent": hit_pct,
        "estimated_usd": est,
        "uncached_usd": uncached,
        "cache_saved_usd": saved,
    }
