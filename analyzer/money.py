"""Rough creator-earnings and valuation estimates (USD/THB) from public signals.

Roblox does not publish per-game revenue. The estimate is calibrated on platform totals:
creators earned roughly $0.9-1.0B in a year while Roblox averaged ~8-9M concurrent users,
i.e. about $0.30 of creator earnings per average concurrent player per day. Each game is then
scaled by public monetization signals (Top Earning rank, game passes, paid access, genre).
The result is an order-of-magnitude range, not an accounting figure.
"""
import statistics

DEVEX_USD = 0.0038          # USD per Robux through Developer Exchange
USD_PER_CCU_DAY = 0.30      # platform-average creator earnings per avg concurrent player per day
FX_FALLBACK = 34.0          # USD->THB if the FX feed is down
GENRE = {"RPG": 1.25, "Simulation": 1.2, "Strategy": 1.1, "Survival": 1.1, "Action": 1.0, "Adventure": 1.0,
         "Shooter": 1.0, "Roleplay & Avatar Sim": 0.9, "Sports & Racing": 0.9, "Party & Casual": 0.75,
         "Obby & Platformer": 0.7, "Puzzle": 0.7, "Entertainment": 0.6, "Utility & Other": 0.5, "Education": 0.4}


def monetization(g):
    """Multiplier vs the platform average and the reasons behind it."""
    m, why = GENRE.get(g.get("genre"), 0.9), []
    sorts = g.get("sorts") or {}
    rank = sorts.get("top-earning")
    if rank:
        boost = 1 + 1.5 * max(0.0, 1 - rank / 100)
        m *= boost
        why.append(f"ติด Top Earning อันดับ {rank}")
    passes = g.get("passes")
    if passes is not None:
        if not passes:
            m *= 0.6
            why.append("ไม่มี Game Pass ขาย")
        else:
            med, top = statistics.median(passes), max(passes)
            if len(passes) >= 10 or top >= 2000:
                m *= 1.3
                why.append(f"{len(passes)} Game Pass (แพงสุด {top} R$)")
            elif len(passes) <= 2 and med < 100:
                m *= 0.8
    if (g.get("price") or 0) > 0:
        m *= 1.5
        why.append(f"เสียเงินเข้า {g['price']} R$")
    return max(0.25, min(4.5, m)), why


def norm_factor(pairs):
    """CCU-weighted mean multiplier, so tracked games sum back to the platform-average rate."""
    w = sum(c for _, c in pairs)
    return (sum(m * c for m, c in pairs) / w) if w > 0 else 1.0


def estimate(g, avg_ccu, pct24=None, norm=1.0):
    """Daily creator earnings range (USD), Robux equivalent, valuation range and 24h impact."""
    m, why = monetization(g)
    m /= max(norm, 0.1)
    mid = max(avg_ccu, 0) * USD_PER_CCU_DAY * m
    age_d = g.get("age_d", 365)
    rating = g.get("rating", 0.8)
    mult = 2.0
    if age_d < 90:
        mult -= 0.9          # unproven longevity
    elif age_d > 3 * 365:
        mult -= 0.3          # mature title, slower decay assumed
    if rating >= 0.88:
        mult += 0.3
    if pct24 is not None and pct24 > 10:
        mult += 0.3
    val = mid * 365 * max(mult, 0.8)
    out = {"rev": [round(mid * 0.5), round(mid), round(mid * 2)],
           "rbx": round(mid / DEVEX_USD),
           "val": [round(val * 0.4), round(val), round(val * 1.8)],
           "mon": round(m, 2), "mwhy": why}
    if pct24 is not None:
        out["dr"] = round(mid - mid / (1 + pct24 / 100)) if pct24 > -99 else None
    return out


def avg_ccu(series, current):
    """Average concurrent players over the recorded window (current value if too short)."""
    if series and len(series) >= 4:
        return sum(series) / len(series)
    return current


def fx_block(thb):
    return {"thb": round(thb or FX_FALLBACK, 3), "live": bool(thb), "devex": DEVEX_USD,
            "ccu_usd": USD_PER_CCU_DAY}
