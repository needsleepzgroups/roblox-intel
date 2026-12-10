import math
import os
import sys
import unittest
from datetime import datetime, timedelta, timezone

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "analyzer"))
import forecast as F  # noqa: E402


def pts(values, step=2):
    n = len(values)
    return [((n - 1 - i) * step, v) for i, v in enumerate(values)]


class ForecastTest(unittest.TestCase):
    def test_rising_series_forecasts_up(self):
        fc = F.holt_forecast(pts([1000 * math.exp(0.05 * i) for i in range(12)]))
        self.assertIsNotNone(fc)
        self.assertGreater(fc["pct"], 0)
        self.assertGreater(fc["p_up"], 0.5)
        self.assertLessEqual(fc["lo"], fc["pred"])
        self.assertLessEqual(fc["pred"], fc["hi"])

    def test_falling_series_forecasts_down(self):
        fc = F.holt_forecast(pts([5000 * math.exp(-0.06 * i) for i in range(12)]))
        self.assertLess(fc["pct"], 0)
        self.assertLess(fc["p_up"], 0.5)

    def test_too_little_history_gives_none(self):
        self.assertIsNone(F.holt_forecast(pts([100, 120, 130])))
        self.assertIsNone(F.holt_forecast([(1, 100), (0.5, 110), (0.2, 120), (0, 130)]))

    def test_market_series_scales_to_current_total(self):
        now = datetime(2026, 12, 10, 12, tzinfo=timezone.utc)
        hist = [{"ts": (now - timedelta(hours=h)).isoformat(), "games": {"1": 100, "2": 300}} for h in (6, 3)]
        cur = [{"id": 1, "playing": 200}, {"id": 2, "playing": 600}]
        s = F.market_series(cur, F.snapshot_points(hist, now))
        self.assertEqual([round(v) for _, v in s], [400, 400, 800])

    def test_heat_index_in_range(self):
        rows = [{"playing": 1000 - i, "age_d": 10 if i % 2 else 200, "rating": 0.9, "upd_h": 5,
                 "g24": 0.1 if i % 3 else -0.1} for i in range(40)]
        score, label, parts = F.heat_index(rows, True)
        self.assertTrue(0 <= score <= 100)
        self.assertIn("breadth", parts)
        self.assertTrue(label)


if __name__ == "__main__":
    unittest.main()