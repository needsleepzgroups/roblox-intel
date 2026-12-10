import os
import sys
import unittest

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "analyzer"))
import money as M  # noqa: E402


def game(**kw):
    g = {"genre": "Simulation", "sorts": {}, "price": 0, "age_d": 400, "rating": 0.9}
    g.update(kw)
    return g


class MoneyTest(unittest.TestCase):
    def test_signals_raise_multiplier(self):
        plain, _ = M.monetization(game(passes=[]))
        earner, why = M.monetization(game(sorts={"top-earning": 1}, passes=[99] * 12))
        self.assertLess(plain, 1)
        self.assertGreater(earner, 2.5)
        self.assertTrue(any("Top Earning" in w for w in why))

    def test_normalised_total_matches_platform_rate(self):
        games = [(game(sorts={"top-earning": 2}, passes=[500] * 10), 100000), (game(passes=[]), 50000),
                 (game(genre="Obby & Platformer"), 20000)]
        norm = M.norm_factor([(M.monetization(g)[0], c) for g, c in games])
        total = sum(M.estimate(g, c, None, norm)["rev"][1] for g, c in games)
        self.assertAlmostEqual(total, 170000 * M.USD_PER_CCU_DAY, delta=3)

    def test_ranges_robux_and_impact(self):
        e = M.estimate(game(), 10000, pct24=25.0)
        lo, mid, hi = e["rev"]
        self.assertTrue(lo < mid < hi)
        self.assertEqual(e["rbx"], round(mid / M.DEVEX_USD))
        self.assertTrue(e["val"][0] < e["val"][1] < e["val"][2])
        self.assertGreater(e["dr"], 0)          # grew 25% -> positive daily impact

    def test_young_game_valued_lower(self):
        old = M.estimate(game(age_d=500), 10000)["val"][1]
        young = M.estimate(game(age_d=20), 10000)["val"][1]
        self.assertLess(young, old)


if __name__ == "__main__":
    unittest.main()
