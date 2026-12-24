#!/data/data/com.termux/files/usr/bin/bash
# Cloudflare'de Worker + KV'yi API ile kurar ve baglanti adresini verir.
# Gerekli API anahtari izinleri (Account): Workers Scripts: Edit, Workers KV Storage: Edit
set -e
D="$(cd "$(dirname "$0")/.." && pwd)"
API=https://api.cloudflare.com/client/v4
AD=${TAJAN_WORKER:-telefon-ajan}
T=$(cat ~/.tajan/token)
echo "Cloudflare API anahtarini yapistir (ekranda gorunmez), Enter:"; read -rs CF; echo
H=(-H "Authorization: Bearer $CF")
j(){ python -c "import sys,json;d=json.load(sys.stdin);$1"; }

ACC=$(curl -s "${H[@]}" "$API/accounts" | j 'print(d["result"][0]["id"] if d.get("result") else "")')
[ -z "$ACC" ] && { echo "Hesap bulunamadi; anahtar izinlerini kontrol et."; exit 1; }
echo "Hesap: ${ACC:0:6}..."

KV=$(curl -s "${H[@]}" "$API/accounts/$ACC/storage/kv/namespaces?per_page=100" | j 'print(next((n["id"] for n in d.get("result",[]) if n["title"]=="telefon-ajan"),""))')
if [ -z "$KV" ]; then
  KV=$(curl -s "${H[@]}" -H 'content-type: application/json' -XPOST "$API/accounts/$ACC/storage/kv/namespaces" -d '{"title":"telefon-ajan"}' | j 'print(d["result"]["id"])')
fi
echo "KV: ${KV:0:6}..."

HASH=$(printf %s "$T" | sha256sum | cut -d' ' -f1)
M=$(mktemp); cat > "$M" <<J
{"main_module":"worker.js","compatibility_date":"2025-01-01",
 "bindings":[{"type":"kv_namespace","name":"TAJAN","namespace_id":"$KV"},{"type":"plain_text","name":"HASH","text":"$HASH"},{"type":"plain_text","name":"CLAUDE_ONLY","text":"${TAJAN_CLAUDE_ONLY:-1}"}]}
J
R=$(curl -s "${H[@]}" -XPUT "$API/accounts/$ACC/workers/scripts/$AD" \
  -F "metadata=@$M;type=application/json" -F "worker.js=@$D/worker/worker.js;type=application/javascript+module")
rm -f "$M"
echo "$R" | grep -q '"success":true' || { echo "Worker yuklenemedi: $(echo "$R" | head -c 300)"; exit 1; }

SUB=$(curl -s "${H[@]}" "$API/accounts/$ACC/workers/subdomain" | j 'print((d.get("result") or {}).get("subdomain",""))')
if [ -z "$SUB" ]; then
  echo "workers.dev alt alan adin yok. Istedigin bir ad yaz (ornek: adsoyad):"; read -r SUB
  curl -s "${H[@]}" -H 'content-type: application/json' -XPUT "$API/accounts/$ACC/workers/subdomain" -d "{\"subdomain\":\"$SUB\"}" >/dev/null
fi
curl -s "${H[@]}" -H 'content-type: application/json' -XPOST "$API/accounts/$ACC/workers/scripts/$AD/subdomain" -d '{"enabled":true}' >/dev/null

cat > ~/.tajan/ayar <<A
ACC=$ACC
KV=$KV
A
echo
echo "Telefonda saklanacak anahtar: sadece 'Workers KV Storage: Edit' yetkili AYRI bir anahtar"
echo "olusturup yapistirman daha guvenli. Ayni anahtari kullanmak icin bos birakip Enter'a bas:"
read -rs KT; echo
printf %s "${KT:-$CF}" > ~/.tajan/cftoken; chmod 600 ~/.tajan/cftoken ~/.tajan/ayar
U="https://$AD.$SUB.workers.dev/mcp/$T"
echo "$U" > ~/.tajan/baglanti.txt; chmod 600 ~/.tajan/baglanti.txt
echo
echo "== Hazir =="
echo "Baglayici adresin (GIZLI tut, telefonun tam kontrolunu verir):"
echo "$U"
echo
echo "Simdi: tajan-baslat   (adres ~/.tajan/baglanti.txt dosyasinda da duruyor)"
