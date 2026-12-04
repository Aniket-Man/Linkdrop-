"""Lookup-only framed protocol; the original CLI is the recovery path."""
import contextlib
import json
import sys
import tempfile

sys.path.insert(0, sys.argv[1])
import yt_dlp

protocol = sys.stdout
for line in sys.stdin:
    request = None
    try:
        request = json.loads(line)
        args = request["args"]
        if ("--dump-single-json" not in args or "--skip-download" not in args
                or not isinstance(request["id"], int)):
            raise ValueError("Invalid lookup")
        with tempfile.TemporaryFile(mode="w+", encoding="utf-8") as out, \
                tempfile.TemporaryFile(mode="w+", encoding="utf-8") as err:
            with contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
                try:
                    code = yt_dlp.main(args) or 0
                except SystemExit as exc:
                    code = exc.code if isinstance(exc.code, int) else 1
            out.seek(0)
            data = out.read(8_000_001)
            err.seek(0)
            error = err.read(120_000)[-12000:]
            if len(data) > 8_000_000:
                raise ValueError("Oversized response")
            reply = dict(id=request["id"], code=code, data=data, error=error)
    except Exception:
        reply = dict(id=request.get("id", -1) if isinstance(request, dict) else -1,
                     internal=True)
    protocol.write("LDW1:" + json.dumps(reply, ensure_ascii=True) + "\n")
    protocol.flush()
