"""Generate the updater's metadata from the signed APK, not guessed version fields."""
import hashlib,json,os,re,subprocess,sys
from pathlib import Path
apk,out=map(Path,sys.argv[1:])
tools=Path(os.environ["ANDROID_HOME"])/"build-tools"/"36.0.0"
badging=subprocess.check_output([str(tools/"aapt2"),"dump","badging",str(apk)],text=True)
package=re.search(r"package: name='([^']+)' versionCode='(\d+)' versionName='([^']+)'",badging)
if not package or package[1]!="app.linkdrop":raise ValueError("Unexpected APK package")
report=subprocess.check_output([str(tools/"apksigner"),"verify","--print-certs",str(apk)],text=True)
certs=re.findall(r"Signer #\d+ certificate SHA-256 digest: ([0-9a-fA-F:]+)",report)
if len(certs)!=1:raise ValueError("Exactly one signing certificate is required")
cert=certs[0].replace(":","").lower()
if len(cert)!=64:raise ValueError("Invalid certificate hash")
version=package[3]
if apk.name!=f"Linkdrop-{version}-arm64.apk":raise ValueError("Unexpected APK filename")
with apk.open("rb") as stream: digest=hashlib.file_digest(stream,"sha256").hexdigest()
data=dict(packageName=package[1],versionCode=int(package[2]),versionName=version,abi="arm64-v8a",size=apk.stat().st_size,sha256=digest,certificateSha256=cert,apkUrl=f"https://github.com/Aniket-Man/Linkdrop-/releases/download/v{version}/{apk.name}")
out.write_text(json.dumps(data,indent=2)+"\n",encoding="utf-8")
