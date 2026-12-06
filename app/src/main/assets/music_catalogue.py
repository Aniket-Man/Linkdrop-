"""Public catalogue lookup only. No audio extraction, login or access overrides."""
import functools
import json
import re
import sys

ID = re.compile(r"^[A-Za-z0-9_-]{11}$")

def normalize(items):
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
                           duration=max(0, min(int(duration), 86400))))
        seen.add(video_id)
        if len(result) >= 20:
            break
    return result

def main():
    import requests
    from ytmusicapi import YTMusic
    query, kind = sys.argv[1:3]
    if not 1 <= len(query) <= 300 or kind not in ("songs", "videos"):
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
            hits = normalize(yt.search(query, filter=kind, limit=15))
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
