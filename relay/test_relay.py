import contextlib, hashlib, io, socket, threading, time, unittest
import relay
from relay import Store, PATH, KEEP_TAKES, MAX_CHUNK, MAX_MEMBER

class StoreTest(unittest.TestCase):
    def setUp(self):
        self.now = 0
        self.s = Store(clock=lambda: self.now)
        self.s.beat("g", "a", "x", [])

    def test_order_retry_and_end(self):
        put = lambda t, n, d=b"d", last=False: self.s.put("g", "a", t, n, d, last)
        self.assertEqual(put(1, 1), 409)
        self.assertEqual(put(1, 0), 204)
        self.assertEqual(put(1, 0, b"other"), 204)
        self.assertEqual(self.s.get("g", "a", 1, 0), (b"d", False))
        self.assertEqual(put(1, 1, last=True), 204)
        self.assertEqual(self.s.get("g", "a", 1, 1), (b"d", True))
        self.assertEqual(put(1, 2), 409)

    def test_old_takes_go(self):
        for t in range(1, KEEP_TAKES + 2):
            self.assertEqual(self.s.put("g", "a", t, 0, b"d", False), 204)
        self.assertIsNone(self.s.get("g", "a", 1, 0))
        self.assertEqual(self.s.put("g", "a", 1, 0, b"d", False), 409)

    def test_a_take_nobody_adds_to_goes(self):
        self.s.put("g", "a", 1, 0, b"d", False)
        self.now = 40
        self.s.beat("g", "a", "x", [])
        self.s.put("g", "a", 1, 1, b"d", True)
        self.now = 80
        self.s.beat("g", "a", "x", [])
        self.assertIsNotNone(self.s.get("g", "a", 1, 0))
        self.now = 101
        self.assertEqual(self.s.beat("g", "a", "x", [])[1]["members"][0]["takes"], [])
        self.assertIsNone(self.s.get("g", "a", 1, 0))

    def test_uploads_under_way_count(self):
        held = []
        for g in range(relay.MAX_TOTAL // MAX_MEMBER + 1):
            self.s.beat(f"g{g}", "a", "x", [])
            while True:
                refusal, room = self.s.expect(f"g{g}", "a", MAX_CHUNK)
                if refusal:
                    break
                held.append(room)
        self.assertEqual((refusal, len(held)), (507, relay.MAX_TOTAL // MAX_CHUNK))
        for room in held:
            self.s.received(room, MAX_CHUNK)
        self.assertIsNone(self.s.expect("g0", "a", MAX_CHUNK)[0])

    def test_quiet_members_and_watchers_expire(self):
        self.s.beat("g", "b", "y", ["a"])
        self.assertEqual(self.s.beat("g", "a", "x", [])[1]["members"][0]["watchers"], ["b"])
        self.now = 20
        self.assertEqual(self.s.beat("g", "a", "x", [])[1]["members"][0]["watchers"], [])
        self.now = 50
        self.assertEqual(len(self.s.beat("g", "a", "x", [])[1]["members"]), 1)

    def test_limits(self):
        big = bytes(MAX_CHUNK)
        codes = [self.s.put("g", "a", 1, n, big, False) for n in range(MAX_MEMBER // MAX_CHUNK + 1)]
        self.assertEqual(codes[-2:], [204, 507])
        self.assertEqual(Store(["other"]).beat("g", "a", "x", [])[0], 403)
        self.assertEqual(Store([]).beat("g", "a", "x", [])[0], 403)
        self.assertIsNone(PATH.fullmatch("/v1/../../etc"))


class ServerTest(unittest.TestCase):
    def setUp(self):
        self.errors = io.StringIO()
        self.redirect = contextlib.redirect_stderr(self.errors)
        self.redirect.__enter__()
        relay.MAX_CONNECTIONS = 32
        self.server = relay.server(port=0)
        threading.Thread(target=self.server.serve_forever, daemon=True).start()
        self.member = hashlib.sha256(b"t").hexdigest()[:32]
        self.group = "a" * 32

    def tearDown(self):
        self.server.shutdown()
        self.server.server_close()
        self.redirect.__exit__(None, None, None)

    def ask(self, method, path, length, body=b""):
        with socket.create_connection(self.server.server_address, timeout=5) as s:
            s.sendall(f"{method} /v1/{self.group}/{self.member}{path} HTTP/1.1\r\nAuthorization: Bearer t\r\n"
                      f"Content-Length: {length}\r\n\r\n".encode("latin-1") + body)
            return int(s.recv(4096).split()[1])

    def test_a_strangers_upload_is_refused_unread(self):
        self.assertEqual(self.ask("PUT", "/1/0", MAX_CHUNK), 409)
        for method, path in (("POST", ""), ("PUT", ""), ("PUT", "/beat"), ("POST", "/1/0")):
            self.assertEqual(self.ask(method, path, MAX_CHUNK), 405)

    def test_an_upload_gives_its_room_back(self):
        self.assertEqual(self.ask("POST", "/beat", 23, b'{"blob":"x","watch":[]}'), 200)
        store = self.server.RequestHandlerClass.store
        self.assertEqual(self.ask("PUT", "/1/0", 3, b"abc"), 204)
        self.assertEqual((store.coming, store.get(self.group, self.member, 1, 0)), (0, (b"abc", False)))
        with socket.create_connection(self.server.server_address, timeout=5) as s:
            s.sendall(f"PUT /v1/{self.group}/{self.member}/1/1 HTTP/1.1\r\nAuthorization: Bearer t\r\nContent-Length: 9\r\n\r\nabc".encode())
            s.shutdown(socket.SHUT_WR)
            self.assertEqual(int(s.recv(4096).split()[1]), 400)
        self.assertEqual(store.coming, 0)

    def test_a_trickled_upload_is_cut_off(self):
        self.ask("POST", "/beat", 23, b'{"blob":"x","watch":[]}')
        self.addCleanup(setattr, relay, "UPLOAD_S", relay.UPLOAD_S)
        relay.UPLOAD_S = .3
        with socket.create_connection(self.server.server_address, timeout=5) as s:
            s.sendall(f"PUT /v1/{self.group}/{self.member}/1/0 HTTP/1.1\r\nAuthorization: Bearer t\r\nContent-Length: 99\r\n\r\n".encode())
            with self.assertRaises(OSError):
                for _ in range(50):
                    s.sendall(b"x")
                    time.sleep(.05)

    def test_bad_requests_are_answered(self):
        for length in ("\u00b2", "-1", "1e3"):
            self.assertEqual(self.ask("POST", "/beat", length), 411)
        for body in (b"[" * 16000, b"[]", b'{"blob":1,"watch":[]}', b'{"blob":"","watch":[1]}'):
            self.assertEqual(self.ask("POST", "/beat", len(body), body), 400)
        self.assertEqual(self.ask("POST", "/beat", 23, b'{"blob":"x","watch":[]}'), 200)
        self.assertEqual(self.errors.getvalue(), "")

    def test_errors_do_not_log_addresses(self):
        try:
            raise RuntimeError("secret")
        except RuntimeError:
            self.server.handle_error(None, ("203.0.113.9", 1))
        self.assertEqual(self.errors.getvalue(), "Request failed: RuntimeError\n")

    def test_connections_are_limited_and_given_back(self):
        for _ in range(relay.MAX_CONNECTIONS + 20):
            self.assertEqual(self.ask("GET", "/1/0", 0), 404)
        held = [socket.create_connection(self.server.server_address, timeout=5) for _ in range(relay.MAX_CONNECTIONS)]
        with socket.create_connection(self.server.server_address, timeout=5) as extra:
            self.assertEqual(extra.recv(1), b"")
        for s in held:
            s.close()


if __name__ == "__main__":
    unittest.main()
