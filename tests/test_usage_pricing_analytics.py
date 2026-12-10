"""Unit tests for official API list-price estimation and cache hit rate analytics."""
from __future__ import annotations

import json
import tempfile
import unittest
from datetime import datetime, timezone
from pathlib import Path

from agent_monitor.usage_ledger import UsageLedger
from agent_monitor.usage_pricing import estimate_cost_usd, model_rates_per_million
from agent_monitor.usage_service import build_project_attribution


class UsagePricingAnalyticsTests(unittest.TestCase):
    def test_model_rates_and_cache_savings(self):
        # Claude Sonnet 4.5: $3.00 in, $0.30 cache read, $3.75 cache write, $15.00 out
        r_in, r_read, r_write, r_out = model_rates_per_million("claude", "claude-sonnet-4-5-20250929")
        self.assertEqual((r_in, r_read, r_write, r_out), (3.00, 0.30, 3.75, 15.00))

        actual, without_cache = estimate_cost_usd(
            "claude",
            "claude-sonnet-4-5-20250929",
            uncached_input=100_000,
            cache_read=900_000,
            cache_write=0,
            output=50_000,
        )
        # actual = 0.1 * 3.0 + 0.9 * 0.3 + 0.05 * 15.0 = 0.30 + 0.27 + 0.75 = $1.32
        # without_cache = 1.0 * 3.0 + 0.05 * 15.0 = $3.75 (saved $2.43!)
        self.assertAlmostEqual(actual, 1.32, places=4)
        self.assertAlmostEqual(without_cache, 3.75, places=4)

        # Claude Opus 4.6 vs Opus 4
        self.assertEqual(model_rates_per_million("claude", "claude-opus-4-6"), (5.00, 0.50, 6.25, 25.00))
        self.assertEqual(model_rates_per_million("claude", "claude-opus-4-20250514"), (15.00, 1.50, 18.75, 75.00))

        # Gemini Flash vs Pro
        self.assertEqual(model_rates_per_million("antigravity", "gemini-2.5-flash"), (0.30, 0.03, 0.30, 2.50))
        self.assertEqual(model_rates_per_million("antigravity", "gemini-3-pro"), (1.25, 0.125, 1.25, 10.00))

    def test_ledger_token_analytics_claude_and_codex_deltas(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            claude_dir = root / ".claude" / "projects" / "demo"
            claude_dir.mkdir(parents=True)
            now = datetime(2026, 12, 9, 10, 0, tzinfo=timezone.utc)

            # Claude response: 100k uncached input, 900k cache read (90.0% hit rate), 20k output
            claude_log = claude_dir / "sess-1.jsonl"
            claude_log.write_text(
                json.dumps({
                    "type": "assistant",
                    "sessionId": "claude-sess-1",
                    "timestamp": "2026-12-09T09:00:00Z",
                    "message": {
                        "id": "msg_001",
                        "model": "claude-sonnet-4-5-20250929",
                        "stop_reason": "end_turn",
                        "usage": {
                            "input_tokens": 100_000,
                            "cache_read_input_tokens": 900_000,
                            "cache_creation_input_tokens": 0,
                            "output_tokens": 20_000,
                        },
                    },
                }) + "\n",
                encoding="utf-8",
            )

            # Codex cumulative session log: step 1 (200k input w/ 150k cached, 10k out), step 2 (400k input w/ 350k cached, 30k out)
            codex_dir = root / ".codex" / "sessions" / "2026" / "12" / "09"
            codex_dir.mkdir(parents=True)
            codex_log = codex_dir / "rollout-2026-12-09T09-00-00-019b0000-0000-7000-8000-000000000001.jsonl"
            codex_sid = "019b0000-0000-7000-8000-000000000001"
            codex_lines = [
                {
                    "timestamp": "2026-12-09T08:00:00Z",
                    "type": "session_meta",
                    "payload": {"id": codex_sid, "timestamp": "2026-12-09T08:00:00Z"},
                },
                {
                    "timestamp": "2026-12-09T08:05:00Z",
                    "type": "turn_context",
                    "payload": {"model": "gpt-5"},
                },
                {
                    "timestamp": "2026-12-09T08:06:00Z",
                    "type": "event_msg",
                    "payload": {
                        "type": "token_count",
                        "info": {
                            "total_token_usage": {
                                "input_tokens": 200_000,
                                "cached_input_tokens": 150_000,
                                "output_tokens": 10_000,
                                "total_tokens": 210_000,
                            },
                            "last_token_usage": {
                                "input_tokens": 200_000,
                                "cached_input_tokens": 150_000,
                                "output_tokens": 10_000,
                                "total_tokens": 210_000,
                            },
                        },
                    },
                },
                {
                    "timestamp": "2026-12-09T08:10:00Z",
                    "type": "event_msg",
                    "payload": {
                        "type": "token_count",
                        "info": {
                            "total_token_usage": {
                                "input_tokens": 400_000,
                                "cached_input_tokens": 350_000,
                                "output_tokens": 30_000,
                                "total_tokens": 430_000,
                            },
                            "last_token_usage": {
                                "input_tokens": 200_000,
                                "cached_input_tokens": 200_000,
                                "output_tokens": 20_000,
                                "total_tokens": 220_000,
                            },
                        },
                    },
                },
            ]
            codex_log.write_text("\n".join(json.dumps(x) for x in codex_lines) + "\n", encoding="utf-8")

            ledger = UsageLedger(root / "usage.sqlite3")
            try:
                ledger.scan(
                    codex_home=root / ".codex",
                    claude_home=root / ".claude",
                    antigravity_home=root / ".antigravity",
                    now=now,
                )
                wt = ledger.session_window_totals(days=7, now=now)
                analytics = wt["token_analytics"]

                # Total tokens: Claude 1,020,000 + Codex 430,000 = 1,450,000 (not double-counted!)
                self.assertEqual(analytics["week"]["total_tokens"], 1_450_000)
                self.assertEqual(analytics["today"]["total_tokens"], 1_450_000)
                # Total cached input: 900k + 350k = 1,250,000 out of 1,400,000 total input => 89.3%
                self.assertEqual(analytics["week"]["cached_input_tokens"], 1_250_000)
                self.assertEqual(analytics["week"]["total_input_tokens"], 1_400_000)
                self.assertEqual(analytics["week"]["cache_hit_percent"], 89.3)
                self.assertGreater(analytics["week"]["estimated_usd"], 1.0)
                self.assertGreater(analytics["week"]["cache_saved_usd"], 2.0)

                snapshot = {
                    "devices": [{"id": "dev1", "name": "PC", "projects": []}],
                    "tasks": [
                        {"id": "dev1:claude:claude-sess-1", "device_id": "dev1", "tool": "claude", "source_id": "claude-sess-1", "project": "/repo/alpha"},
                        {"id": f"dev1:codex:{codex_sid}", "device_id": "dev1", "tool": "codex", "source_id": codex_sid, "project": "/repo/alpha"},
                    ],
                }
                attr = build_project_attribution(snapshot, wt)
                self.assertEqual(len(attr["projects"]), 1)
                proj = attr["projects"][0]
                self.assertEqual(proj["project"], "alpha")
                self.assertEqual(proj["week_tokens"], 1_450_000)
                self.assertEqual(proj["cache_hit_percent"], 89.3)
                self.assertAlmostEqual(proj["week_usd"], analytics["week"]["estimated_usd"], places=3)
            finally:
                ledger.close()


if __name__ == "__main__":
    unittest.main()
