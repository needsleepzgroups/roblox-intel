"""Time series, forecasting and market index built from our own hourly snapshots.

No external model: damped-trend Holt smoothing on log(players) with a residual-based
interval, plus a breadth/novelty/quality "heat index" for the whole chart.
"""
import math
from statistics import mean, pstdev

from analyze import parse_ts

SERIES_HOURS = 48
MAX_POINTS = 24
MIN_POINTS = 4
MIN_SPAN_H = 4


def _norm_cdf(x):
    return 0.5 * (1 + math.erf(x / math.sqrt(2)))


def snapshot_points(history, now, hours=SERIES_HOURS):
    """[(hours_ago, snapshot)] inside the window, oldest first."""
    pts = []
    for h in history:
        ago = (now - parse_ts(h["ts"])).total_seconds() / 3600
        if 0 < ago <= hours:
            pts.append((ago, h))
    pts.sort(key=lambda p: -p[0])
    return pts


def _downsample(points, n=MAX_POINTS):
    if len(points) <= n:
        return points
    step = (len(points) - 1) / (n - 1)
    return [points[round(i * step)] for i in range(n)]


def game_series(gid, playing, snaps):
    """[(hours_ago, players)] for one game, current value last."""
    key = str(gid)
    pts = [(ago, s["games"][key]) for ago, s in snaps if key in s["games"]]
    pts.append((0.0, playing))
    return _downsample(pts)


def market_series(current, snaps):
    """Total players of today's chart games through time, coverage-corrected."""
    ids = [str(g["id"]) for g in current]
    cur_total = sum(g["playing"] for g in current)
    pts = []
    for ago, s in snaps:
        present = [i for i in ids if i in s["games"]]
        if len(present) < 0.6 * len(ids):
            continue
        cur_present = sum(g["playing"] for g in current if str(g["id"]) in s["games"])
        past_present = sum(s["games"][i] for i in present)
        if cur_present <= 0:
            continue
        # scale so the series ends on today's full total
        pts.append((ago, past_present * cur_total / cur_present))
    pts.append((0.0, cur_total))
    return _downsample(pts)


def _resample_hourly(points):
    """Linear interpolation of (hours_ago, value) onto a 1h grid, oldest first."""
    xs = [-a for a, _ in points]
    ys = [v for _, v in points]
    start = math.ceil(xs[0])
    grid = []
    j = 0
    for t in range(start, 1):
        while j < len(xs) - 2 and xs[j + 1] < t:
            j += 1
        x0, x1, y0, y1 = xs[j], xs[j + 1], ys[j], ys[j + 1]
        w = 0 if x1 == x0 else (t - x0) / (x1 - x0)
        grid.append(y0 + max(0, min(1, w)) * (y1 - y0))
    return grid


def holt_forecast(points, horizon=24, phi=0.9):
    """Damped Holt on log values. Returns dict or None when the data is too thin."""
    if len(points) < MIN_POINTS or points[0][0] < MIN_SPAN_H:
        return None
    ys = [math.log(max(v, 1) + 50) for v in _resample_hourly(points)]
    if len(ys) < MIN_SPAN_H:
        return None
    best = None
    for alpha in (0.2, 0.35, 0.5, 0.65, 0.8):
        for beta in (0.05, 0.1, 0.2, 0.3):
            level, trend, sse, errs = ys[0], ys[1] - ys[0], 0.0, []
            for y in ys[1:]:
                pred = level + phi * trend
                e = y - pred
                errs.append(e)
                sse += e * e
                new_level = pred + alpha * e
                trend = phi * trend + alpha * beta * e
                level = new_level
            if best is None or sse < best[0]:
                best = (sse, alpha, beta, level, trend, errs)
    _, alpha, beta, level, trend, errs = best
    damp = sum(phi ** k for k in range(1, horizon + 1))
    mu = level + damp * trend
    sigma1 = max(pstdev(errs) if len(errs) > 1 else 0.05, 0.02)
    # variance growth for damped Holt (approximate ARIMA(1,1,2) psi weights)
    var = 1.0
    for j in range(1, horizon):
        cj = alpha * (1 + beta * sum(phi ** k for k in range(1, j + 1)))
        var += cj * cj
    sigma_h = sigma1 * math.sqrt(var)
    now_log = ys[-1]
    pred = math.exp(mu) - 50
    lo = math.exp(mu - 1.2816 * sigma_h) - 50
    hi = math.exp(mu + 1.2816 * sigma_h) - 50
    current = math.exp(now_log) - 50
    p_up = _norm_cdf((mu - now_log) / sigma_h)
    width = (hi - lo) / max(pred, 1)
    span = points[0][0]
    if span >= 24 and width < 0.6:
        conf = "สูง"
    elif span >= 8 and width < 1.2:
        conf = "กลาง"
    else:
        conf = "ต่ำ"
    return {"pred": max(pred, 0), "lo": max(lo, 0), "hi": max(hi, 0),
            "pct": (pred - current) / max(current, 1), "p_up": p_up, "conf": conf}


def heat_index(rows, has_hist):
    """0-100 market temperature from breadth, novelty, quality and freshness."""
    top = sorted(rows, key=lambda r: r["playing"], reverse=True)[:60]
    if not top:
        return 50, "ปกติ", {}
    novelty = sum(1 for r in top if r["age_d"] < 30) / len(top)
    quality = mean(r["rating"] for r in top)
    fresh = sum(1 for r in top if r["upd_h"] < 72) / len(top)
    parts = {"novelty": novelty, "quality": quality, "fresh": fresh}
    score = 0.0
    score += 30 * min(novelty / 0.5, 1)
    score += 20 * max(0, min((quality - 0.75) / 0.2, 1))
    score += 15 * fresh
    moved = [r for r in top if r["g24"] is not None]
    if has_hist and len(moved) >= 10:
        breadth = sum(1 for r in moved if r["g24"] > 0) / len(moved)
        parts["breadth"] = breadth
        score += 35 * breadth
    else:
        score = score / 65 * 100
    score = round(max(0, min(100, score)))
    for limit, name in ((25, "ซบเซา"), (45, "เย็น"), (60, "ปกติ"), (75, "คึกคัก"), (101, "ร้อนแรง")):
        if score < limit:
            return score, name, parts
    return score, "ร้อนแรง", parts
