"""Data collection from public Roblox and DevForum endpoints (stdlib only)."""
import json
import time
import urllib.request
import uuid

UA = {"User-Agent": "roblox-intel/1.0 (+widget analyzer)", "Accept": "application/json"}

DEVFORUM = "https://devforum.roblox.com"
NEWS_CATEGORIES = {36: "announcements", 193: "news-alerts", 62: "release-notes"}
BUG_FEED = "/c/bug-reports/10/l/latest.json"
DEV_HELP_FEED = "/c/help-and-feedback/54/l/latest.json"
SORTS_WANTED = ("top-trending", "up-and-coming", "top-playing-now", "top-revisited", "fun-with-friends")


def get_json(url, retries=3, timeout=25):
    last = None
    for i in range(retries):
        try:
            req = urllib.request.Request(url, headers=UA)
            with urllib.request.urlopen(req, timeout=timeout) as r:
                return json.loads(r.read().decode("utf-8"))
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


def fetch_games():
    sid = uuid.uuid4()
    sorts = get_json(f"https://apis.roblox.com/explore-api/v1/get-sorts?sessionId={sid}&device=computer&country=all")
    membership = {}  # universeId -> {sortId: rank}
    base = {}
    for s in sorts.get("sorts", []):
        sid_ = s.get("sortId")
        if sid_ not in SORTS_WANTED:
            continue
        for rank, g in enumerate(s.get("games", []), start=1):
            if g.get("isSponsored"):
                continue
            u = g["universeId"]
            membership.setdefault(u, {})[sid_] = rank
            base.setdefault(u, g)
    ids = list(base)
    details, votes = {}, {}
    for i in range(0, len(ids), 50):
        chunk = ",".join(str(x) for x in ids[i:i + 50])
        for d in get_json(f"https://games.roblox.com/v1/games?universeIds={chunk}").get("data", []):
            details[d["id"]] = d
        for v in get_json(f"https://games.roblox.com/v1/games/votes?universeIds={chunk}").get("data", []):
            votes[v["id"]] = v
    games = []
    for u in ids:
        b, d, v = base[u], details.get(u, {}), votes.get(u, {})
        up = v.get("upVotes", b.get("totalUpVotes", 0)) or 0
        down = v.get("downVotes", b.get("totalDownVotes", 0)) or 0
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
        })
    return games
