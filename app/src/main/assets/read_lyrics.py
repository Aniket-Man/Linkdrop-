import json,sys
sys.path.insert(0,sys.argv[1])
from mutagen import File
from mutagen.id3 import ID3
from mutagen.mp4 import MP4
audio=File(sys.argv[2])
tags=audio.tags if audio else None
plain,synced="",""
if isinstance(tags,ID3):
    frames=tags.getall("USLT")
    if frames: plain=str(frames[0].text)
    for frame in tags.getall("SYLT"):
        if frame.format!=2: continue
        synced="\n".join(f"[{ms//60000:02d}:{ms%60000/1000:05.2f}]{line}" for line,ms in frame.text)
        if synced: break
elif tags:
    # MP4 atoms and Vorbis comment keys have different validity rules.
    plain_keys=("\u00a9lyr",) if isinstance(audio,MP4) else ("lyrics","unsyncedlyrics")
    synced_keys=("----:com.apple.iTunes:SYNCEDLYRICS",) if isinstance(audio,MP4) else ("syncedlyrics",)
    for key in plain_keys:
        value=tags.get(key)
        if value:
            plain=str(value[0] if isinstance(value,list) else value)
            break
    for key in synced_keys:
        value=tags.get(key)
        if value:
            v=value[0] if isinstance(value,list) else value
            synced=v.decode("utf-8") if isinstance(v,bytes) else str(v)
            break
if audio is None: raise ValueError("Unsupported audio format")
# ASCII JSON transport remains valid even if the Android Python locale is ASCII.
print(json.dumps({"plain":plain,"synced":synced,"duration":getattr(getattr(audio,"info",None),"length",0)},ensure_ascii=True))
