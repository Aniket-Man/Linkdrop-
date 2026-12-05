"""Write standard MP4 covr atoms on a private copy; never change source audio."""
import json
import shutil
import sys
from pathlib import Path

def main():
    wheel, source, destination, artwork, metadata = sys.argv[1:]
    sys.path.insert(0, wheel)
    from mutagen.mp4 import MP4, MP4Cover
    tags = json.loads(metadata)
    source, destination = Path(source), Path(destination)
    if source.resolve() == destination.resolve():
        raise ValueError("Source and destination must differ")
    original = MP4(source)
    shutil.copyfile(source, destination)
    audio = MP4(destination)
    if audio.tags is None:
        audio.add_tags()
    for field, atom in (("title", "\u00a9nam"), ("artist", "\u00a9ART"), ("album", "\u00a9alb"), ("trackUrl", "\u00a9cmt")):
        if tags.get(field):
            audio[atom] = [str(tags[field])]
    if artwork:
        image = Path(artwork).read_bytes()
        if not image.startswith(b"\xff\xd8") or len(image) > 3_000_000:
            raise ValueError("Invalid JPEG cover")
        audio["covr"] = [MP4Cover(image, imageformat=MP4Cover.FORMAT_JPEG)]
    audio.save()
    checked = MP4(destination)
    if abs(checked.info.length - original.info.length) > 0.01:
        raise ValueError("Audio duration changed")
    if artwork and (not checked.get("covr") or bytes(checked["covr"][0]) != image):
        raise ValueError("Cover not saved")
    if tags.get("title") and checked.get("\u00a9nam") != [str(tags["title"])]:
        raise ValueError("Title not saved")

if __name__ == "__main__":
    main()
