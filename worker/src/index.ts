/**
 * 公分钱包中继 Worker。
 * 只存密文、公钥、路由元数据；业务内容一律客户端 E2E。
 */
export interface Env {
  MAILBOX: DurableObjectNamespace;
  REGISTRY: DurableObjectNamespace;
  TASKBOARD: DurableObjectNamespace;
}

const enc = new TextEncoder();
const JSON_HEADERS = {
  "content-type": "application/json; charset=utf-8",
  "access-control-allow-origin": "*",
  "access-control-allow-headers": "content-type,x-gf-ts,x-gf-nonce,x-gf-auth",
  "access-control-allow-methods": "GET,POST,PUT,OPTIONS",
};

function json(data: unknown, status = 200): Response {
  return new Response(JSON.stringify(data), { status, headers: JSON_HEADERS });
}

function text(body: string, status = 200): Response {
  return new Response(body, { status, headers: { "content-type": "text/plain; charset=utf-8" } });
}

async function sha256Bytes(data: ArrayBuffer | Uint8Array): Promise<Uint8Array> {
  const buf = data instanceof Uint8Array ? data : new Uint8Array(data);
  return new Uint8Array(await crypto.subtle.digest("SHA-256", buf));
}

async function sha256Hex(data: ArrayBuffer | Uint8Array | string): Promise<string> {
  const bytes = typeof data === "string" ? enc.encode(data) : data;
  const digest = await sha256Bytes(bytes as any);
  return [...digest].map((b) => b.toString(16).padStart(2, "0")).join("");
}

function b64ToBytes(value: string): Uint8Array {
  const bin = atob(value);
  const out = new Uint8Array(bin.length);
  for (let i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i);
  return out;
}

function bytesToB64(bytes: Uint8Array): string {
  let bin = "";
  for (const b of bytes) bin += String.fromCharCode(b);
  return btoa(bin);
}

function hexToBytes(hex: string): Uint8Array {
  const out = new Uint8Array(hex.length / 2);
  for (let i = 0; i < out.length; i++) out[i] = parseInt(hex.slice(i * 2, i * 2 + 2), 16);
  return out;
}

function safeEqual(a: string, b: string): boolean {
  if (a.length !== b.length) return false;
  let diff = 0;
  for (let i = 0; i < a.length; i++) diff |= a.charCodeAt(i) ^ b.charCodeAt(i);
  return diff === 0;
}

function registry(env: Env): DurableObjectStub {
  return env.REGISTRY.get(env.REGISTRY.idFromName("gongfen-registry"));
}

function mailbox(env: Env, userId: string): DurableObjectStub {
  return env.MAILBOX.get(env.MAILBOX.idFromName(userId));
}

function taskBoard(env: Env, teamId: string): DurableObjectStub {
  return env.TASKBOARD.get(env.TASKBOARD.idFromName(teamId));
}

async function registryJson(env: Env, path: string, body?: unknown, method = "GET"): Promise<Response> {
  return registry(env).fetch(`https://registry${path}`, {
    method,
    headers: { "content-type": "application/json" },
    body: body === undefined ? undefined : JSON.stringify(body),
  });
}

interface UserRecord {
  userId: string;
  teamId: string;
  role: string;
  name: string;
  encPub: string;
  sigPub: string;
  tokenHash: string;
  recoveryHash: string;
  profile?: string;
  createdAt: number;
  teams?: Record<string, { role: string; joinedAt: number }>;
}

function teamsOf(user: UserRecord): Record<string, { role: string; joinedAt: number }> {
  if (user.teams && Object.keys(user.teams).length > 0) return user.teams;
  return user.teamId ? { [user.teamId]: { role: user.role, joinedAt: user.createdAt || Date.now() } } : {};
}

function roleInTeam(user: UserRecord, teamId: string): string | null {
  return teamsOf(user)[teamId]?.role ?? null;
}

async function getUser(env: Env, userId: string): Promise<UserRecord | null> {
  const res = await registryJson(env, `/user/${encodeURIComponent(userId)}`);
  if (!res.ok) return null;
  return (await res.json()) as UserRecord;
}

async function verifyAuth(req: Request, env: Env, path: string, rawBody: string): Promise<UserRecord | null> {
  const ts = req.headers.get("x-gf-ts") ?? "";
  const nonce = req.headers.get("x-gf-nonce") ?? "";
  const auth = req.headers.get("x-gf-auth") ?? "";
  if (!ts || !nonce || !auth) return null;
  const now = Math.floor(Date.now() / 1000);
  if (Math.abs(now - Number(ts)) > 300) return null;

  // 认证身份来自路径里的邮箱或备份/团队，统一用 X-GF-User 太容易伪造；
  // 这里从 HMAC 无法反推用户，改为客户端在 X-GF-User 带 userId，再校验 HMAC。
  const userId = req.headers.get("x-gf-user") ?? "";
  if (!userId) return null;
  const user = await getUser(env, userId);
  if (!user) return null;
  const bodyHash = await sha256Hex(rawBody);
  const canonical = `${ts}\n${nonce}\n${req.method.toUpperCase()}\n${path}\n${bodyHash}`;
  const key = hexToBytes(user.tokenHash);
  const cryptoKey = await crypto.subtle.importKey("raw", key, { name: "HMAC", hash: "SHA-256" }, false, ["sign"]);
  const sig = new Uint8Array(await crypto.subtle.sign("HMAC", cryptoKey, enc.encode(canonical)));
  if (!safeEqual(auth, bytesToB64(sig))) return null;

  const nonceRes = await registryJson(env, "/nonce", { userId, nonce }, "POST");
  if (!nonceRes.ok) return null;
  return user;
}

async function handleRegister(req: Request, env: Env, rawBody: string): Promise<Response> {
  const body = JSON.parse(rawBody || "{}") as any;
  const { userId, teamId, name, role, encPub, sigPub, token, recoveryHash, profile } = body ?? {};
  if (!userId || !teamId || !encPub || !sigPub || !token || !recoveryHash) {
    return json({ ok: false, error: "字段不全" }, 400);
  }
  if (role !== "ADMIN" && role !== "WORKER") return json({ ok: false, error: "角色非法" }, 400);
  const pubBytes = b64ToBytes(encPub);
  const expected = "GF-" + (await sha256Hex(pubBytes)).slice(0, 16);
  if (userId !== expected) return json({ ok: false, error: "userId 与公钥不匹配" }, 400);

  if (typeof profile === "string" && profile.length > 20000) {
    return json({ ok: false, error: "profile 太大" }, 413);
  }
  const tokenHash = await sha256Hex(token);
  const existing = await getUser(env, userId);
  if (existing) {
    const auth = await verifyAuth(req, env, new URL(req.url).pathname, JSON.stringify(body));
    // 注册接口本身没有 X-GF-User 时允许用旧 token 做一次恢复注册。
    const tokenOk = safeEqual(existing.tokenHash, tokenHash);
    if (!auth && !tokenOk) return json({ ok: false, error: "该账号已存在且凭证不匹配" }, 409);
    const updated: UserRecord = {
      ...existing,
      name: name || existing.name,
      teamId,
      role,
      encPub,
      sigPub,
      tokenHash,
      recoveryHash,
      teams: {
        ...teamsOf(existing),
        [teamId]: { role, joinedAt: Date.now() },
      },
      profile: typeof profile === "string" && profile ? profile : existing.profile,
    };
    await registryJson(env, `/user/${encodeURIComponent(updated.userId)}`, updated, "POST");
    return json({ ok: true, restored: true });
  }

  const record: UserRecord = {
    userId,
    teamId,
    name: name || "成员",
    role,
    encPub,
    sigPub,
    tokenHash,
    recoveryHash,
    profile: typeof profile === "string" ? profile : undefined,
    createdAt: Date.now(),
    teams: { [teamId]: { role, joinedAt: Date.now() } },
  };
  const res = await registryJson(env, `/user/${encodeURIComponent(record.userId)}`, record, "POST");
  if (!res.ok) return json({ ok: false, error: "注册失败" }, 500);
  const team = await registryJson(env, `/team/${encodeURIComponent(teamId)}/admin`, {
    userId,
    role,
    name,
  }, "POST");
  if (!team.ok) return json({ ok: false, error: "团队登记失败" }, 500);
  return json({ ok: true });
}

async function handleMail(req: Request, env: Env, user: UserRecord, rawBody: string): Promise<Response> {
  if (req.method === "POST") {
    const body = JSON.parse(rawBody || "{}");
    const to = String(body.to ?? "");
    const envelope = body.envelope;
    if (!to || !envelope?.header?.id) return json({ ok: false, error: "信封非法" }, 400);
    const teamId = envelope.header.teamId;
    if (!roleInTeam(user, teamId)) return json({ ok: false, error: "发件人不属于该社区" }, 403);
    const target = await getUser(env, to);
    if (!target) return json({ ok: false, error: "收件人未注册" }, 404);
    if (envelope.header.from !== user.userId) return json({ ok: false, error: "发件人不匹配" }, 403);
    if (!roleInTeam(target, teamId)) {
      return json({ ok: false, error: "跨团队投递被拒绝" }, 403);
    }
    const payload = JSON.stringify({ messageId: envelope.header.id, envelope, at: Date.now() });
    if (payload.length > 65536) return json({ ok: false, error: "信封太大" }, 413);
    const res = await mailbox(env, to).fetch("https://mailbox/put", {
      method: "POST",
      headers: { "content-type": "application/json" },
      body: JSON.stringify({ messageId: envelope.header.id, envelope, at: Date.now() }),
    });
    return res.ok ? json({ ok: true }) : json({ ok: false, error: "投递失败" }, 500);
  }

  if (req.method === "GET") {
    const teamId = req.headers.get("x-gf-team") || user.teamId;
    if (!teamId || !roleInTeam(user, teamId)) return json({ ok: false, error: "不属于该社区" }, 403);
    const res = await mailbox(env, user.userId).fetch("https://mailbox/list", {
      headers: { "x-gf-team": teamId },
    });
    return new Response(await res.text(), { status: res.status, headers: JSON_HEADERS });
  }

  return json({ ok: false, error: "方法不支持" }, 405);
}

async function handleAck(req: Request, env: Env, user: UserRecord, rawBody: string): Promise<Response> {
  const body = JSON.parse(rawBody || "{}");
  const rejected = Array.isArray(body.rejected) ? body.rejected.map(String).slice(0, 100) : [];
  const ids = Array.isArray(body.ids) ? body.ids.map(String).slice(0, 100) : [];
  const teamId = req.headers.get("x-gf-team") || user.teamId;
  if (!teamId || !roleInTeam(user, teamId)) return json({ ok: false, error: "不属于该社区" }, 403);
  const res = await mailbox(env, user.userId).fetch("https://mailbox/ack", {
    method: "POST",
    headers: { "content-type": "application/json" },
    body: JSON.stringify({ ids, teamId, rejected }),
  });
  return new Response(await res.text(), { status: res.status, headers: JSON_HEADERS });
}

async function handleTeamCatalog(req: Request, env: Env, user: UserRecord, teamId: string, rawBody: string): Promise<Response> {
  if (!roleInTeam(user, teamId)) return json({ ok: false, error: "不是本团队成员" }, 403);
  if (req.method === "GET") {
    const res = await registryJson(env, `/team/${encodeURIComponent(teamId)}/catalog`);
    return new Response(await res.text(), { status: res.status, headers: JSON_HEADERS });
  }
  if (req.method === "PUT") {
    if (roleInTeam(user, teamId) !== "ADMIN") return json({ ok: false, error: "只有管理员能改目录" }, 403);
    const body = JSON.parse(rawBody || "{}");
    if (typeof body.ciphertext !== "string" || body.ciphertext.length > 1_200_000) {
      return json({ ok: false, error: "目录非法" }, 400);
    }
    const res = await registryJson(env, `/team/${encodeURIComponent(teamId)}/catalog`, body, "PUT");
    return new Response(await res.text(), { status: res.status, headers: JSON_HEADERS });
  }
  return json({ ok: false, error: "方法不支持" }, 405);
}

async function handleBackup(req: Request, env: Env, user: UserRecord | null, userId: string, rawBody: string): Promise<Response> {
  if (req.method === "GET") {
    const team = new URL(req.url).searchParams.get("team");
    const suffix = team ? "?team=" + encodeURIComponent(team) : "";
    const res = await registryJson(env, `/backup/${encodeURIComponent(userId)}${suffix}`);
    return new Response(await res.text(), { status: res.status, headers: JSON_HEADERS });
  }
  if (req.method === "PUT" && user && user.userId === userId) {
    const body = JSON.parse(rawBody || "{}");
    if (typeof body.blob !== "string" || body.blob.length > 900000) {
      return json({ ok: false, error: "备份太大" }, 413);
    }
    const team = req.headers.get("x-gf-team") || user.teamId;
    if (!team || !roleInTeam(user, team)) return json({ ok:false, error:"社区不匹配" }, 403);
    const res = await registryJson(env, `/backup/${encodeURIComponent(userId)}?team=${encodeURIComponent(team)}`, body, "PUT");
    return new Response(await res.text(), { status: res.status, headers: JSON_HEADERS });
  }
  return json({ ok: false, error: "未授权" }, 401);
}

async function handleJoin(req: Request, env: Env, user: UserRecord | null, code: string, rawBody: string): Promise<Response> {
  if (req.method === "GET") {
    const res = await registryJson(env, `/join/${encodeURIComponent(code)}`);
    return new Response(await res.text(), { status: res.status, headers: JSON_HEADERS });
  }
  if (req.method === "PUT" && user && user.role === "ADMIN") {
    const body = JSON.parse(rawBody || "{}");
    if (typeof body.invite !== "string" || body.invite.length > 1_200_000) {
      return json({ ok: false, error: "邀请包非法" }, 400);
    }
    const res = await registryJson(env, `/join/${encodeURIComponent(code)}`, body, "PUT");
    return new Response(await res.text(), { status: res.status, headers: JSON_HEADERS });
  }
  return json({ ok: false, error: "未授权" }, 401);
}

async function handleProfile(env: Env, userId: string): Promise<Response> {
  const user = await getUser(env, userId);
  if (!user) return json({ ok: false, error: "不存在" }, 404);
  if (user.profile) {
    return new Response(user.profile, { headers: JSON_HEADERS });
  }
  return json({ ok: false, error: "资料还没同步，让对方打开一次 App" }, 404);
}

async function handlePoints(req: Request, env: Env, user: UserRecord, teamId: string, rawBody: string): Promise<Response> {
  if (req.method !== "PUT") return json({ ok: false, error: "方法不支持" }, 405);
  if (roleInTeam(user, teamId) !== "ADMIN") return json({ ok: false, error: "只有本团队管理员能改积分设置" }, 403);
  const body = JSON.parse(rawBody || "{}") as any;
  const name = String(body.name ?? "").trim();
  const code = String(body.code ?? "").trim().toUpperCase();
  const invite = String(body.invite ?? "");
  if (name.length < 2 || name.length > 20) return json({ ok: false, error: "积分名称要 2~20 个字" }, 400);
  if (!/^[A-Z0-9]{4,8}$/.test(code)) return json({ ok: false, error: "积分编号要 4~8 位字母或数字" }, 400);
  if (!invite || invite.length > 1_200_000) return json({ ok: false, error: "邀请包非法" }, 400);
  try {
    const parsed = JSON.parse(invite);
    if (parsed.teamId !== teamId || String(parsed.pointsCode ?? "").toUpperCase() !== code) {
      return json({ ok: false, error: "邀请包与团队/编号不匹配" }, 400);
    }
  } catch {
    return json({ ok: false, error: "邀请包不是 JSON" }, 400);
  }
  const res = await registryJson(env, `/team/${encodeURIComponent(teamId)}/points`, { name, code, invite }, "PUT");
  return new Response(await res.text(), { status: res.status, headers: JSON_HEADERS });
}

async function handleTasks(req: Request, env: Env, user: UserRecord, teamId: string, taskPath: string, rawBody: string): Promise<Response> {
  if (!roleInTeam(user, teamId)) return json({ ok: false, error: "不是本社区成员" }, 403);
  const board = taskBoard(env, teamId);
  const body = rawBody ? JSON.parse(rawBody) : {};
  if (req.method === "GET" && taskPath === "") {
    const res = await board.fetch("https://taskboard/list");
    return new Response(await res.text(), { status: res.status, headers: JSON_HEADERS });
  }
  if (req.method === "POST" && taskPath === "") {
    if (!body.taskId || !body.ciphertext || !Number.isInteger(body.requiredPeople)) {
      return json({ ok: false, error: "任务字段不全" }, 400);
    }
    if (body.requiredPeople < 1 || body.requiredPeople > 50) return json({ ok: false, error: "人数要是 1~50" }, 400);
    if (String(body.ciphertext).length > 60000) return json({ ok: false, error: "任务太大" }, 413);
    const res = await board.fetch("https://taskboard/create", {
      method: "POST",
      headers: { "content-type": "application/json" },
      body: JSON.stringify({ ...body, publisherId: user.userId }),
    });
    return new Response(await res.text(), { status: res.status, headers: JSON_HEADERS });
  }
  const match = taskPath.match(/^\/([^/]+)\/(claim|release|complete|settle|cancel)$/);
  if (req.method === "POST" && match) {
    const taskId = decodeURIComponent(match[1]);
    const action = match[2];
    const payload = { ...body, taskId, userId: user.userId, publisherId: user.userId };
    const res = await board.fetch(`https://taskboard/${action}`, {
      method: "POST",
      headers: { "content-type": "application/json" },
      body: JSON.stringify(payload),
    });
    return new Response(await res.text(), { status: res.status, headers: JSON_HEADERS });
  }
  return json({ ok: false, error: "方法不支持" }, 405);
}

async function handleWebSocket(req: Request, env: Env, user: UserRecord): Promise<Response> {
  if (req.headers.get("upgrade")?.toLowerCase() !== "websocket") {
    return json({ ok: false, error: "需要 WebSocket" }, 426);
  }
  const res = await mailbox(env, user.userId).fetch("https://mailbox/ws", {
    headers: { upgrade: "websocket", "x-gf-user": user.userId },
  });
  // DO 已经返回 101 + WebSocket，原样透传。
  return res;
}

export default {
  async fetch(req: Request, env: Env): Promise<Response> {
    const url = new URL(req.url);
    const path = url.pathname;
    if (req.method === "OPTIONS") return new Response(null, { status: 204, headers: JSON_HEADERS });
    if (req.method === "GET" && path === "/health") {
      return json({ ok: true, service: "gongfen-relay", at: Date.now() });
    }

    const rawBody = req.method === "GET" || req.method === "HEAD" ? "" : await req.text();

    try {
      if (req.method === "POST" && path === "/v1/register") return await handleRegister(req, env, rawBody);
      if (path === "/v1/mail") {
        const user = await verifyAuth(req, env, path, rawBody);
        if (!user) return json({ ok: false, error: "认证失败" }, 401);
        return await handleMail(req, env, user, rawBody);
      }
      if (req.method === "POST" && path === "/v1/ack") {
        const user = await verifyAuth(req, env, path, rawBody);
        if (!user) return json({ ok: false, error: "认证失败" }, 401);
        return await handleAck(req, env, user, rawBody);
      }
      if (path === "/v1/ws") {
        const user = await verifyAuth(req, env, path, rawBody);
        if (!user) return json({ ok: false, error: "认证失败" }, 401);
        return await handleWebSocket(req, env, user);
      }
      const pointsMatch = path.match(/^\/v1\/team\/([^/]+)\/points$/);
      if (pointsMatch) {
        const user = await verifyAuth(req, env, path, rawBody);
        if (!user) return json({ ok: false, error: "认证失败" }, 401);
        return await handlePoints(req, env, user, decodeURIComponent(pointsMatch[1]), rawBody);
      }
      if (path === "/v1/tasks" || path.startsWith("/v1/tasks/")) {
        const user = await verifyAuth(req, env, path, rawBody);
        if (!user) return json({ ok: false, error: "认证失败" }, 401);
        const teamId = req.headers.get("x-gf-team") || user.teamId;
        return await handleTasks(req, env, user, teamId, path.slice("/v1/tasks".length), rawBody);
      }
      const teamMatch = path.match(/^\/v1\/team\/([^/]+)\/catalog$/);
      if (teamMatch) {
        const user = await verifyAuth(req, env, path, rawBody);
        if (!user) return json({ ok: false, error: "认证失败" }, 401);
        return await handleTeamCatalog(req, env, user, decodeURIComponent(teamMatch[1]), rawBody);
      }
      const backupMatch = path.match(/^\/v1\/backup\/([^/]+)$/);
      if (backupMatch) {
        const user = req.method === "PUT" ? await verifyAuth(req, env, path, rawBody) : null;
        if (req.method === "PUT" && !user) return json({ ok: false, error: "认证失败" }, 401);
        return await handleBackup(req, env, user, decodeURIComponent(backupMatch[1]), rawBody);
      }
      const joinMatch = path.match(/^\/v1\/join\/([^/]+)$/);
      if (joinMatch) {
        const user = req.method === "PUT" ? await verifyAuth(req, env, path, rawBody) : null;
        if (req.method === "PUT" && !user) return json({ ok: false, error: "认证失败" }, 401);
        return await handleJoin(req, env, user, decodeURIComponent(joinMatch[1]), rawBody);
      }
      const profileMatch = path.match(/^\/v1\/profile\/([^/]+)$/);
      if (profileMatch) return await handleProfile(env, decodeURIComponent(profileMatch[1]));
      return json({ ok: false, error: "not found" }, 404);
    } catch (err) {
      return json({ ok: false, error: String(err) }, 500);
    }
  },
};

export class Registry {
  private state: DurableObjectState;
  constructor(state: DurableObjectState) {
    this.state = state;
  }

  async fetch(req: Request): Promise<Response> {
    const url = new URL(req.url);
    const path = url.pathname;
    try {
      if (path === "/nonce" && req.method === "POST") {
        const { userId, nonce } = (await req.json()) as any;
        if (!userId || !nonce) return json({ ok: false }, 400);
        const key = `nonce:${userId}:${nonce}`;
        const seen = await this.state.storage.get(key);
        if (seen) return json({ ok: false, error: "重放" }, 409);
        await this.state.storage.put(key, Date.now(), { allowConcurrency: false });
        // 顺手清理老 nonce。
        const all = await this.state.storage.list({ prefix: "nonce:", limit: 500 });
        const cutoff = Date.now() - 600_000;
        const stale = [...all.entries()].filter(([, v]) => Number(v) < cutoff).map(([k]) => k);
        if (stale.length) await this.state.storage.delete(stale);
        return json({ ok: true });
      }

      const userMatch = path.match(/^\/user\/(.+)$/);
      if (userMatch) {
        const userId = decodeURIComponent(userMatch[1]);
        if (req.method === "GET") {
          const user = await this.state.storage.get(`user:${userId}`);
          return user ? json(user) : json({ ok: false, error: "not found" }, 404);
        }
        if (req.method === "POST") {
          const body = (await req.json()) as any;
          if (!body?.userId) return json({ ok: false }, 400);
          await this.state.storage.put(`user:${body.userId}`, body);
          return json({ ok: true });
        }
      }

      const teamPointsMatch = path.match(/^\/team\/([^/]+)\/points$/);
      if (teamPointsMatch) {
        const teamId = decodeURIComponent(teamPointsMatch[1]);
        if (req.method === "GET") {
          const points = await this.state.storage.get(`team:${teamId}:points`);
          return points ? json(points) : json({ ok: false, error: "未设置" }, 404);
        }
        if (req.method === "PUT") {
          const body = (await req.json()) as any;
          const code = String(body.code ?? "").toUpperCase();
          const name = String(body.name ?? "").trim();
          const old = (await this.state.storage.get(`team:${teamId}:points`)) as any;
          const codeOwner = (await this.state.storage.get(`pointsCode:${code}`)) as any;
          if (codeOwner && codeOwner.teamId !== teamId) {
            return json({ ok: false, error: "积分编号已被占用" }, 409);
          }
          if (old?.code && old.code !== code) {
            await this.state.storage.delete(`pointsCode:${old.code}`);
            await this.state.storage.delete(`join:${old.code}`);
          }
          const record = { name, code, invite: body.invite, updatedAt: Date.now() };
          await this.state.storage.put(`team:${teamId}:points`, record);
          await this.state.storage.put(`pointsCode:${code}`, { teamId, name });
          await this.state.storage.put(`join:${code}`, { invite: body.invite });
          return json({ ok: true });
        }
      }

      const teamCatalogMatch = path.match(/^\/team\/([^/]+)\/catalog$/);
      if (teamCatalogMatch) {
        const teamId = decodeURIComponent(teamCatalogMatch[1]);
        if (req.method === "GET") {
          const catalog = await this.state.storage.get(`team:${teamId}:catalog`);
          return catalog ? json(catalog) : json({ ciphertext: "", version: 0 });
        }
        if (req.method === "PUT") {
          const body = await req.json();
          await this.state.storage.put(`team:${teamId}:catalog`, body);
          return json({ ok: true });
        }
      }

      const teamAdminMatch = path.match(/^\/team\/([^/]+)\/admin$/);
      if (teamAdminMatch && req.method === "POST") {
        const teamId = decodeURIComponent(teamAdminMatch[1]);
        const body = (await req.json()) as any;
        const key = `team:${teamId}:admin`;
        const existing = await this.state.storage.get(key);
        if (!existing) {
          await this.state.storage.put(key, body);
          return json({ ok: true, admin: body.userId });
        }
        return json({ ok: true, admin: (existing as any).userId });
      }

      const backupMatch = path.match(/^\/backup\/(.+)$/);
      if (backupMatch) {
        const userId = decodeURIComponent(backupMatch[1]);
        if (req.method === "GET") {
          const requested = url.searchParams.get("team");
          const blob = await this.state.storage.transaction(async tx => {
            const team = requested || await tx.get<string>("latest:" + userId);
            if (!team) return tx.get("backup:" + userId);
            const key = "snapshot:" + JSON.stringify([userId, team]);
            const count = await tx.get<number>(key);
            if (!count) return null;
            const parts: string[] = [];
            for (let i = 0; i < count; i++) {
              const part = await tx.get<string>(key + ":" + i);
              if (part === undefined) throw new Error("备份不完整");
              parts.push(part);
            }
            return { blob: parts.join("") };
          });
          return blob ? json(blob) : json({ ok: false, error: "没有备份" }, 404);
        }
        if (req.method === "PUT") {
          const team = url.searchParams.get("team");
          const { blob } = await req.json() as { blob: string };
          if (!team || !blob) return json({ ok: false }, 400);
          const key = "snapshot:" + JSON.stringify([userId, team]);
          const count = Math.ceil(blob.length / 60000);
          await this.state.storage.transaction(async tx => {
            const old = await tx.get<number>(key) || 0;
            for (let i = 0; i < count; i++) await tx.put(key + ":" + i, blob.slice(i*60000, (i+1)*60000));
            for (let i = count; i < old; i++) await tx.delete(key + ":" + i);
            await tx.put(key, count);
            await tx.put("latest:" + userId, team);
          });
          return json({ ok: true });
        }
      }

      const joinMatch = path.match(/^\/join\/([^/]+)$/);
      if (joinMatch) {
        const code = decodeURIComponent(joinMatch[1]).toUpperCase();
        if (req.method === "GET") {
          const invite = await this.state.storage.get(`join:${code}`);
          return invite ? json(invite) : json({ ok: false, error: "邀请码无效" }, 404);
        }
        if (req.method === "PUT") {
          const body = await req.json();
          await this.state.storage.put(`join:${code}`, body);
          return json({ ok: true });
        }
      }

      return json({ ok: false, error: "not found" }, 404);
    } catch (err) {
      return json({ ok: false, error: String(err) }, 500);
    }
  }
}

export class Mailbox {
  private state: DurableObjectState;
  constructor(state: DurableObjectState) {
    this.state = state;
  }

  async fetch(req: Request): Promise<Response> {
    const url = new URL(req.url);
    const path = url.pathname;
    if (path === "/put" && req.method === "POST") {
      const body = (await req.json()) as any;
      const id = String(body.messageId ?? "");
      if (!id) return json({ ok: false }, 400);
      const team = encodeURIComponent(body.envelope.header.teamId);
      const index = "mid:" + team + ":" + id;
      const key = "queue:" + team + ":" + String(Date.now()).padStart(15, "0") + ":" + id;
      await this.state.storage.transaction(async tx => {
        if (await tx.get(index)) return;
        await tx.put(key, body);
        await tx.put(index, key);
      });
      this.broadcast();
      return json({ ok: true });
    }
    if (path === "/list") {
      const team = req.headers.get("x-gf-team");
      if (!team) return json({ ok: false }, 400);
      const prefix = "queue:" + encodeURIComponent(team) + ":";
      const batch = await this.state.storage.list({ prefix, limit: 100 });
      // Include the old, bounded mailbox until its last message is acknowledged.
      const legacy = await this.state.storage.list({ prefix: "m:" });
      const messages: any[] = [...legacy.values(), ...batch.values()].filter((item: any) =>
        !item.quarantined && item.envelope?.header?.teamId === team);
      messages.sort((a, b) => Number(a.at) - Number(b.at));
      return json({ messages: messages.slice(0, 100) });
    }
    if (path === "/ack" && req.method === "POST") {
      const body = (await req.json()) as any;
      const ids: string[] = Array.isArray(body.ids) ? body.ids : [];
      const all = await this.state.storage.list({ prefix: "m:" });
      const team = encodeURIComponent(body.teamId);
      const invalid: string[] = Array.isArray(body.rejected) ? body.rejected : [];
      await this.state.storage.transaction(async tx => {
        for (const id of new Set([...ids, ...invalid])) {
          const index = "mid:" + team + ":" + id;
          const key = await tx.get<string>(index);
          if (!key) continue;
          if (invalid.includes(id)) {
            const item = await tx.get(key);
            if (item) await tx.put("quarantine:" + team + ":" + id, item);
          }
          await tx.delete([index, key]);
        }
      });
      const keys = [...all.entries()].filter(([, v]) => (v as any).envelope?.header?.teamId === body.teamId && ids.includes((v as any).messageId)).map(([k]) => k);
      const rejected: string[] = Array.isArray(body.rejected) ? body.rejected : [];
      for (const [key, value] of all.entries()) {
        const item = value as any;
        if (item.envelope?.header?.teamId === body.teamId && rejected.includes(item.messageId)) {
          await this.state.storage.put(key, { ...item, quarantined: true });
        }
      }
      if (keys.length) await this.state.storage.delete(keys);
      return json({ ok: true });
    }
    if (path === "/ws") {
      if (req.headers.get("upgrade")?.toLowerCase() !== "websocket") {
        return json({ ok: false }, 426);
      }
      const pair = new (globalThis as any).WebSocketPair();
      const [client, server] = Object.values(pair) as any[];
      this.state.acceptWebSocket(server);
      try { server.send(JSON.stringify({ type: "ready" })); } catch { /* ignore */ }
      return new Response(null, { status: 101, webSocket: client } as any);
    }
    return json({ ok: false, error: "not found" }, 404);
  }

  private broadcast() {
    for (const ws of this.state.getWebSockets()) {
      try { ws.send(JSON.stringify({ type: "mail" })); } catch { /* ignore */ }
    }
  }

  async webSocketMessage(ws: WebSocket, message: string | ArrayBuffer) {
    try { ws.send(JSON.stringify({ type: "pong", at: Date.now() })); } catch { /* ignore */ }
  }

  async webSocketClose(ws: WebSocket) {
    try { ws.close(1000, "closed"); } catch { /* ignore */ }
  }
}

/**
 * 每个团队一个任务板。只存任务密文和领取元数据；
 * claim 的「读人数 → 写人」必须串行，避免超领。
 */
export class TaskBoard {
  private state: DurableObjectState;
  constructor(state: DurableObjectState) {
    this.state = state;
  }

  private async getTask(taskId: string): Promise<any | null> {
    return (await this.state.storage.get(`task:${taskId}`)) as any;
  }

  private async putTask(task: any) {
    await this.state.storage.put(`task:${task.taskId}`, task);
  }

  async fetch(req: Request): Promise<Response> {
    const url = new URL(req.url);
    const path = url.pathname;

    if (path === "/list" && req.method === "GET") {
      const all = await this.state.storage.list({ prefix: "task:" });
      const tasks = [...all.values()].sort((a: any, b: any) => Number(b.createdAt) - Number(a.createdAt));
      // Limit history only. Never evict a job that can still be claimed or settled.
      const visible = tasks.filter((value, index) => {
        const task = value as { status: string };
        return index < 500 || task.status === "OPEN" || task.status === "FULL";
      });
      return json({ tasks: visible, serverAt: Date.now() });
    }

    const body = req.method === "POST" ? ((await req.json()) as any) : {};
    const taskId = String(body.taskId ?? "");
    if (!taskId) return json({ ok: false, error: "缺少任务 id" }, 400);

    return await this.state.blockConcurrencyWhile(async () => {
      const task = await this.getTask(taskId);

      if (path === "/create") {
        if (task) return json({ ok: false, error: "任务已存在" }, 409);
        const required = Number(body.requiredPeople ?? 0);
        if (!Number.isInteger(required) || required < 1 || required > 50) {
          return json({ ok: false, error: "人数要是 1~50" }, 400);
        }
        if (!body.publisherId || !body.ciphertext) return json({ ok: false, error: "字段不全" }, 400);
        const now = Date.now();
        const created = {
          taskId,
          ciphertext: String(body.ciphertext),
          requiredPeople: required,
          publisherId: String(body.publisherId),
          status: "OPEN",
          createdAt: now,
          updatedAt: now,
          claims: [],
        };
        await this.putTask(created);
        return json({ ok: true, task: created });
      }

      if (!task) return json({ ok: false, error: "任务不存在" }, 404);

      if (path === "/claim") {
        const userId = String(body.userId ?? "");
        if (!userId) return json({ ok: false, error: "缺少用户" }, 400);
        if (userId === task.publisherId) return json({ ok: false, error: "不能领取自己发布的任务" }, 403);
        const existing = task.claims.find((c: any) => c.userId === userId);
        if (existing) return json({ ok: true, task });
        if (task.status !== "OPEN") return json({ ok: false, error: "任务已满或已结束" }, 409);
        if (task.claims.length >= task.requiredPeople) {
          return json({ ok: false, error: "任务已领满" }, 409);
        }
        task.claims.push({ userId, claimedAt: Math.max(Date.now(), task.updatedAt + 1), completedAt: 0, settledAt: 0, settlementId: "" });
        if (task.claims.length >= task.requiredPeople) task.status = "FULL";
        task.updatedAt = Math.max(Date.now(), task.updatedAt + 1);
        await this.putTask(task);
        return json({ ok: true, task });
      }

      if (path === "/release") {
        const index = task.claims.findIndex((c: any) => c.userId === body.userId);
        if (index < 0) return json({ ok: true, task });
        const claim = task.claims[index];
        if (claim.completedAt || claim.settledAt || task.status === "CANCELLED" ||
            task.status === "COMPLETED" || claim.claimedAt !== body.claimedAt) {
          return json({ ok: false, error: "领取状态已变化，请刷新任务" }, 409);
        }
        task.claims.splice(index, 1);
        task.status = "OPEN";
        task.updatedAt = Math.max(Date.now(), task.updatedAt + 1);
        await this.putTask(task);
        return json({ ok: true, task });
      }

      if (path === "/complete") {
        const claim = task.claims.find((c: any) => c.userId === String(body.userId ?? ""));
        if (!claim) return json({ ok: false, error: "你没领这个任务" }, 403);
        if (!claim.completedAt) claim.completedAt = Date.now();
        task.updatedAt = Math.max(Date.now(), task.updatedAt + 1);
        await this.putTask(task);
        return json({ ok: true, task });
      }

      if (path === "/settle") {
        if (task.publisherId !== String(body.publisherId ?? "")) {
          return json({ ok: false, error: "只有发布者能结算" }, 403);
        }
        const claimantId = String(body.claimantId ?? "");
        const claim = task.claims.find((c: any) => c.userId === claimantId);
        if (!claim) return json({ ok: false, error: "领取者不存在" }, 404);
        if (!claim.completedAt) return json({ ok: false, error: "对方还没完成" }, 409);
        if (claim.settledAt) {
          if (claim.settlementId === String(body.settlementId ?? "") &&
              claim.settlementMilli === Number(body.settlementMilli) &&
              claim.settlementMinutes === Number(body.settlementMinutes)) return json({ ok: true, task });
          return json({ ok: false, error: "已经结算过" }, 409);
        }
        claim.settledAt = Date.now();
        claim.settlementId = String(body.settlementId ?? "");
        claim.settlementMilli = Number(body.settlementMilli ?? 0);
        claim.settlementMinutes = Number(body.settlementMinutes ?? 0);
        task.updatedAt = Math.max(Date.now(), task.updatedAt + 1);
        if (task.claims.length === task.requiredPeople && task.claims.every((c: any) => c.settledAt > 0)) task.status = "COMPLETED";
        await this.putTask(task);
        return json({ ok: true, task });
      }

      if (path === "/cancel") {
        if (task.publisherId !== String(body.publisherId ?? "")) {
          return json({ ok: false, error: "只有发布者能撤回" }, 403);
        }
        if (task.claims.length > 0) return json({ ok: false, error: "已经有人领取，不能撤回" }, 409);
        task.status = "CANCELLED";
        task.updatedAt = Math.max(Date.now(), task.updatedAt + 1);
        await this.putTask(task);
        return json({ ok: true, task });
      }

      return json({ ok: false, error: "not found" }, 404);
    });
  }
}
