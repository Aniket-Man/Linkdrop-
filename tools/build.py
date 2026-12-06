#!/usr/bin/env python3
"""Build a signed APK with the Android SDK command-line tools and a JDK."""
import io, json, stat, struct, tarfile, time
from urllib.error import HTTPError, URLError
import argparse, hashlib, os, shutil, subprocess, tempfile, urllib.request, zipfile, sys
from pathlib import Path
from xml.etree import ElementTree

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / "app/src/main"
CACHE = ROOT / ".runtime-cache"
ARTIFACTS = {
    "rapidfuzz.tar.gz": ("https://files.pythonhosted.org/packages/d3/28/9d808fe62375b9aab5ba92fa9b29371297b067c2790b2d7cda648b1e2f8d/rapidfuzz-3.14.3.tar.gz","2491937177868bc4b1e469087601d53f925e8d270ccc21e07404b4b5814b7b5f"),
    "mutagen.whl": ("https://files.pythonhosted.org/packages/b0/7a/620f945b96be1f6ee357d211d5bf74ab1b7fe72a9f1525aafbfe3aee6875/mutagen-1.47.0-py3-none-any.whl","edd96f50c5907a9539d8e5bba7245f62c9f520aef333d13392a79a4f70aca719"),
    "library.aar": ("https://repo.maven.apache.org/maven2/io/github/junkfood02/youtubedl-android/library/0.18.1/library-0.18.1.aar","579b5fb480892b1abc2b218c2089699d52759cc8d7ba256bf876453f0365faef"),
    "ffmpeg.aar": ("https://repo.maven.apache.org/maven2/io/github/junkfood02/youtubedl-android/ffmpeg/0.18.1/ffmpeg-0.18.1.aar","0a87ffa6cf912b0fe76c1a99b9107f543ee2f247935fae2c71f0822eb7bc5f49"),
    "yt-dlp": ("https://github.com/yt-dlp/yt-dlp/releases/download/2026.12.06/yt-dlp","72dc239eb5d7706361f166198753981d5353ef2d44672d0a5034a57ce595b26d")
}

def run(args):
    subprocess.run([str(arg) for arg in args],check=True)

def digest(path):
    h = hashlib.sha256()
    with path.open('rb') as stream:
        for block in iter(lambda:stream.read(1024 * 1024),b''): h.update(block)
    return h.hexdigest()

def fetch(name):
    url, expected = ARTIFACTS[name]
    file = CACHE / name
    if not file.is_file() or digest(file) != expected:
        tmp = file.with_suffix('.partial')
        # Bound retries; respect Retry-After and verify every artifact before use.
        for attempt in range(3):
            try:
                req=urllib.request.Request(url,headers={"User-Agent":"LinkDrop-verified-build"})
                with urllib.request.urlopen(req, timeout=120) as src, tmp.open('wb') as dst:
                    shutil.copyfileobj(src,dst)
                if digest(tmp) != expected: raise ValueError('Unexpected checksum: '+name)
                tmp.replace(file)
                break
            except HTTPError as exc:
                tmp.unlink(missing_ok=True)
                if exc.code not in (429,500,502,503,504) or attempt==2: raise
                retry=exc.headers.get("Retry-After","")
                delay=2**(attempt+1)
                if retry:
                    from email.utils import parsedate_to_datetime
                    from datetime import datetime, timezone
                    try: delay=max(delay,int(retry))
                    except ValueError:
                        try: delay=max(delay,(parsedate_to_datetime(retry)-datetime.now(timezone.utc)).total_seconds())
                        except Exception: raise exc
                if delay>120: raise
                print(f"Dependency {name}: HTTP {exc.code}; retrying after {delay:.0f}s",flush=True)
                time.sleep(delay)
            except (URLError,TimeoutError):
                tmp.unlink(missing_ok=True)
                if attempt==2: raise
                time.sleep(2**(attempt+1))
            except Exception:
                tmp.unlink(missing_ok=True)
                raise
    return file

def gallery_runtime(directory):
    wheels=directory/'gallery-wheels'
    wheels.mkdir()
    run([sys.executable,'-m','pip','download','--no-deps','--require-hashes','--only-binary=:all:','--platform','any','--implementation','py','--abi','none','--python-version','3.11','-r',ROOT/'tools/gallery-requirements.txt','-d',wheels])
    runtime=directory/'gallery-runtime.zip'
    with zipfile.ZipFile(runtime,'w',zipfile.ZIP_DEFLATED) as out:
        names=set()
        for wheel in sorted(wheels.glob('*.whl')):
            with zipfile.ZipFile(wheel) as z:
                for entry in z.infolist():
                    if entry.is_dir(): continue
                    name=entry.filename
                    if name.startswith('/') or '..' in Path(name).parts or name in names: raise ValueError('Unexpected gallery wheel entry: '+name)
                    names.add(name)
                    out.writestr(name,z.read(entry))
        prefix="rapidfuzz-3.14.3/src/rapidfuzz/"
        with tarfile.open(fetch("rapidfuzz.tar.gz"),"r:gz") as src:
            for member in src:
                if not member.isfile(): continue
                if member.name=="rapidfuzz-3.14.3/LICENSE":
                    name="rapidfuzz/LICENSE"
                elif member.name.startswith(prefix) and member.name.endswith(".py"):
                    name="rapidfuzz/"+member.name[len(prefix):]
                else: continue
                if '..' in Path(name).parts or name in names or member.size>2_000_000:
                    raise ValueError("Unexpected RapidFuzz source entry: "+name)
                names.add(name);out.writestr(name,src.extractfile(member).read())
        for required in ('rapidfuzz/__init__.py','rapidfuzz/distance/Levenshtein_py.py','rapidfuzz/LICENSE','gallery_dl/__main__.py','ytmusicapi/__init__.py','requests/__init__.py','certifi/cacert.pem','urllib3/__init__.py'):
            if required not in names: raise ValueError('Missing gallery module: '+required)
    env=dict(os.environ,PYTHONPATH=str(runtime),RAPIDFUZZ_IMPLEMENTATION="python")
    subprocess.run([sys.executable,"-c","from rapidfuzz.distance import Levenshtein; assert abs(Levenshtein.normalized_similarity('song','songs')-0.8)<1e-9"],env=env,check=True)
    return runtime

def bundle_aria2(apk, directory):
    executable = directory / "aria2c"
    source = directory / "aria2-1.37.0.tar.xz"
    checksums = {name: value for value, name in
                 (line.split() for line in (directory / "SHA256SUMS").read_text().splitlines())}
    if (digest(executable) != checksums.get("aria2c")
            or digest(source) != "60a420ad7085eb616cb6e2bdf0a7206d68ff3d37fb5a956dc44242eb2f79b66b"):
        raise ValueError("Invalid aria2 candidate or source checksum.")
    if executable.stat().st_size > 16 * 1024**2:
        raise ValueError("Unexpected aria2 candidate size.")
    binary = executable.read_bytes()
    if binary[:6] != bytes.fromhex("7f454c460201") or struct.unpack_from("<H",binary,18)[0] != 183:
        raise ValueError("Expected a 64-bit Android ARM executable.")
    table = struct.unpack_from("<Q",binary,32)[0]
    entry_size, count = struct.unpack_from("<HH",binary,54)
    segments = [struct.unpack_from("<IIQQQQQQ",binary,table+entry*entry_size) for entry in range(count)]
    load = [segment for segment in segments if segment[0]==1]
    interp = [binary[segment[2]:segment[2]+segment[5]] for segment in segments if segment[0]==3]
    if (not load or interp != [b"/system/bin/linker64"+bytes(1)]
            or any(segment[7] < 16384 or (segment[2]-segment[3]) % 16384 for segment in load)):
        raise ValueError("aria2 candidate must have Android linker and 16 KB load segments.")
    if (directory/"TLS-CANDIDATE").is_file():
        if digest(directory/"openssl-3.5.10.tar.gz")!="809c73022dfbda5dc7c6c6908cb838d59cbbace61c02f4e6b5cbf0b3c456ca03":
            raise ValueError("Unverified OpenSSL source")
        if (directory/"TLS-CANDIDATE").read_text()!="openssl-3.5.10\nno-redirects\n":
            raise ValueError("Unexpected TLS build marker")
        apk.write(directory/"TLS-CANDIDATE","assets/licenses/aria2/TLS-CANDIDATE")
        apk.write(directory/"OPENSSL-LICENSE.txt","assets/licenses/aria2/OPENSSL-LICENSE.txt")
    apk.writestr("lib/arm64-v8a/libaria2c.so",binary)
    for name in ("COPYING","LICENSE.OpenSSL","AUTHORS","SHA256SUMS"):
        apk.write(directory/name,"assets/licenses/aria2/"+name)


def preview_manifest(directory):
    manifest = ElementTree.parse(SRC / "AndroidManifest.xml")
    root = manifest.getroot()
    namespace = "http://schemas.android.com/apk/res/android"
    ElementTree.register_namespace("android", namespace)
    key = "{" + namespace + "}"
    root.set("package", "app.linkdrop.preview")
    application = root.find("application")
    application.set(key+"label", "LinkDrop Preview")
    for component in application:
        name = component.get(key+"name", "")
        if name.startswith("."):
            component.set(key+"name", "app.linkdrop"+name)
        if component.tag == "provider":
            component.set(key+"authorities", "app.linkdrop.preview.updates")
    path = directory / "AndroidManifest.xml"
    manifest.write(path, encoding="utf-8")
    return path


def main():
    args = argparse.ArgumentParser()
    args.add_argument('--abi',default='arm64-v8a',choices=['arm64-v8a','x86_64','armeabi-v7a','x86'])
    args.add_argument('--output',type=Path)
    args.add_argument('--preview',action='store_true',help='Build a separate application ID for device testing.')
    args.add_argument('--aria2-candidate',type=Path,help='Package an inspected ARM64 candidate from build_aria2_lab.sh.')
    args.add_argument('--allow-missing-guide-art',action='store_true',help='Developer compilation check only; never publish.')
    options = args.parse_args()
    if options.preview and os.environ.get("LINKDROP_KEYSTORE"):
        args.error("Preview builds must use the local test key.")
    if options.aria2_candidate and options.abi != "arm64-v8a":
        args.error("--aria2-candidate requires arm64-v8a.")
    guide_hashes=['dd5af6da52b06a37a9c26e160a8be446b5fc903cd733cd87cc61c012cf440c8e','180a639de0611f4e20e433543a2078fe939dfcebd60160244ba3cd07ef674535','cc083974fb45d29f4a2dfd65a7346df419ff9cacc3d6c28e639e995b8c9031b4','1329bfb6d70f89c27d72014ec68ef03d38bf4eb5fc6f80f355349614ac811249']
    for i,expected in enumerate(guide_hashes,1):
        art=SRC/'assets'/'status-guide'/f'step-{i:02}.png'
        if not art.is_file():
            if options.allow_missing_guide_art: print('DEVELOPMENT CHECK: missing '+str(art)); continue
            raise ValueError('Install exact original guide assets before building: '+str(art))
        if digest(art)!=expected: raise ValueError('Original guide image changed: '+str(art))
    sdk = Path(os.environ.get('ANDROID_HOME') or os.environ['ANDROID_SDK_ROOT'])
    bt = sdk/'build-tools'/'36.0.0'
    platform = sdk/'platforms'/'android-35'/'android.jar'
    java = Path(os.environ['JAVA_HOME'])/'bin'
    CACHE.mkdir(exist_ok=True)
    output = options.output or ROOT/'build'/('Linkdrop-2.1.1-'+options.abi+('-preview' if options.preview else '')+'.apk')
    output = output.resolve()
    output.parent.mkdir(parents=True,exist_ok=True)
    with tempfile.TemporaryDirectory() as temp:
        w = Path(temp)
        classes = w/'classes'
        classes.mkdir()
        (w/'gen').mkdir()
        (w/'dex').mkdir()
        run([bt/'aapt2','compile','--dir',SRC/'res','-o',w/'res.zip'])
        manifest=preview_manifest(w) if options.preview else SRC/'AndroidManifest.xml'
        run([bt/'aapt2','link','-o',w/'app.apk','--manifest',manifest,'-I',platform,
             '--custom-package','app.linkdrop','--java',w/'gen','-A',SRC/'assets',w/'res.zip'])
        sources = list((SRC/'java').rglob('*.java')) + list((w/'gen').rglob('*.java'))
        run([java/'javac','--release','11','-encoding','UTF-8','-classpath',platform,'-d',classes,*sources])
        run([java/'jar','cf',w/'classes.jar','-C',classes,'.'])
        run([bt/'d8','--min-api','29','--lib',platform,'--output',w/'dex',w/'classes.jar'])
        with zipfile.ZipFile(w/'app.apk','a',zipfile.ZIP_DEFLATED,compresslevel=4) as apk:
            apk.write(w/'dex/classes.dex','classes.dex')
            apk.write(ROOT/'THIRD-PARTY.md','assets/licenses/THIRD-PARTY.md')
            for license_file in sorted((ROOT/'licenses').glob('*.txt')):
                apk.write(license_file,'assets/licenses/'+license_file.name)
            apk.write(fetch('mutagen.whl'),'assets/mutagen.whl',compress_type=zipfile.ZIP_STORED)
            apk.write(gallery_runtime(w),'assets/gallery-runtime.zip',compress_type=zipfile.ZIP_STORED)
            extractor = fetch('yt-dlp')
            with zipfile.ZipFile(extractor) as z:
                if not any('yt_dlp_ejs/' in name for name in z.namelist()):
                    raise ValueError('Missing bundled yt-dlp-ejs scripts')
            apk.write(extractor,'assets/yt-dlp.pyz',compress_type=zipfile.ZIP_STORED)
            if options.aria2_candidate:
                bundle_aria2(apk, options.aria2_candidate)
            for module in ('library.aar','ffmpeg.aar'):
                with zipfile.ZipFile(fetch(module)) as aar:
                    for entry in aar.namelist():
                        if entry.startswith('jni/'+options.abi+'/') and entry.endswith('.so'):
                            data = aar.read(entry)
                            apk.writestr('lib/'+entry[4:],data)
                            if entry.endswith('.zip.so'):
                                with zipfile.ZipFile(io.BytesIO(data)) as nested:
                                    links = {e.filename: nested.read(e).decode() for e in nested.infolist()
                                             if stat.S_ISLNK(e.external_attr >> 16)}
                                apk.writestr('assets/'+Path(entry).name+'.links',json.dumps(links))
        with zipfile.ZipFile(w/'app.apk') as apk:
            required = ['libpython.so','libqjs.so','libffmpeg.so','libffprobe.so','libpython.zip.so','libffmpeg.zip.so']
            missing = [n for n in required if f'lib/{options.abi}/{n}' not in apk.namelist()]
            if missing: raise ValueError('Missing runtime files: '+', '.join(missing))
        run([bt/'zipalign','-p','-f','4',w/'app.apk',w/'aligned.apk'])
        # Independent local testing key. Supply a private key for a release/update.
        key = os.environ.get('LINKDROP_KEYSTORE')
        if key:
            alias = os.environ['LINKDROP_KEY_ALIAS']
            pw = 'env:LINKDROP_STORE_PASSWORD'
        else:
            key = CACHE/'local-build.jks'
            alias,pw = 'androiddebugkey','pass:android'
            if not key.exists():
                run([java/'keytool','-genkeypair','-storetype','JKS','-keystore',key,'-storepass','android',
                     '-keypass','android','-alias',alias,'-keyalg','RSA','-keysize','3072','-validity','3650',
                     '-dname','CN=Linkdrop Local Build'])
        run([bt/'apksigner','sign','--ks',key,'--ks-key-alias',alias,'--ks-pass',pw,'--v4-signing-enabled','false','--out',output,w/'aligned.apk'])
        run([bt/'apksigner','verify','--verbose',output])
    print(output)
if __name__ == '__main__': main()
