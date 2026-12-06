"""Public catalogue lookup only. No audio extraction, login or access overrides."""
import functools
import json
import re
import sys
import unicodedata

ID = re.compile(r"^[A-Za-z0-9_-]{11}$")

BROWSE = re.compile(r"^[A-Za-z0-9_-]{2,180}$")

def collections(items, kind):
    output, seen = [], set()
    for item in items:
        if not isinstance(item, dict):
            continue
        key = item.get("browseId")
        title = item.get("title") or item.get("artist")
        if not isinstance(key, str) or not BROWSE.fullmatch(key) or key in seen or not isinstance(title, str) or not title.strip():
            continue
        artists = ", ".join(a["name"] for a in (item.get("artists") or []) if isinstance(a, dict) and isinstance(a.get("name"), str))
        output.append(dict(id=key, kind=kind, title=title[:400], artist=(artists or str(item.get("author") or ""))[:400], album=str(item.get("year") or "")[:30], duration=0))
        seen.add(key)
        if len(output) >= 30:
            break
    return output

def browse(yt, key, kind):
    if not BROWSE.fullmatch(key):
        return []
    if kind == "album":
        data = yt.get_album(key)
        tracks = data.get("tracks") or []
        for track in tracks:
            if isinstance(track, dict):
                if not track.get("artists"):
                    track["artists"] = data.get("artists") or []
                if not track.get("album"):
                    track["album"] = {"name": data.get("title") or ""}
        return normalize(tracks, limit=None)
    if kind == "playlist":
        return normalize(yt.get_playlist(key[2:] if key.startswith("VL") else key, limit=None).get("tracks") or [], limit=None)
    data = yt.get_artist(key)
    def section(name):
        value = data.get(name) or {}
        return value.get("results") or [] if isinstance(value, dict) else []
    tracks = section("songs")
    for track in tracks:
        if isinstance(track, dict) and not track.get("artists") and data.get("name"):
            track["artists"] = [{"name": data["name"]}]
    return normalize(tracks, limit=30) + collections(section("albums")+section("singles"), "album")

def normalize(items, limit=20):
    result, seen = [], set()
    for item in items:
        if not isinstance(item, dict) or item.get("isAvailable") is False:
            continue
        video_id = item.get("videoId")
        if not isinstance(video_id, str) or not ID.fullmatch(video_id) or video_id in seen:
            continue
        title = item.get("title")
        artists = [a["name"] for a in (item.get("artists") or [])
                   if isinstance(a, dict) and isinstance(a.get("name"), str) and a["name"]]
        if not isinstance(title, str) or not title.strip() or not artists:
            continue
        duration = item.get("duration_seconds")
        if not isinstance(duration, (int, float)) or isinstance(duration, bool):
            try:
                duration = 0
                for part in (item.get("duration") or "").split(":"):
                    duration = duration * 60 + int(part)
            except (TypeError, ValueError):
                duration = 0
        album = item.get("album") or {}
        if not isinstance(album, dict):
            album = {}
        result.append(dict(id=video_id, title=title[:400], artist=", ".join(artists)[:400],
                           album=str(album.get("name") or "")[:400],
                           duration=max(0, min(int(duration), 86400)), kind="song"))
        seen.add(video_id)
        if limit is not None and len(result) >= limit:
            break
    return result

def rank(query, hits):
    from rapidfuzz.distance import Levenshtein
    def normalized(s):
        return " ".join(unicodedata.normalize("NFKC", s).casefold().split())
    target = normalized(query)
    return sorted(hits, key=lambda h: max(
        Levenshtein.normalized_similarity(target, normalized(h["title"]+" "+h["artist"])),
        Levenshtein.normalized_similarity(target, normalized(h["artist"]+" "+h["title"])),
        Levenshtein.normalized_similarity(target, normalized(h["title"])),
    ), reverse=True)

def lyrics_for(yt, video_id):
    if not ID.fullmatch(video_id):
        return []
    watch = yt.get_watch_playlist(videoId=video_id, limit=1)
    tracks = watch.get("tracks") or []
    if not tracks or tracks[0].get("videoId") != video_id:
        return []
    key = watch.get("lyrics")
    if not isinstance(key,str) or not key.startswith("MPLYt") or not BROWSE.fullmatch(key):
        return []
    response = yt.get_lyrics(key, timestamps=False) or {}
    plain = response.get("lyrics")
    if not isinstance(plain,str) or not 0<len(plain)<=50000:
        return []
    return [{"plain":plain,"source":"YouTube Music · "+str(response.get("source") or "Lyrics")[:100]}]

def mixed(items):
    result, seen = [], set()
    for item in items:
        if not isinstance(item, dict):
            continue
        kind = item.get("resultType")
        if kind in ("song", "video"):
            rows = normalize([item])
            if kind == "video":
                for row in rows: row["kind"] = "video"
        elif kind in ("album", "artist", "playlist"):
            rows = collections([item], kind)
        else:
            rows = []
        for row in rows:
            key = (row["kind"], row["id"])
            if key not in seen:
                result.append(row); seen.add(key)
        if len(result) >= 30: break
    return result

def home(yt):
    # Public shelves are heterogeneous; only retain recognized, validated items.
    rows = []
    for shelf in (yt.get_home(limit=3) or [])[:3]:
        if not isinstance(shelf, dict): continue
        for item in (shelf.get("contents") or [])[:20]:
            if not isinstance(item, dict): continue
            item = dict(item)
            if not item.get("resultType"):
                key = item.get("browseId") or item.get("playlistId") or ""
                if item.get("videoId"): item["resultType"] = "song"
                elif isinstance(key, str) and key.startswith("MPRE"): item["resultType"] = "album"
                elif isinstance(key, str) and key.startswith(("PL","VL","RD","OLAK")): item["resultType"] = "playlist"
                elif isinstance(key, str) and key.startswith("UC"): item["resultType"] = "artist"
                if key: item["browseId"] = key
            rows.append(item)
    return mixed(rows)

def main():
    import requests
    from ytmusicapi import YTMusic
    query, kind = sys.argv[1:3]
    if not 1 <= len(query) <= 300 or kind not in ("all", "home", "songs", "videos", "albums", "artists", "playlists", "album", "artist", "playlist", "lyrics"):
        print(json.dumps({"error": "invalid"}))
        return
    try:
        with requests.Session() as session:
            session.request = functools.partial(session.request, timeout=(5, 10))
            def check(response, *args, **kwargs):
                if response.status_code in (401, 403, 429):
                    response.raise_for_status()
            session.hooks["response"].append(check)
            yt = YTMusic(requests_session=session)
            if kind == "home":
                hits = home(yt)
            elif kind == "all":
                hits = mixed(yt.search(query, limit=25))
            elif kind == "lyrics":
                hits = lyrics_for(yt, query)
            elif kind in ("album", "artist", "playlist"):
                hits = browse(yt, query, kind)
            else:
                found = yt.search(query, filter=kind, limit=15)
                hits = normalize(found) if kind in ("songs", "videos") else collections(found, {"albums":"album","artists":"artist","playlists":"playlist"}[kind])
            if kind in ("songs","videos"):
                hits=rank(query,hits)
                if kind == "videos":
                    for hit in hits: hit["kind"] = "video"
            print(json.dumps({"items": hits}, ensure_ascii=True))
    except requests.HTTPError as exc:
        code = exc.response.status_code if exc.response is not None else 0
        print(json.dumps({"error": "rate" if code == 429 else "access" if code in (401, 403) else "unavailable"}))
    except requests.exceptions.RequestException:
        print(json.dumps({"error": "network"}))
    except Exception:
        print(json.dumps({"error": "unavailable"}))

if __name__ == "__main__":
    main()
