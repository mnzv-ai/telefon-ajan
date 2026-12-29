// TelefonAjan v2 aktarici Worker (TelefonAjan Lisansi - sadece Claude)
// Tunel yok: telefondaki uygulama /ws/<TOKEN> adresine WebSocket ile kendisi baglanir,
// Claude istekleri /mcp/<TOKEN> adresine gelir ve ayni Durable Object uzerinden telefona aktarilir.
//
// Kurulum: Worker'in ana sayfasi (/) ilk acildiginda gizli anahtari (token) uretir, sadece SHA-256
// ozetini saklar ve telefona baglanti + Claude baglayici adresini bir kez gosterir. Sonra kilitlenir.
// Ortam: TELEFON = Durable Object baglamasi,
//        HASH (istege bagli) = token'in SHA-256 hex degeri; verilirse kurulum sayfasi kapanir,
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
function yeniToken() {
  const b = crypto.getRandomValues(new Uint8Array(32));
  return btoa(String.fromCharCode(...b)).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
}
const json = (o, status = 200) =>
  new Response(JSON.stringify(o), { status, headers: { "content-type": "application/json" } });
const html = (body, status = 200) => new Response(body, {
  status,
  headers: {
    "content-type": "text/html; charset=utf-8",
    "cache-control": "no-store",
    "referrer-policy": "no-referrer",
    "x-frame-options": "DENY",
  },
});
const esc = s => String(s).replace(/[&<>"']/g, c => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]));

export default {
  async fetch(req, env) {
    const stub = env.TELEFON.get(env.TELEFON.idFromName("tek"));
    return stub.fetch(req);
  },
};

export class Telefon {
  constructor(state, env) {
    this.state = state;
    this.env = env;
    this.bekleyen = new Map();
    this.sayac = 0;
    this.ozet = undefined;
  }

  async kayitliOzet() {
    if (this.env.HASH) return this.env.HASH;
    if (this.ozet === undefined) this.ozet = (await this.state.storage.get("hash")) || null;
    return this.ozet;
  }

  async fetch(req) {
    const u = new URL(req.url);
    if (u.pathname === "/" || u.pathname === "/kur") return this.kurulum(req, u);

    const m = u.pathname.match(/^\/(mcp|ws)\/([A-Za-z0-9_-]{20,})\/?$/);
    const ozet = await this.kayitliOzet();
    if (!m || !ozet || (await sha(m[2])) !== ozet) return new Response("not found", { status: 404 });

    if (m[1] === "ws") return this.telefonBaglan(req);

    if (this.env.CLAUDE_ONLY !== "0" && !fromClaude(req.headers.get("CF-Connecting-IP")))
      return new Response("sadece Claude", { status: 403 });
    if (req.method === "GET" || req.method === "HEAD") return new Response(null, { status: 405 });
    if (req.method === "DELETE") return new Response(null, { status: 200 });
    if (req.method !== "POST") return new Response(null, { status: 405 });
    return this.aktar(await req.text());
  }

  // ---------------- kurulum sayfasi ----------------
  async kurulum(req, u) {
    const kurulu = !!(await this.kayitliOzet());
    if (req.method === "POST" && u.pathname === "/kur") {
      if (kurulu) return html(sayfa("Zaten kurulu", "<p>Bu TelefonAjan sunucusu daha önce kuruldu. Güvenlik için anahtar bir daha gösterilmez.</p>" + sifirlamaNotu()), 409);
      const token = yeniToken();
      const ozet = await sha(token);
      await this.state.storage.put("hash", ozet);
      this.ozet = ozet;
      return html(anahtarSayfasi(u.origin, token));
    }
    if (kurulu) return html(sayfa("TelefonAjan çalışıyor",
      `<p>Bu sunucu kurulu. Telefon şu an: <b>${this.state.getWebSockets().length ? "bağlı ✅" : "bağlı değil ❌"}</b></p>` + sifirlamaNotu()));
    return html(sayfa("TelefonAjan kurulumu", `
      <p>Bu sayfa, telefonunu Claude'a bağlamak için gizli bir anahtar üretecek. Anahtar <b>yalnızca bir kez</b> gösterilir; bu sayfayı başkasıyla paylaşma.</p>
      <form method="post" action="/kur"><button type="submit">Anahtarı oluştur</button></form>`));
  }

  // ---------------- telefon baglantisi ----------------
  telefonBaglan(req) {
    if (req.headers.get("Upgrade") !== "websocket") return new Response("websocket bekleniyor", { status: 426 });
    for (const eski of this.state.getWebSockets()) {
      try { eski.close(1000, "yeni baglanti"); } catch (e) {}
    }
    const [istemci, sunucu] = Object.values(new WebSocketPair());
    this.state.acceptWebSocket(sunucu);
    return new Response(null, { status: 101, webSocket: istemci });
  }

  async aktar(body) {
    let msg;
    try { msg = JSON.parse(body); } catch (e) { return new Response("bozuk json", { status: 400 }); }
    const ws = this.state.getWebSockets()[0];
    const idler = (Array.isArray(msg) ? msg : [msg]).filter(x => x && x.id !== undefined && x.id !== null);
    const hatalar = (kod, mesaj) => {
      const h = id => ({ jsonrpc: "2.0", id, error: { code: kod, message: mesaj } });
      return json(Array.isArray(msg) ? idler.map(x => h(x.id)) : h(msg.id));
    };
    if (!ws) {
      if (!idler.length) return new Response(null, { status: 202 });
      return hatalar(-32000, "Telefon bagli degil (TelefonAjan uygulamasi kapali ya da internet yok).");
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
    if (cevap === null) return hatalar(-32001, "Telefon zamaninda cevap vermedi.");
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

// ---------------- sayfa sablonlari ----------------
function sifirlamaNotu() {
  return `<p class="k">Anahtarı kaybettiysen: Cloudflare panelinde bu Worker'ı silip "Deploy to Cloudflare" ile yeniden kur.</p>`;
}

function anahtarSayfasi(origin, token) {
  const mcp = `${origin}/mcp/${token}`;
  const derin = `telefonajan://kur?adres=${encodeURIComponent(origin)}&token=${encodeURIComponent(token)}`;
  return sayfa("Anahtar hazır", `
    <p><b>Bu sayfa bir daha gösterilmez.</b> İki adımı da bitirmeden kapatma.</p>
    <h2>1) Telefonu bağla</h2>
    <p>TelefonAjan uygulaması kurulu olmalı. Bu sayfayı telefonda açtıysan butona dokun; bilgisayardaysan QR kodu telefonun kamerasıyla okut.</p>
    <p><a class="b" href="${esc(derin)}">Telefonda aç</a></p>
    <div id="qr"></div>
    <h2>2) Claude'a ekle</h2>
    <p>Claude → Ayarlar → Bağlayıcılar → Özel bağlayıcı ekle. Ad: <b>Telefon</b>. Adres:</p>
    <textarea id="mcp" readonly rows="3">${esc(mcp)}</textarea>
    <p><button onclick="navigator.clipboard.writeText(document.getElementById('mcp').value).then(()=>this.textContent='Kopyalandı ✓')">Adresi kopyala</button></p>
    <p class="k">Bu adres telefonunun tam kontrolünü verir. Kimseyle paylaşma; ekran görüntüsünü de paylaşma.</p>
    <script src="https://cdnjs.cloudflare.com/ajax/libs/qrcodejs/1.0.0/qrcode.min.js"></script>
    <script>try{new QRCode(document.getElementById("qr"),{text:${JSON.stringify(derin)},width:240,height:240});}catch(e){}</script>`);
}

function sayfa(baslik, govde) {
  return `<!doctype html><html lang="tr"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1"><meta name="robots" content="noindex">
<title>${esc(baslik)} · TelefonAjan</title>
<style>
:root{--z:#f7f5f0;--m:#1f1e1c;--s:#6b6862;--v:#c2603a;--k:#fff}
@media (prefers-color-scheme:dark){:root{--z:#1c1b19;--m:#ecebe7;--s:#a29f98;--v:#e07a52;--k:#262523}}
body{margin:0;background:var(--z);color:var(--m);font:16px/1.55 system-ui,-apple-system,"Segoe UI",sans-serif}
main{max-width:560px;margin:0 auto;padding:32px 16px}
h1{font-size:26px;margin:0 0 12px}h2{font-size:18px;margin:28px 0 8px}
.k{color:var(--s);font-size:14px}
button,.b{display:inline-block;background:var(--v);color:#fff;border:0;border-radius:10px;padding:12px 18px;font:inherit;text-decoration:none;cursor:pointer}
textarea{width:100%;box-sizing:border-box;background:var(--k);color:var(--m);border:1px solid #8884;border-radius:10px;padding:10px;font:13px ui-monospace,monospace;word-break:break-all}
#qr{background:#fff;display:inline-block;padding:12px;border-radius:12px;margin-top:8px}#qr:empty{display:none}
</style></head><body><main><h1>${esc(baslik)}</h1>${govde}</main></body></html>`;
}
