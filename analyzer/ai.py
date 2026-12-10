"""Optional AI commentary via OpenRouter free models.

Everything here is best-effort: with no OPENROUTER_API_KEY, no free model, a timeout,
or an unparseable reply, `commentary()` returns the previous cached result (if still
fresh) or None, and the rule-based widget is published unchanged.
"""
import json
import os
import re
import urllib.request
from datetime import timedelta

from analyze import parse_ts

API = "https://openrouter.ai/api/v1"
UA = "roblox-intel/1.0"
REFRESH_H = 3          # call the model at most every 3 hours (free tier: 50 requests/day)
MAX_AGE_H = 12         # stop showing cached commentary after this
PREFER = ("nemotron-3-ultra", "gemma-4-31b", "gemma-4-26b", "nemotron-3.5-super", "muse-ember",
          "deepseek", "qwen3", "llama-4", "gpt-oss")
AVOID = ("toolcall", "1.7b", "nano", "-vl", "omni", "lightning")


def _request(url, payload=None, key=None, timeout=30):
    data = json.dumps(payload).encode("utf-8") if payload is not None else None
    req = urllib.request.Request(url, data=data, method="POST" if data else "GET")
    req.add_header("User-Agent", UA)
    req.add_header("Content-Type", "application/json")
    req.add_header("X-Title", "Roblox Intel")
    if key:
        req.add_header("Authorization", "Bearer " + key)
    with urllib.request.urlopen(req, timeout=timeout) as r:
        return json.loads(r.read().decode("utf-8"))


def pick_models(models, n=3):
    """Choose free chat models, best-known families first."""
    free = [m for m in models if str(m.get("id", "")).endswith(":free")
            and not any(a in m["id"] for a in AVOID)
            and (m.get("context_length") or 0) >= 32000]

    def rank(m):
        for i, p in enumerate(PREFER):
            if p in m["id"]:
                return (i, -(m.get("context_length") or 0))
        return (len(PREFER), -(m.get("context_length") or 0))

    return [m["id"] for m in sorted(free, key=rank)[:n]]


def build_prompt(widget):
    """Compact, factual input: only numbers we computed, nothing invented."""
    def game(g):
        fc = g.get("fc") or {}
        return {"name": g["name"], "genre": g["genre"], "players": g["n"], "change24h_pct": g.get("pct"),
                "trend": g.get("trend"), "rating": g["rating"], "info": g["change"],
                "series_oldest_to_now": g.get("s", [])[-12:],
                "forecast24h": fc.get("pv"), "forecast_pct": fc.get("pct"), "p_up": fc.get("up")}

    m = widget.get("market", {})
    data = {
        "market": {"total_players": m.get("total"), "change24h_pct": m.get("pct"), "heat_index": m.get("heat"),
                   "heat_label": m.get("heat_label"), "forecast": m.get("fc")},
        "rising": [game(g) for g in widget.get("rising", [])],
        "falling": [game(g) for g in widget.get("falling", [])],
        "genres": widget.get("genres", []),
        "hot_title_words": widget.get("words", []),
        "dev_news": [{"i": i, "title": n["t"], "age": n["age"], "rule_tag": n["why"]}
                     for i, n in enumerate(widget.get("news", []))],
        "dev_issues": [{"theme": s["t"], "posts": s["n"], "example": s["ex"]} for s in widget.get("issues", [])],
        "rule_based_insights": widget.get("insights", []),
    }
    system = (
        "คุณเป็นนักวิเคราะห์ตลาดเกม Roblox ให้นักพัฒนาเกมชาวไทย ตอบเป็นภาษาไทยกระชับ เป็นธรรมชาติ "
        "ใช้เฉพาะข้อมูลที่ให้มาเท่านั้น ห้ามแต่งตัวเลข ชื่อเกม หรือข่าวที่ไม่มีในข้อมูล "
        "ถ้าเป็นการคาดเดาให้ใช้คำว่า 'น่าจะ' หรือ 'มีแนวโน้ม' และตอบเป็น JSON อย่างเดียว")
    user = (
        "วิเคราะห์ข้อมูลนี้แล้วตอบ JSON ตามรูปแบบ:\n"
        '{"summary": "สรุปภาพรวมตลาดตอนนี้ 1-2 ประโยค",'
        ' "outlook": "ทิศทางตลาด 24-72 ชม. ข้างหน้าและเหตุผล 1-2 ประโยค",'
        ' "movers": [{"name": "ชื่อเกมจากข้อมูล", "why": "เหตุผลที่น่าจะขึ้น/ลง สั้นๆ"}],'
        ' "news": [{"i": เลขข่าว, "tldr": "สรุปข่าวนี้และผลกระทบต่อ dev 1 ประโยค"}],'
        ' "trends": ["แนว/ธีมที่น่าจะมาแรง พร้อมเหตุผลสั้นๆ"],'
        ' "watch": ["สิ่งที่ dev ควรจับตาหรือทำ"]}\n'
        "movers ไม่เกิน 4, news ทุกข่าว, trends 2-3, watch 2-3 แต่ละข้อไม่เกิน 120 ตัวอักษร\n\n"
        "ข้อมูล:\n" + json.dumps(data, ensure_ascii=False))
    return system, user


def parse_reply(text, widget):
    """Extract and sanitize the JSON reply; drop anything referring to unknown games/news."""
    m = re.search(r"\{.*\}", text or "", re.S)
    if not m:
        return None
    try:
        raw = json.loads(m.group(0))
    except json.JSONDecodeError:
        return None

    def clip(s, n=160):
        s = re.sub(r"\s+", " ", str(s or "")).strip()
        return s if len(s) <= n else s[: n - 1] + "…"

    names = {g["name"].lower(): g["name"] for g in widget.get("rising", []) + widget.get("falling", [])}
    movers = []
    for mv in raw.get("movers") or []:
        if not isinstance(mv, dict):
            continue
        name = names.get(str(mv.get("name", "")).strip().lower())
        if name and mv.get("why"):
            movers.append({"name": name, "why": clip(mv["why"], 140)})
    news = {}
    for n in raw.get("news") or []:
        if isinstance(n, dict) and isinstance(n.get("i"), int) and 0 <= n["i"] < len(widget.get("news", [])):
            if n.get("tldr"):
                news[str(n["i"])] = clip(n["tldr"], 140)
    out = {
        "summary": clip(raw.get("summary"), 220),
        "outlook": clip(raw.get("outlook"), 220),
        "movers": movers[:4],
        "news": news,
        "trends": [clip(t, 140) for t in (raw.get("trends") or []) if isinstance(t, str) and t.strip()][:3],
        "watch": [clip(t, 140) for t in (raw.get("watch") or []) if isinstance(t, str) and t.strip()][:3],
    }
    if not out["summary"] and not out["movers"] and not out["trends"]:
        return None
    return out


def call_model(widget, key, models):
    system, user = build_prompt(widget)
    last_err = None
    for model in models:
        try:
            res = _request(API + "/chat/completions", {
                "model": model,
                "messages": [{"role": "system", "content": system}, {"role": "user", "content": user}],
                "temperature": 0.3,
                "max_tokens": 1800,
            }, key=key, timeout=120)
            text = res["choices"][0]["message"]["content"]
            parsed = parse_reply(text, widget)
            if parsed:
                parsed["model"] = res.get("model", model)
                return parsed
            last_err = "unparseable reply from " + model
        except Exception as e:  # noqa: BLE001 - any failure falls through to the next model
            last_err = f"{model}: {type(e).__name__}: {e}"
    raise RuntimeError(last_err or "no model available")


def commentary(widget, cache, now, key=None, force=False, log=print):
    """Return (ai_block_or_None, new_cache)."""
    key = key if key is not None else os.environ.get("OPENROUTER_API_KEY", "").strip()
    cached = cache.get("ai") if isinstance(cache, dict) else None
    cached_at = parse_ts(cache["at"]) if cached and cache.get("at") else None
    fresh = cached_at is not None and now - cached_at < timedelta(hours=REFRESH_H)
    if not key:
        log("ai: OPENROUTER_API_KEY not set, skipping")
    elif force or not fresh:
        try:
            models = pick_models(_request(API + "/models", timeout=30).get("data", []))
            if not models:
                raise RuntimeError("no free model listed")
            ai = call_model(widget, key, models)
            cache = {"at": now.isoformat(timespec="seconds"), "ai": ai}
            cached, cached_at = ai, now
            log(f"ai: ok via {ai['model']}")
        except Exception as e:  # noqa: BLE001
            log(f"ai: failed, keeping rule-based output ({e})")
    if cached and cached_at is not None and now - cached_at < timedelta(hours=MAX_AGE_H):
        block = dict(cached)
        block["age_h"] = round((now - cached_at).total_seconds() / 3600, 1)
        return block, cache
    return None, cache
