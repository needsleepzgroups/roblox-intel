"""Data collection from public Roblox and DevForum endpoints (stdlib only)."""
import json
import time
import urllib.error
import urllib.parse
import urllib.request
import uuid

UA = {"User-Agent": "roblox-intel/1.0 (+widget analyzer)", "Accept": "application/json"}

DEVFORUM = "https://devforum.roblox.com"
NEWS_CATEGORIES = {36: "announcements", 193: "news-alerts", 62: "release-notes"}
BUG_FEED = "/c/bug-reports/10/l/latest.json"
DEV_HELP_FEED = "/c/help-and-feedback/54/l/latest.json"


def get_json(url, retries=4, timeout=25):
    last = None
    for i in range(retries):
        try:
            req = urllib.request.Request(url, headers=UA)
            with urllib.request.urlopen(req, timeout=timeout) as r:
                return json.loads(r.read().decode("utf-8"))
        except urllib.error.HTTPError as e:
            last = e
            if e.code == 429:  # rate limited: honour Retry-After, else back off harder
                wait = e.headers.get("Retry-After") if e.headers else None
                time.sleep(min(float(wait), 30) if wait and wait.isdigit() else 6 * (i + 1))
                continue
            if 400 <= e.code < 500:
                break
            time.sleep(2 * (i + 1))
        except Exception as e:  # network errors are retried, then surfaced
            last = e
            time.sleep(2 * (i + 1))
    raise RuntimeError(f"fetch failed: {url}: {last}")


def _topics(path, source):
    data = get_json(DEVFORUM + path)
    out = []
    for t in data.get("topic_list", {}).get("topics", []):
        if t.get("pinned") or t.get("title", "").startswith("About the "):
            continue
        out.append({
            "id": t["id"],
            "title": t.get("title", ""),
            "slug": t.get("slug", ""),
            "url": f"{DEVFORUM}/t/{t.get('slug', '')}/{t['id']}",
            "category_id": t.get("category_id"),
            "created": t.get("created_at"),
            "last_posted": t.get("last_posted_at") or t.get("bumped_at"),
            "posts": t.get("posts_count", 0),
            "likes": t.get("like_count", 0),
            "views": t.get("views", 0),
            "excerpt": t.get("excerpt", "") or "",
            "source": source,
        })
    return out


def fetch_devforum():
    news = []
    for cid, slug in NEWS_CATEGORIES.items():
        try:
            news += _topics(f"/c/updates/{slug}/{cid}.json", slug)
        except RuntimeError as e:
            print("warn:", e)
    bugs = _topics(BUG_FEED, "bug-reports")
    try:
        help_topics = _topics(DEV_HELP_FEED, "help")
    except RuntimeError as e:
        print("warn:", e)
        help_topics = []
    return {"news": news, "bugs": bugs, "help": help_topics}


SKIP_SORTS = ("filters", "music-top-100", "more-when-you-subscribe")
PASS_TOP = 120      # games (by players) that get game-pass pricing
CREATOR_TOP = 150   # games (by players) whose creator fan base is looked up


def _explore(country, sid, max_pages=8):
    """Every game sort on the Explore page (all pages) for one country."""
    out, tok = [], ""
    for _ in range(max_pages):
        url = f"https://apis.roblox.com/explore-api/v1/get-sorts?sessionId={sid}&device=computer&country={country}"
        if tok:
            url += "&sortsPageToken=" + urllib.parse.quote(tok)
        r = get_json(url)
        out += [s for s in r.get("sorts", []) if s.get("contentType") == "Games"]
        tok = r.get("nextSortsPageToken") or ""
        if not tok:
            break
    return out


def _quiet(url):
    try:
        return get_json(url, retries=2, timeout=20)
    except RuntimeError:
        return None


def _passes(uid):
    r = _quiet(f"https://apis.roblox.com/game-passes/v1/universes/{uid}/game-passes?passView=Full&pageSize=100")
    if r is None:
        return None
    prices = sorted(p.get("price") or 0 for p in r.get("gamePasses", []) if p.get("isForSale") and (p.get("price") or 0) > 0)
    return prices


def _fans(kind, cid):
    if kind == "Group":
        r = _quiet(f"https://groups.roblox.com/v1/groups/{cid}")
        return (r or {}).get("memberCount")
    r = _quiet(f"https://friends.roblox.com/v1/users/{cid}/followers/count")
    return (r or {}).get("count")


def fetch_fx():
    """USD->THB from a free no-key FX feed; None if unavailable."""
    r = _quiet("https://open.er-api.com/v6/latest/USD")
    try:
        return float(r["rates"]["THB"])
    except (TypeError, KeyError, ValueError):
        return None


def fetch_games():
    sid = uuid.uuid4()
    membership = {}  # universeId -> {sortId: rank}
    base = {}
    sort_names = {}
    for country in ("all", "th"):
        try:
            sorts = _explore(country, sid)
        except RuntimeError as e:
            if country == "all":
                raise
            print("warn:", e)
            continue
        for s in sorts:
            sid_ = s.get("sortId", "")
            if any(sid_.startswith(x) for x in SKIP_SORTS):
                continue
            key = sid_ if country == "all" else f"th:{sid_}"
            sort_names[key] = (s.get("sortDisplayName") or sid_) + (" (ไทย)" if country == "th" else "")
            for rank, g in enumerate(s.get("games", []), start=1):
                if g.get("isSponsored"):
                    continue
                u = g["universeId"]
                membership.setdefault(u, {})[key] = rank
                base.setdefault(u, g)
    ids = list(base)
    details, votes = {}, {}
    for i in range(0, len(ids), 50):
        chunk = ",".join(str(x) for x in ids[i:i + 50])
        for d in get_json(f"https://games.roblox.com/v1/games?universeIds={chunk}").get("data", []):
            details[d["id"]] = d
        time.sleep(0.6)
        for v in get_json(f"https://games.roblox.com/v1/games/votes?universeIds={chunk}").get("data", []):
            votes[v["id"]] = v
        time.sleep(0.6)
    games = []
    for u in ids:
        b, d, v = base[u], details.get(u, {}), votes.get(u, {})
        up = v.get("upVotes", b.get("totalUpVotes", 0)) or 0
        down = v.get("downVotes", b.get("totalDownVotes", 0)) or 0
        cr = d.get("creator") or {}
        games.append({
            "id": u,
            "place": b.get("rootPlaceId"),
            "name": d.get("name") or b.get("name", ""),
            "playing": d.get("playing", b.get("playerCount", 0)) or 0,
            "visits": d.get("visits", 0) or 0,
            "favorites": d.get("favoritedCount", 0) or 0,
            "genre": d.get("genre_l1") or b.get("genreL1") or "Other",
            "subgenre": d.get("genre_l2") or "",
            "created": d.get("created"),
            "updated": d.get("updated"),
            "up": up,
            "down": down,
            "sorts": membership[u],
            "price": d.get("price") or 0,
            "max": d.get("maxPlayers") or 0,
            "creator": cr.get("name", ""),
            "creator_type": cr.get("type", ""),
            "creator_id": cr.get("id", 0),
            "verified": bool(cr.get("hasVerifiedBadge")),
        })
    _enrich(games)
    return games, sort_names


def _enrich(games):
    """Game-pass prices and creator fan base for the biggest games (parallel, best effort)."""
    from concurrent.futures import ThreadPoolExecutor
    top = sorted(games, key=lambda g: g["playing"], reverse=True)
    with ThreadPoolExecutor(4) as ex:
        pass_res = dict(zip([g["id"] for g in top[:PASS_TOP]], ex.map(_passes, [g["id"] for g in top[:PASS_TOP]])))
        creators = {}
        for g in top[:CREATOR_TOP]:
            if g["creator_id"]:
                creators.setdefault((g["creator_type"], g["creator_id"]), None)
        fans = dict(zip(creators, ex.map(lambda k: _fans(*k), creators)))
    for g in games:
        p = pass_res.get(g["id"])
        if p is not None:
            g["passes"] = p
        f = fans.get((g["creator_type"], g["creator_id"]))
        if f is not None:
            g["fans"] = f
