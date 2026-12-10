# Roblox Intel

Rule-based Roblox market and developer-news analyzer that feeds an Android home-screen widget.
Statistics, momentum scores, forecasts and keyword heuristics produce Thai summaries; a free AI model adds optional commentary.

## Pipeline
- `analyzer/fetch.py` pulls DevForum (Announcements, News & Alerts, Release Notes, Bug Reports, Help) and every game sort on the Roblox Explore page (global and Thailand: trending, up-and-coming, top earning, top paid access, top rated, per-genre trending, ...) plus game details/votes, game-pass prices, creator group members/followers and the USD/THB rate (unofficial public web endpoints, best effort with rate-limit backoff).
- `analyzer/money.py` estimates creator earnings per game (USD/THB range, Robux) and a valuation range from public signals; see the module docstring for the calibration. These are order-of-magnitude estimates, not accounting figures.
- `analyzer/analyze.py` scores news impact, groups developer issues, computes game momentum (24h/6h growth vs history, newness, rating, chart rank), genre share shifts, title keyword lift and generates insights.
- `analyzer/main.py` writes `docs/widget.json` (compact, read by the widget), `docs/app.json` (every tracked game with series, forecast and money estimates, read by the app), `docs/report.json` (full) and `data/history.json` (4 days of player counts).
- `.github/workflows/analyze.yml` runs every hour and commits the results.

## Local run
```
python -X utf8 analyzer/main.py
python -m unittest discover -s tests
```

## App and widget
`android/` (Java, no external libraries, built by `android/build.ps1`) contains the home-screen widget and the full app:
overview (market, forecast, money, AI view, movers, watchlist), game explorer with search/sort/filters and detail pages,
live lookup of any Roblox experience (search or pasted link: game passes, servers, badges, creator fan base, money and
potential score), genres, developer news/issues, alerts for watched games, and settings including the AI model leaderboard.

## Optional AI commentary (OpenRouter free models)

If the repository secret `OPENROUTER_API_KEY` is set, `analyzer/ai.py` asks a free
OpenRouter model for a Thai summary,
market outlook, reasons behind movers, one-line news recaps, likely trends and things to
watch. It runs at most every 3 hours and the result is cached in `data/ai_cache.json`.
Replies are validated (unknown games/news are dropped). With no key, a failure or an
unusable reply, the rule-based widget is published unchanged.
Model selection is automatic: every run refreshes the live `:free` model list (new models are added,
vanished ones dropped), probes one untested or day-old model, and records success rate, answer quality
(completeness and Thai ratio) and latency in `data/ai_cache.json`. Commentary always uses the best-scoring
model and falls back down the ranking; a daily budget keeps usage under the free tier's 50 requests/day.
The leaderboard is published as `ai_models` in `docs/app.json`.
