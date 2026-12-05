"""Integration test using generated, copyright-free audio and cover."""
import base64
import hashlib
import json
import os
import pathlib
import subprocess
import sys
import tempfile
import unittest
from mutagen.mp4 import MP4

ROOT = pathlib.Path(__file__).resolve().parents[1]
SCRIPT = ROOT / "app/src/main/assets/tag_mp4.py"
WHEEL = ROOT / ".runtime-cache/mutagen.whl"

class MP4ArtworkTest(unittest.TestCase):
    def test_artwork_and_audio_preserved(self):
        with tempfile.TemporaryDirectory() as d:
            d = pathlib.Path(d)
            source, cover, result = d/"source.m4a", d/"cover.jpg", d/"result.m4a"
            subprocess.run(["ffmpeg","-v","error","-f","lavfi","-i","sine=frequency=440:duration=1","-c:a","aac",str(source)],check=True)
            subprocess.run(["ffmpeg","-v","error","-f","lavfi","-i","color=c=green:s=128x128","-frames:v","1","-threads","1",str(cover)],check=True)
            before = hashlib.sha256(source.read_bytes()).digest()
            metadata = dict(title="Test track",artist="Test artist",album="Test album",lyrics="Original test lyrics",trackUrl="https://open.spotify.com/track/0123456789abcdefghijkl")
            subprocess.run([sys.executable,str(SCRIPT),str(WHEEL),str(source),str(result),str(cover),json.dumps(metadata)],check=True)
            tagged=MP4(result)
            self.assertEqual(bytes(tagged["covr"][0]),cover.read_bytes())
            self.assertEqual(tagged["\u00a9nam"],["Test track"])
            self.assertEqual(tagged["\u00a9ART"],["Test artist"])
            self.assertEqual(tagged["\u00a9alb"],["Test album"])
            self.assertEqual(tagged["\u00a9lyr"],["Original test lyrics"])
            self.assertEqual(hashlib.sha256(source.read_bytes()).digest(),before)
            def audio_hash(path):
                return subprocess.check_output(["ffmpeg","-v","error","-i",str(path),"-map","0:a:0","-c","copy","-f","hash","-hash","sha256","-"])
            self.assertEqual(audio_hash(source),audio_hash(result))

if __name__ == "__main__":
    unittest.main()
