"""Public direct-file transport for the Android worker."""
import email.message
import errno
import hashlib
import http.client
import ipaddress
import json
import os
from pathlib import Path
import re
import shutil
import socket
import ssl
import sys
import time
from urllib.parse import unquote, urljoin, urlsplit

BLOCK = 256 * 1024
RESERVE = 32 * 1024**2
MAX_SIZE = (1 << 63) - 1  # Android and Java pass byte counts as signed 64-bit values.
REDIRECTS = {301, 302, 303, 307, 308}
HOST = re.compile(r"(?=.{1,253}$)(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.)+[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?", re.I | re.ASCII)
ETAG = re.compile(r'"[\x21\x23-\x7e\x80-\xff]+"')
MIME = re.compile(r"[\w!#$&^_.+-]+/[\w!#$&^_.+-]+", re.ASCII)


class Failure(Exception):
    pass


def endpoint(raw):
    if (not raw or len(raw) > 8192 or "#" in raw or "\\" in raw
            or any(ord(c) <= 32 or ord(c) >= 127 for c in raw)):
        raise Failure("address")
    try:
        parts = urlsplit(raw)
        host = parts.hostname or ""
        port = 443 if parts.scheme == "https" else 80
        if (parts.scheme not in ("http", "https") or not HOST.fullmatch(host)
                or parts.username is not None or parts.port not in (None, port)
                or host.endswith((".localhost", ".local", ".internal"))
                or all(c in "0123456789." for c in host)):
            raise Failure("address")
        return parts, host, port
    except ValueError:
        raise Failure("address") from None


def public_address(raw):
    address = ipaddress.ip_address(raw)
    if address.version == 6:
        if address.ipv4_mapped is not None:
            address = address.ipv4_mapped
        else:
            # Exclude transition and translated addresses, link-local and special-use ranges.
            return (address in ipaddress.ip_network("2000::/3") and address.is_global
                    and not any(address in ipaddress.ip_network(network)
                                for network in ("2001::/23", "2002::/16", "3fff::/20")))
    return address.is_global and not (address.is_multicast or address.is_reserved or address.is_unspecified)


def pinned_socket(host, port):
    addresses = socket.getaddrinfo(host, port, type=socket.SOCK_STREAM)
    if not addresses or any(not public_address(item[4][0]) for item in addresses):
        raise Failure("address")
    last_error = None
    for family, kind, protocol, _, address in addresses[:8]:
        connection = socket.socket(family, kind, protocol)
        try:
            connection.settimeout(15)
            connection.connect(address)
            return connection
        except OSError as error:
            connection.close()
            last_error = error
    if last_error:
        raise last_error
    raise Failure("network")


class PinnedConnection(http.client.HTTPConnection):
    def __init__(self, host, port, tls):
        super().__init__(host, port, timeout=15)
        self.tls = tls

    def connect(self):
        connection = pinned_socket(self.host, self.port)
        try:
            self.sock = self.tls.wrap_socket(connection, server_hostname=self.host) if self.tls else connection
        except BaseException:
            connection.close()
            raise


def request(raw, headers, ssl_context, range_for=None):
    for attempt in range(6):
        parts, host, port = endpoint(raw)
        connection = PinnedConnection(host, port, ssl_context if parts.scheme == "https" else None)
        try:
            target = (parts.path or "/") + ("?" + parts.query if parts.query else "")
            request_headers = headers
            if range_for and digest(raw) == range_for[0]:
                end = str(range_for[3]) if len(range_for) == 4 else ""
                request_headers = {
                    **headers, "Range": "bytes=%d-%s" % (range_for[1], end), "If-Range": range_for[2],
                }
            connection.request("GET", target, headers=request_headers)
            response = connection.getresponse()
            if response.status not in REDIRECTS:
                return connection, response, raw
            location = response.getheader("Location")
            if not location or attempt == 5:
                raise Failure("redirect")
            destination = urljoin(raw, location)
            next_parts, _, _ = endpoint(destination)
            if parts.scheme == "https" and next_parts.scheme != "https":
                raise Failure("redirect")
            raw = destination
        except BaseException:
            connection.close()
            raise
        connection.close()


def digest(text):
    return hashlib.sha256(text.encode("ascii")).hexdigest()


def info(response, final_url):
    content_type = response.getheader("Content-Type", "application/octet-stream").split(";", 1)[0].strip().lower()
    disposition = email.message.Message()
    disposition["Content-Disposition"] = response.getheader("Content-Disposition", "")
    filename = disposition.get_filename()
    if content_type in ("text/html", "application/xhtml+xml") and disposition.get_content_disposition() != "attachment":
        raise Failure("page")
    if response.getheader("Content-Encoding", "identity").strip().lower() != "identity":
        raise Failure("response")
    if not filename:
        filename = unquote(urlsplit(final_url).path.rsplit("/", 1)[-1]) or "download"
    return {"name": filename[:512], "mime": content_type if MIME.fullmatch(content_type) else "application/octet-stream"}


def length(response):
    value = response.getheader("Content-Length")
    transfer_encoding = response.getheader("Transfer-Encoding")
    if transfer_encoding and (transfer_encoding.lower().strip() != "chunked" or value is not None):
        raise Failure("response")
    if value is None:
        return -1
    if not re.fullmatch(r"[0-9]{1,20}", value):
        raise Failure("response")
    return int(value)


def identity(path, data_path, raw):
    try:
        if path.stat().st_size > 8192:
            return None
        previous = json.loads(path.read_text())
        offset = data_path.stat().st_size
        if (previous["source"] == digest(raw) and ETAG.fullmatch(previous["etag"])
                and type(previous["size"]) is int and 0 < offset < previous["size"] <= MAX_SIZE
                and re.fullmatch(r"[a-f0-9]{64}", previous["resolved"])):
            return previous, offset
    except (OSError, ValueError, KeyError, TypeError):
        pass
    return None


def record(path, metadata):
    temporary = path.with_suffix(".tmp")
    temporary.write_text(json.dumps(metadata))
    os.replace(temporary, path)


def check_status(status):
    if status == 429:
        raise Failure("rate")
    if status in (401, 403, 407, 451):
        raise Failure("access")
    if status != 200:
        raise Failure("network" if 500 <= status <= 599 else "http")


def transfer(raw, folder, ssl_context, report, expected="", limit=0, executable="", maximum=1):
    endpoint(raw)
    data_path = folder / "data.part"
    identity_path = folder / "identity.json"
    complete_path = folder / "complete.json"
    try:
        if complete_path.stat().st_size <= 8192:
            completed = json.loads(complete_path.read_text())
            size = data_path.stat().st_size
            if completed["source"] == digest(raw) and completed["sha256"] == expected and completed["size"] == size:
                report({"bytes": size, "total": size})
                if expected:
                    verify_checksum(data_path, expected)
                return completed["result"]
    except (OSError, ValueError, KeyError, TypeError):
        pass
    complete_path.unlink(missing_ok=True)
    headers = {"Accept-Encoding": "identity", "User-Agent": "LinkDrop Direct", "Connection": "close"}
    previous = identity(identity_path, data_path, raw)
    if executable and maximum > 1 and not limit and not previous:
        accelerated = accelerate(raw, folder, ssl_context, report, executable, maximum)
        if accelerated is not None:
            output, size, details = accelerated
            if expected:
                verify_checksum(output, expected)
            os.replace(output, data_path)
            result = {"done": True, "engine": "aria2", **details}
            record(complete_path, {"source": digest(raw), "sha256": expected, "size": size, "result": result})
            report({"bytes": size, "total": size, "engine": "aria2"})
            return result
    if (folder / "aria.part").exists() or (folder / "aria.identity.json").exists():
        discard_acceleration(folder)
    start = 0
    connection = None
    try:
        if previous:
            saved, offset = previous
            connection, response, final = request(raw, headers, ssl_context,
                                                  (saved["resolved"], offset, saved["etag"]))
            if (response.status == 206 and digest(final) == saved["resolved"]
                    and response.getheader("ETag") == saved["etag"]
                    and response.getheader("Content-Range", "").strip() == "bytes %d-%d/%d" % (
                        offset, saved["size"] - 1, saved["size"])
                    and length(response) in (-1, saved["size"] - offset)):
                start = offset
            elif response.status in (206, 416):
                connection.close()
                connection = None
            else:
                check_status(response.status)
        if connection is None:
            connection, response, final = request(raw, headers, ssl_context)
        if start == 0:
            check_status(response.status)
        details = info(response, final)
        total = saved["size"] if start else length(response)
        if total > MAX_SIZE:
            raise Failure("size")
        free = shutil.disk_usage(folder).free
        if total >= 0 and free < (total - start) + total + RESERVE:
            raise Failure("storage")
        if not start:
            # Invalidate old metadata before writing any bytes of the new representation.
            identity_path.unlink(missing_ok=True)
        etag = response.getheader("ETag", "")
        count = start
        started = last_report = time.monotonic()
        report({"bytes": count, "total": total})
        with data_path.open("ab" if start else "wb") as output:
            if total > 0 and ETAG.fullmatch(etag):
                record(identity_path, {"source": digest(raw), "resolved": digest(final), "etag": etag, "size": total})
            while block := response.read(BLOCK):
                count += len(block)
                if count > MAX_SIZE:
                    raise Failure("size")
                if total < 0 and shutil.disk_usage(folder).free < count + len(block) + RESERVE:
                    raise Failure("storage")
                if total >= 0 and count > total:
                    raise Failure("response")
                if limit:
                    delay = started + (count - start) / limit - time.monotonic()
                    if delay > 0:
                        time.sleep(delay)
                output.write(block)
                now = time.monotonic()
                if now - last_report >= 0.4:
                    report({"bytes": count, "total": total})
                    last_report = now
        if total >= 0 and count != total:
            raise Failure("network")
        if data_path.stat().st_size != count:
            raise Failure("storage")
        if expected:
            verify_checksum(data_path, expected)
        result = {"done": True, "engine": "HTTP", **details}
        record(complete_path, {"source": digest(raw), "sha256": expected, "size": count, "result": result})
        report({"bytes": count, "total": count})
        return result
    finally:
        if connection:
            connection.close()


def verify_checksum(path, expected):
    actual = hashlib.sha256()
    with path.open("rb") as stream:
        while block := stream.read(BLOCK):
            actual.update(block)
    if actual.hexdigest() != expected:
        raise Failure("checksum")


def main():
    def send(data):
        print(json.dumps(data), flush=True)

    try:
        args = json.load(sys.stdin)
        network = int(args.get("network", "0"))
        if network:
            try:
                bind = ctypes.CDLL("libandroid.so", use_errno=True).android_setprocnetwork
                bind.argtypes = [ctypes.c_uint64]
                bind.restype = ctypes.c_int
                if bind(network) != 0:
                    raise Failure("wifi")
            except (OSError, AttributeError):
                raise Failure("wifi") from None
        ssl_context = ssl.create_default_context()
        folder = Path(args["folder"])
        if args.get("media") or args.get("media_size"):
            reason=[]
            try:
                done = None
                if args.get("direct_tls"):
                    done = direct_tls_media(args["url"], folder, ssl_context, send, args["aria"],
                                            args.get("media_size",0), args.get("headers",{}))
                if done is None:
                    done = accelerate(args["url"], folder, ssl_context, send, args["aria"],
                                  args["connections"], args.get("media_size",0), args.get("headers"),
                                  media=True, yt_dlp=args.get("yt_dlp",""), reason=reason,
                                  initial=max(0,min(8,int(args.get("initial_connections",0)))),
                                  ceiling=max(0,min(8,int(args.get("ceiling",0)))))
                if not done:
                    send({"done": True, "unsupported": True, "reason": reason[0] if reason else "aria2 unavailable"})
                    return
                output, size, details = done
                os.replace(output, folder / "data.part")
                send({"bytes": size, "total": size, "engine": details.get("engine","aria2")})
                send({"done": True, "engine": details.get("engine","aria2"), "preferred_connections": details.get("preferred_connections",0)})
            finally:
                discard_acceleration(folder)
        else:
            send(transfer(args["url"], folder, ssl_context, send,
                          args.get("sha256", ""), args.get("bytes_per_second", 0),
                          args.get("aria", ""), args.get("connections", 1)))
    except Failure as error:
        send({"error": str(error)})
    except ssl.SSLError:
        send({"error": "tls"})
    except OSError as error:
        send({"error": "storage" if error.errno in (errno.ENOSPC, errno.EDQUOT) else "network"})
    except http.client.HTTPException:
        send({"error": "network"})


if __name__ == "__main__":
    main()
