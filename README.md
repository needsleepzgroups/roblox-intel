# Roblox Intel

Rule-based Roblox market and developer-news analyzer that feeds an Android home-screen widget.
No external AI API: statistics, momentum z-scores and keyword heuristics produce Thai summaries.

## Pipeline
- `analyzer/fetch.py` pulls DevForum (Announcements, News & Alerts, Release Notes, Bug Reports, Help) and Roblox explore sorts + game details/votes.
- `analyzer/analyze.py` scores news impact, groups developer issues, computes game momentum (24h/6h growth vs history, newness, rating, chart rank), genre share shifts, title keyword lift and generates insights.
- `analyzer/main.py` writes `docs/widget.json` (compact, read by the widget), `docs/report.json` (full) and `data/history.json` (8 days of player counts).
- `.github/workflows/analyze.yml` runs every hour and commits the results.

## Local run
```
python -X utf8 analyzer/main.py
python -m unittest discover -s tests
```

## Widget
`android/` contains the widget app (Java, no external libraries). It downloads `docs/widget.json` and renders it.

## Optional AI commentary (OpenRouter free models)

If the repository secret `OPENROUTER_API_KEY` is set, `analyzer/ai.py` asks a free
OpenRouter model (picked automatically from the live `:free` list) for a Thai summary,
market outlook, reasons behind movers, one-line news recaps, likely trends and things to
watch. It runs at most every 3 hours and the result is cached in `data/ai_cache.json`.
Replies are validated (unknown games/news are dropped). With no key, a failure or an
unusable reply, the rule-based widget is published unchanged.