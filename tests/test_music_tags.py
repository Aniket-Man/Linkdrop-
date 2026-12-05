"""Synthetic audio only: verify tag writing for all supported output formats."""
import hashlib,json,os,pathlib,subprocess,sys,tempfile,unittest
from mutagen import File
from mutagen.id3 import ID3
from mutagen.mp4 import MP4
from mutagen.flac import FLAC
ROOT=pathlib.Path(__file__).resolve().parents[1]
SCRIPT=ROOT/"app/src/main/assets/tag_mp4.py"
WHEEL=ROOT/".runtime-cache/mutagen.whl"
class MusicTagsTest(unittest.TestCase):
    def test_formats(self):
        with tempfile.TemporaryDirectory() as work:
            d=pathlib.Path(work)
            image=d/"cover.jpg"
            subprocess.run(["ffmpeg","-v","error","-f","lavfi","-i","color=c=green:s=128x128","-frames:v","1","-threads","1",str(image)],check=True)
            for ext,codec in (("mp3","libmp3lame"),("m4a","aac"),("flac","flac"),("opus","libopus")):
                with self.subTest(ext=ext):
                    src,dst=d/f"input.{ext}",d/f"output.{ext}"
                    subprocess.run(["ffmpeg","-v","error","-f","lavfi","-i","sine=frequency=440:duration=1","-c:a",codec,str(src)],check=True)
                    before=hashlib.sha256(src.read_bytes()).digest()
                    subprocess.run([sys.executable,str(SCRIPT),str(WHEEL),str(src),str(dst),str(image),json.dumps(dict(title="Synthetic",artist="Test",lyrics="Original test line\nবাংলা test café\n第二行",syncedLyrics="[00:00.20]Original test line\n[00:00.50]বাংলা test café\n[00:00.80]第二行"))],check=True)
                    tagged=File(dst)
                    if isinstance(tagged,MP4):
                        self.assertEqual(tagged["\u00a9lyr"],["Original test line\nবাংলা test café\n第二行"])
                        self.assertIn(b"[00:00.20]",tagged["----:com.apple.iTunes:SYNCEDLYRICS"][0])
                        self.assertEqual(bytes(tagged["covr"][0]),image.read_bytes())
                    elif isinstance(tagged.tags,ID3):
                        self.assertEqual(tagged.tags.getall("USLT")[0].text,"Original test line\nবাংলা test café\n第二行")
                        self.assertEqual(tagged.tags.version,(2,3,0))
                        self.assertEqual(tagged.tags.getall("SYLT")[0].text,[("Original test line",200),("বাংলা test café",500),("第二行",800)])
                        self.assertEqual(tagged.tags.getall("APIC")[0].data,image.read_bytes())
                    else:
                        self.assertEqual(tagged["lyrics"],["Original test line\nবাংলা test café\n第二行"])
                        self.assertEqual(tagged["syncedlyrics"],["[00:00.20]Original test line\n[00:00.50]বাংলা test café\n[00:00.80]第二行"])
                        if isinstance(tagged,FLAC):self.assertEqual(tagged.pictures[0].data,image.read_bytes())
                        else:self.assertTrue(tagged["metadata_block_picture"])
                    # Run the actual Android reader under an ASCII stdout environment.
                    env=dict(os.environ,PYTHONIOENCODING="ascii",PYTHONUTF8="0")
                    read=json.loads(subprocess.check_output([sys.executable,str(ROOT/"app/src/main/assets/read_lyrics.py"),str(WHEEL),str(dst)],env=env))
                    self.assertEqual(read["plain"],"Original test line\nবাংলা test café\n第二行")
                    self.assertTrue(read["synced"])
                    self.assertEqual(hashlib.sha256(src.read_bytes()).digest(),before)
                    def audio_hash(path):return subprocess.check_output(["ffmpeg","-v","error","-i",str(path),"-map","0:a:0","-c:a","copy","-f","hash","-hash","sha256","-"])
                    self.assertEqual(audio_hash(src),audio_hash(dst))
if __name__=="__main__":unittest.main()
