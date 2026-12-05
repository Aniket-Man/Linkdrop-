"""Tag a private audio copy; never re-encode or overwrite input."""
import base64,json,shutil,sys,re
from pathlib import Path
import unicodedata
def normalized(value):
    return unicodedata.normalize("NFC",value.replace("\r\n","\n").replace("\r","\n")).strip()

def main():
    wheel, source, destination, artwork, metadata=sys.argv[1:]
    sys.path.insert(0,wheel)
    from mutagen import File
    from mutagen.mp4 import MP4,MP4Cover,MP4FreeForm
    from mutagen.id3 import ID3,TIT2,TPE1,TALB,USLT,APIC,SYLT
    from mutagen.flac import FLAC,Picture
    from mutagen.oggopus import OggOpus
    from mutagen.oggvorbis import OggVorbis
    tags=json.loads(Path(metadata[1:]).read_text(encoding="utf-8") if metadata.startswith("@") else metadata)
    source,destination=Path(source),Path(destination)
    if source.resolve()==destination.resolve(): raise ValueError("Source and destination must differ")
    original=File(source)
    if original is None: raise ValueError("Unsupported audio")
    shutil.copyfile(source,destination)
    audio=File(destination)
    if audio.tags is None: audio.add_tags()
    image=Path(artwork).read_bytes() if artwork else None
    if image and (not image.startswith(b"\xff\xd8") or len(image)>3000000): raise ValueError("Invalid JPEG cover")
    fields={k:str(tags[k]) for k in ("title","artist","album","lyrics","trackUrl") if tags.get(k)}
    synced=tags.get("syncedLyrics","")
    if isinstance(audio,MP4):
        for field,atom in (("title","\u00a9nam"),("artist","\u00a9ART"),("album","\u00a9alb"),("lyrics","\u00a9lyr"),("trackUrl","\u00a9cmt")):
            if field in fields: audio[atom]=[fields[field]]
        if synced: audio["----:com.apple.iTunes:SYNCEDLYRICS"]=[MP4FreeForm(synced.encode("utf-8"))]
        if image: audio["covr"]=[MP4Cover(image,imageformat=MP4Cover.FORMAT_JPEG)]
    elif isinstance(audio.tags,ID3):
        for field,frame in (("title",TIT2),("artist",TPE1),("album",TALB)):
            if field in fields: audio.tags.setall(frame.__name__,[frame(encoding=3,text=[fields[field]])])
        if "lyrics" in fields: audio.tags.setall("USLT",[USLT(encoding=1,lang="und",desc="",text=fields["lyrics"])])
        if synced:
            timed=[]
            for line in synced.splitlines():
                pattern=r"\[(\d{1,3}):(\d{2}(?:[.:]\d{1,3})?)\]"
                text=re.sub(pattern,"",line).strip()
                for m in re.finditer(pattern,line):
                    timed.append((text,int(int(m.group(1))*60000+float(m.group(2).replace(":", "."))*1000)))
            if timed: audio.tags.setall("SYLT",[SYLT(encoding=1,lang="und",format=2,type=1,desc="",text=sorted(timed,key=lambda v:v[1]))])
        if image: audio.tags.setall("APIC",[APIC(encoding=3,mime="image/jpeg",type=3,desc="Cover",data=image)])
    elif isinstance(audio,(FLAC,OggOpus,OggVorbis)):
        for field in ("title","artist","album","lyrics"):
            if field in fields: audio[field]=[fields[field]]
        if synced: audio["syncedlyrics"]=[synced]
        if image:
            picture=Picture();picture.type=3;picture.mime="image/jpeg";picture.desc="Cover";picture.data=image
            if isinstance(audio,FLAC): audio.clear_pictures();audio.add_picture(picture)
            else: audio["metadata_block_picture"]=[base64.b64encode(picture.write()).decode("ascii")]
    else: raise ValueError("Unsupported container")
    if isinstance(audio.tags,ID3): audio.save(v2_version=3)
    else: audio.save()
    checked=File(destination)
    if abs(checked.info.length-original.info.length)>0.01: raise ValueError("Audio duration changed")
    if isinstance(checked,MP4):
        if image and (not checked.get("covr") or bytes(checked["covr"][0])!=image):raise ValueError("Cover not saved")
        if "title" in fields and checked.get("\u00a9nam")!=[fields["title"]]:raise ValueError("Title not saved")
        if "lyrics" in fields and not any(normalized(v)==normalized(fields["lyrics"]) for v in checked.get("\u00a9lyr",[])):raise ValueError("Lyrics not saved")
        if synced and checked.get("----:com.apple.iTunes:SYNCEDLYRICS")!=[synced.encode("utf-8")]:raise ValueError("Synced lyrics not saved")
    elif isinstance(checked.tags,ID3):
        if "lyrics" in fields and not any(normalized(str(v.text))==normalized(fields["lyrics"]) for v in checked.tags.getall("USLT")):raise ValueError("Lyrics not saved")
        if image and not any(v.data==image for v in checked.tags.getall("APIC")):raise ValueError("Cover not saved")
    else:
        if "lyrics" in fields and not any(normalized(v)==normalized(fields["lyrics"]) for v in checked.get("lyrics",[])):raise ValueError("Lyrics not saved")
        if synced and checked.get("syncedlyrics")!=[synced]:raise ValueError("Synced lyrics not saved")
        if image and isinstance(checked,FLAC) and not any(v.data==image for v in checked.pictures):raise ValueError("Cover not saved")
        if image and not isinstance(checked,FLAC) and not checked.get("metadata_block_picture"):raise ValueError("Cover not saved")
if __name__=="__main__":main()
