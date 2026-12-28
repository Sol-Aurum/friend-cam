#!/usr/bin/env python3
"""Friend Cam relay: passes encrypted chunks between the members of a group.

Everything is in memory and short-lived. It never sees a join code, a name or a picture: a group is an opaque address,
and all content is encrypted by the plugin. Put it behind something that does HTTPS. Python standard library only.

  PORT (8720), BIND (127.0.0.1), RELAY_GROUPS (optional: comma-separated group IDs, from Copy group ID in the
  plugin. When set, it serves only those).
"""
import hashlib, json, os, re, sys, threading, time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

MAX_CHUNK, MAX_MEMBER, MAX_TOTAL = 8 << 20, 48 << 20, 256 << 20
MAX_GROUPS, MAX_MEMBERS, MAX_CHUNKS = 50, 20, 200
KEEP_TAKES, GONE_S, WATCH_S = 2, 45, 15
STALE_S, UPLOAD_S = 60, 40       # a take nobody adds to is dropped; an upload has to be in by then
MAX_CONNECTIONS = 256
PATH = re.compile(r"/v1/([0-9a-f]{32})/([0-9a-f]{32})(?:/(beat)|/(\d{1,15})/(\d{1,4}))?(?:\?last=([01]))?")


class Store:
    def __init__(self, allowed=None, clock=time.monotonic):
        self.lock, self.groups, self.clock = threading.Lock(), {}, clock
        self.coming = 0             # bytes of uploads being received
        self.allowed = None if allowed is None else set(allowed)

    def sweep(self):
        now = self.clock()
        for group, members in list(self.groups.items()):
            for member, m in list(members.items()):
                if now - m["seen"] > GONE_S:
                    del members[member]
                    continue
                for take, k in list(m["takes"].items()):
                    if now - k["at"] > STALE_S:
                        del m["takes"][take]
            if not members:
                del self.groups[group]

    def beat(self, group, member, blob, watch):
        with self.lock:
            self.sweep()
            now = self.clock()
            if self.allowed is not None and group not in self.allowed:
                return 403, None
            if group not in self.groups and len(self.groups) >= MAX_GROUPS:
                return 503, None
            members = self.groups.setdefault(group, {})
            if member not in members and len(members) >= MAX_MEMBERS:
                return 503, None
            m = members.setdefault(member, {"takes": {}, "coming": 0})
            m.update(seen=now, blob=blob, watch=set(watch))
            return 200, {"members": [{
                "id": i, "blob": o["blob"],
                "takes": [{"id": t, "chunks": len(k["chunks"]), "ended": k["ended"]} for t, k in sorted(o["takes"].items())],
                "watchers": [w for w, x in members.items() if i in x["watch"] and now - x["seen"] <= WATCH_S],
            } for i, o in members.items()]}

    def put(self, group, member, take, number, data, last):
        with self.lock:
            self.sweep()
            m = self.groups.get(group, {}).get(member)
            if m is None:
                return 409          # beat first
            takes = m["takes"]
            if take not in takes:
                if number != 0 or (takes and take < max(takes)):
                    return 409
                takes[take] = {"chunks": [], "ended": False, "at": self.clock()}
                for old in sorted(takes)[:-KEEP_TAKES]:
                    del takes[old]
            k = takes[take]
            if number < len(k["chunks"]):
                return 204          # a retry of one that did arrive
            if number != len(k["chunks"]) or number >= MAX_CHUNKS or k["ended"]:
                return 409
            mine = self.size(m)
            if mine + len(data) > MAX_MEMBER or self.total() + len(data) > MAX_TOTAL:
                return 507
            k["chunks"].append(data)
            k["ended"], k["at"] = last, self.clock()
            return 204

    def expect(self, group, member, size):
        """Sets room aside before an upload is read. Returns a refusal, or None and what to give back afterwards."""
        with self.lock:
            self.sweep()
            m = self.groups.get(group, {}).get(member)
            if m is None:
                return 409, None
            if (self.size(m) + m["coming"] + size > MAX_MEMBER
                    or self.total() + self.coming + size > MAX_TOTAL):
                return 507, None
            m["coming"] += size
            self.coming += size
            return None, m

    def received(self, m, size):
        with self.lock:
            m["coming"] -= size
            self.coming -= size

    def total(self):
        return sum(self.size(m) for g in self.groups.values() for m in g.values())

    @staticmethod
    def size(m):
        return sum(len(c) for k in m["takes"].values() for c in k["chunks"])

    def get(self, group, member, take, number):
        with self.lock:
            self.sweep()
            k = self.groups.get(group, {}).get(member, {"takes": {}})["takes"].get(take)
            if k is None or number >= len(k["chunks"]):
                return None
            return k["chunks"][number], k["ended"] and number == len(k["chunks"]) - 1

    def leave(self, group, member):
        with self.lock:
            self.groups.get(group, {}).pop(member, None)
            self.sweep()


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    server_version, sys_version = "friendcam", ""
    timeout = 40
    store = None

    def reply(self, code, body=b"", **headers):
        self.send_response(code)
        for name, value in headers.items():
            self.send_header(name.replace("_", "-"), value)
        self.send_header("Cache-Control", "no-store")
        if code != 204:
            self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def refuse(self, code):
        # The body may be unread, so the connection cannot be reused.
        self.close_connection = True
        self.reply(code)

    def body(self, length):
        """All of it, or None when the sender stopped early."""
        data, at, end = bytearray(length), 0, time.monotonic() + UPLOAD_S
        view = memoryview(data)
        while at < length:
            if time.monotonic() > end:
                raise TimeoutError
            n = self.rfile.readinto1(view[at:])
            if not n:
                return None
            at += n
        return data

    def route(self, method):
        if self.path == "/health" and method == "GET":
            return self.reply(200, b"ok")
        found = PATH.fullmatch(self.path)
        if not found:
            return self.refuse(404)
        group, member, beat, take, number, last = found.groups()
        token = self.headers.get("Authorization", "").removeprefix("Bearer ")
        mine = hashlib.sha256(token.encode()).hexdigest()[:32] == member
        if method == "GET" and take:
            chunk = self.store.get(group, member, int(take), int(number))
            if chunk is None:
                return self.reply(404)
            return self.reply(200, chunk[0], X_Last="1" if chunk[1] else "0", Content_Type="application/octet-stream")
        if not mine:
            return self.refuse(403)
        if method == "DELETE" and not beat and not take:
            self.store.leave(group, member)
            return self.reply(204)
        if method != ("POST" if beat else "PUT" if take else None):
            return self.refuse(405)
        length = self.headers.get("Content-Length", "")
        if not re.fullmatch("[0-9]{1,9}", length):
            return self.refuse(411)
        size = int(length)
        if size > (16384 if beat else MAX_CHUNK):
            return self.refuse(413)
        if take:
            refusal, room = self.store.expect(group, member, size)
            if refusal:
                return self.refuse(refusal)
            try:
                body = self.body(size)
                code = None if body is None else self.store.put(group, member, int(take), int(number), body, last == "1")
            finally:
                self.store.received(room, size)
            return self.refuse(400) if code is None else self.reply(code)
        body = self.body(size)
        if body is None:
            return self.refuse(400)
        try:
            data = json.loads(body)
            blob, watch = data["blob"], data["watch"]
        except (ValueError, KeyError, TypeError, RecursionError):
            return self.reply(400)
        if not (isinstance(blob, str) and isinstance(watch, list) and len(watch) <= MAX_MEMBERS
                and all(isinstance(w, str) for w in watch)):
            return self.reply(400)
        code, answer = self.store.beat(group, member, blob, watch)
        return self.reply(code, json.dumps(answer).encode() if answer else b"", Content_Type="application/json")

    def do_GET(self): self.route("GET")
    def do_PUT(self): self.route("PUT")
    def do_POST(self): self.route("POST")
    def do_DELETE(self): self.route("DELETE")

    def log_message(self, *args):
        pass  # no addresses or group ids in logs


class Server(ThreadingHTTPServer):
    daemon_threads = True

    def __init__(self, *args):
        self.free = threading.BoundedSemaphore(MAX_CONNECTIONS)
        super().__init__(*args)

    def process_request(self, request, address):
        if not self.free.acquire(blocking=False):
            return self.shutdown_request(request)
        try:
            super().process_request(request, address)
        except BaseException:
            self.free.release()
            raise

    def process_request_thread(self, request, address):
        try:
            super().process_request_thread(request, address)
        finally:
            self.free.release()

    def handle_error(self, request, address):
        kind = sys.exc_info()[0]        # the default prints the client's address
        if not issubclass(kind, OSError):
            print("Request failed:", kind.__name__, file=sys.stderr, flush=True)


def server(bind="127.0.0.1", port=8720, allowed=None):
    return Server((bind, port), type("Bound", (Handler,), {"store": Store(allowed)}))


if __name__ == "__main__":
    allowed = [g.strip() for g in os.environ.get("RELAY_GROUPS", "").split(",") if g.strip()] or None
    if allowed is not None and not all(re.fullmatch("[0-9a-f]{32}", g) for g in allowed):
        raise SystemExit("RELAY_GROUPS must be group IDs, not join codes: 32 characters, 0-9 and a-f.")
    print("Serving", "any group" if allowed is None else f"{len(allowed)} group(s)", flush=True)
    server(os.environ.get("BIND", "127.0.0.1"), int(os.environ.get("PORT", "8720")), allowed).serve_forever()
