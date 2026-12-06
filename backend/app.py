"""DroidSign certificate server.

A small WSGI application (standard library only; `cryptography` is optional) that lets admins
publish, update, disable, revoke and remove signing certificates, and lets the DroidSign app
list and download the active ones.

Run locally:   python app.py
Production:    gunicorn -w 2 -b 0.0.0.0:$PORT app:application
"""
import base64
import binascii
import hashlib
import hmac
import json
import os
import re
import secrets
import shutil
import sqlite3
import threading
import time
import uuid
from datetime import date, datetime, timezone
from pathlib import Path

try:  # optional: validates .p12 files and fills in name/expiry
    from cryptography.hazmat.primitives.serialization import pkcs12
except Exception:  # pragma: no cover
    pkcs12 = None

BASE_DIR = Path(__file__).resolve().parent
STATIC_DIR = BASE_DIR / "static"
DATA_DIR = Path(os.environ.get("DATA_DIR", BASE_DIR / "data"))
DB_PATH = DATA_DIR / "droidsign.db"
FILES_DIR = DATA_DIR / "files"
SESSION_HOURS = int(os.environ.get("SESSION_HOURS", "12"))
MAX_BODY = int(float(os.environ.get("MAX_BODY_MB", "8")) * 1024 * 1024)
MAX_FILE = 2 * 1024 * 1024
TRUST_PROXY = os.environ.get("TRUST_PROXY", "0") == "1"

CERT_TYPES = ("development", "distribution", "enterprise", "other")
CERT_STATUSES = ("active", "disabled", "revoked")
USERNAME_RE = re.compile(r"^[A-Za-z0-9_.-]{3,32}$")
ID_RE = re.compile(r"^[0-9a-f]{32}$")

_login_failures = {}
_login_lock = threading.Lock()
LOGIN_WINDOW = 15 * 60
LOGIN_MAX_FAILS = 8


# --------------------------------------------------------------------------- helpers
def now_iso():
    return datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")


def db():
    conn = sqlite3.connect(DB_PATH, timeout=10)
    conn.row_factory = sqlite3.Row
    conn.execute("PRAGMA foreign_keys=ON")
    return conn


def init_db():
    DATA_DIR.mkdir(parents=True, exist_ok=True)
    FILES_DIR.mkdir(parents=True, exist_ok=True)
    conn = db()
    conn.executescript(
        """
        PRAGMA journal_mode=WAL;
        CREATE TABLE IF NOT EXISTS admins(
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            username TEXT UNIQUE NOT NULL,
            pw_hash TEXT NOT NULL,
            role TEXT NOT NULL DEFAULT 'admin',
            created_at TEXT NOT NULL
        );
        CREATE TABLE IF NOT EXISTS sessions(
            token_hash TEXT PRIMARY KEY,
            admin_id INTEGER NOT NULL REFERENCES admins(id) ON DELETE CASCADE,
            created_at TEXT NOT NULL,
            expires_at REAL NOT NULL
        );
        CREATE TABLE IF NOT EXISTS certificates(
            id TEXT PRIMARY KEY,
            name TEXT NOT NULL,
            team TEXT NOT NULL DEFAULT '',
            type TEXT NOT NULL DEFAULT 'development',
            status TEXT NOT NULL DEFAULT 'active',
            expires_at TEXT,
            notes TEXT NOT NULL DEFAULT '',
            p12_password TEXT NOT NULL DEFAULT '',
            has_profile INTEGER NOT NULL DEFAULT 0,
            p12_sha256 TEXT NOT NULL,
            validated INTEGER NOT NULL DEFAULT 0,
            downloads INTEGER NOT NULL DEFAULT 0,
            created_by TEXT NOT NULL,
            created_at TEXT NOT NULL,
            updated_at TEXT NOT NULL
        );
        CREATE TABLE IF NOT EXISTS audit(
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            ts TEXT NOT NULL,
            actor TEXT NOT NULL,
            action TEXT NOT NULL,
            target TEXT NOT NULL DEFAULT '',
            detail TEXT NOT NULL DEFAULT '',
            ip TEXT NOT NULL DEFAULT ''
        );
        """
    )
    conn.commit()
    if conn.execute("SELECT COUNT(*) FROM admins").fetchone()[0] == 0:
        username = os.environ.get("ADMIN_USERNAME", "admin")
        password = os.environ.get("ADMIN_PASSWORD")
        generated = False
        if not password:
            password = secrets.token_urlsafe(14)
            generated = True
        conn.execute(
            "INSERT INTO admins(username, pw_hash, role, created_at) VALUES(?,?,?,?)",
            (username, hash_password(password), "owner", now_iso()),
        )
        conn.commit()
        if generated:
            print("=" * 60)
            print(f"First start: created owner '{username}' with password: {password}")
            print("Log in and change it now. This is shown only once.")
            print("=" * 60, flush=True)
    conn.close()


def hash_password(password):
    salt = os.urandom(16)
    n, r, p = 2 ** 14, 8, 1
    digest = hashlib.scrypt(password.encode(), salt=salt, n=n, r=r, p=p, dklen=32)
    return "scrypt$%d$%d$%d$%s$%s" % (
        n, r, p, base64.b64encode(salt).decode(), base64.b64encode(digest).decode())


def verify_password(password, stored):
    try:
        _, n, r, p, salt_b64, digest_b64 = stored.split("$")
        digest = hashlib.scrypt(
            password.encode(), salt=base64.b64decode(salt_b64),
            n=int(n), r=int(r), p=int(p), dklen=32)
        return hmac.compare_digest(digest, base64.b64decode(digest_b64))
    except Exception:
        return False


class ApiError(Exception):
    def __init__(self, status, message, headers=None):
        super().__init__(message)
        self.status = status
        self.message = message
        self.headers = headers or []


def client_ip(environ):
    if TRUST_PROXY:
        fwd = environ.get("HTTP_X_FORWARDED_FOR", "")
        if fwd:
            return fwd.split(",")[0].strip()
    return environ.get("REMOTE_ADDR", "")


def audit(conn, actor, action, target="", detail="", ip=""):
    conn.execute(
        "INSERT INTO audit(ts, actor, action, target, detail, ip) VALUES(?,?,?,?,?,?)",
        (now_iso(), actor, action, target, detail[:500], ip))


def read_json(environ):
    try:
        length = int(environ.get("CONTENT_LENGTH") or 0)
    except ValueError:
        raise ApiError(400, "Bad Content-Length")
    if length > MAX_BODY:
        raise ApiError(413, "Request too large")
    raw = environ["wsgi.input"].read(length) if length else b""
    if not raw:
        return {}
    try:
        data = json.loads(raw.decode("utf-8"))
    except Exception:
        raise ApiError(400, "Body must be valid JSON")
    if not isinstance(data, dict):
        raise ApiError(400, "Body must be a JSON object")
    return data


def decode_file(value, label):
    if not isinstance(value, str) or not value:
        raise ApiError(400, f"{label} is required")
    try:
        data = base64.b64decode(value, validate=False)
    except (binascii.Error, ValueError):
        raise ApiError(400, f"{label} is not valid base64")
    if not data:
        raise ApiError(400, f"{label} is empty")
    if len(data) > MAX_FILE:
        raise ApiError(413, f"{label} is larger than {MAX_FILE // 1024} KB")
    if data[0] != 0x30:  # PKCS#12 and CMS (.mobileprovision) are both DER SEQUENCEs
        raise ApiError(400, f"{label} does not look like a valid file")
    return data


def clean_text(value, label, max_len, required=False):
    if value is None:
        value = ""
    if not isinstance(value, str):
        raise ApiError(400, f"{label} must be text")
    value = value.strip()
    if required and not value:
        raise ApiError(400, f"{label} is required")
    if len(value) > max_len:
        raise ApiError(400, f"{label} is too long (max {max_len})")
    return value


def clean_expiry(value):
    if value in (None, ""):
        return None
    if not isinstance(value, str):
        raise ApiError(400, "expires_at must be YYYY-MM-DD")
    try:
        return date.fromisoformat(value[:10]).isoformat()
    except ValueError:
        raise ApiError(400, "expires_at must be YYYY-MM-DD")


def inspect_p12(data, password):
    """Returns (validated, name, expiry). Raises ApiError if the password is wrong."""
    if pkcs12 is None:
        return False, None, None
    try:
        key, cert, _ = pkcs12.load_key_and_certificates(data, password.encode("utf-8"))
    except Exception:
        raise ApiError(400, "Could not open the .p12 with that password")
    if cert is None or key is None:
        raise ApiError(400, "The .p12 must contain a certificate and a private key")
    try:
        cn = cert.subject.get_attributes_for_oid(
            __import__("cryptography.x509.oid", fromlist=["NameOID"]).NameOID.COMMON_NAME)
        name = cn[0].value if cn else None
    except Exception:
        name = None
    expiry = getattr(cert, "not_valid_after_utc", None) or cert.not_valid_after
    return True, name, expiry.date().isoformat()


def cert_public(row):
    return {
        "id": row["id"], "name": row["name"], "team": row["team"], "type": row["type"],
        "status": row["status"], "expires_at": row["expires_at"], "notes": row["notes"],
        "added_at": row["created_at"], "downloads": row["downloads"],
        "has_profile": bool(row["has_profile"]),
    }


def cert_admin(row):
    data = cert_public(row)
    data.update({
        "p12_password": row["p12_password"], "validated": bool(row["validated"]),
        "p12_sha256": row["p12_sha256"], "created_by": row["created_by"],
        "updated_at": row["updated_at"],
    })
    return data


def is_listable(row):
    if row["status"] != "active":
        return False
    return not row["expires_at"] or row["expires_at"] >= date.today().isoformat()


def cert_dir(cert_id):
    if not ID_RE.match(cert_id):
        raise ApiError(404, "Not found")
    return FILES_DIR / cert_id


# --------------------------------------------------------------------------- auth
def check_login_allowed(ip, username):
    now = time.time()
    with _login_lock:
        for key in (("ip", ip), ("user", username.lower())):
            recent = [t for t in _login_failures.get(key, []) if now - t < LOGIN_WINDOW]
            _login_failures[key] = recent
            if len(recent) >= LOGIN_MAX_FAILS:
                wait = int(LOGIN_WINDOW - (now - recent[0])) + 1
                raise ApiError(429, "Too many failed attempts. Try again later.",
                               [("Retry-After", str(wait))])


def record_login_failure(ip, username):
    now = time.time()
    with _login_lock:
        for key in (("ip", ip), ("user", username.lower())):
            _login_failures.setdefault(key, []).append(now)


def clear_login_failures(ip, username):
    with _login_lock:
        _login_failures.pop(("ip", ip), None)
        _login_failures.pop(("user", username.lower()), None)


def require_admin(conn, environ):
    header = environ.get("HTTP_AUTHORIZATION", "")
    if not header.startswith("Bearer "):
        raise ApiError(401, "Login required")
    token_hash = hashlib.sha256(header[7:].strip().encode()).hexdigest()
    row = conn.execute(
        "SELECT a.id, a.username, a.role, s.expires_at FROM sessions s "
        "JOIN admins a ON a.id = s.admin_id WHERE s.token_hash = ?", (token_hash,)).fetchone()
    if row is None or row["expires_at"] < time.time():
        raise ApiError(401, "Session expired. Log in again.")
    return {"id": row["id"], "username": row["username"], "role": row["role"],
            "token_hash": token_hash}


def require_owner(admin):
    if admin["role"] != "owner":
        raise ApiError(403, "Only the owner can do this")


def check_new_password(password):
    if not isinstance(password, str) or len(password) < 10:
        raise ApiError(400, "Password must be at least 10 characters")
    if len(password) > 200:
        raise ApiError(400, "Password is too long")


# --------------------------------------------------------------------------- handlers
def h_health(conn, environ, params):
    return 200, {"status": "ok", "time": now_iso()}


def h_public_list(conn, environ, params):
    rows = conn.execute("SELECT * FROM certificates ORDER BY created_at DESC").fetchall()
    return 200, {"certificates": [cert_public(r) for r in rows if is_listable(r)]}


def h_public_bundle(conn, environ, params):
    row = conn.execute("SELECT * FROM certificates WHERE id = ?", (params["id"],)).fetchone()
    if row is None or not is_listable(row):
        raise ApiError(404, "Certificate not found or no longer available")
    folder = cert_dir(row["id"])
    try:
        p12 = (folder / "cert.p12").read_bytes()
    except OSError:
        raise ApiError(404, "Certificate files are missing")
    profile = None
    if row["has_profile"] and (folder / "profile.mobileprovision").exists():
        profile = base64.b64encode((folder / "profile.mobileprovision").read_bytes()).decode()
    conn.execute("UPDATE certificates SET downloads = downloads + 1 WHERE id = ?", (row["id"],))
    conn.commit()
    data = cert_public(row)
    data.update({"password": row["p12_password"],
                 "p12_base64": base64.b64encode(p12).decode(), "profile_base64": profile})
    return 200, data


def h_login(conn, environ, params):
    body = read_json(environ)
    username = clean_text(body.get("username"), "username", 64, required=True)
    password = body.get("password")
    ip = client_ip(environ)
    check_login_allowed(ip, username)
    if not isinstance(password, str):
        raise ApiError(400, "password is required")
    row = conn.execute("SELECT * FROM admins WHERE username = ?", (username,)).fetchone()
    # Always run a hash so response time doesn't reveal whether the user exists.
    ok = verify_password(password, row["pw_hash"] if row else hash_password("x"))
    if not row or not ok:
        record_login_failure(ip, username)
        audit(conn, username, "login_failed", ip=ip)
        conn.commit()
        raise ApiError(401, "Wrong username or password")
    clear_login_failures(ip, username)
    token = secrets.token_urlsafe(32)
    expires = time.time() + SESSION_HOURS * 3600
    conn.execute("DELETE FROM sessions WHERE expires_at < ?", (time.time(),))
    conn.execute("INSERT INTO sessions(token_hash, admin_id, created_at, expires_at) VALUES(?,?,?,?)",
                 (hashlib.sha256(token.encode()).hexdigest(), row["id"], now_iso(), expires))
    audit(conn, username, "login", ip=ip)
    conn.commit()
    return 200, {"token": token, "username": username, "role": row["role"],
                 "expires_at": datetime.fromtimestamp(expires, timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")}


def h_logout(conn, environ, params):
    admin = require_admin(conn, environ)
    conn.execute("DELETE FROM sessions WHERE token_hash = ?", (admin["token_hash"],))
    audit(conn, admin["username"], "logout", ip=client_ip(environ))
    conn.commit()
    return 200, {"ok": True}


def h_me(conn, environ, params):
    admin = require_admin(conn, environ)
    return 200, {"username": admin["username"], "role": admin["role"]}


def h_change_password(conn, environ, params):
    admin = require_admin(conn, environ)
    body = read_json(environ)
    row = conn.execute("SELECT pw_hash FROM admins WHERE id = ?", (admin["id"],)).fetchone()
    if not verify_password(str(body.get("current_password", "")), row["pw_hash"]):
        raise ApiError(403, "Current password is wrong")
    check_new_password(body.get("new_password"))
    conn.execute("UPDATE admins SET pw_hash = ? WHERE id = ?",
                 (hash_password(body["new_password"]), admin["id"]))
    conn.execute("DELETE FROM sessions WHERE admin_id = ? AND token_hash != ?",
                 (admin["id"], admin["token_hash"]))
    audit(conn, admin["username"], "password_changed", ip=client_ip(environ))
    conn.commit()
    return 200, {"ok": True}


def h_admin_list(conn, environ, params):
    require_admin(conn, environ)
    rows = conn.execute("SELECT * FROM certificates ORDER BY created_at DESC").fetchall()
    return 200, {"certificates": [cert_admin(r) for r in rows]}


def h_admin_create(conn, environ, params):
    admin = require_admin(conn, environ)
    body = read_json(environ)
    p12 = decode_file(body.get("p12_base64"), "p12_base64")
    password = body.get("p12_password", "")
    if not isinstance(password, str) or len(password) > 200:
        raise ApiError(400, "p12_password must be text")
    profile = decode_file(body["profile_base64"], "profile_base64") if body.get("profile_base64") else None
    validated, auto_name, auto_expiry = inspect_p12(p12, password)
    name = clean_text(body.get("name"), "name", 100) or auto_name or ""
    if not name:
        raise ApiError(400, "name is required")
    team = clean_text(body.get("team"), "team", 100)
    ctype = body.get("type", "development")
    if ctype not in CERT_TYPES:
        raise ApiError(400, "type must be one of: " + ", ".join(CERT_TYPES))
    expiry = clean_expiry(body.get("expires_at")) or auto_expiry
    notes = clean_text(body.get("notes"), "notes", 1000)
    cert_id = uuid.uuid4().hex
    folder = FILES_DIR / cert_id
    folder.mkdir(parents=True)
    (folder / "cert.p12").write_bytes(p12)
    if profile:
        (folder / "profile.mobileprovision").write_bytes(profile)
    ts = now_iso()
    conn.execute(
        "INSERT INTO certificates(id,name,team,type,status,expires_at,notes,p12_password,has_profile,"
        "p12_sha256,validated,created_by,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
        (cert_id, name, team, ctype, "active", expiry, notes, password, 1 if profile else 0,
         hashlib.sha256(p12).hexdigest(), 1 if validated else 0, admin["username"], ts, ts))
    audit(conn, admin["username"], "cert_create", cert_id, name, client_ip(environ))
    conn.commit()
    row = conn.execute("SELECT * FROM certificates WHERE id = ?", (cert_id,)).fetchone()
    return 201, cert_admin(row)


def h_admin_update(conn, environ, params):
    admin = require_admin(conn, environ)
    row = conn.execute("SELECT * FROM certificates WHERE id = ?", (params["id"],)).fetchone()
    if row is None:
        raise ApiError(404, "Certificate not found")
    body = read_json(environ)
    fields, changes = {}, []
    if "name" in body:
        fields["name"] = clean_text(body["name"], "name", 100, required=True)
    if "team" in body:
        fields["team"] = clean_text(body["team"], "team", 100)
    if "notes" in body:
        fields["notes"] = clean_text(body["notes"], "notes", 1000)
    if "type" in body:
        if body["type"] not in CERT_TYPES:
            raise ApiError(400, "type must be one of: " + ", ".join(CERT_TYPES))
        fields["type"] = body["type"]
    if "status" in body:
        if body["status"] not in CERT_STATUSES:
            raise ApiError(400, "status must be one of: " + ", ".join(CERT_STATUSES))
        fields["status"] = body["status"]
    if "expires_at" in body:
        fields["expires_at"] = clean_expiry(body["expires_at"])
    if "p12_password" in body:
        if not isinstance(body["p12_password"], str) or len(body["p12_password"]) > 200:
            raise ApiError(400, "p12_password must be text")
        fields["p12_password"] = body["p12_password"]
    folder = cert_dir(row["id"])
    if body.get("p12_base64"):
        p12 = decode_file(body["p12_base64"], "p12_base64")
        password = fields.get("p12_password", row["p12_password"])
        validated, _, _ = inspect_p12(p12, password)
        (folder / "cert.p12").write_bytes(p12)
        fields["p12_sha256"] = hashlib.sha256(p12).hexdigest()
        fields["validated"] = 1 if validated else 0
        changes.append("p12 replaced")
    if body.get("profile_base64"):
        (folder / "profile.mobileprovision").write_bytes(decode_file(body["profile_base64"], "profile_base64"))
        fields["has_profile"] = 1
        changes.append("profile replaced")
    if body.get("remove_profile"):
        try:
            (folder / "profile.mobileprovision").unlink()
        except OSError:
            pass
        fields["has_profile"] = 0
        changes.append("profile removed")
    if not fields:
        raise ApiError(400, "Nothing to change")
    fields["updated_at"] = now_iso()
    sets = ", ".join(f"{k} = ?" for k in fields)
    conn.execute(f"UPDATE certificates SET {sets} WHERE id = ?", (*fields.values(), row["id"]))
    changes += [k for k in fields if k not in ("updated_at", "p12_sha256", "validated", "has_profile", "p12_password")]
    if "p12_password" in fields:
        changes.append("password changed")
    audit(conn, admin["username"], "cert_update", row["id"], ", ".join(changes), client_ip(environ))
    conn.commit()
    row = conn.execute("SELECT * FROM certificates WHERE id = ?", (row["id"],)).fetchone()
    return 200, cert_admin(row)


def h_admin_delete(conn, environ, params):
    admin = require_admin(conn, environ)
    row = conn.execute("SELECT * FROM certificates WHERE id = ?", (params["id"],)).fetchone()
    if row is None:
        raise ApiError(404, "Certificate not found")
    conn.execute("DELETE FROM certificates WHERE id = ?", (row["id"],))
    shutil.rmtree(cert_dir(row["id"]), ignore_errors=True)
    audit(conn, admin["username"], "cert_delete", row["id"], row["name"], client_ip(environ))
    conn.commit()
    return 200, {"ok": True}


def h_admin_audit(conn, environ, params):
    require_admin(conn, environ)
    qs = environ.get("QUERY_STRING", "")
    limit = 100
    for part in qs.split("&"):
        if part.startswith("limit="):
            try:
                limit = max(1, min(500, int(part[6:])))
            except ValueError:
                pass
    rows = conn.execute("SELECT * FROM audit ORDER BY id DESC LIMIT ?", (limit,)).fetchall()
    return 200, {"entries": [dict(r) for r in rows]}


def h_admin_stats(conn, environ, params):
    require_admin(conn, environ)
    counts = {s: 0 for s in CERT_STATUSES}
    for r in conn.execute("SELECT status, COUNT(*) c FROM certificates GROUP BY status"):
        counts[r["status"]] = r["c"]
    expired = 0
    for r in conn.execute("SELECT expires_at FROM certificates WHERE status='active'"):
        if r["expires_at"] and r["expires_at"] < date.today().isoformat():
            expired += 1
    total = conn.execute("SELECT COALESCE(SUM(downloads),0) FROM certificates").fetchone()[0]
    admins = conn.execute("SELECT COUNT(*) FROM admins").fetchone()[0]
    return 200, {"certificates": counts, "active_but_expired": expired,
                 "total_downloads": total, "admins": admins}


def h_users_list(conn, environ, params):
    require_owner(require_admin(conn, environ))
    rows = conn.execute("SELECT id, username, role, created_at FROM admins ORDER BY id").fetchall()
    return 200, {"admins": [dict(r) for r in rows]}


def h_users_create(conn, environ, params):
    admin = require_admin(conn, environ)
    require_owner(admin)
    body = read_json(environ)
    username = clean_text(body.get("username"), "username", 32, required=True)
    if not USERNAME_RE.match(username):
        raise ApiError(400, "Username: 3-32 letters, digits, dot, dash or underscore")
    check_new_password(body.get("password"))
    role = body.get("role", "admin")
    if role not in ("admin", "owner"):
        raise ApiError(400, "role must be admin or owner")
    try:
        conn.execute("INSERT INTO admins(username, pw_hash, role, created_at) VALUES(?,?,?,?)",
                     (username, hash_password(body["password"]), role, now_iso()))
    except sqlite3.IntegrityError:
        raise ApiError(409, "That username already exists")
    audit(conn, admin["username"], "admin_create", username, role, client_ip(environ))
    conn.commit()
    return 201, {"ok": True, "username": username, "role": role}


def h_users_delete(conn, environ, params):
    admin = require_admin(conn, environ)
    require_owner(admin)
    target = conn.execute("SELECT * FROM admins WHERE id = ?", (params["id"],)).fetchone()
    if target is None:
        raise ApiError(404, "Admin not found")
    if target["id"] == admin["id"]:
        raise ApiError(400, "You cannot delete your own account")
    if target["role"] == "owner" and conn.execute(
            "SELECT COUNT(*) FROM admins WHERE role='owner'").fetchone()[0] <= 1:
        raise ApiError(400, "Cannot delete the last owner")
    conn.execute("DELETE FROM admins WHERE id = ?", (target["id"],))
    audit(conn, admin["username"], "admin_delete", target["username"], ip=client_ip(environ))
    conn.commit()
    return 200, {"ok": True}


def h_users_reset(conn, environ, params):
    admin = require_admin(conn, environ)
    require_owner(admin)
    target = conn.execute("SELECT * FROM admins WHERE id = ?", (params["id"],)).fetchone()
    if target is None:
        raise ApiError(404, "Admin not found")
    body = read_json(environ)
    check_new_password(body.get("password"))
    conn.execute("UPDATE admins SET pw_hash = ? WHERE id = ?", (hash_password(body["password"]), target["id"]))
    conn.execute("DELETE FROM sessions WHERE admin_id = ?", (target["id"],))
    audit(conn, admin["username"], "admin_password_reset", target["username"], ip=client_ip(environ))
    conn.commit()
    return 200, {"ok": True}


ROUTES = [
    ("GET", r"^/api/v1/health$", h_health, True),
    ("GET", r"^/api/v1/certificates$", h_public_list, True),
    ("GET", r"^/api/v1/certificates/(?P<id>[0-9a-f]{32})/bundle$", h_public_bundle, True),
    ("POST", r"^/api/v1/admin/login$", h_login, False),
    ("POST", r"^/api/v1/admin/logout$", h_logout, False),
    ("GET", r"^/api/v1/admin/me$", h_me, False),
    ("POST", r"^/api/v1/admin/password$", h_change_password, False),
    ("GET", r"^/api/v1/admin/certificates$", h_admin_list, False),
    ("POST", r"^/api/v1/admin/certificates$", h_admin_create, False),
    ("PATCH", r"^/api/v1/admin/certificates/(?P<id>[0-9a-f]{32})$", h_admin_update, False),
    ("DELETE", r"^/api/v1/admin/certificates/(?P<id>[0-9a-f]{32})$", h_admin_delete, False),
    ("GET", r"^/api/v1/admin/audit$", h_admin_audit, False),
    ("GET", r"^/api/v1/admin/stats$", h_admin_stats, False),
    ("GET", r"^/api/v1/admin/users$", h_users_list, False),
    ("POST", r"^/api/v1/admin/users$", h_users_create, False),
    ("DELETE", r"^/api/v1/admin/users/(?P<id>[0-9]+)$", h_users_delete, False),
    ("POST", r"^/api/v1/admin/users/(?P<id>[0-9]+)/password$", h_users_reset, False),
]
ROUTES = [(m, re.compile(p), h, pub) for m, p, h, pub in ROUTES]

STATIC_FILES = {
    "/": ("index.html", "text/html; charset=utf-8"),
    "/admin.js": ("admin.js", "application/javascript; charset=utf-8"),
    "/admin.css": ("admin.css", "text/css; charset=utf-8"),
}

SECURITY_HEADERS = [
    ("X-Content-Type-Options", "nosniff"),
    ("Referrer-Policy", "no-referrer"),
    ("X-Frame-Options", "DENY"),
]
CSP = ("default-src 'self'; script-src 'self'; style-src 'self'; img-src 'self' data:; "
       "connect-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'none'")


def application(environ, start_response):
    method = environ["REQUEST_METHOD"]
    path = environ.get("PATH_INFO", "/")
    headers = list(SECURITY_HEADERS)
    try:
        if method == "GET" and path in STATIC_FILES:
            name, ctype = STATIC_FILES[path]
            body = (STATIC_DIR / name).read_bytes()
            headers += [("Content-Type", ctype), ("Content-Security-Policy", CSP),
                        ("Cache-Control", "no-cache"), ("Content-Length", str(len(body)))]
            start_response("200 OK", headers)
            return [body]
        if method == "OPTIONS" and path.startswith("/api/v1/certificates"):
            headers += [("Access-Control-Allow-Origin", "*"), ("Access-Control-Allow-Methods", "GET"),
                        ("Content-Length", "0")]
            start_response("204 No Content", headers)
            return [b""]
        matched_path = False
        for route_method, pattern, handler, public in ROUTES:
            m = pattern.match(path)
            if not m:
                continue
            matched_path = True
            if route_method != method:
                continue
            conn = db()
            try:
                status, payload = handler(conn, environ, m.groupdict())
            finally:
                conn.close()
            if public:
                headers.append(("Access-Control-Allow-Origin", "*"))
            return respond(start_response, status, payload, headers)
        if matched_path:
            raise ApiError(405, "Method not allowed")
        raise ApiError(404, "Not found")
    except ApiError as e:
        return respond(start_response, e.status, {"error": e.message}, headers + e.headers)
    except Exception as e:  # pragma: no cover
        print("Unhandled error:", repr(e), flush=True)
        return respond(start_response, 500, {"error": "Internal server error"}, headers)


REASONS = {200: "OK", 201: "Created", 400: "Bad Request", 401: "Unauthorized", 403: "Forbidden",
           404: "Not Found", 405: "Method Not Allowed", 409: "Conflict", 413: "Payload Too Large",
           429: "Too Many Requests", 500: "Internal Server Error"}


def respond(start_response, status, payload, headers):
    body = json.dumps(payload).encode()
    headers = headers + [("Content-Type", "application/json"), ("Cache-Control", "no-store"),
                         ("Content-Length", str(len(body)))]
    start_response(f"{status} {REASONS.get(status, 'OK')}", headers)
    return [body]


init_db()

if __name__ == "__main__":
    from socketserver import ThreadingMixIn
    from wsgiref.simple_server import WSGIRequestHandler, WSGIServer, make_server

    class Threaded(ThreadingMixIn, WSGIServer):
        daemon_threads = True

    class QuietHandler(WSGIRequestHandler):
        def log_message(self, fmt, *args):
            print("%s %s" % (self.address_string(), fmt % args), flush=True)

    port = int(os.environ.get("PORT", "8080"))
    host = os.environ.get("HOST", "0.0.0.0")
    print(f"DroidSign certificate server on http://{host}:{port}  (data: {DATA_DIR})", flush=True)
    make_server(host, port, application, server_class=Threaded, handler_class=QuietHandler).serve_forever()
