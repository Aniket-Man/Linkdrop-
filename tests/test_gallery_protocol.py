"""Verify the bundled extractor's actual protocol, not just UI mocks."""
import ast, pathlib, zipfile
root=pathlib.Path(__file__).resolve().parents[1]
apk=root/"build/Linkdrop-1.4.1-arm64.apk"
import io
with zipfile.ZipFile(apk) as z:
    with zipfile.ZipFile(io.BytesIO(z.read("assets/gallery-runtime.zip"))) as runtime:
        source=runtime.read("gallery_dl/extractor/message.py").decode()
tree=ast.parse(source)
message=next(n for n in tree.body if isinstance(n,ast.ClassDef) and n.name=="Message")
values={}
for n in message.body:
    if isinstance(n,ast.Assign) and isinstance(n.value,ast.Constant):
        for target in n.targets:
            if isinstance(target,ast.Name):values[target.id]=n.value.value
assert values.get("Url")==3 and values.get("Directory")==2,values
print("Bundled gallery-dl protocol verified")
