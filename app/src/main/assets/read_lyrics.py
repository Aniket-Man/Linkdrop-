import json,sys
sys.path.insert(0,sys.argv[1])
from mutagen import File
from mutagen.id3 import ID3
audio=File(sys.argv[2])
tags=audio.tags if audio else None
plain=""
if isinstance(tags,ID3):
    frames=tags.getall("USLT")
    if frames: plain=str(frames[0].text)
elif tags:
    for key in ("\u00a9lyr","lyrics","LYRICS","unsyncedlyrics"):
        value=tags.get(key)
        if value:
            plain=str(value[0] if isinstance(value,list) else value)
            break
print(json.dumps({"plain":plain[:50000]},ensure_ascii=True))
