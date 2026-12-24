#!/data/data/com.termux/files/usr/bin/python3
# TelefonAjan - telefonda calisan kucuk MCP sunucusu (Termux + Shizuku/rish)
# https://github.com/mnzv-ai/telefon-ajan  -  TelefonAjan Lisansi (sadece Claude)
# Sadece ekran okuma / dokunma araclari. Rastgele komut calistirma YOK.
import hmac, json, os, re, io, base64, subprocess, threading, time, shlex
import xml.etree.ElementTree as ET
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

HOME = os.path.expanduser("~")
CONF = os.path.join(HOME, ".tajan")
TOKEN = open(os.path.join(CONF, "token")).read().strip()
PORT = int(os.environ.get("TAJAN_PORT", "8765"))
WORK = "/sdcard/.tajan"
RISH = os.path.join(HOME, "bin", "rish")
LOCK = threading.Lock()
VERSION = "1.1"
_ip = os.path.join(CONF, "aciklama.txt")
INSTR = (open(_ip).read().strip() if os.path.exists(_ip) else
         "Kullanicinin Android telefonu. Once ui_elements, gerekirse screenshot. "
         "Odeme/sifre ekranlarinda dur, kullaniciya birak. Is bitince Claude uygulamasina don.")

try:
    from PIL import Image
except Exception:
    Image = None


def sh(cmd, timeout=25):
    env = dict(os.environ, RISH_APPLICATION_ID="com.termux")
    p = subprocess.Popen([RISH, "-c", cmd], stdin=subprocess.DEVNULL, stdout=subprocess.PIPE,
                         stderr=subprocess.PIPE, env=env, start_new_session=True)
    try:
        o, e = p.communicate(timeout=timeout)
    except subprocess.TimeoutExpired:
        try:
            os.killpg(p.pid, 9)
        except Exception:
            p.kill()
        raise RuntimeError(f"komut zaman asimi: {cmd.split()[0]}")
    return o.decode("utf-8", "replace"), e.decode("utf-8", "replace"), p.returncode


def ensure_work():
    os.makedirs(WORK, exist_ok=True) if os.access("/sdcard", os.W_OK) else None
    sh(f"mkdir -p {WORK}")


_SIZE = [0, 0]


def screen_size():
    if _SIZE[0]:
        return tuple(_SIZE)
    for cmd in ("wm size", "dumpsys display | grep -m1 -o 'real [0-9]* x [0-9]*'"):
        try:
            out, _, _ = sh(cmd, timeout=10)
        except Exception:
            continue
        m = re.findall(r"(\d+) ?x ?(\d+)", out)
        if m:
            _SIZE[:] = [int(m[-1][0]), int(m[-1][1])]
            return tuple(_SIZE)
    return (0, 0)


# ---------------- araclar ----------------
def t_screenshot(a):
    ensure_work()
    p = f"{WORK}/ss.png"
    data = b""
    for _ in range(3):
        sh(f"rm -f {p}; screencap -p {p}; sleep 0.5")
        try:
            data = open(p, "rb").read()
        except Exception:
            data = b""
        if data[:4] == b"\x89PNG" and data[-8:-4] == b"IEND":
            break
        time.sleep(0.7)
    else:
        raise RuntimeError("ekran goruntusu alinamadi (ekran kapali/kilitli olabilir)")
    maxh = int(a.get("max_height", 1400))
    note = "Koordinatlar: goruntu pikseli = ekran pikseli."
    mime = "image/png"
    if Image:
        im = Image.open(io.BytesIO(data)).convert("RGB")
        w, h = im.size
        if h > maxh:
            f = maxh / h
            im = im.resize((int(w * f), maxh))
            note = f"Ekran {w}x{h}. Dokunmak icin goruntu koordinatini {1/f:.4f} ile carp."
        b = io.BytesIO()
        im.save(b, "JPEG", quality=70)
        data, mime = b.getvalue(), "image/jpeg"
    return [{"type": "image", "data": base64.b64encode(data).decode(), "mimeType": mime},
            {"type": "text", "text": note}]


def _dump():
    ensure_work()
    p = f"{WORK}/ui.xml"
    last = ""
    for _ in range(2):
        out, err, _ = sh(f"rm -f {p}; uiautomator dump {p}", timeout=30)
        try:
            raw = open(p, "rb").read().decode("utf-8", "replace")
        except Exception:
            last = (out + err).strip()[-200:]
            time.sleep(0.7)
            continue
        raw = re.sub(r"[\x00-\x08\x0b\x0c\x0e-\x1f]", "", raw)
        raw = re.sub(r"&#(?:x[0-9a-fA-F]+|\d+);", lambda m: "" if _badref(m.group(0)) else m.group(0), raw)
        try:
            return ET.fromstring(raw)
        except Exception as ex:
            last = str(ex)
            time.sleep(0.7)
    raise RuntimeError(f"ekran ogeleri okunamadi: {last}")


def _badref(r):
    try:
        v = int(r[3:-1], 16) if r[2] in "xX" else int(r[2:-1])
    except Exception:
        return True
    return v < 32 and v not in (9, 10, 13) or 0xD800 <= v <= 0xDFFF


def _nodes():
    res = []
    for n in _dump().iter("node"):
        b = re.findall(r"\d+", n.get("bounds", ""))
        if len(b) != 4:
            continue
        x1, y1, x2, y2 = map(int, b)
        if x2 <= x1 or y2 <= y1:
            continue
        res.append({"text": n.get("text", ""), "desc": n.get("content-desc", ""),
                    "id": n.get("resource-id", "").split("/")[-1], "pkg": n.get("package", ""),
                    "click": n.get("clickable") == "true", "x": (x1 + x2) // 2, "y": (y1 + y2) // 2})
    return res


def t_ui(a):
    lines, i = [], 0
    for n in _nodes():
        if not (n["text"] or n["desc"] or n["click"]):
            continue
        lbl = " | ".join(s for s in (n["text"], n["desc"]) if s) or f"#{n['id']}"
        lines.append(f"[{i}] {lbl}  ({n['x']},{n['y']}){' [tikla]' if n['click'] else ''}")
        i += 1
        if i >= 200:
            break
    return [{"type": "text", "text": "\n".join(lines) or "Ekranda okunabilir oge yok (gorsel kullan)."}]


def t_tap(a):
    sh(f"input tap {int(a['x'])} {int(a['y'])}")
    return [{"type": "text", "text": f"Dokunuldu ({int(a['x'])},{int(a['y'])})"}]


def t_tap_text(a):
    q = a["text"].strip().lower()
    for n in _nodes():
        if q and (q == n["text"].lower() or q == n["desc"].lower()):
            sh(f"input tap {n['x']} {n['y']}")
            return [{"type": "text", "text": f"'{a['text']}' dokunuldu ({n['x']},{n['y']})"}]
    for n in _nodes():
        if q and (q in n["text"].lower() or q in n["desc"].lower()):
            sh(f"input tap {n['x']} {n['y']}")
            return [{"type": "text", "text": f"'{n['text'] or n['desc']}' dokunuldu ({n['x']},{n['y']})"}]
    return [{"type": "text", "text": "Bulunamadi."}]


def t_long_press(a):
    x, y = int(a["x"]), int(a["y"])
    sh(f"input swipe {x} {y} {x} {y} {int(a.get('ms', 700))}")
    return [{"type": "text", "text": "Uzun basildi"}]


def t_swipe(a):
    sh("input swipe %d %d %d %d %d" % (a["x1"], a["y1"], a["x2"], a["y2"], int(a.get("ms", 300))))
    return [{"type": "text", "text": "Kaydirildi"}]


KEYS = {"back": 4, "home": 3, "enter": 66, "delete": 67, "recent": 187, "tab": 61,
        "volume_up": 24, "volume_down": 25, "search": 84, "power": 26}


def t_key(a):
    sh(f"input keyevent {KEYS[a['key']]}")
    return [{"type": "text", "text": f"Tus: {a['key']}"}]


def t_type(a):
    txt = a["text"]
    if all(ord(c) < 128 for c in txt):
        esc = txt.replace("%", r"\%").replace(" ", "%s")
        sh("input text " + shlex.quote(esc))
        return [{"type": "text", "text": "Yazildi"}]
    # ASCII disi (Cince/Turkce): ADBKeyboard varsa onu kullan
    out, _, _ = sh("ime list -s")
    if "com.android.adbkeyboard/.AdbIME" in out:
        b64 = base64.b64encode(txt.encode()).decode()
        prev, _, _ = sh("settings get secure default_input_method")
        sh("ime set com.android.adbkeyboard/.AdbIME")
        time.sleep(0.4)
        sh(f"am broadcast -a ADB_INPUT_B64 --es msg {b64}")
        time.sleep(0.3)
        if prev.strip():
            sh(f"ime set {prev.strip()}")
        return [{"type": "text", "text": "Yazildi (ADBKeyboard)"}]
    return [{"type": "text", "text": "ASCII disi metin icin ADBKeyboard kurulu degil."}]


def t_launch(a):
    out, err, _ = sh(f"monkey -p {shlex.quote(a['package'])} -c android.intent.category.LAUNCHER 1")
    return [{"type": "text", "text": "Acildi" if "Events injected" in out else (out + err)[-400:]}]


def t_apps(a):
    out, _, _ = sh("pm list packages -3")
    pk = sorted(l[8:] for l in out.split() if l.startswith("package:"))
    f = a.get("filter", "").lower()
    return [{"type": "text", "text": "\n".join(p for p in pk if f in p.lower())}]


def t_url(a):
    u = a["url"]
    if not re.match(r"^https?://", u):
        return [{"type": "text", "text": "Sadece http/https."}]
    sh(f"am start -a android.intent.action.VIEW -d {shlex.quote(u)}")
    return [{"type": "text", "text": "Acildi"}]


def t_current(a):
    out, _, _ = sh("dumpsys window | grep mCurrentFocus")
    w, h = screen_size()
    return [{"type": "text", "text": out.strip() + f"\nEkran: {w}x{h}"}]


def t_wait(a):
    time.sleep(min(float(a.get("seconds", 1)), 10))
    return [{"type": "text", "text": "Beklendi"}]


def P(**kw):
    return kw


XY = {"x": P(type="number"), "y": P(type="number")}
TOOLS = {
    "screenshot": (t_screenshot, "Telefon ekraninin goruntusunu al.", {"max_height": P(type="integer")}, []),
    "ui_elements": (t_ui, "Ekrandaki ogeleri metin ve koordinatlariyla listele (Cince metin dahil). Once bunu dene.", {}, []),
    "tap": (t_tap, "Ekran koordinatina dokun (ekran pikseli).", XY, ["x", "y"]),
    "tap_text": (t_tap_text, "Metni/aciklamasi eslesen ogeye dokun.", {"text": P(type="string")}, ["text"]),
    "long_press": (t_long_press, "Uzun bas.", dict(XY, ms=P(type="integer")), ["x", "y"]),
    "swipe": (t_swipe, "Kaydir (x1,y1)->(x2,y2).", {k: P(type="number") for k in ("x1", "y1", "x2", "y2")} | {"ms": P(type="integer")}, ["x1", "y1", "x2", "y2"]),
    "press_key": (t_key, "Tus bas.", {"key": P(type="string", enum=list(KEYS))}, ["key"]),
    "type_text": (t_type, "Odaktaki alana yazi yaz.", {"text": P(type="string")}, ["text"]),
    "launch_app": (t_launch, "Paket adiyla uygulama ac.", {"package": P(type="string")}, ["package"]),
    "list_apps": (t_apps, "Yuklu uygulamalarin paket adlari.", {"filter": P(type="string")}, []),
    "open_url": (t_url, "Telefonda bir web adresi ac.", {"url": P(type="string")}, ["url"]),
    "current_app": (t_current, "On plandaki uygulama ve ekran boyutu.", {}, []),
    "wait": (t_wait, "Birkac saniye bekle (en fazla 10).", {"seconds": P(type="number")}, []),
}


def tools_list():
    return [{"name": n, "description": d, "inputSchema": {"type": "object", "properties": p, "required": r}}
            for n, (_, d, p, r) in TOOLS.items()]


def handle(msg):
    mid, m = msg.get("id"), msg.get("method", "")
    if mid is None:
        return None
    try:
        if m == "initialize":
            pv = msg.get("params", {}).get("protocolVersion", "2025-06-18")
            res = {"protocolVersion": pv, "capabilities": {"tools": {}},
                   "serverInfo": {"name": "telefon-ajan", "version": VERSION},
                   "instructions": INSTR}
        elif m == "ping":
            res = {}
        elif m == "tools/list":
            res = {"tools": tools_list()}
        elif m == "tools/call":
            p = msg["params"]
            fn = TOOLS[p["name"]][0]
            with LOCK:
                try:
                    res = {"content": fn(p.get("arguments") or {})}
                except Exception as e:
                    res = {"content": [{"type": "text", "text": f"Hata: {e}"}], "isError": True}
        else:
            return {"jsonrpc": "2.0", "id": mid, "error": {"code": -32601, "message": "method not found"}}
        return {"jsonrpc": "2.0", "id": mid, "result": res}
    except Exception as e:
        return {"jsonrpc": "2.0", "id": mid, "error": {"code": -32603, "message": str(e)}}


class H(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def log_message(self, *a):
        pass

    def _ok_path(self):
        return hmac.compare_digest(self.path.split("?")[0].rstrip("/"), "/mcp/" + TOKEN)

    def _send(self, code, body=b"", ctype="application/json"):
        self.send_response(code)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        if body:
            self.wfile.write(body)

    def do_POST(self):
        n = int(self.headers.get("Content-Length", 0))
        raw = self.rfile.read(n)
        if not self._ok_path():
            return self._send(404)
        try:
            msg = json.loads(raw)
        except Exception:
            return self._send(400)
        if isinstance(msg, list):
            out = [r for r in (handle(x) for x in msg) if r]
        else:
            out = handle(msg)
        if not out:
            return self._send(202)
        self._send(200, json.dumps(out).encode())

    def do_GET(self):
        self._send(405 if self._ok_path() else 404)

    def do_DELETE(self):
        self._send(200 if self._ok_path() else 404)


if __name__ == "__main__":
    print(f"TelefonAjan dinliyor 127.0.0.1:{PORT}", flush=True)
    ThreadingHTTPServer(("127.0.0.1", PORT), H).serve_forever()
