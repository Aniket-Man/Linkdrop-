import json
import pathlib
import subprocess
import sys
import tempfile
import unittest

ROOT = pathlib.Path(__file__).resolve().parents[1]
WORKER = ROOT / "app/src/main/assets/lookup_worker.py"

class LookupProtocol(unittest.TestCase):
    def test_multiple_requests_and_error(self):
        with tempfile.TemporaryDirectory() as directory:
            module = pathlib.Path(directory) / "yt_dlp.py"
            module.write_text("import json, sys\n"
                              "def main(args):\n"
                              "    if args[-1] == 'fail':\n"
                              "        print('failure', file=sys.stderr)\n"
                              "        raise SystemExit(1)\n"
                              "    print(json.dumps({'id': args[-1]}))\n"
                              "    raise SystemExit(0)\n")
            args = ["--dump-single-json", "--skip-download", "--"]
            commands = [dict(id=i,args=args+[value]) for i,value in enumerate(["first","fail","second"])]
            commands.append(dict(id=3,args=["--download"]))
            p = subprocess.run([sys.executable, "-u", str(WORKER), directory],
                               input="".join(json.dumps(r)+"\n" for r in commands),
                               text=True, capture_output=True, timeout=10, check=True)
            replies = [json.loads(line[5:]) for line in p.stdout.splitlines() if line.startswith("LDW1:")]
            self.assertEqual([r["id"] for r in replies], [0,1,2,3])
            self.assertEqual(json.loads(replies[0]["data"])["id"], "first")
            self.assertEqual(replies[1]["code"], 1)
            self.assertEqual(json.loads(replies[2]["data"])["id"], "second")
            self.assertTrue(replies[3]["internal"])

if __name__ == "__main__":
    unittest.main()
