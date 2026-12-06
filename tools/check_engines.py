"""Read-only version monitor. Never install or execute a remote executable."""
import hashlib
import io
import json
import re
import sys
import os
import urllib.request
import zipfile
from pathlib import Path
root=Path(__file__).resolve().parents[1]
headers={"User-Agent":"LinkDrop-engine-monitor","Accept":"application/json"}
def read(url,limit=4_000_000):
    request_headers=dict(headers)
    if url.startswith("https://api.github.com/") and os.environ.get("GH_TOKEN"):
        request_headers["Authorization"]="Bearer "+os.environ["GH_TOKEN"]
    with urllib.request.urlopen(urllib.request.Request(url,headers=request_headers),timeout=25) as r:
        data=r.read(limit+1)
    if len(data)>limit: raise ValueError("Response exceeds limit")
    return data
def get(url):
    return json.loads(read(url))
def inspect():
    release=get("https://api.github.com/repos/aria2/aria2/releases/tags/release-1.37.0")
    name="aria2-1.37.0-aarch64-linux-android-build1.zip"
    asset=next(a for a in release["assets"] if a["name"]==name)
    url="https://github.com/aria2/aria2/releases/download/release-1.37.0/"+name
    assert asset["browser_download_url"]==url
    raw=read(url,10_000_000)
    assert len(raw)==asset["size"]
    digest=hashlib.sha256(raw).hexdigest()
    if asset.get("digest"): assert asset["digest"]=="sha256:"+digest
    with zipfile.ZipFile(io.BytesIO(raw)) as z:
        candidates=[i for i in z.infolist() if Path(i.filename).name=="aria2c" and not i.is_dir()]
        assert len(candidates)==1 and candidates[0].file_size<20_000_000
        elf=z.read(candidates[0])
        assert elf[:6]==b"\x7fELF\x02\x01" and int.from_bytes(elf[18:20],"little")==183
        print("aria2 official candidate",json.dumps({"asset_id":asset["id"],"archive_sha256":digest,"binary_sha256":hashlib.sha256(elf).hexdigest(),"member":candidates[0].filename,"contents":z.namelist()}))
def main():
    if "--inspect-aria2" in sys.argv:
        inspect();return
    req=(root/"tools/gallery-requirements.txt").read_text()
    build=(root/"tools/build.py").read_text()
    pinned={n:re.search(r"(?m)^"+n+r"==([^\s]+)",req).group(1) for n in ("gallery-dl","ytmusicapi")}
    pinned["rapidfuzz"]=re.search(r"rapidfuzz-([0-9.]+)\.tar\.gz",build).group(1)
    pinned["yt-dlp"]=re.search(r"yt-dlp/releases/download/([^/]+)/yt-dlp",build).group(1)
    pinned["aria2"]="1.37.0"
    report=[]
    for name,version in pinned.items():
        try:
            if name=="aria2":
                latest=get("https://api.github.com/repos/aria2/aria2/releases/latest")["tag_name"].removeprefix("release-")
            elif name=="yt-dlp":
                latest=get("https://api.github.com/repos/yt-dlp/yt-dlp/releases/latest")["tag_name"]
            else: latest=get("https://pypi.org/pypi/"+name+"/json")["info"]["version"]
            report.append({"engine":name,"pinned":version,"latest":latest,"update_available":latest!=version})
        except Exception as exc: report.append({"engine":name,"pinned":version,"error":type(exc).__name__})
    out=root/"build/engine-report.json";out.parent.mkdir(exist_ok=True)
    out.write_text(json.dumps(report,indent=2))
    print(out.read_text())
if __name__=="__main__": main()
