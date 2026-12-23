import assert from "node:assert/strict";
import { Mailbox, Registry } from "./src/index.ts";

const rows = new Map();
const storage = {
  get: k => rows.get(k),
  put: (k,v) => rows.set(k,v),
  delete: keys => [keys].flat().forEach(k => rows.delete(k)),
  list: ({prefix, limit}) => new Map([...rows].filter(([k]) => k.startsWith(prefix)).sort().slice(0,limit)),
  transaction: fn => fn(storage)
};
const state = {storage, getWebSockets: () => []};
const box = new Mailbox(state);
async function call(path, body, team="a") {
  const res = await box.fetch(new Request("https://local/"+path, {
    method: body ? "POST" : "GET", headers: {"x-gf-team":team},
    body: body ? JSON.stringify({...body, teamId:team}) : undefined
  }));
  assert.ok(res.ok);
  return res.json();
}
function mail(id, teamId="a") {
  return {messageId:String(id), at:Date.now()-9*86400000, envelope:{header:{teamId}}};
}
rows.set("m:old",mail("legacy"));
for (let i=0;i<205;i++) await call("put", mail(i));
await call("put", mail(5));
await call("put", mail(5,"b"));
const seen = new Set();
for (let page=0;page<4;page++) {
  const ids = (await call("list")).messages.map(m=>m.messageId);
  ids.forEach(id=>{assert.ok(!seen.has(id));seen.add(id)});
  await call("ack",{ids});
}
assert.equal(seen.size,206);
assert.equal((await call("list",null,"b")).messages.length,1);
await call("ack",{ids:[],rejected:["5"]},"b");
assert.equal((await call("list",null,"b")).messages.length,0);
assert.ok(rows.has("quarantine:b:5"));

const registry = new Registry(state);
async function backup(team, blob) {
  const url = "https://local/backup/user" + (team ? "?team=" + team : "");
  const res = await registry.fetch(new Request(url, blob ? {method:"PUT",body:JSON.stringify({blob})} : {}));
  return res.json();
}
rows.set("backup:user",{blob:"legacy"});
assert.equal((await backup()).blob,"legacy");
const big = "x".repeat(190001);
await backup("A",big);
await backup("B","second");
assert.equal((await backup()).blob,"second");
assert.equal((await backup("A")).blob,big);
await backup("A","small");
assert.equal((await backup("B")).blob,"second");
assert.equal((await backup()).blob,"small");
assert.equal((await backup("missing")).ok,false);
