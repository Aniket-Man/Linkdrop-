"""Offline hybrid routing checks with the native aria2 executable and a controlled origin."""
import hashlib
import importlib.util
import os
from pathlib import Path
import re
import shutil
import socket
import ssl
import subprocess
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from tempfile import TemporaryDirectory
from threading import Thread
import unittest
from unittest.mock import patch

assets = Path(__file__).resolve().parents[1] / "app/src/main/assets"
spec = importlib.util.spec_from_file_location("direct_download", assets / "direct_download.py")
worker = importlib.util.module_from_spec(spec)
spec.loader.exec_module(worker)
exec(compile((assets / "direct_acceleration.py").read_text(), "direct_acceleration.py", "exec"), worker.__dict__)
SIZE = 40 * 1024**2
CHUNK = bytes(range(256)) * 4096
ENGINE = os.environ.get("LINKDROP_TEST_ARIA") or shutil.which("aria2c")


class Origin(BaseHTTPRequestHandler):
    def log_message(self, *_args):
        pass

    def do_GET(self):
        size_total = self.server.size
        raw_range = self.headers.get("Range")
        self.server.requests.append((raw_range, self.headers.get("If-Range")))
        match = re.fullmatch(r"bytes=(\d+)-(\d+)", raw_range or "")
        if match and self.server.mode != "sequential":
            start, end = int(match[1]), int(match[2])
            if start != end and self.server.mode == "limited":
                self.send_response(429)
                self.end_headers()
                return
            self.send_response(206)
            self.send_header("Content-Range", "bytes %d-%d/%d" % (start, end, size_total))
        else:
            start, end = 0, size_total - 1
            self.send_response(200)
        self.send_header("ETag", '"v2"' if start != end and self.server.mode == "changed" else '"v1"')
        self.send_header("Content-Length", str(end - start + 1))
        self.send_header("Content-Type", "application/octet-stream")
        self.end_headers()
        try:
            for offset in range(start, end + 1, len(CHUNK)):
                size = min(end - offset + 1, len(CHUNK))
                padding = offset % 256
                self.wfile.write((CHUNK + CHUNK[:256])[padding:padding + size])
                if getattr(self.server,"delay",0): time.sleep(self.server.delay)
        except (BrokenPipeError, ConnectionResetError):
            pass


class HybridTest(unittest.TestCase):
    def setUp(self):
        self.folder = TemporaryDirectory()
        self.addCleanup(self.folder.cleanup)
        self.server = ThreadingHTTPServer(("127.0.0.1", 0), Origin)
        self.server.requests = []
        self.server.mode = "ranges"
        self.server.size = SIZE
        Thread(target=self.server.serve_forever, daemon=True, kwargs={"poll_interval": .02}).start()
        self.addCleanup(self.server.server_close)
        self.addCleanup(self.server.shutdown)

    def run_download(self, expected=""):
        def pinned(host, _port):
            self.assertEqual(host, "files.example.org")
            return socket.create_connection(self.server.server_address, timeout=4)
        with patch.object(worker, "pinned_socket", side_effect=pinned):
            return worker.transfer("http://files.example.org/archive.bin", Path(self.folder.name),
                                   ssl.create_default_context(), lambda _: None, expected, 0, ENGINE, 2)

    def test_keepalive_reuses_exact_origin(self):
        class PersistentOrigin(Origin):
            protocol_version = "HTTP/1.1"
        server=ThreadingHTTPServer(("127.0.0.1",0),PersistentOrigin)
        server.requests=[];server.mode="ranges";server.size=SIZE
        thread=Thread(target=server.serve_forever,daemon=True,kwargs={"poll_interval":.02});thread.start()
        opens=[]
        def pinned(host, _port):
            opens.append(host)
            return socket.create_connection(server.server_address,timeout=4)
        gateway=worker.RangeGateway("http://files.example.org/archive.bin",'"v1"',SIZE,
            {"Connection":"keep-alive"},ssl.create_default_context(),2)
        try:
            with patch.object(worker,"pinned_socket",side_effect=pinned):
                for start,end in ((0,127),(128,255)):
                    conn,response,final=gateway.open_range(start,end)
                    self.assertEqual(response.status,206)
                    self.assertEqual(len(response.read()),128)
                    self.assertFalse(response.will_close)
                    gateway.recycle(conn)
            self.assertEqual(len(opens),1)
        finally:
            gateway.close_pool();gateway.server_close();server.shutdown();server.server_close()

    def test_adaptive_ranges_respect_grant(self):
        admission = worker.RangeAdmission(4)
        admission.active = 2
        admission.observe(100)
        self.assertEqual(admission.target, 3)
        admission.observe(103)
        self.assertEqual(admission.target, 3,"insufficient active ranges are not comparable")
        admission.active=3
        admission.observe(103)
        self.assertEqual(admission.target, 2)
        admission.active=2
        admission.observe(45)
        self.assertEqual(admission.target, 1)
        admission.close()
        self.assertFalse(admission.enter())

    def test_direct_tls_command(self):
        ca=Path(self.folder.name)/"ca.pem";ca.write_text("fixture")
        output=Path(self.folder.name)/"video.part"
        cmd=worker.direct_tls_options("aria2c",output,"https://rr1.googlevideo.com/video",{"User-Agent":"test"},'"v1"',str(ca))
        self.assertIn("--check-certificate=true",cmd)
        self.assertIn("--max-connection-per-server=1",cmd)
        self.assertIn('--header=If-Match: "v1"',cmd)
        with self.assertRaises(worker.Failure):
            worker.direct_tls_options("aria2c",output,"http://rr1.googlevideo.com/video",{},'"v1"',str(ca))
        with self.assertRaises(worker.Failure):
            worker.direct_tls_options("aria2c",output,"https://rr1.googlevideo.com/video",{"Cookie":"secret"},'"v1"',str(ca))

    def test_live_handoff(self):
        admission=worker.RangeAdmission(3,3)
        admission.active=3
        admission.expand(4)
        self.assertEqual(admission.maximum,4)
        self.assertEqual(admission.target,4)
        self.assertTrue(admission.enter())
        self.assertEqual(admission.active,4)
        admission.expand(4)
        self.assertEqual(admission.target,4)
        admission.leave()
        admission.close()

    def test_stable_learning_and_initial_hint(self):
        admission=worker.RangeAdmission(4,initial=8)
        self.assertEqual(admission.target,4)
        admission.active=4
        for _ in range(3): admission.observe(100)
        self.assertEqual(admission.learned,4)
        admission.observe(50)
        self.assertEqual(admission.target,3)
        self.assertEqual(admission.learned,0)
        self.assertEqual(worker.RangeAdmission(2,initial=4).target,2)

    @unittest.skipUnless(ENGINE, "native aria2 fixture not installed")
    def test_native_handoff_during_transfer(self):
        self.server.delay=.10
        folder=Path(self.folder.name)
        labels=[]
        def report(event):
            label=event.get("engine","")
            labels.append(label)
            if event["bytes"]>0 and " / 1 max" in label:
                (folder/"audio-finished").touch()
        def pinned(host,_port):
            return socket.create_connection(self.server.server_address,timeout=4)
        with patch.object(worker,"pinned_socket",side_effect=pinned):
            result=worker.accelerate("http://files.example.org/archive.bin",folder,
                ssl.create_default_context(),report,ENGINE,1,media=True,ceiling=2,
                yt_dlp=os.environ.get("LINKDROP_TEST_YTDLP",""))
        self.assertIsNotNone(result)
        self.assertTrue(any(" / 1 max" in label for label in labels),labels)
        self.assertTrue(any(" / 2 max" in label for label in labels),labels)
        self.assertEqual(hashlib.sha256(result[0].read_bytes()).digest(),hashlib.sha256(CHUNK*(SIZE//len(CHUNK))).digest())

    @unittest.skipUnless(ENGINE and shutil.which("openssl"),"native TLS fixture not installed")
    def test_native_https_certificate_verification(self):
        folder=Path(self.folder.name)
        cert,key=folder/"cert.pem",folder/"key.pem"
        subprocess.run(["openssl","req","-x509","-newkey","rsa:2048","-nodes","-days","1",
            "-subj","/CN=127.0.0.1","-addext","subjectAltName=IP:127.0.0.1",
            "-keyout",str(key),"-out",str(cert)],check=True,stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL)
        server=ThreadingHTTPServer(("127.0.0.1",0),Origin)
        server.requests=[];server.size=1024**2;server.mode="ranges"
        tls=ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER);tls.load_cert_chain(cert,key)
        server.socket=tls.wrap_socket(server.socket,server_side=True)
        Thread(target=server.serve_forever,daemon=True,kwargs={"poll_interval":.02}).start()
        try:
            # Only the local test fixture rewrites the validated production URL.
            output=folder/"trusted.part"
            cmd=worker.direct_tls_options(ENGINE,output,"https://rr1.googlevideo.com/video",{},'"v1"',str(cert))
            cmd[-1]="https://127.0.0.1:%d/fixture"%server.server_port
            env={k:v for k,v in os.environ.items() if not k.lower().endswith("_proxy")}
            result=subprocess.run(cmd,env=env,timeout=20,capture_output=True)
            self.assertEqual(result.returncode,0,result.stderr.decode(errors="replace"))
            self.assertEqual(output.read_bytes(),CHUNK)
            bad=[x for x in cmd if not x.startswith("--ca-certificate=")]
            bad[bad.index("--out=trusted.part")]="--out=untrusted.part"
            result=subprocess.run(bad,env=env,timeout=20,capture_output=True)
            self.assertNotEqual(result.returncode,0)
        finally:
            server.shutdown();server.server_close()

    @unittest.skipUnless(ENGINE, "native aria2 fixture not installed")
    def test_parallel_ranges_and_checksum(self):
        expected = hashlib.sha256()
        for _ in range(SIZE // len(CHUNK)):
            expected.update(CHUNK)
        result = self.run_download(expected.hexdigest())
        self.assertEqual(result["engine"], "aria2")
        self.assertEqual((Path(self.folder.name) / "data.part").stat().st_size, SIZE)
        segmented = [request for request, validator in self.server.requests if validator == '"v1"']
        self.assertGreaterEqual(len(segmented), 2, self.server.requests)

    @unittest.skipUnless(ENGINE, "native aria2 fixture not installed")
    def test_smaller_eligible_file(self):
        self.server.size = 12 * 1024**2
        result = self.run_download()
        self.assertEqual(result["engine"], "aria2")
        self.assertEqual((Path(self.folder.name) / "data.part").stat().st_size, self.server.size)

    @unittest.skipUnless(ENGINE, "native aria2 fixture not installed")
    def test_single_connection_media_uses_aria(self):
        self.server.size = 1024**2
        def pinned(host, _port):
            return socket.create_connection(self.server.server_address, timeout=4)
        archive=os.environ.get("LINKDROP_TEST_YTDLP","")
        if archive:
            cmd=worker.upstream_aria_options(archive,ENGINE,Path(self.folder.name)/"aria.part",1,False,
                "http://127.0.0.1:9999/fixture",Path(self.folder.name)/"external-empty.cookies")
            self.assertIn("--max-connection-per-server=1",cmd)
            self.assertIn("--split=1",cmd)
            self.assertIn("--max-concurrent-downloads=1",cmd)
            self.assertEqual(cmd[-1],"http://127.0.0.1:9999/fixture")
        with patch.object(worker, "pinned_socket", side_effect=pinned):
            result=worker.accelerate("http://files.example.org/archive.bin", Path(self.folder.name),
                ssl.create_default_context(), lambda _: None, ENGINE, 1, media=True,
                yt_dlp=os.environ.get("LINKDROP_TEST_YTDLP",""))
        self.assertIsNotNone(result)
        self.assertEqual(result[0].stat().st_size, self.server.size)

    @unittest.skipUnless(ENGINE, "native aria2 fixture not installed")
    def test_unsupported_ranges_fall_back_to_http(self):
        self.server.mode = "sequential"
        self.assertEqual(self.run_download()["engine"], "HTTP")
        self.assertEqual(self.server.requests, [("bytes=0-0", None), (None, None)])

    @unittest.skipUnless(ENGINE, "native aria2 fixture not installed")
    def test_no_fallback_after_rate_limit_or_changed_representation(self):
        for mode, reason in (("limited", "rate"), ("changed", "representation")):
            self.server.mode = mode
            with self.assertRaisesRegex(worker.Failure, reason):
                self.run_download()
        self.assertFalse((Path(self.folder.name) / "data.part").exists())
        self.assertTrue(all(request is not None for request, _ in self.server.requests))


if __name__ == "__main__":
    unittest.main()
