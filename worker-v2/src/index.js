// TelefonAjan v2 aktarici Worker (TelefonAjan Lisansi - sadece Claude)
// Tunel yok: telefondaki uygulama /ws/<TOKEN> adresine WebSocket ile kendisi baglanir,
// Claude istekleri /mcp/<TOKEN> adresine gelir ve ayni Durable Object uzerinden telefona aktarilir.
// Ortam: TELEFON = Durable Object baglamasi, HASH = token'in SHA-256 hex degeri,
//        CLAUDE_ONLY = "1" ise /mcp sadece Anthropic'in giden IP adreslerinden kabul edilir.
// Anthropic giden IP'leri: https://platform.claude.com/docs/en/api/ip-addresses
const CLAUDE_NETS = [["160.79.104.0", 21], ["153.61.208.0", 20]];
const ip4 = a => a.split(".").reduce((n, o) => (n << 8) + Number(o), 0) >>> 0;
const fromClaude = ip => /^\d+\.\d+\.\d+\.\d+$/.test(ip || "") &&
  CLAUDE_NETS.some(([net, bits]) => (ip4(ip) >>> (32 - bits)) === (ip4(net) >>> (32 - bits)));
const TIMEOUT_MS = 60000;

async function sha(s) {
  const b = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(s));
  return [...new Uint8Array(b)].map(x => x.toString(16).padStart(2, "0")).join("");
}
const json = (o, status = 200) =>
  new Response(JSON.stringify(o), { status, headers: { "content-type": "application/json" } });

export default {
  async fetch(req, env) {
    const u = new URL(req.url);
    const m = u.pathname.match(/^\/(mcp|ws)\/([A-Za-z0-9_-]{20,})\/?$/);
    if (!m || (await sha(m[2])) !== env.HASH) return new Response("not found", { status: 404 });
    const stub = env.TELEFON.get(env.TELEFON.idFromName("tek"));

    if (m[1] === "ws") return stub.fetch("https://do/ws", req);

    if (env.CLAUDE_ONLY === "1" && !fromClaude(req.headers.get("CF-Connecting-IP")))
      return new Response("sadece Claude", { status: 403 });
    if (req.method === "GET" || req.method === "HEAD") return new Response(null, { status: 405 });
    if (req.method === "DELETE") return new Response(null, { status: 200 });
    if (req.method !== "POST") return new Response(null, { status: 405 });
    if (u.searchParams.get("durum") === "1") return stub.fetch("https://do/durum");
    return stub.fetch("https://do/rpc", { method: "POST", body: await req.text() });
  },
};

export class Telefon {
  constructor(state, env) {
    this.state = state;
    this.env = env;
    this.bekleyen = new Map();
    this.sayac = 0;
  }

  async fetch(req) {
    const path = new URL(req.url).pathname;
    if (path === "/ws") {
      if (req.headers.get("Upgrade") !== "websocket") return new Response("websocket bekleniyor", { status: 426 });
      for (const eski of this.state.getWebSockets()) {
        try { eski.close(1000, "yeni baglanti"); } catch (e) {}
      }
      const [istemci, sunucu] = Object.values(new WebSocketPair());
      this.state.acceptWebSocket(sunucu);
      return new Response(null, { status: 101, webSocket: istemci });
    }
    if (path === "/durum") return json({ bagli: this.state.getWebSockets().length > 0 });
    if (path !== "/rpc") return new Response("not found", { status: 404 });

    const body = await req.text();
    let msg;
    try { msg = JSON.parse(body); } catch (e) { return new Response("bozuk json", { status: 400 }); }
    const ws = this.state.getWebSockets()[0];
    const idler = (Array.isArray(msg) ? msg : [msg]).filter(x => x && x.id !== undefined && x.id !== null);
    if (!ws) {
      if (!idler.length) return new Response(null, { status: 202 });
      const hata = id => ({ jsonrpc: "2.0", id, error: { code: -32000, message: "Telefon bagli degil (TelefonAjan uygulamasi kapali ya da internet yok)." } });
      return json(Array.isArray(msg) ? idler.map(x => hata(x.id)) : hata(msg.id));
    }
    const k = `${Date.now().toString(36)}-${++this.sayac}`;
    if (!idler.length) {
      try { ws.send(JSON.stringify({ k, m: msg, cevapsiz: true })); } catch (e) {}
      return new Response(null, { status: 202 });
    }
    const cevap = await new Promise(resolve => {
      const t = setTimeout(() => { this.bekleyen.delete(k); resolve(null); }, TIMEOUT_MS);
      this.bekleyen.set(k, r => { clearTimeout(t); resolve(r); });
      try { ws.send(JSON.stringify({ k, m: msg })); } catch (e) { clearTimeout(t); this.bekleyen.delete(k); resolve(null); }
    });
    if (cevap === null) {
      const hata = id => ({ jsonrpc: "2.0", id, error: { code: -32001, message: "Telefon zamaninda cevap vermedi." } });
      return json(Array.isArray(msg) ? idler.map(x => hata(x.id)) : hata(msg.id));
    }
    return json(cevap);
  }

  webSocketMessage(ws, data) {
    if (typeof data !== "string" || data === "ping") return;
    let o;
    try { o = JSON.parse(data); } catch (e) { return; }
    const f = o && this.bekleyen.get(o.k);
    if (f) { this.bekleyen.delete(o.k); f(o.r); }
  }

  webSocketClose(ws, code, reason) {
    try { ws.close(code, reason); } catch (e) {}
  }

  webSocketError(ws) {
    try { ws.close(1011, "hata"); } catch (e) {}
  }
}
