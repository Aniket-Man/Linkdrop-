"""Exercise the direct transfer against a controlled HTTP server."""
import hashlib
import importlib.util
import json
from pathlib import Path
import socket
import ssl
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from tempfile import TemporaryDirectory
from threading import Thread
import unittest
from unittest.mock import patch

spec = importlib.util.spec_from_file_location(
    "direct_download", Path(__file__).resolve().parents[1] / "app/src/main/assets/direct_download.py")
download = importlib.util.module_from_spec(spec)
spec.loader.exec_module(download)
DATA = bytes(range(256)) * 4096
LARGE_SIZE = 5 * 1024**3


class Fixture(BaseHTTPRequestHandler):
    def log_message(self, *_args):
        pass

    def do_GET(self):
        self.server.requests.append((self.path, self.headers.get("Range"), self.headers.get("If-Range")))
        if self.path in ("/redirect", "/private"):
            self.send_response(302)
            self.send_header("Location", "/file" if self.path == "/redirect" else "http://127.0.0.1/hidden")
            self.end_headers()
            return
        if self.path == "/limited":
            self.send_response(429)
            self.end_headers()
            return
        range_header = self.headers.get("Range")
        etag = self.server.etag
        start = int(range_header[6:-1]) if range_header and self.headers["If-Range"] == etag else 0
        total = LARGE_SIZE if self.path in ("/large", "/large-resume") else len(DATA)
        self.send_response(206 if start else 200)
        self.send_header("ETag", etag)
        self.send_header("Content-Type", "text/html" if self.path == "/webpage" else "application/octet-stream")
        self.send_header("Content-Length", str(total - start))
        if self.path != "/webpage":
            self.send_header("Content-Disposition", "attachment; filename*=UTF-8''test%20file.bin")
        if start:
            self.send_header("Content-Range",
                             "bytes %d-%d/%d" % (start + self.server.bad_range, total - 1, total))
        self.end_headers()
        try:
            if self.path == "/large-resume":
                self.wfile.write(DATA[-1024:])
            elif self.path == "/interrupted" and not start:
                self.wfile.write(DATA[:download.BLOCK])
            else:
                self.wfile.write(DATA[start:])
        except (BrokenPipeError, ConnectionResetError):
            pass


class DirectDownloadTest(unittest.TestCase):
    def setUp(self):
        self.directory = TemporaryDirectory()
        self.addCleanup(self.directory.cleanup)
        self.folder = Path(self.directory.name)
        self.server = ThreadingHTTPServer(("127.0.0.1", 0), Fixture)
        self.server.requests = []
        self.server.etag = '"version1"'
        self.server.bad_range = 0
        Thread(target=self.server.serve_forever, kwargs={"poll_interval": 0.01}, daemon=True).start()
        self.addCleanup(self.server.server_close)
        self.addCleanup(self.server.shutdown)
        self.tls = ssl.create_default_context()

    def transfer(self, route="/file", checksum="", limit=0):
        events = []
        def connect(host, _port):
            self.assertEqual(host, "files.example.org")
            return socket.create_connection(self.server.server_address, timeout=2)
        with patch.object(download, "pinned_socket", side_effect=connect):
            return download.transfer("http://files.example.org" + route, self.folder, self.tls, events.append, checksum, limit)

    def partial(self, original="/file", final="/file"):
        offset = 14_159
        (self.folder / "data.part").write_bytes(DATA[:offset])
        (self.folder / "identity.json").write_text(json.dumps({
            "source": download.digest("http://files.example.org" + original),
            "resolved": download.digest("http://files.example.org" + final),
            "etag": '"version1"', "size": len(DATA),
        }))
        return "bytes=%d-" % offset

    def test_network_address_policy(self):
        for ip in ("127.0.0.1", "10.0.0.7", "100.64.0.1", "169.254.169.254", "224.0.0.1",
                   "::1", "::ffff:127.0.0.1", "64:ff9b::a00:1", "2002:7f00:1::", "fd00::5", "ff02::1"):
            self.assertFalse(download.public_address(ip), ip)
        self.assertTrue(download.public_address("93.184.215.14"))
        self.assertTrue(download.public_address("2606:4700::1111"))
        for url in ("https://files.example.org:444/a", "ftp://files.example.org/a",
                    "https://me@files.example.org/a", "http://127.0.0.1/a", "https://files.example.org/a#b"):
            with self.assertRaisesRegex(download.Failure, "address"):
                download.endpoint(url)
        answers = [(socket.AF_INET, socket.SOCK_STREAM, 6, "", (ip, 443)) for ip in ("93.184.215.14", "192.168.0.4")]
        with patch.object(socket, "getaddrinfo", return_value=answers), patch.object(socket, "socket") as create:
            with self.assertRaisesRegex(download.Failure, "address"):
                download.pinned_socket("files.example.org", 443)
            create.assert_not_called()

    def test_completed_and_checksum(self):
        checksum = hashlib.sha256(DATA).hexdigest()
        result = self.transfer(checksum=checksum)
        self.assertEqual(result, {"done": True, "name": "test file.bin", "mime": "application/octet-stream", "engine": "HTTP"})
        self.assertEqual((self.folder / "data.part").read_bytes(), DATA)
        self.assertEqual(result, self.transfer(checksum=checksum))
        self.assertEqual(len(self.server.requests), 1)
        with self.assertRaisesRegex(download.Failure, "checksum"):
            self.transfer(checksum="0" * 64)

    def test_cached_file_corruption(self):
        checksum = hashlib.sha256(DATA).hexdigest()
        self.transfer(checksum=checksum)
        (self.folder / "data.part").write_bytes(b"x" * len(DATA))
        with self.assertRaisesRegex(download.Failure, "checksum"):
            self.transfer(checksum=checksum)

    def test_resume_after_disconnect(self):
        with self.assertRaisesRegex(download.Failure, "network"):
            self.transfer("/interrupted")
        self.assertEqual((self.folder / "data.part").stat().st_size, download.BLOCK)
        self.transfer("/interrupted")
        self.assertEqual(self.server.requests[-1], ("/interrupted", "bytes=%d-" % download.BLOCK, '"version1"'))
        self.assertEqual((self.folder / "data.part").read_bytes(), DATA)

    def test_resume_validator_only_on_verified_redirect_target(self):
        expected = self.partial("/redirect", "/file")
        self.transfer("/redirect")
        self.assertEqual(self.server.requests, [("/redirect", None, None), ("/file", expected, '"version1"')])
        self.assertEqual((self.folder / "data.part").read_bytes(), DATA)

    def test_bad_range_restarts_fresh(self):
        expected = self.partial()
        self.server.bad_range = 1
        self.transfer()
        self.assertEqual(self.server.requests, [("/file", expected, '"version1"'), ("/file", None, None)])
        self.assertEqual((self.folder / "data.part").read_bytes(), DATA)

    def test_changed_etag_restarts_fresh(self):
        expected = self.partial()
        self.server.etag = '"version2"'
        self.transfer()
        self.assertEqual(self.server.requests, [("/file", expected, '"version1"')])
        self.assertEqual((self.folder / "data.part").read_bytes(), DATA)

    def test_known_large_file_storage_preflight(self):
        usage = download.shutil.disk_usage(self.folder)
        with patch.object(download.shutil, "disk_usage", return_value=usage._replace(free=6 * 1024**3)):
            with self.assertRaisesRegex(download.Failure, "storage"):
                self.transfer("/large")
        self.assertFalse((self.folder / "data.part").exists())

    def test_resume_at_offset_above_four_gib(self):
        path = self.folder / "data.part"
        offset = LARGE_SIZE - 1024
        with path.open("wb") as stream:
            stream.truncate(offset)
        resource = download.digest("http://files.example.org/large-resume")
        (self.folder / "identity.json").write_text(json.dumps({
            "source": resource, "resolved": resource, "etag": '"version1"', "size": LARGE_SIZE,
        }))
        usage = download.shutil.disk_usage(self.folder)
        with patch.object(download.shutil, "disk_usage", return_value=usage._replace(free=7 * 1024**3)):
            self.transfer("/large-resume")
        self.assertEqual(self.server.requests, [("/large-resume", "bytes=%d-" % offset, '"version1"')])
        self.assertEqual(path.stat().st_size, LARGE_SIZE)
        with path.open("rb") as stream:
            stream.seek(offset)
            self.assertEqual(stream.read(), DATA[-1024:])

    def test_transfer_respects_speed_limit(self):
        start = time.monotonic()
        self.transfer(limit=len(DATA) * 4)
        self.assertGreaterEqual(time.monotonic() - start, .24)

    def test_private_redirect_and_rate_and_page(self):
        for url, reason in (("/private", "address"), ("/limited", "rate"), ("/webpage", "page")):
            with self.assertRaisesRegex(download.Failure, reason):
                self.transfer(url)
        self.assertEqual([url for url, _, _ in self.server.requests], ["/private", "/limited", "/webpage"])
        self.assertFalse((self.folder / "data.part").exists())


if __name__ == "__main__":
    unittest.main()
