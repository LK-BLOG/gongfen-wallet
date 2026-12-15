import { webcrypto as crypto } from "node:crypto";
const BASE = process.env.BASE || "http://127.0.0.1:8788";
const enc = new TextEncoder();
const b64 = (b) => Buffer.from(b).toString("base64");
const sha256 = (d) => crypto.subtle.digest("SHA-256", typeof d === "string" ? enc.encode(d) : d);
const shaHex = async (d) => [...new Uint8Array(await sha256(d))].map((b) => b.toString(16).padStart(2, "0")).join("");
const pair = await crypto.subtle.generateKey({ name: "ECDSA", namedCurve: "P-256" }, true, ["sign", "verify"]);
const spki = b64(await crypto.subtle.exportKey("spki", pair.publicKey));
const userId = "GF-" + (await shaHex(await crypto.subtle.exportKey("spki", pair.publicKey))).slice(0, 16);
const token = b64(crypto.getRandomValues(new Uint8Array(32)));
const stamp = Date.now().toString().slice(-5);
const A = "ma" + stamp, B = "mb" + stamp;
async function hdrs(method, path, team, body) {
  const ts = String(Math.floor(Date.now() / 1000));
  const nonce = b64(crypto.getRandomValues(new Uint8Array(16))).replace(/[+/=]/g, "");
  const canonical = `${ts}\n${nonce}\n${method}\n${path}\n${await shaHex(body)}`;
  const key = await crypto.subtle.importKey("raw", new Uint8Array(await sha256(token)), { name: "HMAC", hash: "SHA-256" }, false, ["sign"]);
  const sig = new Uint8Array(await crypto.subtle.sign("HMAC", key, enc.encode(canonical)));
  return { "content-type": "application/json", "x-gf-ts": ts, "x-gf-nonce": nonce, "x-gf-auth": b64(sig), "x-gf-user": userId, "x-gf-team": team };
}
async function req(method, path, team, obj, auth = true) {
  const body = obj === undefined ? "" : JSON.stringify(obj);
  const h = auth ? await hdrs(method, path, team, body) : { "content-type": "application/json" };
  const r = await fetch(BASE + path, { method, headers: h, body: method === "GET" ? undefined : body });
  const text = await r.text(); let parsed; try { parsed = JSON.parse(text); } catch { parsed = text; }
  return { status: r.status, body: parsed };
}
function ok(c, m) { if (!c) throw new Error("FAIL: " + m); console.log("ok -", m); }

let r = await req("POST", "/v1/register", A, { userId, teamId: A, name: "同一个人", role: "ADMIN", encPub: spki, sigPub: spki, token, recoveryHash: "h" }, false);
ok(r.status === 200, "register team A");
r = await req("POST", "/v1/register", B, { userId, teamId: B, name: "同一个人", role: "WORKER", encPub: spki, sigPub: spki, token, recoveryHash: "h" }, false);
ok(r.status === 200, "same user joins team B");
r = await req("GET", `/v1/team/${A}/catalog`, A);
ok(r.status === 200, "catalog A as member");
r = await req("GET", `/v1/team/${B}/catalog`, A);
ok(r.status === 200, "same user can read both catalogs");
r = await req("POST", "/v1/tasks", A, { taskId: "t" + stamp, ciphertext: "x", requiredPeople: 1 });
ok(r.status === 200, "create task in A");
r = await req("GET", "/v1/tasks", A);
ok(r.status === 200 && r.body.tasks.length === 1, "A task visible");
r = await req("GET", "/v1/tasks", B);
ok(r.status === 200 && r.body.tasks.length === 0, "B task board isolated");
console.log("\nMULTI-TEAM CHECKS PASSED");
