from pathlib import Path
import runpy
root=Path(__file__).resolve().parents[1]
normalize=runpy.run_path(str(root/"app/src/main/assets/music_catalogue.py"))["normalize"]
fixture=[{"videoId":"abcdefghijk","title":"আমার গান","artists":[{"name":"Artist"}],"duration":"4:05","album":{"name":"Album"}},{"videoId":"abcdefghijk","title":"Duplicate","artists":[{"name":"Artist"}]},{"videoId":"bad","title":"Invalid","artists":[{"name":"Artist"}]},{"videoId":"12345678901","title":"Unavailable","artists":[{"name":"Artist"}],"isAvailable":False}]
hits=normalize(fixture)
assert len(hits)==1 and hits[0]["duration"]==245 and hits[0]["title"]=="আমার গান" and hits[0]["album"]=="Album"
print("Music catalogue normalization checks passed")
