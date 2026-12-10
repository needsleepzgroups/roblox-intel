"""Entry point: fetch -> analyze -> write docs/widget.json, docs/report.json, data/history.json.

Usage:
  python analyzer/main.py                 live run
  python analyzer/main.py --raw FILE      re-analyze a saved raw snapshot (offline)
  python analyzer/main.py --save-raw FILE also save the fetched raw data
"""
import argparse
import json
import os
import sys
from datetime import datetime, timedelta, timezone

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import analyze as A  # noqa: E402

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
HISTORY = os.path.join(ROOT, "data", "history.json")
OUT_DIR = os.path.join(ROOT, "docs")
KEEP_DAYS = 8


def load_json(path, default):
    try:
        with open(path, encoding="utf-8") as f:
            return json.load(f)
    except (FileNotFoundError, json.JSONDecodeError):
        return default


def save_json(path, obj, compact=False):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w", encoding="utf-8") as f:
        if compact:
            json.dump(obj, f, ensure_ascii=False, separators=(",", ":"))
        else:
            json.dump(obj, f, ensure_ascii=False, indent=1)


def run(raw, now, history):
    news, news_themes = A.analyze_news(raw["devforum"]["news"], now)
    issues, outage = A.analyze_issues(raw["devforum"]["bugs"], raw["devforum"]["help"], now)
    rows, rising, falling, has_hist, base24 = A.analyze_games(raw["games"], history, now)
    genres = A.analyze_genres(rows, base24, now)
    words = A.title_trends(rows)
    insights = A.build_insights(news, issues, outage, rows, genres, words, has_hist)
    bkk = now.astimezone(timezone(timedelta(hours=7)))
    widget = {
        "v": 1,
        "updated": now.isoformat(timespec="seconds"),
        "updated_th": bkk.strftime("%d/%m %H:%M"),
        "headline": A.headline(news, issues, outage, rising, genres),
        "insights": insights,
        "news": [{"t": A.short(n["title"], 70), "why": n["why"], "heat": n["heat"], "url": n["url"],
                  "age": f"{int(n['age_h'])}ชม." if n["age_h"] < 48 else f"{int(n['age_h'] // 24)}วัน"}
                 for n in news[:4]],
        "issues": [{"t": i["theme"], "sev": i["severity"], "n": i["count"], "ex": A.short(i["example"], 60), "url": i["url"]}
                   for i in issues[:3]],
        "rising": rising[:5],
        "falling": falling[:3],
        "genres": [{"g": g["genre"], "share": f"{g['share'] * 100:.0f}%",
                    "d": (f"{g['dshare'] * 100:+.1f}" if g["dshare"] is not None else ""),
                    "new": g["new"], "n": g["n"]} for g in genres[:5]],
        "words": [w for w, _ in words],
        "history_ready": has_hist,
        "note": "" if has_hist else "⏳ กำลังเก็บข้อมูลย้อนหลัง ครบ 12–24ชม. จะเห็นเกมขาลงและ % เปลี่ยนแปลงจริง",
    }
    report = {"widget": widget, "news_themes": news_themes, "issues": issues, "genres": genres,
              "games": [{k: r[k] for k in ("id", "name", "playing", "genre", "momentum", "age_d", "upd_h", "rating", "g24", "g6")}
                        for r in rows]}
    snap = {"ts": now.isoformat(timespec="seconds"), "games": {str(g["id"]): g["playing"] for g in raw["games"]}}
    cutoff = now - timedelta(days=KEEP_DAYS)
    history = [h for h in history if A.parse_ts(h["ts"]) >= cutoff] + [snap]
    return widget, report, history


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--raw")
    ap.add_argument("--save-raw")
    ap.add_argument("--history", default=HISTORY)
    ap.add_argument("--out", default=OUT_DIR)
    ap.add_argument("--now")
    args = ap.parse_args()
    now = A.parse_ts(args.now) if args.now else datetime.now(timezone.utc)
    if args.raw:
        raw = load_json(args.raw, None)
    else:
        import fetch
        raw = {"devforum": fetch.fetch_devforum(), "games": fetch.fetch_games()}
        if args.save_raw:
            save_json(args.save_raw, raw)
    history = load_json(args.history, [])
    widget, report, history = run(raw, now, history)
    save_json(os.path.join(args.out, "widget.json"), widget, compact=True)
    save_json(os.path.join(args.out, "report.json"), report)
    save_json(args.history, history, compact=True)
    print(json.dumps(widget, ensure_ascii=False, indent=1))


if __name__ == "__main__":
    main()
