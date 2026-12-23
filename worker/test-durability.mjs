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
