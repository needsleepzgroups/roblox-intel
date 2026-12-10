import os
import sys
import unittest
from datetime import datetime, timedelta, timezone
from unittest import mock

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "analyzer"))
import ai as AI  # noqa: E402

NOW = datetime(2026, 12, 10, 12, tzinfo=timezone.utc)
WIDGET = {
    "rising": [{"name": "Build an AI", "genre": "Simulation", "n": 44000, "pct": None, "trend": "up",
                "rating": "88%", "change": "new", "s": [1, 2], "fc": None}],
    "falling": [],
    "news": [{"t": "Spawn Effects", "age": "2d", "why": "x"}],
    "issues": [], "genres": [], "words": [], "insights": [], "market": {},
}
GOOD = ('ok ```json\n{"summary": "ตลาดคึกคัก", "outlook": "น่าจะขึ้น", '
        '"movers": [{"name": "build an ai", "why": "เกมใหม่มาแรง"}, {"name": "Fake Game", "why": "x"}], '
        '"news": [{"i": 0, "tldr": "สรุปข่าว"}, {"i": 9, "tldr": "ไม่มีข่าวนี้"}], '
        '"trends": ["AI sim"], "watch": ["อัปเดตถี่"]}\n```')


class AiTest(unittest.TestCase):
    def test_parse_keeps_only_known_games_and_news(self):
        out = AI.parse_reply(GOOD, WIDGET)
        self.assertEqual([m["name"] for m in out["movers"]], ["Build an AI"])
        self.assertEqual(out["news"], {"0": "สรุปข่าว"})
        self.assertEqual(out["trends"], ["AI sim"])

    def test_parse_recovers_truncated_reply(self):
        cut = '{"summary": "ตลาดคึกคัก", "outlook": "น่าจะขึ้น", "trends": ["AI sim", "ธีมคริสต์มา'
        out = AI.parse_reply(cut, WIDGET)
        self.assertEqual(out["summary"], "ตลาดคึกคัก")
        self.assertEqual(out["trends"][0], "AI sim")

    def test_parse_rejects_garbage(self):
        self.assertIsNone(AI.parse_reply("sorry, no json", WIDGET))
        self.assertIsNone(AI.parse_reply("{not json}", WIDGET))

    def test_pick_models_prefers_known_and_skips_tiny(self):
        models = [{"id": "liquid/lfm-3-1.7b:free", "context_length": 262144},
                  {"id": "x/paid", "context_length": 999999},
                  {"id": "google/gemma-4-31b-it:free", "context_length": 262144},
                  {"id": "odd/unknown:free", "context_length": 128000}]
        self.assertEqual(AI.pick_models(models), ["google/gemma-4-31b-it:free", "odd/unknown:free", "liquid/lfm-3-1.7b:free"])

    def test_no_key_skips_and_uses_fresh_cache(self):
        cache = {"at": (NOW - timedelta(hours=1)).isoformat(), "ai": {"summary": "s", "model": "m"}}
        with mock.patch.object(AI, "_request") as req:
            block, new = AI.commentary(WIDGET, cache, NOW, key="", log=lambda s: None)
        self.assertTrue(all(c.args[0].endswith("/models") for c in req.call_args_list if c.args))  # list only, no chat
        self.assertEqual(block["summary"], "s")
        self.assertEqual(new["ai"], cache["ai"])

    def test_failure_falls_back_and_stale_cache_expires(self):
        cache = {"at": (NOW - timedelta(hours=20)).isoformat(), "ai": {"summary": "old"}}
        with mock.patch.object(AI, "_request", side_effect=OSError("down")):
            block, new = AI.commentary(WIDGET, cache, NOW, key="k", log=lambda s: None)
        self.assertIsNone(block)
        self.assertEqual(new["ai"], cache["ai"])

    def test_success_calls_model_and_caches(self):
        def fake(url, payload=None, key=None, timeout=30):
            if url.endswith("/models"):
                return {"data": [{"id": "google/gemma-4-31b-it:free", "context_length": 262144}]}
            return {"model": "google/gemma-4-31b-it:free", "choices": [{"message": {"content": GOOD}}]}
        with mock.patch.object(AI, "_request", side_effect=fake):
            block, new = AI.commentary(WIDGET, {}, NOW, key="k", log=lambda s: None)
        self.assertEqual(block["summary"], "ตลาดคึกคัก")
        self.assertEqual(new["at"], NOW.isoformat(timespec="seconds"))


def listing(*ids):
    return {"data": [{"id": i, "context_length": 131072, "architecture": {"output_modalities": ["text"]}} for i in ids]}


class ModelRankingTest(unittest.TestCase):
    def test_registry_adds_new_and_drops_vanished(self):
        reg = {"old/gone:free": {"id": "old/gone:free", "gone": (NOW - timedelta(days=4)).isoformat()},
               "a/still:free": {"id": "a/still:free"}}
        AI.refresh_registry(reg, {"a/still:free": 1, "b/new:free": 2}, NOW)
        self.assertEqual(sorted(reg), ["a/still:free", "b/new:free"])
        AI.refresh_registry(reg, {"b/new:free": 2}, NOW)
        self.assertIn("gone", reg["a/still:free"])          # kept for display a few days
        self.assertNotIn("a/still:free", [s["id"] for s in AI.ranked(reg)])

    def test_reliable_tested_model_beats_failing_famous_one(self):
        reg = {"google/gemma-4-31b-it:free": {"id": "google/gemma-4-31b-it:free", "tries": 4, "ok": 0,
                                              "last_fail": NOW.isoformat()},
               "odd/unknown:free": {"id": "odd/unknown:free", "tries": 3, "ok": 3, "q_sum": 2.7, "lat_sum": 30,
                                    "last_ok": NOW.isoformat()}}
        self.assertEqual(AI.ranked(reg)[0]["id"], "odd/unknown:free")

    def test_probe_prefers_untested_then_stale(self):
        old = (NOW - timedelta(hours=30)).isoformat()
        reg = {"a/x:free": {"id": "a/x:free", "tries": 1, "ok": 1, "last_try": old},
               "b/y:free": {"id": "b/y:free"}}
        self.assertEqual(AI._probe_target(reg, NOW, set()), "b/y:free")
        reg["b/y:free"].update(tries=1, ok=1, last_try=NOW.isoformat())
        self.assertEqual(AI._probe_target(reg, NOW, set()), "a/x:free")

    def test_commentary_falls_back_probes_and_reports(self):
        calls = []

        def fake(url, payload=None, key=None, timeout=30):
            if url.endswith("/models"):
                return listing("google/gemma-4-31b-it:free", "odd/unknown:free", "x/third:free")
            calls.append(payload["model"])
            if payload["model"].startswith("google"):
                raise OSError("HTTP Error 429: Too Many Requests")
            return {"model": payload["model"], "choices": [{"message": {"content": GOOD}}]}
        with mock.patch.object(AI, "_request", side_effect=fake):
            block, cache = AI.commentary(WIDGET, {}, NOW, key="k", log=lambda s: None)
        self.assertEqual(calls[:2], ["google/gemma-4-31b-it:free", "odd/unknown:free"])
        self.assertEqual(block["model"], "odd/unknown:free")
        self.assertEqual(calls[2], "x/third:free")              # one probe of an untested model
        board = AI.leaderboard(cache, block["model"])
        status = {b["id"]: b["status"] for b in board}
        self.assertEqual(status["odd/unknown:free"], "ใช้งานอยู่")
        self.assertEqual(status["google/gemma-4-31b-it:free"], "ล้มล่าสุด")
        self.assertEqual(cache["calls"], 3)

    def test_daily_budget_stops_calls(self):
        cache = {"day": NOW.strftime("%Y-%m-%d"), "calls": AI.DAILY_BUDGET}

        def fake(url, payload=None, key=None, timeout=30):
            if url.endswith("/models"):
                return listing("odd/unknown:free")
            raise AssertionError("must not call a model over budget")
        with mock.patch.object(AI, "_request", side_effect=fake):
            block, new = AI.commentary(WIDGET, cache, NOW, key="k", log=lambda s: None)
        self.assertIsNone(block)


if __name__ == "__main__":
    unittest.main()