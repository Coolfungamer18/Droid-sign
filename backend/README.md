# DroidSign certificate server

A small server where admins publish signing certificates (a `.p12`, its password, and an optional
`.mobileprovision`) and the DroidSign app lists and downloads the active ones.

**Admins can:** add certificates, edit details, replace files, disable, mark revoked, delete, see an
activity log and download counts, and (owner only) add/remove admins and reset their passwords.
Certificates that are disabled, revoked or past their expiry date disappear from the public list.

**Only publish certificates you are allowed to share.** Anyone using the app can download the `.p12` and
its password. Apple revokes certificates that are shared widely, so expect them to stop working.

## Run it

Python 3.9+ is enough; `cryptography` is optional but lets the server check the `.p12` password and
fill in the name and expiry for you.

```
cd backend
pip install -r requirements.txt        # optional
ADMIN_USERNAME=boss ADMIN_PASSWORD='a-long-password-here' python app.py
```

Open http://localhost:8080 for the admin panel. If you don't set `ADMIN_PASSWORD`, a random one is
printed once on first start. On Android with Termux: `pkg install python python-cryptography`, then the
same commands. In the app, Settings > Certificate server accepts `http://localhost:8080` for testing;
any other address must be `https://`.

**Docker / hosting:** `docker build -t droidsign-certs backend` then run it with a persistent volume on
`/data`. Any host works if it gives you HTTPS and a disk that survives restarts (a host that wipes its
disk on restart will lose your certificates). Behind a proxy set `TRUST_PROXY=1` so rate limiting
sees real client addresses. Back up the `DATA_DIR` folder.

| Variable | Default | Meaning |
|---|---|---|
| `DATA_DIR` | `backend/data` | database and certificate files |
| `ADMIN_USERNAME` / `ADMIN_PASSWORD` | `admin` / random | owner account created on first start only |
| `PORT`, `HOST` | `8080`, `0.0.0.0` | for `python app.py` |
| `SESSION_HOURS` | `12` | admin login lifetime |
| `TRUST_PROXY` | `0` | use `X-Forwarded-For` for client IPs |

## API

Public (no login):
- `GET /api/v1/certificates` - active, unexpired certificates (no passwords)
- `GET /api/v1/certificates/<id>/bundle` - name, password, `p12_base64`, `profile_base64`; counts a download

Admin (`Authorization: Bearer <token>` from `POST /api/v1/admin/login`):
`GET|POST /admin/certificates`, `PATCH|DELETE /admin/certificates/<id>`, `GET /admin/audit`,
`GET /admin/stats`, `POST /admin/password`, `POST /admin/logout`, and owner-only
`GET|POST /admin/users`, `DELETE /admin/users/<id>`, `POST /admin/users/<id>/password`.

## Security notes
Passwords are hashed with scrypt; login attempts are rate-limited per address and per username; sessions
are random tokens stored hashed; uploads are size-limited and type-checked; every admin action is logged.
Certificate files and their passwords are stored unencrypted on the server's disk, because users must be
able to download them. Protect that disk.

## Tests
`python backend/tests/test_backend.py` runs 15 end-to-end tests against a real server instance.
