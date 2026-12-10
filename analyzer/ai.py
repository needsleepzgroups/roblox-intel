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
DAILY_BUDGET = 45      # OpenRouter free tier: 50 requests/day; keep a little headroom
PROBE_RESERVE = 10     # stop probing when fewer requests than this remain today
RETEST_H = 24          # re-test every model about once a day
MAX_FALLBACK = 4       # models tried in ranking order for one commentary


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


def free_models(models):
    """Every free text-chat model OpenRouter lists right now."""
    out = {}
    for m in models:
        mid = str(m.get("id", ""))
        if not mid.endswith(":free"):
            continue
        arch = m.get("architecture") or {}
        outs = arch.get("output_modalities") or ["text"]
        if "text" not in outs or (m.get("context_length") or 0) < 16000:
            continue
        out[mid] = m.get("context_length") or 0
    return out


def prior(mid):
    """Score for a model we have not tested yet: known strong families first, tiny/special ones last."""
    for i, p in enumerate(PREFER):
        if p in mid:
            return 45 - i
    return 15 if any(a in mid for a in AVOID) else 30


def score(st):
    """0-100 from reliability (Bayesian), answer quality and speed; recent failure is penalised."""
    tries = st.get("tries", 0)
    if not tries:
        return prior(st["id"])
    ok = st.get("ok", 0)
    rel = (ok + 1) / (tries + 2)
    qual = st.get("q_sum", 0) / ok if ok else 0
    lat = st.get("lat_sum", 0) / ok if ok else 120
    speed = max(0.0, 1 - lat / 90)
    sc = 100 * (0.5 * rel + 0.4 * qual + 0.1 * speed)
    if st.get("last_fail") and (not st.get("last_ok") or st["last_fail"] > st["last_ok"]):
        sc *= 0.7
    return round(sc, 1)


def ranked(reg):
    live = [st for st in reg.values() if not st.get("gone")]
    return sorted(live, key=lambda st: (-score(st), st["id"]))


def pick_models(models, n=3):
    """Back-compat helper: best-known free models by prior only."""
    reg = {mid: {"id": mid} for mid in free_models(models)}
    return [st["id"] for st in ranked(reg)][:n]


def quality(parsed, widget):
    """0-1: how complete and how Thai the structured answer is."""
    if not parsed:
        return 0.0
    n_news = max(len(widget.get("news", [])), 1)
    parts = [bool(parsed.get("summary")), bool(parsed.get("outlook")),
             min(len(parsed.get("movers", [])), 3) / 3, min(len(parsed.get("news", {})) / n_news, 1),
             min(len(parsed.get("trends", [])), 2) / 2, min(len(parsed.get("watch", [])), 2) / 2]
    text = " ".join([parsed.get("summary", ""), parsed.get("outlook", "")] + parsed.get("trends", []))
    letters = [c for c in text if c.isalpha()]
    thai = sum(1 for c in letters if "\u0e00" <= c <= "\u0e7f") / len(letters) if letters else 0
    return round(0.75 * sum(parts) / len(parts) + 0.25 * min(thai / 0.6, 1), 3)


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


def _loads_lenient(text):
    """JSON object from a reply: strips fences/prose, and closes a reply cut off by max_tokens."""
    text = text or ""
    start = text.find("{")
    if start < 0:
        return None
    end = text.rfind("}")
    if end > start:
        try:
            return json.loads(text[start:end + 1])
        except json.JSONDecodeError:
            pass
    body = text[start:]
    # walk the text, remembering open brackets and whether we are inside a string
    stack, in_str, esc, last_safe = [], False, False, 0
    for i, ch in enumerate(body):
        if in_str:
            if esc:
                esc = False
            elif ch == "\\":
                esc = True
            elif ch == '"':
                in_str = False
            continue
        if ch == '"':
            in_str = True
        elif ch in "{[":
            stack.append("}" if ch == "{" else "]")
        elif ch in "}]":
            if stack:
                stack.pop()
            last_safe = i + 1
        elif ch == ",":
            last_safe = i
    for cut in (len(body), last_safe):
        frag = body[:cut]
        if in_str and cut == len(body):
            frag += '"'
        st, s2, e2 = [], False, False
        for ch in frag:
            if s2:
                if e2:
                    e2 = False
                elif ch == "\\":
                    e2 = True
                elif ch == '"':
                    s2 = False
                continue
            if ch == '"':
                s2 = True
            elif ch in "{[":
                st.append("}" if ch == "{" else "]")
            elif ch in "}]" and st:
                st.pop()
        try:
            return json.loads(frag.rstrip().rstrip(",") + "".join(reversed(st)))
        except json.JSONDecodeError:
            continue
    return None


def parse_reply(text, widget):
    """Extract and sanitize the JSON reply; drop anything referring to unknown games/news."""
    raw = _loads_lenient(text)
    if not isinstance(raw, dict):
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


def _try(model, widget, key, reg, now):
    """One real request; records the outcome in the registry. Returns parsed block or None."""
    import time
    st = reg.setdefault(model, {"id": model})
    st["tries"] = st.get("tries", 0) + 1
    st["last_try"] = now.isoformat(timespec="seconds")
    system, user = build_prompt(widget)
    t0 = time.time()
    try:
        res = _request(API + "/chat/completions", {
            "model": model,
            "messages": [{"role": "system", "content": system}, {"role": "user", "content": user}],
            "temperature": 0.3,
            "max_tokens": 6000,
            "response_format": {"type": "json_object"},
            "reasoning": {"effort": "low", "exclude": True},
        }, key=key, timeout=150)
        if res.get("error"):
            raise RuntimeError(str(res["error"].get("message", res["error"]))[:120])
        choice = res["choices"][0]
        msg = choice.get("message") or {}
        text = msg.get("content") or ""
        parsed = parse_reply(text, widget)
        if not parsed and msg.get("reasoning"):
            parsed = parse_reply(msg["reasoning"], widget)   # some models put the answer in reasoning
        if not parsed:
            snippet = re.sub(r"\s+", " ", text)[:80]
            raise ValueError(f"JSON ใช้ไม่ได้ (finish={choice.get('finish_reason')}, {len(text)} ตัวอักษร: {snippet})")
    except Exception as e:  # noqa: BLE001 - every failure is data for the ranking
        st["last_fail"] = now.isoformat(timespec="seconds")
        st["err"] = _short_err(e)
        return None
    st["ok"] = st.get("ok", 0) + 1
    st["q_sum"] = round(st.get("q_sum", 0) + quality(parsed, widget), 3)
    st["lat_sum"] = round(st.get("lat_sum", 0) + (time.time() - t0), 1)
    st["last_ok"] = now.isoformat(timespec="seconds")
    st["err"] = ""
    parsed["model"] = res.get("model", model)
    return parsed


def _short_err(e):
    msg = str(e)
    if "429" in msg:
        return "ติดลิมิต (429)"
    if "404" in msg:
        return "ไม่พบโมเดล (404)"
    if "timed out" in msg.lower() or "timeout" in msg.lower():
        return "หมดเวลา"
    return (type(e).__name__ + ": " + msg)[:90]


def call_model(widget, key, models, reg=None, now=None):
    """Try models in order until one gives a usable answer."""
    from datetime import datetime, timezone
    reg = {} if reg is None else reg
    now = now or datetime.now(timezone.utc)
    for model in models:
        parsed = _try(model, widget, key, reg, now)
        if parsed:
            return parsed
    raise RuntimeError("ทุกโมเดลล้ม: " + "; ".join(f"{m}: {reg.get(m, {}).get('err', '')}" for m in models))


def refresh_registry(reg, listed, now):
    """Add newly listed free models, mark vanished ones gone (dropped after 3 days)."""
    stamp = now.isoformat(timespec="seconds")
    for mid, ctx in listed.items():
        st = reg.setdefault(mid, {"id": mid, "added": stamp})
        st["ctx"] = ctx
        st.pop("gone", None)
    for mid in list(reg):
        if mid not in listed:
            reg[mid].setdefault("gone", stamp)
            if now - parse_ts(reg[mid]["gone"]) > timedelta(days=3):
                del reg[mid]
    return reg


def _budget(cache, now):
    day = now.strftime("%Y-%m-%d")
    if cache.get("day") != day:
        cache["day"], cache["calls"] = day, 0
    return DAILY_BUDGET - cache.get("calls", 0)


def _probe_target(reg, now, exclude):
    """Untested models first (best prior), then the stalest tested one older than RETEST_H."""
    live = [st for st in reg.values() if not st.get("gone") and st["id"] not in exclude]
    fresh = sorted([st for st in live if not st.get("tries")], key=lambda st: -prior(st["id"]))
    if fresh:
        return fresh[0]["id"]
    stale = [st for st in live if now - parse_ts(st["last_try"]) > timedelta(hours=RETEST_H)]
    stale.sort(key=lambda st: st["last_try"])
    return stale[0]["id"] if stale else None


def leaderboard(cache, current=None):
    reg = (cache or {}).get("models", {})
    out = []
    for st in sorted(reg.values(), key=lambda st: (bool(st.get("gone")), -score(st), st["id"])):
        tries, ok = st.get("tries", 0), st.get("ok", 0)
        if st.get("gone"):
            status = "เลิกให้บริการ"
        elif st["id"] == current or (current and current.startswith(st["id"].replace(":free", ""))):
            status = "ใช้งานอยู่"
        elif not tries:
            status = "รอทดสอบ"
        elif st.get("last_fail") and (not st.get("last_ok") or st["last_fail"] > st["last_ok"]):
            status = "ล้มล่าสุด"
        else:
            status = "ใช้ได้"
        out.append({"id": st["id"], "status": status, "score": score(st), "tries": tries, "ok": ok,
                    "quality": round(st.get("q_sum", 0) / ok, 3) if ok else 0,
                    "latency": round(st.get("lat_sum", 0) / ok, 1) if ok else 0,
                    "err": st.get("err", "") if status in ("ล้มล่าสุด",) else "", "ctx": st.get("ctx", 0)})
    return out


def commentary(widget, cache, now, key=None, force=False, log=print):
    """Return (ai_block_or_None, new_cache). The cache also holds the model registry and daily budget."""
    key = key if key is not None else os.environ.get("OPENROUTER_API_KEY", "").strip()
    cache = dict(cache) if isinstance(cache, dict) else {}
    cached = cache.get("ai")
    cached_at = parse_ts(cache["at"]) if cached and cache.get("at") else None
    fresh = cached_at is not None and now - cached_at < timedelta(hours=REFRESH_H)
    reg = cache.setdefault("models", {})
    try:
        listed = free_models(_request(API + "/models", timeout=30).get("data", []))
        if listed:
            refresh_registry(reg, listed, now)
            log(f"ai: {len(listed)} free models listed")
    except Exception as e:  # noqa: BLE001
        log(f"ai: model list unavailable ({e})")
    if not key:
        log("ai: OPENROUTER_API_KEY not set, skipping")
    else:
        tried = set()
        if force or not fresh:
            order = [st["id"] for st in ranked(reg)][:MAX_FALLBACK]
            budget = _budget(cache, now)
            order = order[:max(budget, 0)]
            if not order:
                log("ai: no model or daily budget used up")
            for model in order:
                cache["calls"] = cache.get("calls", 0) + 1
                tried.add(model)
                ai = _try(model, widget, key, reg, now)
                if ai:
                    cache["at"], cache["ai"] = now.isoformat(timespec="seconds"), ai
                    cached, cached_at = ai, now
                    log(f"ai: ok via {ai['model']} (score {score(reg[model])})")
                    break
                log(f"ai: {model} failed: {reg[model].get('err')}")
            else:
                if order:
                    log("ai: all candidates failed, keeping rule-based output")
        if _budget(cache, now) > PROBE_RESERVE:
            target = _probe_target(reg, now, tried)
            if target:
                cache["calls"] = cache.get("calls", 0) + 1
                res = _try(target, widget, key, reg, now)
                log(f"ai: probe {target}: " + ("ok, quality %.2f" % quality(res, widget) if res else reg[target].get("err", "")))
                if res and (not cached or cached_at is None or now - cached_at >= timedelta(hours=REFRESH_H)):
                    cache["at"], cache["ai"] = now.isoformat(timespec="seconds"), res
                    cached, cached_at = res, now
    if cached and cached_at is not None and now - cached_at < timedelta(hours=MAX_AGE_H):
        block = dict(cached)
        block["age_h"] = round((now - cached_at).total_seconds() / 3600, 1)
        return block, cache
    return None, cache
