from pathlib import Path
import runpy
root=Path(__file__).resolve().parents[1]
normalize=runpy.run_path(str(root/"app/src/main/assets/music_catalogue.py"))["normalize"]
fixture=[{"videoId":"abcdefghijk","title":"আমার গান","artists":[{"name":"Artist"}],"duration":"4:05","album":{"name":"Album"}},{"videoId":"abcdefghijk","title":"Duplicate","artists":[{"name":"Artist"}]},{"videoId":"bad","title":"Invalid","artists":[{"name":"Artist"}]},{"videoId":"12345678901","title":"Unavailable","artists":[{"name":"Artist"}],"isAvailable":False}]
hits=normalize(fixture)
assert len(hits)==1 and hits[0]["duration"]==245 and hits[0]["title"]=="আমার গান" and hits[0]["album"]=="Album"
print("Music catalogue normalization checks passed")

api=runpy.run_path(str(root/"app/src/main/assets/music_catalogue.py"))
assert api["collections"]([{"browseId":"MPREabc","title":"Album","artists":[{"name":"Artist"}]}],"album")[0]["kind"]=="album"
class Fixture:
    def get_album(self, key):
        return {"title":"Album","artists":[{"name":"Artist"}],"tracks":[{"videoId":"abcdefghijk","title":"Song","duration":"3:00"}]}
    def get_playlist(self, key, limit):
        assert key=="PLabc" and limit is None
        return {"tracks":fixture}
    def get_artist(self, key):
        return {"name":"Artist","songs":{"results":fixture},"albums":{"results":[{"browseId":"MPREabc","title":"Album"}]}}
assert api["browse"](Fixture(),"MPREabc","album")[0]["artist"]=="Artist"
assert len(api["browse"](Fixture(),"VLPLabc","playlist"))==1
assert len(api["browse"](Fixture(),"UCabc","artist"))==2
assert api["browse"](Fixture(),"../bad","album")==[]
class LargeFixture:
    def get_playlist(self, key, limit):
        assert limit is None
        return {"tracks":[{"videoId":f"track{i:06}", "title":f"Track {i}", "artists":[{"name":"Artist"}]} for i in range(257)]}
assert len(api["browse"](LargeFixture(),"PLfixture","playlist"))==257
print("Collection browsing checks passed, including a 257-track playlist")

class LyricsFixture:
    def get_watch_playlist(self,videoId,limit):
        return {"tracks":[{"videoId":videoId}],"lyrics":"MPLYtabc"}
    def get_lyrics(self,key,timestamps):
        return {"lyrics":"test fixture","source":"fixture"}
assert api["lyrics_for"](LyricsFixture(),"abcdefghijk")[0]["plain"]=="test fixture"
assert api["lyrics_for"](LyricsFixture(),"bad")==[]
print("Lyrics source identity checks passed")

assert api["mixed"]([dict(fixture[0],resultType="song"),{"resultType":"album","browseId":"MPREabc","title":"Album"}])[1]["kind"]=="album"
class HomeFixture:
    def get_home(self,limit):
        return [{"contents":[fixture[0],{"browseId":"MPREabc","title":"Album"}]}]
assert len(api["home"](HomeFixture()))==2
print("Explore home and mixed search fixtures passed")
