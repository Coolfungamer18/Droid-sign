import base64, datetime, json, os, shutil, sys, tempfile, threading, unittest, urllib.error, urllib.request
from pathlib import Path

TMP = tempfile.mkdtemp(prefix="dscert-")
os.environ.update({"DATA_DIR": TMP, "ADMIN_USERNAME": "boss", "ADMIN_PASSWORD": "correct-horse-battery"})
sys.path.insert(0, str(Path(__file__).resolve().parent.parent))
import app as backend  # noqa: E402
from wsgiref.simple_server import make_server, WSGIRequestHandler  # noqa: E402
from socketserver import ThreadingMixIn  # noqa: E402
from wsgiref.simple_server import WSGIServer  # noqa: E402

from cryptography import x509  # noqa: E402
from cryptography.hazmat.primitives import hashes, serialization  # noqa: E402
from cryptography.hazmat.primitives.asymmetric import rsa  # noqa: E402
from cryptography.hazmat.primitives.serialization import pkcs12  # noqa: E402
from cryptography.x509.oid import NameOID  # noqa: E402


def make_p12(password, cn="iPhone Developer: Test (ABC123)", days=300):
    key = rsa.generate_private_key(public_exponent=65537, key_size=2048)
    name = x509.Name([x509.NameAttribute(NameOID.COMMON_NAME, cn)])
    now = datetime.datetime.now(datetime.timezone.utc)
    cert = (x509.CertificateBuilder().subject_name(name).issuer_name(name).public_key(key.public_key())
            .serial_number(x509.random_serial_number()).not_valid_before(now - datetime.timedelta(days=1))
            .not_valid_after(now + datetime.timedelta(days=days)).sign(key, hashes.SHA256()))
    return pkcs12.serialize_key_and_certificates(b"t", key, cert, None, serialization.BestAvailableEncryption(password.encode()))


class Quiet(WSGIRequestHandler):
    def log_message(self, *a): pass

class Threaded(ThreadingMixIn, WSGIServer):
    daemon_threads = True

server = make_server("127.0.0.1", 0, backend.application, server_class=Threaded, handler_class=Quiet)
BASE = f"http://127.0.0.1:{server.server_port}"
threading.Thread(target=server.serve_forever, daemon=True).start()


def call(method, path, body=None, token=None, raw=False):
    data = json.dumps(body).encode() if body is not None else None
    req = urllib.request.Request(BASE + path, data=data, method=method)
    if data is not None: req.add_header("Content-Type", "application/json")
    if token: req.add_header("Authorization", "Bearer " + token)
    try:
        with urllib.request.urlopen(req) as r:
            payload = r.read()
            return r.status, (payload if raw else json.loads(payload)), dict(r.headers)
    except urllib.error.HTTPError as e:
        payload = e.read()
        try: return e.code, json.loads(payload), dict(e.headers)
        except Exception: return e.code, payload, dict(e.headers)


def login(user="boss", pw="correct-horse-battery"):
    s, j, _ = call("POST", "/api/v1/admin/login", {"username": user, "password": pw})
    assert s == 200, j
    return j["token"]


def b64(b): return base64.b64encode(b).decode()


class BackendTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.token = login()

    def setUp(self):
        backend._login_failures.clear()

    def new_cert(self, **over):
        body = {"p12_base64": b64(make_p12("pw123")), "p12_password": "pw123", "team": "Team A", "type": "development"}
        body.update(over)
        s, j, _ = call("POST", "/api/v1/admin/certificates", body, self.token)
        self.assertEqual(s, 201, j)
        return j

    def test_01_health_and_static(self):
        s, j, h = call("GET", "/api/v1/health")
        self.assertEqual((s, j["status"]), (200, "ok"))
        self.assertEqual(h.get("Access-Control-Allow-Origin"), "*")
        s, body, h = call("GET", "/", raw=True)
        self.assertEqual(s, 200); self.assertIn(b"DroidSign Admin", body)
        self.assertIn("Content-Security-Policy", h)
        s, _, _ = call("GET", "/admin.js", raw=True); self.assertEqual(s, 200)
        s, _, _ = call("GET", "/nope"); self.assertEqual(s, 404)

    def test_02_admin_requires_login(self):
        for m, p in [("GET", "/api/v1/admin/certificates"), ("GET", "/api/v1/admin/audit"), ("GET", "/api/v1/admin/stats"), ("GET", "/api/v1/admin/users")]:
            s, _, _ = call(m, p); self.assertEqual(s, 401, p)
        s, _, _ = call("GET", "/api/v1/admin/me", token="garbage"); self.assertEqual(s, 401)
        s, _, _ = call("POST", "/api/v1/admin/certificates", {}, None); self.assertEqual(s, 401)

    def test_03_login_wrong_password_and_rate_limit(self):
        s, j, _ = call("POST", "/api/v1/admin/login", {"username": "boss", "password": "nope"})
        self.assertEqual(s, 401)
        for _ in range(backend.LOGIN_MAX_FAILS):
            call("POST", "/api/v1/admin/login", {"username": "boss", "password": "nope"})
        s, j, h = call("POST", "/api/v1/admin/login", {"username": "boss", "password": "correct-horse-battery"})
        self.assertEqual(s, 429); self.assertIn("Retry-After", h)

    def test_04_create_validates_and_autofills(self):
        c = self.new_cert()
        self.assertEqual(c["name"], "iPhone Developer: Test (ABC123)")
        self.assertTrue(c["validated"]); self.assertIsNotNone(c["expires_at"]); self.assertEqual(c["status"], "active")
        s, j, _ = call("POST", "/api/v1/admin/certificates", {"p12_base64": b64(make_p12("pw123")), "p12_password": "WRONG"}, self.token)
        self.assertEqual(s, 400); self.assertIn("password", j["error"])
        s, j, _ = call("POST", "/api/v1/admin/certificates", {"p12_base64": b64(b"not a p12 file")}, self.token)
        self.assertEqual(s, 400)
        s, j, _ = call("POST", "/api/v1/admin/certificates", {"p12_base64": b64(make_p12("a")), "p12_password": "a", "type": "bogus"}, self.token)
        self.assertEqual(s, 400)
        s, j, _ = call("POST", "/api/v1/admin/certificates", {"p12_base64": "###"}, self.token)
        self.assertEqual(s, 400)
        s, j, _ = call("POST", "/api/v1/admin/certificates", {"p12_base64": b64(b"\x30" + b"x" * (3 * 1024 * 1024))}, self.token)
        self.assertEqual(s, 413)

    def test_05_public_list_and_bundle(self):
        c = self.new_cert(name="Public One", notes="hello", profile_base64=b64(b"\x30\x82prof"))
        s, j, _ = call("GET", "/api/v1/certificates")
        item = next(x for x in j["certificates"] if x["id"] == c["id"])
        self.assertNotIn("p12_password", item); self.assertNotIn("password", item); self.assertTrue(item["has_profile"])
        s, b, _ = call("GET", f"/api/v1/certificates/{c['id']}/bundle")
        self.assertEqual(s, 200); self.assertEqual(b["password"], "pw123")
        self.assertTrue(base64.b64decode(b["p12_base64"]).startswith(b"\x30"))
        self.assertEqual(base64.b64decode(b["profile_base64"]), b"\x30\x82prof")
        s, adm, _ = call("GET", "/api/v1/admin/certificates", token=self.token)
        self.assertGreaterEqual(next(x for x in adm["certificates"] if x["id"] == c["id"])["downloads"], 1)

    def test_06_status_changes_hide_from_public(self):
        c = self.new_cert(name="Toggle")
        for status in ("disabled", "revoked"):
            s, j, _ = call("PATCH", f"/api/v1/admin/certificates/{c['id']}", {"status": status}, self.token)
            self.assertEqual((s, j["status"]), (200, status))
            _, pub, _ = call("GET", "/api/v1/certificates")
            self.assertNotIn(c["id"], [x["id"] for x in pub["certificates"]])
            s, _, _ = call("GET", f"/api/v1/certificates/{c['id']}/bundle"); self.assertEqual(s, 404)
        call("PATCH", f"/api/v1/admin/certificates/{c['id']}", {"status": "active"}, self.token)
        _, pub, _ = call("GET", "/api/v1/certificates")
        self.assertIn(c["id"], [x["id"] for x in pub["certificates"]])
        s, _, _ = call("PATCH", f"/api/v1/admin/certificates/{c['id']}", {"status": "weird"}, self.token); self.assertEqual(s, 400)
        s, _, _ = call("PATCH", f"/api/v1/admin/certificates/{c['id']}", {}, self.token); self.assertEqual(s, 400)

    def test_07_expired_hidden_and_edit_fields(self):
        c = self.new_cert(name="Old")
        past = (datetime.date.today() - datetime.timedelta(days=2)).isoformat()
        s, j, _ = call("PATCH", f"/api/v1/admin/certificates/{c['id']}", {"expires_at": past, "name": "Renamed", "notes": "n", "team": "T2", "type": "enterprise"}, self.token)
        self.assertEqual((s, j["name"], j["type"], j["expires_at"]), (200, "Renamed", "enterprise", past))
        _, pub, _ = call("GET", "/api/v1/certificates")
        self.assertNotIn(c["id"], [x["id"] for x in pub["certificates"]])
        _, st, _ = call("GET", "/api/v1/admin/stats", token=self.token)
        self.assertGreaterEqual(st["active_but_expired"], 1)
        s, j, _ = call("PATCH", f"/api/v1/admin/certificates/{c['id']}", {"expires_at": "31/12/2030"}, self.token); self.assertEqual(s, 400)

    def test_08_replace_files_and_password(self):
        c = self.new_cert(name="Rotate")
        s, j, _ = call("PATCH", f"/api/v1/admin/certificates/{c['id']}", {"p12_base64": b64(make_p12("newpw")), "p12_password": "newpw"}, self.token)
        self.assertEqual(s, 200); self.assertEqual(j["p12_password"], "newpw")
        s, j, _ = call("PATCH", f"/api/v1/admin/certificates/{c['id']}", {"p12_base64": b64(make_p12("x")), "p12_password": "different"}, self.token)
        self.assertEqual(s, 400)

    def test_09_delete_removes_files(self):
        c = self.new_cert(name="Doomed")
        folder = Path(TMP) / "files" / c["id"]
        self.assertTrue(folder.exists())
        s, _, _ = call("DELETE", f"/api/v1/admin/certificates/{c['id']}", token=self.token); self.assertEqual(s, 200)
        self.assertFalse(folder.exists())
        s, _, _ = call("GET", f"/api/v1/certificates/{c['id']}/bundle"); self.assertEqual(s, 404)
        s, _, _ = call("DELETE", f"/api/v1/admin/certificates/{c['id']}", token=self.token); self.assertEqual(s, 404)

    def test_10_bad_ids_are_rejected(self):
        for p in ("/api/v1/certificates/../../etc/passwd/bundle", "/api/v1/certificates/ZZZ/bundle", "/api/v1/certificates/" + "g" * 32 + "/bundle"):
            s, _, _ = call("GET", p); self.assertEqual(s, 404, p)

    def test_11_owner_only_and_user_management(self):
        s, j, _ = call("POST", "/api/v1/admin/users", {"username": "helper", "password": "short"}, self.token); self.assertEqual(s, 400)
        s, j, _ = call("POST", "/api/v1/admin/users", {"username": "bad name!", "password": "long-enough-pass"}, self.token); self.assertEqual(s, 400)
        s, j, _ = call("POST", "/api/v1/admin/users", {"username": "helper", "password": "long-enough-pass"}, self.token); self.assertEqual(s, 201)
        s, j, _ = call("POST", "/api/v1/admin/users", {"username": "helper", "password": "long-enough-pass"}, self.token); self.assertEqual(s, 409)
        helper = login("helper", "long-enough-pass")
        s, _, _ = call("GET", "/api/v1/admin/users", token=helper); self.assertEqual(s, 403)
        s, _, _ = call("POST", "/api/v1/admin/users", {"username": "x1x", "password": "long-enough-pass"}, helper); self.assertEqual(s, 403)
        s, j, _ = call("GET", "/api/v1/admin/certificates", token=helper); self.assertEqual(s, 200)  # admins can manage certs
        _, users, _ = call("GET", "/api/v1/admin/users", token=self.token)
        hid = next(u["id"] for u in users["admins"] if u["username"] == "helper")
        bid = next(u["id"] for u in users["admins"] if u["username"] == "boss")
        s, _, _ = call("DELETE", f"/api/v1/admin/users/{bid}", token=self.token); self.assertEqual(s, 400)  # self
        s, _, _ = call("POST", f"/api/v1/admin/users/{hid}/password", {"password": "another-long-pass"}, self.token); self.assertEqual(s, 200)
        s, _, _ = call("GET", "/api/v1/admin/me", token=helper); self.assertEqual(s, 401)  # sessions revoked on reset
        s, _, _ = call("DELETE", f"/api/v1/admin/users/{hid}", token=self.token); self.assertEqual(s, 200)

    def test_12_change_password_revokes_other_sessions(self):
        call("POST", "/api/v1/admin/users", {"username": "pwuser", "password": "first-long-pass"}, self.token)
        t1, t2 = login("pwuser", "first-long-pass"), login("pwuser", "first-long-pass")
        s, _, _ = call("POST", "/api/v1/admin/password", {"current_password": "bad", "new_password": "second-long-pass"}, t1); self.assertEqual(s, 403)
        s, _, _ = call("POST", "/api/v1/admin/password", {"current_password": "first-long-pass", "new_password": "tiny"}, t1); self.assertEqual(s, 400)
        s, _, _ = call("POST", "/api/v1/admin/password", {"current_password": "first-long-pass", "new_password": "second-long-pass"}, t1); self.assertEqual(s, 200)
        s, _, _ = call("GET", "/api/v1/admin/me", token=t2); self.assertEqual(s, 401)
        s, _, _ = call("GET", "/api/v1/admin/me", token=t1); self.assertEqual(s, 200)
        login("pwuser", "second-long-pass")

    def test_13_logout_and_audit(self):
        t = login()
        s, _, _ = call("POST", "/api/v1/admin/logout", token=t); self.assertEqual(s, 200)
        s, _, _ = call("GET", "/api/v1/admin/me", token=t); self.assertEqual(s, 401)
        _, a, _ = call("GET", "/api/v1/admin/audit?limit=500", token=self.token)
        actions = {e["action"] for e in a["entries"]}
        self.assertTrue({"login", "login_failed", "cert_create", "cert_update", "cert_delete", "admin_create"} <= actions, actions)

    def test_14_malformed_requests(self):
        req = urllib.request.Request(BASE + "/api/v1/admin/login", data=b"{not json", method="POST")
        try: urllib.request.urlopen(req); self.fail("expected 400")
        except urllib.error.HTTPError as e: self.assertEqual(e.code, 400)
        s, _, _ = call("PUT", "/api/v1/certificates"); self.assertEqual(s, 405)

    def test_15_first_run_password_hash_roundtrip(self):
        h = backend.hash_password("abc12345678"); self.assertTrue(backend.verify_password("abc12345678", h)); self.assertFalse(backend.verify_password("x", h))
        self.assertFalse(backend.verify_password("x", "garbage"))


if __name__ == "__main__":
    try:
        unittest.main(verbosity=2, exit=False)
    finally:
        server.shutdown(); shutil.rmtree(TMP, ignore_errors=True)
