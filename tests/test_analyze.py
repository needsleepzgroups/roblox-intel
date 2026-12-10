import os
import sys
import unittest
from datetime import datetime, timedelta, timezone

sys.path.insert(0, os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), "analyzer"))
import analyze as A  # noqa: E402
import main as M  # noqa: E402

NOW = datetime(2026, 12, 10, 12, 0, tzinfo=timezone.utc)


def iso(dt):
    return dt.isoformat().replace("+00:00", "Z")


def game(i, playing, genre="Simulation", age_days=200, sorts=None, name=None):
    return {"id": i, "place": i * 10, "name": name or f"Game {i}", "playing": playing,
            "visits": playing * 2000, "favorites": 1, "genre": genre, "subgenre": "",
            "created": iso(NOW - timedelta(days=age_days)), "updated": iso(NOW - timedelta(hours=30)),
            "up": 900, "down": 100, "sorts": sorts or {"top-playing-now": i}}


def topic(i, title, source, likes=10, posts=5, hours=5, excerpt=""):
    t = iso(NOW - timedelta(hours=hours))
    return {"id": i, "title": title, "slug": "s", "url": f"u{i}", "category_id": 1, "created": t,
            "last_posted": t, "posts": posts, "likes": likes, "views": 100, "excerpt": excerpt, "source": source}


def raw_with(games):
    return {"devforum": {"news": [topic(1, "Changes to DevEx payout rates", "announcements", 120, 80),
                                  topic(2, "[Studio Beta] New script editor", "announcements", 30, 10)],
                         "bugs": [topic(10, "DataStore requests failing with 502", "bug-reports", 40, 30),
                                  topic(11, "DataStore data loss after update", "bug-reports", 20, 15),
                                  topic(12, "Badge award not working", "bug-reports", 2, 2)],
                         "help": []},
            "games": games}


class AnalyzerTests(unittest.TestCase):
    def setUp(self):
        self.games_now = [game(1, 50000), game(2, 50000), game(3, 50000, "Shooter"), game(4, 50000, "Shooter"),
                          game(5, 8000, "Survival", 10, {"up-and-coming": 1}), game(6, 7000, "Survival"),
                          game(7, 6000, "Survival"), game(8, 10000)]

    def history(self, values):
        snaps = []
        for hours in (24, 6):
            snaps.append({"ts": iso(NOW - timedelta(hours=hours)),
                          "games": {str(k): v[0 if hours == 24 else 1] for k, v in values.items()}})
        return snaps

    def test_rising_and_falling_detected_from_history(self):
        # game 1 doubled, game 3 halved, others flat
        hist = self.history({1: (25000, 35000), 2: (50000, 50000), 3: (100000, 80000), 4: (50000, 50000),
                             5: (8000, 8000), 6: (7000, 7000), 7: (6000, 6000)})
        w, _, _, _ = M.run(raw_with(self.games_now), NOW, hist)
        self.assertTrue(w["history_ready"])
        self.assertEqual(w["rising"][0]["name"], "Game 1")
        self.assertIn("+100%", w["rising"][0]["change"])
        self.assertEqual(w["falling"][0]["name"], "Game 3")
        self.assertIn("-50%", w["falling"][0]["change"])

    def test_no_history_has_no_falling_and_says_collecting(self):
        w, _, hist, _ = M.run(raw_with(self.games_now), NOW, [])
        self.assertFalse(w["history_ready"])
        self.assertEqual(w["falling"], [])
        self.assertIn("เก็บข้อมูล", w["note"])
        self.assertEqual(len(hist), 1)

    def test_genre_share_change_uses_baseline(self):
        hist = self.history({1: (25000, 25000), 2: (25000, 25000), 3: (50000, 50000), 4: (50000, 50000),
                             5: (8000, 8000), 6: (7000, 7000), 7: (6000, 6000), 8: (10000, 10000)})
        w, rep, _, _ = M.run(raw_with(self.games_now), NOW, hist)
        sim = next(g for g in rep["genres"] if g["genre"] == "Simulation")
        self.assertGreater(sim["dshare"], 0)

    def test_news_action_and_monetization_ranked_first(self):
        w, _, _, _ = M.run(raw_with(self.games_now), NOW, [])
        self.assertIn("DevEx", w["news"][0]["t"])
        self.assertIn("⚠️", w["news"][0]["why"])  # "Changes to ..." is not an action word, so check theme

    def test_issue_grouping(self):
        w, _, _, _ = M.run(raw_with(self.games_now), NOW, [])
        self.assertEqual(w["issues"][0]["t"], "DataStore/เซฟข้อมูล")
        self.assertEqual(w["issues"][0]["n"], 2)

    def test_history_trimmed(self):
        old = [{"ts": iso(NOW - timedelta(days=20)), "games": {}}]
        _, _, hist, _ = M.run(raw_with(self.games_now), NOW, old)
        self.assertEqual(len(hist), 1)

    def test_classify_title_beats_excerpt(self):
        self.assertEqual(A.classify("Robux pricing update", A.NEWS_THEMES, "studio plugin")[0], "monetize")
        self.assertNotIn("monetize", A.classify("Learn the new Luau buffer", A.NEWS_THEMES))


class AppJsonTest(unittest.TestCase):
    def test_app_json_has_all_games_with_series(self):
        games = [{"id": i, "place": 100 + i, "name": f"Game {i}", "playing": 1000 * (i + 1), "visits": 10 ** 6,
                  "favorites": 10, "genre": "Simulation", "subgenre": "", "created": "2026-11-20T00:00:00Z",
                  "updated": "2026-12-10T00:00:00Z", "up": 90, "down": 10, "sorts": {"up-and-coming": i + 1}}
                 for i in range(6)]
        raw = {"devforum": {"news": [], "bugs": [], "help": []}, "games": games}
        hist = [{"ts": (NOW - timedelta(hours=h)).isoformat(), "games": {str(g["id"]): g["playing"] // 2 for g in games}}
                for h in (24, 12, 6, 3)]
        _, _, _, app = M.run(raw, NOW, hist)
        self.assertEqual(len(app["games"]), 6)
        g = max(app["games"], key=lambda x: x["n"])
        self.assertEqual(g["place"], 105)
        self.assertEqual(len(g["s"]), 5)
        self.assertAlmostEqual(g["pct24"], 100.0, delta=0.5)
        self.assertIsNotNone(g["fc"])


if __name__ == "__main__":
    unittest.main()
