import asyncio
import base64
import hashlib
import hmac
import json
import os
import secrets
import time
import urllib.request

import websockets
from cryptography.hazmat.primitives import serialization
from cryptography.hazmat.primitives.asymmetric import ec

BASE = os.environ.get("BASE", "http://127.0.0.1:8788")


def b64(b):
    return base64.b64encode(b).decode()


def sha256(b):
    return hashlib.sha256(b).digest()


def sha256hex(b):
    return hashlib.sha256(b).hexdigest()


def auth_headers(token, user_id, method, path, body):
    ts = str(int(time.time()))
    nonce = secrets.token_hex(16)
    body_hash = sha256hex(body.encode())
    canonical = f"{ts}\n{nonce}\n{method.upper()}\n{path}\n{body_hash}"
    key = sha256(token.encode())
    sig = b64(hmac.new(key, canonical.encode(), hashlib.sha256).digest())
    return {
        "X-GF-Ts": ts,
        "X-GF-Nonce": nonce,
        "X-GF-Auth": sig,
        "X-GF-User": user_id,
    }


def http(method, path, obj=None, token=None, user_id=None):
    body = "" if obj is None else json.dumps(obj)
    headers = {"content-type": "application/json", "user-agent": "Mozilla/5.0 (Windows NT 10.0; Win64; x64) GongfenWallet/1.0"}
    if token:
        headers.update(auth_headers(token, user_id, method, path, body))
    req = urllib.request.Request(BASE + path, method=method, headers=headers,
                                 data=None if method == "GET" else body.encode())
    try:
        with urllib.request.urlopen(req, timeout=30) as r:
            return r.status, json.loads(r.read().decode())
    except urllib.error.HTTPError as e:
        raw = e.read().decode(errors="replace")
        try:
            return e.code, json.loads(raw)
        except json.JSONDecodeError:
            return e.code, raw


async def main():
    priv = ec.generate_private_key(ec.SECP256R1())
    spki = priv.public_key().public_bytes(
        serialization.Encoding.DER,
        serialization.PublicFormat.SubjectPublicKeyInfo,
    )
    user_id = "GF-" + sha256hex(spki)[:16]
    token = b64(secrets.token_bytes(32))
    team = "ws" + str(int(time.time()))
    status, body = http("POST", "/v1/register", {
        "userId": user_id, "teamId": team, "name": "WS 测试",
        "role": "ADMIN", "encPub": b64(spki), "sigPub": b64(spki),
        "token": token, "recoveryHash": "x",
    })
    assert status == 200 and body.get("ok"), (status, body)
    print("ok - registered", user_id)

    path = "/v1/ws"
    headers = auth_headers(token, user_id, "GET", path, "")
    async with websockets.connect(
        "wss://gongfen-wallet.pages.dev/v1/ws",
        additional_headers=headers,
        user_agent_header="Mozilla/5.0 (Windows NT 10.0; Win64; x64) GongfenWallet/1.0",
        open_timeout=30,
        close_timeout=10,
    ) as ws:
        ready = await asyncio.wait_for(ws.recv(), timeout=20)
        print("ok - ws ready", ready)

        envelope = {
            "header": {
                "v": 1, "id": "ws-" + str(int(time.time())), "teamId": team,
                "from": user_id, "to": user_id, "kind": "CC", "ephPub": "x",
                "senderSigPub": "y", "iv": "z", "ts": int(time.time() * 1000), "sig": "s",
            },
            "ciphertext": "opaque",
        }
        status, body = http("POST", "/v1/mail", {"to": user_id, "envelope": envelope}, token, user_id)
        assert status == 200 and body.get("ok"), (status, body)
        print("ok - mail posted")
        push = await asyncio.wait_for(ws.recv(), timeout=20)
        print("ok - ws push", push)

asyncio.run(main())
print("\nWS CHECK PASSED")
