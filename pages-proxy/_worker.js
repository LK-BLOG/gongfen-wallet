/**
 * Pages 入口：把请求原样转给 Cloudflare Worker。
 * 国内直连 *.workers.dev 会被 DNS 污染，*.pages.dev 正常，所以 App 用这个域名。
 * 直接把原始 Request 交给 fetch，body/WebSocket Upgrade 都不会被二次消费。
 */
export default {
  async fetch(request, env) {
    const target = new URL(request.url);
    target.protocol = "https:";
    if (!env.RELAY_HOST) return new Response("Set RELAY_HOST before using this proxy", { status: 503 });
    target.hostname = env.RELAY_HOST;
    target.port = "";
    return fetch(new Request(target.toString(), request));
  },
};
