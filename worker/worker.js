// TelefonAjan aktarici Worker (TelefonAjan Lisansi - sadece Claude)
// Sabit adres: https://<ad>.<alt-alan>.workers.dev/mcp/<TOKEN>
// Telefon gecici tunel adresini KV'ye ("url" anahtari) Cloudflare API ile yazar.
// Ortam: TAJAN = KV baglamasi, HASH = token'in SHA-256 hex degeri,
//        CLAUDE_ONLY = "1" ise sadece Anthropic'in (Claude) giden IP adreslerinden gelen istekler kabul edilir.
// Anthropic giden IP'leri: https://platform.claude.com/docs/en/api/ip-addresses
const CLAUDE_NETS = [["160.79.104.0", 21], ["153.61.208.0", 20]];
const ip4 = a => a.split(".").reduce((n, o) => (n << 8) + Number(o), 0) >>> 0;
const fromClaude = ip => /^\d+\.\d+\.\d+\.\d+$/.test(ip || "") &&
  CLAUDE_NETS.some(([net, bits]) => (ip4(ip) >>> (32 - bits)) === (ip4(net) >>> (32 - bits)));
async function sha(s) {
  const b = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(s));
  return [...new Uint8Array(b)].map(x => x.toString(16).padStart(2, "0")).join("");
}
export default {
  async fetch(req, env) {
    const u = new URL(req.url);
    const m = u.pathname.match(/^\/mcp\/([A-Za-z0-9_-]{20,})\/?$/);
    if (!m || (await sha(m[1])) !== env.HASH) return new Response("not found", { status: 404 });
    if (env.CLAUDE_ONLY === "1" && !fromClaude(req.headers.get("CF-Connecting-IP")))
      return new Response("sadece Claude", { status: 403 });
    const base = await env.TAJAN.get("url", { cacheTtl: 30 });
    if (!base) return new Response("telefon kayitli degil", { status: 503 });
    const h = new Headers(req.headers);
    h.delete("host");
    try {
      return await fetch(base + u.pathname + u.search, {
        method: req.method, headers: h,
        body: ["GET", "HEAD"].includes(req.method) ? undefined : req.body,
      });
    } catch (e) {
      return new Response("telefona ulasilamadi", { status: 502 });
    }
  },
};
