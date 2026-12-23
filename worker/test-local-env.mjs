// Run one integration script at a time with node --import ./test-local-env.mjs.
// Keep transport and Durable Object storage in memory, with no live credentials.
import worker, { Registry, Mailbox, TaskBoard } from "./src/index.ts";
function namespace(Type) {
  const objects = new Map();
  return {
    idFromName: name => name,
    get(id) {
      if (!objects.has(id)) {
        const rows = new Map();
        const storage = {
          get: key => structuredClone(rows.get(key)),
          put: (key,val) => rows.set(key,structuredClone(val)),
          delete: keys => [keys].flat().forEach(k=>rows.delete(k)),
          list: ({prefix,limit}) => new Map([...rows].filter(([k])=>k.startsWith(prefix)).sort().slice(0,limit)),
          transaction: fn => fn(storage)
        };
        const object = new Type({storage, blockConcurrencyWhile: fn => fn(), getWebSockets:()=>[]});
        objects.set(id, {fetch:(url,init)=>object.fetch(new Request(url,init))});
      }
      return objects.get(id);
    }
  };
}
const env = {REGISTRY:namespace(Registry), MAILBOX:namespace(Mailbox), TASKBOARD:namespace(TaskBoard)};
globalThis.fetch = (url,init) => worker.fetch(new Request(url,init),env);
