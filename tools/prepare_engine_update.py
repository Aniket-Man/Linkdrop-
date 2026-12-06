"""Create a tested dependency candidate in CI, never mutate a public release."""
import hashlib
import json
import os
import re
import urllib.request
from pathlib import Path
ROOT=Path(__file__).resolve().parents[1]
def get(url,limit):
    headers={"User-Agent":"LinkDrop-engine-monitor","Accept":"application/json"}
    # The read-only Actions token is used only on the GitHub API, never on asset URLs.
    if url.startswith("https://api.github.com/") and os.environ.get("GH_TOKEN"):
        headers["Authorization"]="Bearer "+os.environ["GH_TOKEN"]
    req=urllib.request.Request(url,headers=headers)
    with urllib.request.urlopen(req,timeout=45) as response:
        data=response.read(limit+1)
    if len(data)>limit: raise ValueError("Unexpected response size")
    return data
def main():
    build=ROOT/"tools/build.py"
    java=ROOT/"app/src/main/java/app/linkdrop/Engine.java"
    text=build.read_text()
    pin=re.search(r'("yt-dlp": \("https://github\.com/yt-dlp/yt-dlp/releases/download/)([0-9.]+)(/yt-dlp",")([a-f0-9]{64})("\))',text)
    if pin is None: raise ValueError("Unknown engine pin layout")
    release=json.loads(get("https://api.github.com/repos/yt-dlp/yt-dlp/releases/latest",2_000_000))
    version=release["tag_name"]
    if release.get("draft") or release.get("prerelease") or not re.fullmatch(r"\d{4}\.\d{2}\.\d{2}",version):
        raise ValueError("Unexpected upstream release")
    if tuple(map(int,version.split(".")))<=tuple(map(int,pin[2].split("."))):
        print("Already at the current stable upstream version")
        changed=False
    else:
        assets={a["name"]:a for a in release["assets"]}
        asset=assets["yt-dlp"]; checks=assets["SHA2-256SUMS"]
        prefix="https://github.com/yt-dlp/yt-dlp/releases/download/"+version+"/"
        assert asset["browser_download_url"]==prefix+"yt-dlp" and checks["browser_download_url"]==prefix+"SHA2-256SUMS"
        checksum=get(prefix+"SHA2-256SUMS",100000).decode("utf-8")
        match=re.search(r"(?m)^([a-f0-9]{64})\s+\*?yt-dlp\s*$",checksum)
        if match is None or asset.get("digest")!="sha256:"+match[1]:
            raise ValueError("Upstream digest and checksum file do not agree")
        data=get(prefix+"yt-dlp",20_000_000)
        if hashlib.sha256(data).hexdigest()!=match[1]: raise ValueError("Engine digest mismatch")
        build.write_text(text[:pin.start()]+pin[1]+version+pin[3]+match[1]+pin[5]+text[pin.end():])
        source=java.read_text()
        updated,n=re.subn(r'private static final String VERSION = "engine-[^"]+";', 'private static final String VERSION = "engine-'+version+'-candidate";',source)
        if n!=1: raise ValueError("Unknown runtime cache version declaration")
        java.write_text(updated)
        cache=ROOT/".runtime-cache";cache.mkdir(exist_ok=True)
        (cache/"yt-dlp").write_bytes(data)
        print("Prepared verified upstream candidate "+version)
        changed=True
    output=os.environ.get("GITHUB_OUTPUT")
    if output:
        with open(output,"a") as f: f.write("changed="+str(changed).lower()+"\nversion="+version+"\n")
if __name__=="__main__":main()
