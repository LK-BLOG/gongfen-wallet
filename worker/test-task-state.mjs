// Node 22.6+ with --experimental-strip-types. No network or live account.
import assert from "node:assert/strict";
import { TaskBoard } from "./src/index.ts";

const rows = new Map();
const board = new TaskBoard({
  blockConcurrencyWhile: fn => fn(),
  storage: {
    get: key => structuredClone(rows.get(key)),
    put: (key, value) => rows.set(key, structuredClone(value)),
    list: () => new Map(rows),
  },
});
async function call(path, fields = {}, expected = 200) {
  const body = { taskId: "pair", publisherId: "owner", userId: "one",
    ciphertext: "test", requiredPeople: 2, ...fields };
  const res = await board.fetch(new Request("https://test.invalid/" + path,
    path === "list" ? {} : { method: "POST", body: JSON.stringify(body) }));
  assert.equal(res.status, expected, path);
  return res.json();
}
await call("create");
for (const userId of ["one", "two"]) {
  await call("claim", { userId });
  await call("claim", { userId });
  await call("complete", { userId });
  const { task } = await call("settle", { claimantId: userId, settlementId: userId,
    settlementMinutes: 1, settlementMilli: 1000 });
  assert.equal(task.status, userId === "one" ? "OPEN" : "COMPLETED");
  assert.equal(task.claims.length, userId === "one" ? 1 : 2);
}
await call("claim", { userId: "three" }, 409);
await call("create", { taskId: "old", requiredPeople: 1 });
await call("claim", { taskId: "old" });
await call("claim", { taskId: "old" });
for (let i = 0; i < 501; i++) {
  rows.set("task:history" + i, { status: "COMPLETED", createdAt: Date.now() + 1000 });
}
const { tasks } = await call("list");
assert.ok(tasks.some(t => t.taskId === "old" && t.claims.length === 1));
