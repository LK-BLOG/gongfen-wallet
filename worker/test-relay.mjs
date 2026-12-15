import { webcrypto as crypto } from "node:crypto";

const BASE = process.env.BASE || "http://127.0.0.1:8788";
const enc = new TextEncoder();

function b64(buf) {
  return Buffer.from(buf).toString("base64");
}
function sha256(data) {
  return crypto.subtle.digest("SHA-256", typeof data === "string" ? enc.encode(data) : data);
}
async function sha256Hex(data) {
  const d = new Uint8Array(await sha256(data));
  return [...d].map((b) => b.toString(16).padStart(2, "0")).join("");
}
async function makeUser(teamId, role, name) {
  const pair = await crypto.subtle.generateKey({ name: "ECDSA", namedCurve: "P-256" }, true, ["sign", "verify"]);
  const spki = await crypto.subtle.exportKey("spki", pair.publicKey);
  const userId = "GF-" + (await sha256Hex(spki)).slice(0, 16);
  const token = b64(crypto.getRandomValues(new Uint8Array(32)));
  return { pair, spki: b64(spki), userId, token, teamId, role, name };
}
async function signHeaders(user, method, path, body) {
  const ts = String(Math.floor(Date.now() / 1000));
  const nonce = b64(crypto.getRandomValues(new Uint8Array(16))).replace(/[+/=]/g, "");
  const bodyHash = await sha256Hex(body);
  const canonical = `${ts}\n${nonce}\n${method.toUpperCase()}\n${path}\n${bodyHash}`;
  const keyBytes = new Uint8Array(await sha256(user.token));
  const key = await crypto.subtle.importKey("raw", keyBytes, { name: "HMAC", hash: "SHA-256" }, false, ["sign"]);
  const sig = new Uint8Array(await crypto.subtle.sign("HMAC", key, enc.encode(canonical)));
  return {
    "x-gf-ts": ts,
    "x-gf-nonce": nonce,
    "x-gf-auth": b64(sig),
    "x-gf-user": user.userId,
  };
}
async function req(user, method, path, obj) {
  const body = obj === undefined ? "" : JSON.stringify(obj);
  const headers = { "content-type": "application/json" };
  if (user) Object.assign(headers, await signHeaders(user, method, path, body));
  const res = await fetch(BASE + path, { method, headers, body: method === "GET" ? undefined : body });
  const text = await res.text();
  let parsed;
  try { parsed = JSON.parse(text); } catch { parsed = text; }
  return { status: res.status, body: parsed };
}

function assert(cond, msg) {
  if (!cond) throw new Error("FAIL: " + msg);
  console.log("ok -", msg);
}

const teamId = "test" + Date.now();
const admin = await makeUser(teamId, "ADMIN", "测试管理员");
const worker = await makeUser(teamId, "WORKER", "测试员工");

// 1. register
let r = await req(null, "POST", "/v1/register", {
  userId: admin.userId, teamId, name: admin.name, role: "ADMIN",
  encPub: admin.spki, sigPub: admin.spki, token: admin.token, recoveryHash: "hash",
  profile: "{\"signed\":\"profile\"}",
});
assert(r.status === 200 && r.body.ok, "register admin");
r = await req(null, "POST", "/v1/register", {
  userId: worker.userId, teamId, name: worker.name, role: "WORKER",
  encPub: worker.spki, sigPub: worker.spki, token: worker.token, recoveryHash: "hash2",
  profile: "{\"signed\":\"worker\"}",
});
assert(r.status === 200 && r.body.ok, "register worker");

let profileRes = await fetch(BASE + `/v1/profile/${admin.userId}`);
assert(profileRes.status === 200 && (await profileRes.text()).includes("signed"), "profile record stored");

// 2. wrong user id rejected
const bad = await makeUser(teamId, "WORKER", "bad");
r = await req(null, "POST", "/v1/register", {
  userId: "GF-deadbeefdeadbeef", teamId, name: "bad", role: "WORKER",
  encPub: bad.spki, sigPub: bad.spki, token: bad.token, recoveryHash: "x",
});
assert(r.status === 400, "reject userId mismatch");

// 3. auth works and bad auth rejected
r = await req(admin, "GET", "/v1/mail");
assert(r.status === 200, "hmac auth mail get");
r = await req(admin, "PUT", `/v1/team/${teamId}/catalog`, { ciphertext: "cipher", version: 1 });
assert(r.status === 200, "put catalog");
r = await req(worker, "GET", `/v1/team/${teamId}/catalog`);
assert(r.status === 200 && r.body.ciphertext === "cipher", "read catalog as member");
r = await req(admin, "PUT", `/v1/backup/${admin.userId}`, { blob: "secret-blob" });
assert(r.status === 200, "put backup");
r = await fetch(BASE + `/v1/backup/${admin.userId}`);
assert(r.status === 200 && (await r.json()).blob === "secret-blob", "read backup ciphertext");

// 4. join code
r = await req(admin, "PUT", "/v1/join/TESTCODE", { invite: "signed-invite" });
assert(r.status === 200, "put join code");
r = await fetch(BASE + "/v1/join/TESTCODE");
assert(r.status === 200 && (await r.json()).invite === "signed-invite", "get join code");

// 5. mail delivery + ack
const envelope = {
  header: {
    v: 1, id: "env-" + Date.now(), teamId, from: worker.userId, to: admin.userId,
    kind: "CC", ephPub: "x", senderSigPub: "y", iv: "z", ts: Date.now(), sig: "s",
  },
  ciphertext: "opaque-ciphertext",
};
r = await req(worker, "POST", "/v1/mail", { to: admin.userId, envelope });
assert(r.status === 200 && r.body.ok, "send mail");
r = await req(admin, "GET", "/v1/mail");
assert(r.status === 200 && r.body.messages.length === 1, "fetch mail");
const msgId = r.body.messages[0].messageId;
r = await req(admin, "POST", "/v1/ack", { ids: [msgId] });
assert(r.status === 200, "ack mail");
r = await req(admin, "GET", "/v1/mail");
assert(r.status === 200 && r.body.messages.length === 0, "mail removed after ack");

// 6. HMAC tamper rejected
const tampered = await signHeaders(admin, "GET", "/v1/mail", "");
tampered["x-gf-auth"] = tampered["x-gf-auth"].slice(0, -2) + "AA";
let res = await fetch(BASE + "/v1/mail", { headers: tampered });
assert(res.status === 401, "reject bad hmac");

// 7. non-admin cannot put catalog
r = await req(worker, "PUT", `/v1/team/${teamId}/catalog`, { ciphertext: "evil", version: 2 });
assert(r.status === 403, "reject non-admin catalog write");

console.log("\nALL RELAY CHECKS PASSED");
