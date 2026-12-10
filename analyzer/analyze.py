"""Rule-based analysis engine: statistics + heuristics + Thai narrative. No external AI."""
import math
import re
from collections import Counter, defaultdict
from datetime import datetime, timezone
from statistics import median, pstdev, mean

# ---------------------------------------------------------------- helpers

def parse_ts(s):
    if not s:
        return None
    s = s.replace("Z", "+00:00")
    if "." in s:
        head, tail = s.split(".", 1)
        frac = re.match(r"\d+", tail).group(0)
        rest = tail[len(frac):]
        s = f"{head}.{frac[:6].ljust(6, '0')}{rest}"
    return datetime.fromisoformat(s)


def hours_since(s, now):
    t = parse_ts(s)
    return (now - t).total_seconds() / 3600 if t else 1e9


def decay(hours, half_life):
    return 0.5 ** (max(hours, 0) / half_life)


def zscores(values):
    if len(values) < 2:
        return [0.0] * len(values)
    m, sd = mean(values), pstdev(values)
    return [0.0 if sd == 0 else (v - m) / sd for v in values]


def fmt_num(n):
    n = float(n)
    for div, suf in ((1e9, "B"), (1e6, "M"), (1e3, "K")):
        if abs(n) >= div:
            return f"{n / div:.1f}{suf}".replace(".0", "")
    return f"{int(n)}"


def fmt_pct(x):
    return f"{x * 100:+.0f}%"


def clean_name(name):
    name = re.sub(r"\[[^\]]*\]|\([^)]*\)", " ", name)
    name = re.sub(r"[^\w\s'&-]", " ", name)
    return re.sub(r"\s+", " ", name).strip() or name


def short(text, n):
    return text if len(text) <= n else text[: n - 1].rstrip() + "…"

# ------------------------------------------------------------- taxonomies

NEWS_THEMES = {
    "monetize": ("รายได้/Robux", 1.5, r"monetiz|robux|devex|payout|\bpric|subscription|game ?pass|developer product|commerce|purchas|\bearn|revenue|\bads?\b|rewarded|sponsor"),
    "policy": ("นโยบาย/ความปลอดภัย", 1.4, r"policy|guideline|terms|safety|age|maturity|moderation|compliance|parental|restrict|verification|label"),
    "discovery": ("การค้นพบ/อัลกอริทึม", 1.4, r"discover|recommend|algorithm|sort|charts?|search|home page|explore|thumbnail|ranking|qptr|engagement"),
    "studio": ("Studio/เครื่องมือ", 1.0, r"studio|plugin|editor|assistant|script editor|debugger|team create|tool"),
    "luau": ("Luau/สคริปต์", 1.0, r"luau|script|api\b|type ?check|module|function|library|buffer|task\."),
    "cloud": ("Open Cloud/ข้อมูล", 1.1, r"open cloud|datastore|data store|memory store|messaging|hash map|webhook|cloud"),
    "analytics": ("Analytics", 1.2, r"analytic|dashboard|retention|metrics|funnel|insight|a/b|experiment"),
    "avatar": ("Avatar/UGC", 0.9, r"avatar|ugc|layered|accessor|clothing|marketplace|bundle|emote|catalog"),
    "engine": ("Engine/ประสิทธิภาพ", 1.0, r"engine|physics|render|lighting|performance|memory|streaming|network|replicat|server|mesh|terrain"),
    "social": ("Social/ผู้เล่น", 1.0, r"friend|party|voice|chat|social|group|communit|notification|invite"),
    "ai": ("AI/สร้างอัตโนมัติ", 1.0, r"\bai\b|generat|assistant|cube|llm|text-to"),
}
ACTION_RX = r"deprecat|sunset|remov|breaking|required|must|deadline|migrat|end of|no longer|retir|enforce|disable|chang(?:e|es|ing) to|updates? to (?:the )?(?:policy|guidelines|terms|rates?)"
BETA_RX = r"\bbeta\b|preview|test"
LAUNCH_RX = r"now available|launch|release|introduc|generally available|\bga\b|rolling out|live\b"

BUG_THEMES = {
    "moderation": ("ระบบแบน/มอดเดอเรชัน", r"moderat|ban|terminat|warn|appeal|flag"),
    "datastore": ("DataStore/เซฟข้อมูล", r"datastore|data store|memory ?store|save|data loss|profile"),
    "commerce": ("การซื้อ/Robux", r"purchas|robux|game ?pass|product|payout|devex|transaction|refund|price"),
    "badges": ("Badge/รางวัล", r"badge|award|reward"),
    "studio": ("Studio ค้าง/บั๊ก", r"studio|plugin|crash|freez|editor|publish|team create"),
    "perf": ("แลค/หน่วยความจำ", r"lag|memory|fps|performance|leak|slow|stutter|ping|network|replicat|latency"),
    "physics": ("ฟิสิกส์/เรนเดอร์", r"physics|collision|render|lighting|mesh|texture|shader|terrain|animation"),
    "mobile": ("มือถือ/คอนโซล", r"mobile|ios|android|xbox|playstation|console|touch"),
    "teleport": ("Teleport/เข้าเกม", r"teleport|join|server|matchmak|reserved|kick|disconnect|loading"),
    "audio": ("เสียง/วอยซ์", r"audio|sound|voice|music"),
    "ui": ("UI/ข้อความ", r"\bui\b|\bgui|textlabel|textbox|\bfont|uilist|scrollingframe|screengui"),
    "site": ("เว็บ/Creator Hub", r"website|creator hub|dashboard|analytics|page|search|thumbnail|asset"),
}
OUTAGE_RX = r"outage|is down|are down|not loading|won't load|service unavailable|\b50[0-4]\b|all (?:games|servers|users)|widespread|everyone"


def classify(text, themes, excerpt=""):
    """Title decides; the excerpt is only used when the title gives no theme."""
    t = text.lower()
    hits = [k for k, v in themes.items() if re.search(v[-1], t)]
    if not hits and excerpt:
        e = excerpt.lower()[:300]
        hits = [k for k, v in themes.items() if re.search(v[-1], e)][:1]
    return hits

# ------------------------------------------------------------------ news

def analyze_news(news, now):
    seen, scored = set(), []
    for n in news:
        if n["id"] in seen:
            continue
        seen.add(n["id"])
        age = hours_since(n["created"], now)
        if age > 24 * 21:
            continue
        text = f"{n['title']} {n['excerpt']}"
        themes = classify(n["title"], NEWS_THEMES, n["excerpt"]) or ["engine"]
        weight = max(NEWS_THEMES[t][1] for t in themes)
        engage = math.log1p(n["likes"]) + 0.6 * math.log1p(n["posts"]) + 0.3 * math.log1p(n["views"])
        tl = text.lower()
        action = bool(re.search(ACTION_RX, tl))
        beta = bool(re.search(BETA_RX, tl))
        launch = bool(re.search(LAUNCH_RX, tl))
        score = engage * decay(age, 96) * weight * (1.35 if action else 1.0)
        main = max(themes, key=lambda t: NEWS_THEMES[t][1])
        label = NEWS_THEMES[main][0]
        if action:
            why = f"⚠️ มีการเปลี่ยน/บังคับใช้ ด้าน{label} ตรวจเกมของเราด่วน"
        elif main == "monetize":
            why = "💰 กระทบรายได้โดยตรง ลองดูว่าเพิ่มช่องทางขายได้ไหม"
        elif main == "discovery":
            why = "🔎 กระทบการถูกแนะนำ/ยอดคนเข้า ปรับไอคอน-ธัมบ์-retention"
        elif main == "policy":
            why = "🛡️ เรื่องกฎ/อายุผู้เล่น เช็กเนื้อหาให้ตรงเกณฑ์"
        elif beta:
            why = f"🧪 เบต้า {label} ลองก่อนคู่แข่งได้"
        elif launch:
            why = f"✨ ฟีเจอร์ {label} ใหม่ใช้ได้แล้ว"
        else:
            why = f"ℹ️ อัปเดตด้าน {label}"
        heat = "🔥" if n["likes"] >= 80 or n["posts"] >= 60 else ""
        scored.append({
            "title": n["title"], "url": n["url"], "theme": label, "why": why,
            "age_h": round(age, 1), "likes": n["likes"], "posts": n["posts"],
            "score": round(score, 3), "action": action, "heat": heat,
        })
    scored.sort(key=lambda x: x["score"], reverse=True)
    theme_count = Counter(x["theme"] for x in scored if x["age_h"] <= 24 * 7)
    return scored, theme_count

# ------------------------------------------------------------------ bugs

def analyze_issues(bugs, help_topics, now):
    groups = defaultdict(lambda: {"score": 0.0, "count": 0, "replies": 0, "examples": []})
    outage_hits = 0
    for b in bugs + help_topics:
        age = hours_since(b["last_posted"] or b["created"], now)
        if age > 24 * 10:
            continue
        text = f"{b['title']} {b['excerpt']}"
        themes = classify(b["title"], BUG_THEMES, b["excerpt"]) or ["other"]
        w = (b["likes"] + 2 * b["posts"] + 1) * decay(age, 48) * (1.0 if b["source"] == "bug-reports" else 0.35)
        if b["source"] == "bug-reports" and age < 24 and re.search(OUTAGE_RX, b["title"].lower()):
            outage_hits += 1
        for t in themes[:2]:
            g = groups[t]
            g["score"] += w
            g["count"] += 1
            g["replies"] += b["posts"]
            g["examples"].append((w, b["title"], b["url"]))
    out = []
    total = sum(g["score"] for k, g in groups.items() if k != "other") or 1
    used = set()
    for k, g in sorted(groups.items(), key=lambda kv: kv[1]["score"], reverse=True):
        if k == "other":
            continue
        label = BUG_THEMES[k][0]
        g["examples"].sort(reverse=True)
        ex = next((e for e in g["examples"] if e[1] not in used), g["examples"][0])
        used.add(ex[1])
        share = g["score"] / total
        if share >= 0.3 and g["count"] >= 3:
            sev = "🔴 รุนแรง"
        elif share >= 0.12:
            sev = "🟠 จับตา"
        else:
            sev = "🟡 เล็กน้อย"
        out.append({
            "theme": label, "score": round(g["score"], 1), "share": round(share, 3), "count": g["count"],
            "replies": g["replies"], "severity": sev, "example": ex[1], "url": ex[2],
        })
    return out, outage_hits

# ----------------------------------------------------------------- games

def pick_baseline(history, now, target_h, lo_h, hi_h):
    best, best_d = None, 1e9
    for snap in history:
        age = (now - parse_ts(snap["ts"])).total_seconds() / 3600
        if lo_h <= age <= hi_h and abs(age - target_h) < best_d:
            best, best_d = snap, abs(age - target_h)
    return best


def analyze_games(games, history, now):
    base24 = pick_baseline(history, now, 24, 12, 40)
    base6 = pick_baseline(history, now, 6, 3, 10)
    has_hist = base24 is not None or base6 is not None
    rows = []
    for g in games:
        age_d = hours_since(g["created"], now) / 24
        upd_h = hours_since(g["updated"], now)
        rating = g["up"] / max(g["up"] + g["down"], 1)
        p = g["playing"]
        prev24 = base24["games"].get(str(g["id"])) if base24 else None
        prev6 = base6["games"].get(str(g["id"])) if base6 else None
        g24 = math.log((p + 100) / (prev24 + 100)) if prev24 is not None else None
        g6 = math.log((p + 100) / (prev6 + 100)) if prev6 is not None else None
        intensity = math.log1p(p) - math.log1p(max(g["visits"], 1)) * 0.5
        sorts = g["sorts"]
        rank_sig = 0.0
        if "up-and-coming" in sorts:
            rank_sig += 1.2 * (1 - sorts["up-and-coming"] / 120)
        if "top-trending" in sorts:
            rank_sig += 0.9 * (1 - sorts["top-trending"] / 120)
        rows.append({**g, "age_d": age_d, "upd_h": upd_h, "rating": rating,
                     "g24": g24, "g6": g6, "intensity": intensity, "rank_sig": rank_sig,
                     "prev24": prev24})
    zi = zscores([r["intensity"] for r in rows])
    zr = zscores([r["rank_sig"] for r in rows])
    g24s = [r["g24"] for r in rows if r["g24"] is not None]
    g6s = [r["g6"] for r in rows if r["g6"] is not None]
    m24, s24 = (mean(g24s), pstdev(g24s) or 1) if len(g24s) > 2 else (0, 1)
    m6, s6 = (mean(g6s), pstdev(g6s) or 1) if len(g6s) > 2 else (0, 1)
    for r, a, b in zip(rows, zi, zr):
        newness = 0.8 if r["age_d"] < 30 else (0.3 if r["age_d"] < 90 else 0.0)
        quality = (r["rating"] - 0.85) * 3
        live_ops = 0.3 if r["upd_h"] < 48 else (-0.2 if r["upd_h"] > 24 * 30 else 0)
        if r["g24"] is not None or r["g6"] is not None:
            z24 = (r["g24"] - m24) / s24 if r["g24"] is not None else 0
            z6 = (r["g6"] - m6) / s6 if r["g6"] is not None else 0
            mom = 0.55 * z24 + 0.45 * z6 + 0.25 * b + 0.15 * newness + 0.1 * quality
        else:
            mom = 0.45 * b + 0.35 * a + 0.4 * newness + 0.15 * quality + live_ops
        r["momentum"] = mom
    rows.sort(key=lambda r: r["momentum"], reverse=True)

    def label(r):
        m = r["momentum"]
        if m >= 1.5:
            return "🚀"
        if m >= 0.6:
            return "📈"
        if m <= -1.6:
            return "🔻"
        if m <= -0.7:
            return "📉"
        return "➖"

    def change_text(r):
        if r["g24"] is not None and r["prev24"] is not None:
            pct = (r["playing"] - r["prev24"]) / max(r["prev24"], 1)
            return f"{fmt_pct(pct)} ใน 24ชม."
        if r["age_d"] < 30:
            return f"เกมใหม่ {int(r['age_d'])} วัน"
        return f"อัปเดต {int(r['upd_h'])}ชม.ก่อน" if r["upd_h"] < 72 else "ติดเทรนด์"

    def view(r):
        return {"name": short(clean_name(r["name"]), 26), "playing": fmt_num(r["playing"]),
                "genre": r["genre"], "tag": label(r), "change": change_text(r),
                "rating": f"{r['rating'] * 100:.0f}%", "place": r["place"],
                "id": r["id"], "n": r["playing"],
                "pct": (round((r["playing"] - r["prev24"]) / max(r["prev24"], 1) * 100, 1)
                        if r["prev24"] is not None else None),
                "trend": "up" if r["momentum"] >= 0.6 else ("down" if r["momentum"] <= -0.7 else "flat")}

    min_ccu = 1500
    rising = [view(r) for r in rows if r["playing"] >= min_ccu and r["momentum"] > 0.4][:6]
    falling = []
    if has_hist:
        falling = [view(r) for r in sorted(rows, key=lambda r: r["momentum"])
                   if r["playing"] >= min_ccu and r["momentum"] < -0.7 and r["g24"] is not None][:4]
    return rows, rising, falling, has_hist, base24

# ---------------------------------------------------------------- genres

def analyze_genres(rows, base24, now):
    total = sum(r["playing"] for r in rows) or 1
    by = defaultdict(lambda: {"ccu": 0, "prev": 0, "n": 0, "new": 0, "trend": 0, "top": 0, "games": []})
    have_prev = base24 is not None
    for r in rows:
        g = by[r["genre"]]
        g["ccu"] += r["playing"]
        g["n"] += 1
        g["top"] = max(g["top"], r["playing"])
        g["games"].append(r["name"])
        if r["age_d"] < 45:
            g["new"] += 1
        if "up-and-coming" in r["sorts"] or "top-trending" in r["sorts"]:
            g["trend"] += 1
        if have_prev:
            g["prev"] += r["prev24"] if r["prev24"] is not None else r["playing"]
    prev_total = sum(v["prev"] for v in by.values()) or 1
    out = []
    for name, g in by.items():
        if g["n"] < 3:
            continue
        share = g["ccu"] / total
        dshare = (share - g["prev"] / prev_total) if have_prev else None
        conc = g["top"] / max(g["ccu"], 1)
        newcomer = (g["new"] + 1) / (g["n"] + 4)  # smoothed so tiny genres do not dominate
        size = min(1.0, math.log1p(g["n"]) / math.log(20))
        heat = ((dshare * 25 if dshare is not None else 0) + newcomer * 1.5 + ((g["trend"] + 1) / (g["n"] + 3)) * 0.8) * (0.4 + 0.6 * size) + min(share, 0.4)
        opportunity = heat + (1 - conc) * 0.8 - (0.6 if share > 0.3 else 0)
        out.append({"genre": name, "share": share, "dshare": dshare, "n": g["n"], "new": g["new"],
                    "conc": conc, "heat": heat, "opportunity": opportunity})
    out.sort(key=lambda x: x["heat"], reverse=True)
    return out


STOP = set("the a an of and or to in on for with my your simulator! x 2 3 v2 game roblox new update upd day event".split())


def title_trends(rows):
    hot = [r for r in rows if "up-and-coming" in r["sorts"] or r["age_d"] < 45]
    base = rows
    def toks(rs):
        c = Counter()
        for r in rs:
            words = {w.lower() for w in re.findall(r"[A-Za-z][A-Za-z']+", clean_name(r["name"]))}
            c.update(w for w in words if w not in STOP and len(w) > 2)
        return c
    ch, cb = toks(hot), toks(base)
    nh, nb = max(len(hot), 1), max(len(base), 1)
    lifts = []
    for w, k in ch.items():
        if k < 2:
            continue
        lift = (k / nh) / ((cb[w] + 1) / (nb + 2))
        lifts.append((lift * math.log1p(k), w, k))
    lifts.sort(reverse=True)
    return [(w, k) for _, w, k in lifts[:5]]

# -------------------------------------------------------------- insights

def build_insights(news, issues, outage, rows, genres, words, has_hist):
    cands = []
    if genres:
        g = genres[0]
        if g["dshare"] is not None and g["dshare"] > 0.005:
            cands.append((3 + g["dshare"] * 100, f"🔥 แนว {g['genre']} มาแรงสุด ส่วนแบ่งผู้เล่น {g['share']*100:.0f}% ({g['dshare']*100:+.1f} จุด/24ชม.)"))
        else:
            cands.append((2.5, f"🔥 แนว {g['genre']} ร้อนสุดตอนนี้ เกมใหม่ {g['new']} จาก {g['n']} เกมที่ติดชาร์ต"))
        opp = max(genres, key=lambda x: x["opportunity"])
        if opp["conc"] < 0.6:
            cands.append((2.4, f"🎯 โอกาส: แนว {opp['genre']} ยังไม่มีเจ้าตลาด (เกมอันดับ 1 ถือ {opp['conc']*100:.0f}%) เกมใหม่แทรกได้"))
        sat = [x for x in genres if x["share"] > 0.25 and x["conc"] > 0.6]
        if sat:
            s = sat[0]
            cands.append((1.6, f"⚠️ แนว {s['genre']} อิ่มตัว เกมเดียวครอง {s['conc']*100:.0f}% ของแนว แข่งยาก"))
    rising_new = [r for r in rows if r["momentum"] > 0.6 and r["age_d"] < 30]
    if len(rising_new) >= 2:
        cands.append((2.2, f"🆕 เกมอายุไม่ถึงเดือนติดขาขึ้น {len(rising_new)} เกม ตลาดยังเปิดรับเกมใหม่"))
    rising = [r for r in rows if r["momentum"] > 0.6]
    if rising:
        med_upd = median(r["upd_h"] for r in rising)
        if med_upd < 72:
            cands.append((2.0, f"🔁 เกมขาขึ้นอัปเดตเฉลี่ยทุก {med_upd:.0f}ชม. ควรออกอัปเดตถี่"))
        tagged = sum(1 for r in rising if re.search(r"\[|upd|event|day \d", r["name"].lower()))
        if tagged / len(rising) >= 0.4:
            cands.append((1.8, f"🏷️ {tagged}/{len(rising)} เกมขาขึ้นใส่แท็ก [UPD]/อีเวนต์ในชื่อ ช่วยดึงคน"))
    if words:
        w = ", ".join(f"{a}" for a, _ in words[:3])
        cands.append((1.9, f"🔤 คำในชื่อเกมที่กำลังฮิต: {w}"))
    if issues:
        top = issues[0]
        if top["share"] >= 0.12:
            cands.append((2.3 + top["score"] / 100, f"🐞 ปัญหาที่ dev เจอมากสุด: {top['theme']} ({top['count']} กระทู้) {top['severity']}"))
    if outage >= 4:
        cands.append((3.0, f"🚨 มีรายงานใช้งานไม่ได้ {outage} เรื่องใน 24ชม. อาจมีระบบล่ม"))
    acts = [n for n in news if n["action"] and n["age_h"] < 24 * 7]
    if acts:
        cands.append((2.8, f"📢 มีประกาศที่ต้องปรับเกม: {short(acts[0]['title'], 48)}"))
    cands.sort(key=lambda x: x[0], reverse=True)
    out, seen = [], set()
    for _, t in cands:
        key = t[:6]
        if key not in seen:
            out.append(t)
            seen.add(key)
    return out[:5]


def headline(news, issues, outage, rising, genres):
    if outage >= 6:
        return "🚨 วันนี้มีรายงานระบบ Roblox มีปัญหาหลายเรื่อง เช็กเกมด่วน"
    acts = [n for n in news if n["action"] and n["age_h"] < 72]
    if acts:
        return f"📢 {short(acts[0]['title'], 60)}"
    if rising and rising[0]["tag"] == "🚀":
        return f"🚀 {rising[0]['name']} กำลังพุ่ง ({rising[0]['playing']} คน)"
    if genres:
        return f"🔥 แนว {genres[0]['genre']} กำลังมาแรง"
    return "Roblox Intel"
