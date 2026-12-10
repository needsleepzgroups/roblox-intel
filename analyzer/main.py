"""Entry point: fetch -> analyze -> write docs/widget.json, docs/report.json, data/history.json.

Usage:
  python analyzer/main.py                 live run
  python analyzer/main.py --raw FILE      re-analyze a saved raw snapshot (offline)
  python analyzer/main.py --save-raw FILE also save the fetched raw data
"""
import argparse
import json
import math
import os
import sys
from datetime import datetime, timedelta, timezone

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import analyze as A  # noqa: E402
import forecast as F  # noqa: E402
import ai as AI  # noqa: E402
import money as M  # noqa: E402

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
HISTORY = os.path.join(ROOT, "data", "history.json")
AI_CACHE = os.path.join(ROOT, "data", "ai_cache.json")
OUT_DIR = os.path.join(ROOT, "docs")
KEEP_DAYS = 4
SNAP_MIN_PLAYING = 300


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


def build_app(widget, raw, rows, genres, news, news_themes, issues, outage, words, snaps, now):
    """Full dataset for the in-app screens (all tracked games with series and forecasts)."""
    by_id = {g["id"]: g for g in raw["games"]}
    series_by = {r["id"]: [int(p) for _, p in F.game_series(r["id"], r["playing"], snaps)] for r in rows}
    norm = M.norm_factor([(M.monetization(r)[0], M.avg_ccu(series_by[r["id"]], r["playing"])) for r in rows])
    games = []
    for r in rows:
        g = by_id[r["id"]]
        pts = F.game_series(r["id"], r["playing"], snaps)
        fc = F.holt_forecast(pts) if r["playing"] >= 300 else None
        prev6 = None
        if r["g6"] is not None:
            prev6 = (r["playing"] + 100) / math.exp(r["g6"]) - 100
        series = [int(p) for _, p in pts]
        pct24 = round((r["playing"] - r["prev24"]) / max(r["prev24"], 1) * 100, 1) if r["prev24"] is not None else None
        money = M.estimate(r, M.avg_ccu(series, r["playing"]), pct24, norm)
        passes = g.get("passes")
        games.append({
            **money,
            "creator": g.get("creator", ""), "verified": g.get("verified", False), "members": g.get("fans") or 0,
            "ctype": g.get("creator_type", ""), "price": g.get("price") or 0, "max": g.get("max") or 0,
            "gp": None if passes is None else [len(passes), int(sorted(passes)[len(passes) // 2]) if passes else 0,
                                                 max(passes) if passes else 0],
            "id": r["id"], "place": g["place"], "name": A.clean_name(g["name"]) or g["name"], "full": g["name"],
            "genre": g["genre"], "sub": g.get("subgenre") or "",
            "n": r["playing"], "visits": g["visits"], "fav": g["favorites"],
            "rating": round(r["rating"] * 100), "votes": g["up"] + g["down"],
            "age_d": round(r["age_d"], 1), "upd_h": round(r["upd_h"], 1),
            "mom": round(r["momentum"], 2),
            "pct24": pct24,
            "pct6": round((r["playing"] - prev6) / max(prev6, 1) * 100, 1) if prev6 else None,
            "sorts": g.get("sorts", {}),
            "s": series,
            "fc": None if fc is None else {"pv": int(fc["pred"]), "lo": int(fc["lo"]), "hi": int(fc["hi"]),
                                         "pct": round(fc["pct"] * 100, 1), "up": round(fc["p_up"] * 100),
                                         "conf": fc["conf"]},
        })
    gnames = {}
    for r in sorted(rows, key=lambda r: r["playing"], reverse=True):
        gnames.setdefault(r["genre"], [])
        if len(gnames[r["genre"]]) < 3:
            gnames[r["genre"]].append(A.clean_name(r["name"]) or r["name"])
    fx = M.fx_block(raw.get("fx"))
    fx["norm"] = round(norm, 3)
    gen_rev = {}
    for x in games:
        gen_rev[x["genre"]] = gen_rev.get(x["genre"], 0) + x["rev"][1]
    total_rev = sum(gen_rev.values()) or 1
    top_rev = sorted(games, key=lambda x: x["rev"][1], reverse=True)[:5]
    money = {"usd_d": round(total_rev), "thb_d": round(total_rev * fx["thb"]),
             "top": [{"id": x["id"], "name": x["name"], "usd_d": x["rev"][1]} for x in top_rev],
             "d24": round(sum(x.get("dr") or 0 for x in games))}
    return {
        "v": 2, "fx": fx, "money": money, "sort_names": raw.get("sort_names", {}),
        "updated": widget["updated"], "updated_th": widget["updated_th"],
        "headline": widget["headline"], "insights": widget["insights"], "market": widget["market"],
        "note": widget["note"], "outage": bool(outage),
        "games": games,
        "genres": [{"g": x["genre"], "share": round(x["share"] * 100, 1),
                    "d": round(x["dshare"] * 100, 2) if x["dshare"] is not None else None,
                    "n": x["n"], "new": x["new"], "heat": round(x["heat"], 2), "opp": round(x["opportunity"], 2),
                    "conc": round(x["conc"] * 100), "top": gnames.get(x["genre"], []),
                    "rev": round(gen_rev.get(x["genre"], 0)), "rsh": round(gen_rev.get(x["genre"], 0) / total_rev * 100, 1)}
                   for x in genres],
        "news": [{"t": n["title"], "url": n["url"], "theme": n["theme"], "why": n["why"], "age_h": round(n["age_h"], 1),
                  "likes": n["likes"], "posts": n["posts"], "heat": n["heat"], "action": n["action"]} for n in news],
        "themes": dict(news_themes),
        "issues": [{"t": i["theme"], "sev": i["severity"], "n": i["count"], "replies": i["replies"],
                    "share": round(i["share"] * 100), "ex": i["example"], "url": i["url"]} for i in issues],
        "words": [{"w": w, "lift": round(k, 2) if isinstance(k, (int, float)) else k} for w, k in words],
    }


def run(raw, now, history):
    news, news_themes = A.analyze_news(raw["devforum"]["news"], now)
    issues, outage = A.analyze_issues(raw["devforum"]["bugs"], raw["devforum"]["help"], now)
    rows, rising, falling, has_hist, base24 = A.analyze_games(raw["games"], history, now)
    genres = A.analyze_genres(rows, base24, now)
    words = A.title_trends(rows)
    insights = A.build_insights(news, issues, outage, rows, genres, words, has_hist)
    snaps = F.snapshot_points(history, now)
    by_id = {g["id"]: g for g in raw["games"]}

    def enrich(views):
        for v in views:
            g = by_id.get(v["id"])
            pts = F.game_series(v["id"], g["playing"], snaps) if g else [(0.0, v["n"])]
            v["s"] = [int(p) for _, p in pts]
            fc = F.holt_forecast(pts)
            v["fc"] = None if fc is None else {
                "p": A.fmt_num(fc["pred"]), "pct": round(fc["pct"] * 100, 1),
                "up": round(fc["p_up"] * 100), "conf": fc["conf"],
                "lo": int(fc["lo"]), "hi": int(fc["hi"]), "pv": int(fc["pred"])}
        return views

    rising, falling = enrich(rising[:5]), enrich(falling[:3])
    mpts = F.market_series([g for g in raw["games"] if g["playing"] >= SNAP_MIN_PLAYING], snaps)
    mfc = F.holt_forecast(mpts)
    total = mpts[-1][1]
    prev = next((v for ago, v in mpts if 18 <= ago <= 30), None)
    heat, heat_label, heat_parts = F.heat_index(rows, has_hist)
    market = {
        "total": A.fmt_num(total), "count": len(raw["games"]),
        "pct": round((total - prev) / prev * 100, 1) if prev else None,
        "s": [int(v) for _, v in mpts], "span_h": round(mpts[0][0], 1),
        "fc": None if mfc is None else {
            "p": A.fmt_num(mfc["pred"]), "pct": round(mfc["pct"] * 100, 1), "up": round(mfc["p_up"] * 100),
            "conf": mfc["conf"], "lo": int(mfc["lo"]), "hi": int(mfc["hi"]), "pv": int(mfc["pred"])},
        "heat": heat, "heat_label": heat_label,
        "breadth": round(heat_parts["breadth"] * 100) if "breadth" in heat_parts else None,
        "novelty": round(heat_parts.get("novelty", 0) * 100),
    }
    for v in rising:
        fc = v["fc"]
        if fc and fc["conf"] != "ต่ำ" and fc["pct"] >= 10:
            insights.insert(1, f"🔮 คาดว่า {v['name']} จะแตะ ~{fc['p']} คนใน 24ชม. ({fc['pct']:+.0f}%, โอกาสขึ้นต่อ {fc['up']}%)")
            break
    insights = insights[:6]
    bkk = now.astimezone(timezone(timedelta(hours=7)))
    widget = {
        "v": 2,
        "market": market,
        "updated": now.isoformat(timespec="seconds"),
        "updated_th": bkk.strftime("%d/%m %H:%M"),
        "headline": A.headline(news, issues, outage, rising, genres),
        "insights": insights,
        "news": [{"t": A.short(n["title"], 70), "why": n["why"], "heat": n["heat"], "url": n["url"],
                  "age": f"{int(n['age_h'])}ชม." if n["age_h"] < 48 else f"{int(n['age_h'] // 24)}วัน"}
                 for n in news[:4]],
        "issues": [{"t": i["theme"], "sev": i["severity"], "n": i["count"], "ex": A.short(i["example"], 60), "url": i["url"]}
                   for i in issues[:3]],
        "rising": rising,
        "falling": falling,
        "genres": [{"g": g["genre"], "share": f"{g['share'] * 100:.0f}%", "sv": round(g["share"] * 100, 1),
                    "d": (f"{g['dshare'] * 100:+.1f}" if g["dshare"] is not None else ""),
                    "new": g["new"], "n": g["n"]} for g in genres[:5]],
        "words": [w for w, _ in words],
        "history_ready": has_hist,
        "note": "" if has_hist else "⏳ กำลังเก็บข้อมูลย้อนหลัง ครบ 12–24ชม. จะเห็นเกมขาลงและ % เปลี่ยนแปลงจริง",
    }
    app = build_app(widget, raw, rows, genres, news, news_themes, issues, outage, words, snaps, now)
    market["thb_d"] = app["money"]["thb_d"]
    report = {"widget": widget, "news_themes": news_themes, "issues": issues, "genres": genres,
              "games": [{k: r[k] for k in ("id", "name", "playing", "genre", "momentum", "age_d", "upd_h", "rating", "g24", "g6")}
                        for r in rows]}
    snap = {"ts": now.isoformat(timespec="seconds"), "games": {str(g["id"]): g["playing"] for g in raw["games"]
                                                         if g["playing"] >= SNAP_MIN_PLAYING}}
    cutoff = now - timedelta(days=KEEP_DAYS)
    history = [h for h in history if A.parse_ts(h["ts"]) >= cutoff] + [snap]
    return widget, report, history, app


def main():
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(encoding="utf-8")
        sys.stderr.reconfigure(encoding="utf-8")
    ap = argparse.ArgumentParser()
    ap.add_argument("--raw")
    ap.add_argument("--save-raw")
    ap.add_argument("--history", default=HISTORY)
    ap.add_argument("--out", default=OUT_DIR)
    ap.add_argument("--now")
    ap.add_argument("--ai-cache", default=AI_CACHE)
    ap.add_argument("--force-ai", action="store_true")
    args = ap.parse_args()
    now = A.parse_ts(args.now) if args.now else datetime.now(timezone.utc)
    if args.raw:
        raw = load_json(args.raw, None)
    else:
        import fetch
        games, sort_names = fetch.fetch_games()
        raw = {"devforum": fetch.fetch_devforum(), "games": games, "sort_names": sort_names, "fx": fetch.fetch_fx()}
        if args.save_raw:
            save_json(args.save_raw, raw)
    history = load_json(args.history, [])
    widget, report, history, app = run(raw, now, history)
    ai, cache = AI.commentary(widget, load_json(args.ai_cache, {}), now, force=args.force_ai,
                              log=lambda s: print(s, file=sys.stderr))
    if ai:
        widget["ai"] = ai
    save_json(args.ai_cache, cache)
    if ai:
        app["ai"] = ai
    app["ai_models"] = AI.leaderboard(cache, ai["model"] if ai else None)
    save_json(os.path.join(args.out, "app.json"), app, compact=True)
    save_json(os.path.join(args.out, "widget.json"), widget, compact=True)
    save_json(os.path.join(args.out, "report.json"), report)
    save_json(args.history, history, compact=True)
    print(json.dumps(widget, ensure_ascii=False, indent=1))


if __name__ == "__main__":
    main()
