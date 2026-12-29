"""Run aria2 against a private range gateway. Only the app transport contacts the origin."""
import ctypes
import http.server
import secrets
import signal
import subprocess
import threading


class RangeAdmission:
    def __init__(self, maximum, initial=0):
        self.cv = threading.Condition()
        self.maximum = maximum
        self.target = max(1,min(initial if initial>0 else 2, maximum))
        self.observations = 0
        self.learned = 0
        self.active = 0
        self.closed = False
        self.previous = 0
        self.baseline = 0
        self.trial = False
        self.hold = 0

    def expand(self, maximum):
        with self.cv:
            if maximum > self.maximum:
                self.maximum = maximum
                self.target = min(maximum, self.target + 1)
                self.trial = False
                self.previous = 0
                self.hold = 1
                self.cv.notify_all()

    def enter(self):
        with self.cv:
            self.cv.wait_for(lambda: self.closed or self.active < self.target)
            if self.closed:
                return False
            self.active += 1
            return True

    def leave(self):
        with self.cv:
            self.active -= 1
            self.cv.notify_all()

    def close(self):
        with self.cv:
            self.closed = True
            self.cv.notify_all()

    def observe(self, rate):
        with self.cv:
            # A sample with fewer active ranges than the target is not comparable.
            if not rate or self.active < self.target:
                return
            self.observations += 1
            if self.trial:
                if rate < self.baseline * 1.05:
                    self.target -= 1
                self.trial = False
                self.hold = 2
                if self.observations >= 3: self.learned = self.target
            elif self.previous and rate < self.previous * .65 and self.target > 1:
                self.target -= 1
                self.learned = 0
                self.hold = 2
            elif self.hold:
                self.hold -= 1
                if self.observations >= 3: self.learned = self.target
            elif self.active == self.target and self.target < self.maximum:
                self.baseline = rate
                self.trial = True
                self.target += 1
            elif self.observations >= 3:
                self.learned = self.target
            self.previous = rate
            self.cv.notify_all()


class RangeGateway(http.server.ThreadingHTTPServer):
    daemon_threads = True
    request_queue_size = 12

    def __init__(self, url, etag, total, headers, ssl_context, maximum, initial=0):
        self.resource = url
        self.hash = digest(url)
        self.etag = etag
        self.total = total
        self.headers = headers
        self.tls = ssl_context
        self.token = "/" + secrets.token_urlsafe(32)
        self.admission = RangeAdmission(maximum, initial)
        self.lock = threading.Lock()
        self.handled_bytes = 0
        self.failure = None
        self.clients = threading.BoundedSemaphore(maximum + 2)
        self.idle = []
        self.pool_limit = maximum
        self.pool_closed = False
        super().__init__(("127.0.0.1", 0), GatewayRequest)

    def get_request(self):
        connection, address = super().get_request()
        connection.settimeout(25)
        return connection, address

    def process_request(self, connection, address):
        if not self.clients.acquire(blocking=False):
            self.shutdown_request(connection)
            return
        try:
            super().process_request(connection, address)
        except BaseException:
            self.clients.release()
            raise

    def process_request_thread(self, connection, address):
        try:
            super().process_request_thread(connection, address)
        finally:
            self.clients.release()

    def open_range(self, start, end):
        # Reuse only a fully consumed response from this exact pinned origin.
        with self.lock:
            connection = self.idle.pop() if self.idle else None
        if connection is not None:
            try:
                parts, _, _ = endpoint(self.resource)
                target = (parts.path or "/") + ("?" + parts.query if parts.query else "")
                connection.request("GET", target, headers={**self.headers,
                    "Range": "bytes=%d-%d" % (start, end), "If-Range": self.etag})
                response = connection.getresponse()
                return connection, response, self.resource
            except (OSError, http.client.HTTPException):
                # Stale keep-alive sockets can fail before a response; one fresh connection is safe.
                connection.close()
        return request(self.resource, self.headers, self.tls, (self.hash, start, self.etag, end))

    def recycle(self, connection):
        with self.lock:
            if not self.pool_closed and not self.failure and connection.sock is not None and len(self.idle) < self.pool_limit:
                self.idle.append(connection)
                return
        connection.close()

    def close_pool(self):
        with self.lock:
            self.pool_closed = True
            idle, self.idle = self.idle, []
        for connection in idle:
            connection.close()

    def track(self, count):
        with self.lock:
            self.handled_bytes += count

    def fail(self, error):
        with self.lock:
            if not self.failure:
                self.failure = error
        self.admission.close()

    def status(self):
        with self.lock:
            return self.handled_bytes, self.failure


class GatewayRequest(http.server.BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def log_message(self, *_args):
        pass

    def validate(self):
        self.close_connection = True
        if self.path != self.server.token:
            self.send_error(404)
            return False
        return True

    def send_range_headers(self, start, end, partial):
        self.send_response(206 if partial else 200)
        self.send_header("Content-Length", str(end - start + 1))
        self.send_header("Accept-Ranges", "bytes")
        self.send_header("Content-Type", "application/octet-stream")
        self.send_header("Connection", "close")
        if partial:
            self.send_header("Content-Range", "bytes %d-%d/%d" % (start, end, self.server.total))
        self.end_headers()

    def do_HEAD(self):
        if self.validate():
            self.send_range_headers(0, self.server.total - 1, False)

    def do_GET(self):
        if not self.validate():
            return
        raw = self.headers.get("Range")
        total = self.server.total
        if raw:
            match = re.fullmatch(r"bytes=(\d{1,19})-(\d{0,19})", raw)
            if not match:
                self.send_error(416)
                return
            start = int(match[1])
            end = int(match[2]) if match[2] else total - 1
            if not 0 <= start <= end < total:
                self.send_error(416)
                return
        else:
            start, end = 0, total - 1
        if not self.server.admission.enter():
            self.send_error(503)
            return
        connection = None
        reusable = False
        try:
            connection, response, final = self.server.open_range(start, end)
            if response.status in (401, 403, 407, 429, 451) or 500 <= response.status <= 599:
                check_status(response.status)
            size = end - start + 1
            expected = "bytes %d-%d/%d" % (start, end, total)
            if (response.status != 206 or digest(final) != self.server.hash
                    or response.getheader("ETag") != self.server.etag
                    or response.getheader("Content-Range", "").strip() != expected
                    or response.getheader("Content-Encoding", "identity").strip().lower() != "identity"
                    or length(response) not in (-1, size)):
                raise Failure("representation")
            self.send_range_headers(start, end, bool(raw))
            remaining = size
            while remaining:
                block = response.read(min(remaining, BLOCK))
                if not block:
                    raise Failure("network")
                self.wfile.write(block)
                self.server.track(len(block))
                remaining -= len(block)
            # Finish any chunked framing before returning this connection to the pool.
            if response.read(1):
                raise Failure("representation")
            reusable = not response.will_close
        except Failure as error:
            self.server.fail(error)
        except ssl.SSLError:
            self.server.fail(Failure("tls"))
        except (BrokenPipeError, ConnectionResetError):
            # aria2 may replace a connection as it splits a segment.
            pass
        except (OSError, http.client.HTTPException):
            self.server.fail(Failure("network"))
        finally:
            if connection:
                if reusable:
                    self.server.recycle(connection)
                else:
                    connection.close()
            self.server.admission.leave()


def accelerate(raw, folder, ssl_context, report, executable, maximum, expected_size=0, media_headers=None, media=False, yt_dlp="", reason=None, initial=0, ceiling=0):
    def unsupported(why):
        if reason is not None: reason.append(why)
        return None
    headers = {"Accept-Encoding": "identity", "User-Agent": "LinkDrop Direct", "Connection": "close"}
    if media_headers:
        headers.update(media_headers)
    connection, response, final = request(raw, {**headers, "Range": "bytes=0-0"}, ssl_context)
    try:
        if response.status in (200, 416):
            return unsupported("server does not support byte ranges")
        if response.status != 206:
            check_status(response.status)
        value = re.fullmatch(r"bytes 0-0/([0-9]{1,19})", response.getheader("Content-Range", "").strip())
        etag = response.getheader("ETag", "")
        if not value or length(response) not in (-1, 1):
            return unsupported("invalid range response")
        if not ETAG.fullmatch(etag):
            return unsupported("strong file identity unavailable")
        total = int(value[1])
        if not (1 if media else 2 * 1024**2) <= total <= MAX_SIZE or expected_size and total != expected_size:
            return unsupported("file size not verified")
        details = info(response, final)
        if shutil.disk_usage(folder).free < total * 2 + RESERVE:
            raise Failure("storage")
        size_cap = 1 if total < 10 * 1024**2 else 2 if total < 50 * 1024**2 else 4 if total < 250 * 1024**2 else 6 if total < 1024**3 else 8
        maximum = min(maximum, size_cap)
        ceiling = max(maximum, min(ceiling, size_cap, maximum + 1))
        if maximum < (1 if media else 2):
            return unsupported("connection budget too low")
    finally:
        connection.close()

    output = folder / "aria.part"
    control = folder / "aria.part.aria2"
    checkpoint = folder / "aria.identity.json"
    identity = {"source": digest(raw), "resolved": digest(final), "etag": etag, "size": total}
    resume = False
    try:
        resume = (0 < control.stat().st_size <= 1024 * 1024 and 0 < output.stat().st_size <= total
                  and checkpoint.stat().st_size <= 8192 and json.loads(checkpoint.read_text()) == identity)
    except (OSError, ValueError):
        pass
    if not resume:
        discard_acceleration(folder)
    record(checkpoint, identity)
    keep = False
    gateway = RangeGateway(final, etag, total, {**headers, "Connection": "keep-alive"}, ssl_context, ceiling, initial)
    gateway.admission.maximum = maximum
    gateway.admission.target = min(gateway.admission.target, maximum)
    process = thread = None
    parent = os.getpid()
    libc = ctypes.CDLL(None)

    def stop_with_parent():
        if libc.prctl(1, signal.SIGKILL, 0, 0, 0) or os.getppid() != parent:
            os._exit(125)

    try:
        options = [
            executable, "--no-conf=true", "--enable-rpc=false", "--no-netrc=true",
            "--all-proxy=", "--max-connection-per-server=" + str(ceiling), "--split=" + str(ceiling),
            "--min-split-size=1M", "--max-tries=1", "--connect-timeout=10", "--timeout=20",
            "--file-allocation=none", "--allow-overwrite=false", "--auto-file-renaming=false",
            "--continue=" + ("true" if resume else "false"), "--auto-save-interval=1",
            "--summary-interval=0", "--console-log-level=error",
            "--show-console-readout=false", "--download-result=hide",
            "--dir=" + str(folder), "--out=" + output.name,
            "http://127.0.0.1:" + str(gateway.server_port) + gateway.token,
        ]
        env = {key: value for key, value in os.environ.items() if not key.lower().endswith("_proxy")}
        # The upstream builder receives exclusively a private loopback URL.
        cookies = folder / "external-empty.cookies"
        if media and yt_dlp:
            try:
                options = upstream_aria_options(yt_dlp, executable, output, ceiling, resume,
                                                options[-1], cookies)
            except (ImportError, AttributeError, TypeError, ValueError, OSError):
                # Preserve compatibility if the pinned upstream API changes.
                pass
        try:
            process = subprocess.Popen(options, stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL,
                                       stderr=subprocess.DEVNULL, env=env, preexec_fn=stop_with_parent)
        except (OSError, subprocess.SubprocessError):
            return unsupported("native aria2 could not start")
        thread = threading.Thread(target=gateway.serve_forever, daemon=True)
        thread.start()
        previous = 0
        last = last_report = last_progress = time.monotonic()
        high_water = 0
        report({"bytes": 0, "total": total, "engine": "aria2"})
        while process.poll() is None:
            time.sleep(.25)
            if maximum < ceiling and (folder / "audio-finished").is_file():
                gateway.admission.expand(ceiling)
                maximum = ceiling
            count, failure = gateway.status()
            if failure:
                raise failure
            now = time.monotonic()
            if count > high_water:
                high_water, last_progress = count, now
            elif now - last_progress >= 60:
                raise Failure("network")
            if now - last >= 5:
                if count < total * .90:
                    gateway.admission.observe((count - previous) / (now - last))
                previous, last = count, now
            if now - last_report >= .5:
                last_report = now
                with gateway.admission.cv:
                    label = "aria2 · %d active / %d max" % (gateway.admission.active, maximum)
                report({"bytes": min(count, total - 1), "total": total, "engine": label})
        _, failure = gateway.status()
        if failure:
            raise failure
        if process.returncode or not output.is_file() or output.stat().st_size != total or control.exists():
            return unsupported("native aria2 did not finish")
        with gateway.admission.cv:
            learned=gateway.admission.learned
        if learned and maximum>1: details["preferred_connections"]=learned
        return output, total, details
    except Failure as error:
        keep = str(error) == "network"
        raise
    finally:
        if process and process.poll() is None:
            process.kill()
            process.wait()
        gateway.admission.close()
        if thread:
            gateway.shutdown()
        gateway.server_close()
        gateway.close_pool()
        (folder / "external-empty.cookies").unlink(missing_ok=True)
        if not keep:
            checkpoint.unlink(missing_ok=True)
            control.unlink(missing_ok=True)


def direct_tls_options(executable, output, raw, headers, etag, ca):
    parts, host, _ = endpoint(raw)
    if parts.scheme != "https" or not host.endswith(".googlevideo.com"):
        raise Failure("address")
    if not ETAG.fullmatch(etag) or any(ord(c) > 126 for c in etag) or not Path(ca).is_file():
        raise Failure("response")
    options = [executable, "--no-conf=true", "--enable-rpc=false", "--no-netrc=true",
               "--all-proxy=", "--check-certificate=true", "--ca-certificate=" + ca,
               "--max-connection-per-server=1", "--split=1", "--max-concurrent-downloads=1",
               "--max-tries=1", "--connect-timeout=10", "--timeout=30", "--file-allocation=none",
               "--continue=false", "--allow-overwrite=false", "--auto-file-renaming=false",
               "--summary-interval=0", "--console-log-level=error", "--show-console-readout=false",
               "--download-result=hide", "--header=Accept-Encoding: identity",
               "--header=If-Match: " + etag, "--dir=" + str(output.parent), "--out=" + output.name]
    for name, value in headers.items():
        if name.lower() not in ("user-agent", "accept", "accept-language", "sec-fetch-mode"):
            raise Failure("response")
        if any(ord(c) < 32 or ord(c) > 126 for c in value):
            raise Failure("response")
        options.append("--header=" + name + ": " + value)
    return options + ["--", raw]


def direct_tls_media(raw, folder, ssl_context, report, executable, expected, headers):
    """Opt-in native HTTPS experiment: one contiguous stream, no redirects or insecure retries."""
    parts, host, _ = endpoint(raw)
    if parts.scheme != "https" or not host.endswith(".googlevideo.com"):
        return None
    connection, response, final = request(raw, {**headers, "Accept-Encoding": "identity",
                                               "Connection": "close", "Range": "bytes=0-0"}, ssl_context)
    try:
        if response.status in (200, 416) or final != raw:
            return None
        check_status(response.status) if response.status != 206 else None
        match = re.fullmatch(r"bytes 0-0/([0-9]{1,19})", response.getheader("Content-Range", ""))
        etag = response.getheader("ETag", "")
        if not match or not ETAG.fullmatch(etag) or any(ord(c)>126 for c in etag) or length(response) not in (-1,1):
            return None
        total = int(match[1])
        if not 0 < total <= MAX_SIZE or expected and total != expected:
            return None
        info(response, final)
        if shutil.disk_usage(folder).free < total * 2 + RESERVE:
            raise Failure("storage")
    finally:
        connection.close()
    ca = os.environ.get("SSL_CERT_FILE", "")
    if not ca or not Path(ca).is_file():
        return None
    output = folder / "native-tls.part"
    control = folder / "native-tls.part.aria2"
    output.unlink(missing_ok=True)
    control.unlink(missing_ok=True)
    options = direct_tls_options(executable, output, raw, headers, etag, ca)
    env = {k:v for k,v in os.environ.items() if not k.lower().endswith("_proxy")}
    parent = os.getpid()
    libc = ctypes.CDLL(None)
    def stop_with_parent():
        if libc.prctl(1, signal.SIGKILL, 0, 0, 0) or os.getppid() != parent:
            os._exit(125)
    try:
        process = subprocess.Popen(options, stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL,
                                   stderr=subprocess.DEVNULL, env=env, preexec_fn=stop_with_parent)
    except (OSError, subprocess.SubprocessError):
        return None
    success = False
    try:
        report({"bytes": 0, "total": total, "engine": "aria2 TLS"})
        while process.poll() is None:
            time.sleep(.5)
            count = output.stat().st_size if output.exists() else 0
            report({"bytes": min(count,total-1), "total": total, "engine": "aria2 TLS"})
        # Never retry an ambiguous native error using another engine (may be provider refusal).
        if process.returncode or not output.is_file() or output.stat().st_size != total or control.exists():
            raise Failure("native_tls")
        success = True
        return output, total, {"engine": "aria2 TLS"}
    finally:
        if process.poll() is None:
            process.kill()
            process.wait()
        if not success:
            output.unlink(missing_ok=True)
        control.unlink(missing_ok=True)


def upstream_aria_options(archive, executable, output, maximum, resume, local_url, cookies):
    """Pinned yt-dlp command builder, never an origin URL or authenticated cookies."""
    if not re.fullmatch(r"http://127\.0\.0\.1:\d+/[A-Za-z0-9_-]+", local_url):
        raise ValueError("local gateway URL required")
    sys.path.insert(0, archive)
    try:
        from yt_dlp import YoutubeDL
        from yt_dlp.downloader.external import Aria2cFD
        with YoutubeDL({"quiet": True, "no_warnings": True, "noprogress": True}) as ydl:
            flags = ["--max-connection-per-server=" + str(maximum), "--split=" + str(maximum),
                     "--max-concurrent-downloads=1", "--min-split-size=1M",
                     "--enable-rpc=false", "--no-netrc=true", "--all-proxy=",
                     "--http-accept-gzip=false", "--max-tries=1", "--connect-timeout=10",
                     "--timeout=20", "--continue=" + ("true" if resume else "false"),
                     "--auto-save-interval=1"]
            params = {"quiet": True, "noprogress": True, "continuedl": True,
                      "external_downloader_args": {"aria2c": flags}}
            fd = Aria2cFD(ydl, params)
            fd.exe = executable
            cookies.write_text("# Netscape HTTP Cookie File\n", encoding="ascii")
            fd._write_cookies = lambda: str(cookies)
            cmd = fd._make_cmd(str(output), {"url": local_url, "protocol": "http"})
            if cmd[0] != executable or cmd[-1] != local_url:
                raise ValueError("unexpected upstream command")
            # The Android native build has TLS disabled, and this URL is HTTP loopback only.
            return [arg for arg in cmd if not arg.startswith("--check-certificate=")]
    finally:
        sys.path.remove(archive)


def discard_acceleration(folder):
    for name in ("aria.part", "aria.part.aria2", "aria.identity.json"):
        (folder / name).unlink(missing_ok=True)
