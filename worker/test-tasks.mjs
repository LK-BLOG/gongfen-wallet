import { webcrypto as crypto } from "node:crypto";

const BASE = process.env.BASE || "http://127.0.0.1:8788";
const enc = new TextEncoder();
const b64 = (buf) => Buffer.from(buf).toString("base64");
const sha256 = (data) => crypto.subtle.digest("SHA-256", typeof data === "string" ? enc.encode(data) : data);
const sha256Hex = async (data) => [...new Uint8Array(await sha256(data))].map((b) => b.toString(16).padStart(2, "0")).join("");

async function makeUser(teamId, role, name) {
  const pair = await crypto.subtle.generateKey({ name: "ECDSA", namedCurve: "P-256" }, true, ["sign", "verify"]);
  const spki = await crypto.subtle.exportKey("spki", pair.publicKey);
  const userId = "GF-" + (await sha256Hex(spki)).slice(0, 16);
  const token = b64(crypto.getRandomValues(new Uint8Array(32)));
  return { pair, spki: b64(spki), userId, token, teamId, role, name };
}
async function headers(user, method, path, body) {
  const ts = String(Math.floor(Date.now() / 1000));
  const nonce = b64(crypto.getRandomValues(new Uint8Array(16))).replace(/[+/=]/g, "");
  const canonical = `${ts}\n${nonce}\n${method.toUpperCase()}\n${path}\n${await sha256Hex(body)}`;
  const key = await crypto.subtle.importKey("raw", new Uint8Array(await sha256(user.token)), { name: "HMAC", hash: "SHA-256" }, false, ["sign"]);
  const sig = new Uint8Array(await crypto.subtle.sign("HMAC", key, enc.encode(canonical)));
  return { "content-type": "application/json", "x-gf-ts": ts, "x-gf-nonce": nonce, "x-gf-auth": b64(sig), "x-gf-user": user.userId };
}
async function req(user, method, path, obj) {
  const body = obj === undefined ? "" : JSON.stringify(obj);
  const h = user ? await headers(user, method, path, body) : { "content-type": "application/json" };
  const res = await fetch(BASE + path, { method, headers: h, body: method === "GET" ? undefined : body });
  const text = await res.text();
  let parsed;
  try { parsed = JSON.parse(text); } catch { parsed = text; }
  return { status: res.status, body: parsed };
}
function assert(cond, msg) {
  if (!cond) throw new Error("FAIL: " + msg);
  console.log("ok -", msg);
}

const stamp = Date.now().toString().slice(-5);
const teamId = "taskteam" + stamp;
const code = "T" + stamp;
const name = "积分" + stamp;
const admin = await makeUser(teamId, "ADMIN", "发布者");
const w1 = await makeUser(teamId, "WORKER", "工人一");
const w2 = await makeUser(teamId, "WORKER", "工人二");
const w3 = await makeUser(teamId, "WORKER", "工人三");
const otherTeam = "other" + stamp;
const other = await makeUser(otherTeam, "ADMIN", "别组");
for (const u of [admin, w1, w2, w3, other]) {
  const r = await req(null, "POST", "/v1/register", {
    userId: u.userId, teamId: u.teamId, name: u.name, role: u.role,
    encPub: u.spki, sigPub: u.spki, token: u.token, recoveryHash: "hash-" + u.userId,
    profile: "{}",
  });
  assert(r.status === 200, "register " + u.name);
}

const invite = JSON.stringify({ teamId, pointsCode: code, pointsName: name });
let r = await req(admin, "PUT", `/v1/team/${teamId}/points`, { name, code, invite });
assert(r.status === 200, "publish unique points");
r = await req(other, "PUT", `/v1/team/${otherTeam}/points`, { name, code, invite: JSON.stringify({ teamId: otherTeam, pointsCode: code, pointsName: name }) });
assert(r.status === 409, "duplicate code rejected");
r = await req(other, "PUT", `/v1/team/${otherTeam}/points`, { name, code: "X" + stamp, invite: JSON.stringify({ teamId: otherTeam, pointsCode: "X" + stamp, pointsName: name }) });
assert(r.status === 200, "same points name allowed in another community");
r = await fetch(BASE + `/v1/join/${code}`);
assert(r.status === 200 && (await r.json()).invite === invite, "join by points code");

const taskId = "task-" + stamp;
r = await req(admin, "POST", "/v1/tasks", { taskId, ciphertext: "opaque-task-" + stamp, requiredPeople: 2 });
assert(r.status === 200 && r.body.task.status === "OPEN", "create task");
r = await req(w1, "POST", `/v1/tasks/${taskId}/claim`, {});
assert(r.status === 200, "claim 1");
r = await req(w2, "POST", `/v1/tasks/${taskId}/claim`, {});
assert(r.status === 200 && r.body.task.status === "FULL", "claim 2 fills task");
r = await req(w3, "POST", `/v1/tasks/${taskId}/claim`, {});
assert(r.status === 409, "third claim rejected");
r = await req(w1, "POST", `/v1/tasks/${taskId}/complete`, {});
assert(r.status === 200, "complete claim");
r = await req(w2, "POST", `/v1/tasks/${taskId}/complete`, {});
assert(r.status === 200, "complete claim 2");
r = await req(w1, "POST", `/v1/tasks/${taskId}/settle`, { claimantId: w2.userId, settlementId: "bad", settlementMilli: 100, settlementMinutes: 1 });
assert(r.status === 403, "non-publisher cannot settle");
r = await req(admin, "POST", `/v1/tasks/${taskId}/settle`, { claimantId: w1.userId, settlementId: "s1", settlementMilli: 1000, settlementMinutes: 30 });
assert(r.status === 200, "settle claim 1");
r = await req(admin, "POST", `/v1/tasks/${taskId}/settle`, { claimantId: w2.userId, settlementId: "s2", settlementMilli: 1000, settlementMinutes: 30 });
assert(r.status === 200 && r.body.task.status === "COMPLETED", "settle all -> completed");
r = await req(w1, "GET", "/v1/tasks");
assert(r.status === 200 && r.body.tasks[0].claims.length === 2, "list task claims");
console.log("\nTASK BOARD CHECKS PASSED");
