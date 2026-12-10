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

    def test_parse_rejects_garbage(self):
        self.assertIsNone(AI.parse_reply("sorry, no json", WIDGET))
        self.assertIsNone(AI.parse_reply("{not json}", WIDGET))

    def test_pick_models_prefers_known_and_skips_tiny(self):
        models = [{"id": "liquid/lfm-3-1.7b:free", "context_length": 262144},
                  {"id": "x/paid", "context_length": 999999},
                  {"id": "google/gemma-4-31b-it:free", "context_length": 262144},
                  {"id": "odd/unknown:free", "context_length": 128000}]
        self.assertEqual(AI.pick_models(models), ["google/gemma-4-31b-it:free", "odd/unknown:free"])

    def test_no_key_skips_and_uses_fresh_cache(self):
        cache = {"at": (NOW - timedelta(hours=1)).isoformat(), "ai": {"summary": "s", "model": "m"}}
        with mock.patch.object(AI, "_request") as req:
            block, new = AI.commentary(WIDGET, cache, NOW, key="", log=lambda s: None)
        req.assert_not_called()
        self.assertEqual(block["summary"], "s")
        self.assertEqual(new, cache)

    def test_failure_falls_back_and_stale_cache_expires(self):
        cache = {"at": (NOW - timedelta(hours=20)).isoformat(), "ai": {"summary": "old"}}
        with mock.patch.object(AI, "_request", side_effect=OSError("down")):
            block, new = AI.commentary(WIDGET, cache, NOW, key="k", log=lambda s: None)
        self.assertIsNone(block)
        self.assertEqual(new, cache)

    def test_success_calls_model_and_caches(self):
        def fake(url, payload=None, key=None, timeout=30):
            if url.endswith("/models"):
                return {"data": [{"id": "google/gemma-4-31b-it:free", "context_length": 262144}]}
            return {"model": "google/gemma-4-31b-it:free", "choices": [{"message": {"content": GOOD}}]}
        with mock.patch.object(AI, "_request", side_effect=fake):
            block, new = AI.commentary(WIDGET, {}, NOW, key="k", log=lambda s: None)
        self.assertEqual(block["summary"], "ตลาดคึกคัก")
        self.assertEqual(new["at"], NOW.isoformat(timespec="seconds"))


if __name__ == "__main__":
    unittest.main()