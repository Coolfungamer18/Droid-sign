# Independent reference: Apple-style SRP *server* side + KDFs, written separately from the Java client.
import hashlib, hmac, os, plistlib, json
from cryptography.hazmat.primitives.ciphers import Cipher, algorithms, modes
from cryptography.hazmat.primitives import padding

N = int("AC6BDB41324A9A9BF166DE5E1389582FAF72B6651987EE07FC3192943DB56050A37329CBB4A099ED8193E0757767A13DD52312AB4B03310DCD7F48A9DA04FD50E8083969EDB767B0CF6095179A163AB3661A05FBD5FAAAE82918A9962F0B93B855F97993EC975EEAA80D740ADBF4FF747359D041D5C33EA71D281E446B14773BCA97B43A23FB801676BD207A436C6481F1D2B9078717461A5B9D32E688F87748544523B524B0D57D5EA77A2775D2ECFA032CFBDBF52FB3786160279004E57AE6AF874E7303CE53299CCC041C7BC308D82A5698F3A8D0C38271AE35F8E9DBFBB694B5C803D89F7AE435DE236D525F54759B65E372FCD68EF20FA7111F9E4AFF73", 16)
g = 2
H = lambda *a: hashlib.sha256(b"".join(a)).digest()
def i2b(n): return n.to_bytes((n.bit_length()+7)//8, "big")
def pad(n): return n.to_bytes(256, "big")
b2i = lambda b: int.from_bytes(b, "big")

lines = []
def out(k, v):
    lines.append(f"{k}={v.hex() if isinstance(v,(bytes,bytearray)) else v}")

# --- PBKDF2 / password derivation (Apple "s2k" and "s2k_fo")
username = "someone@example.com"
password = "p@ss wörd 123"
salt = os.urandom(16)
iters = 5000
p_s2k = hashlib.pbkdf2_hmac("sha256", hashlib.sha256(password.encode()).digest(), salt, iters, 32)
p_fo  = hashlib.pbkdf2_hmac("sha256", hashlib.sha256(password.encode()).digest().hex().encode(), salt, iters, 32)
out("password", password.encode()); out("salt", salt); out("iters", str(iters))
out("p_s2k", p_s2k); out("p_fo", p_fo)

# --- SRP: run server side with the s2k-derived password
a = os.urandom(32); A = pow(g, b2i(a), N)
x = b2i(H(salt, H(b":", p_s2k)))
v = pow(g, x, N)
k = b2i(H(i2b(N), pad(g)))
bsec = b2i(os.urandom(32)); B = (k*v + pow(g, bsec, N)) % N
u = b2i(H(pad(A), pad(B)))
S = pow((A * pow(v, u, N)) % N, bsec, N)
K = H(i2b(S))
hxor = bytes(x1 ^ x2 for x1, x2 in zip(H(i2b(N)), H(pad(g))))
M1 = H(hxor, H(username.encode()), salt, i2b(A), i2b(B), K)
M2 = H(i2b(A), M1, K)
out("username", username.encode()); out("a", a); out("A", i2b(A)); out("B", i2b(B))
out("M1", M1); out("M2", M2); out("K", K)

# --- spd encryption with session-derived key/iv
spd = plistlib.dumps({"adsid": "000123-45-abc", "GsIdmsToken": "tok==", "acname": "someone@example.com", "n": 7}, fmt=plistlib.FMT_XML)
key = hmac.new(K, b"extra data key:", hashlib.sha256).digest()
iv = hmac.new(K, b"extra data iv:", hashlib.sha256).digest()[:16]
padder = padding.PKCS7(128).padder(); padded = padder.update(spd) + padder.finalize()
enc = Cipher(algorithms.AES(key), modes.CBC(iv)).encryptor(); ct = enc.update(padded) + enc.finalize()
out("spd_cipher", ct)

# --- plist cross-check
doc = {"Header": {"Version": "1.0.1"}, "Request": {"A2k": b"\x00\x01\xff", "o": "init", "ps": ["s2k", "s2k_fo"],
        "u": "a&b<c>@x.com", "bootstrap": True, "pbe": False, "X-Apple-I-MD-RINFO": 17106176}}
open("py_plist.xml", "wb").write(plistlib.dumps(doc, fmt=plistlib.FMT_XML))
open("vectors.txt", "w").write("\n".join(lines) + "\n")
print("vectors ok; K len", len(K), "A len", len(i2b(A)), "B len", len(i2b(B)))
