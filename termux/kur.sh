#!/data/data/com.termux/files/usr/bin/bash
# TelefonAjan kurulumu (Termux). Calistir: bash kur.sh
set -e
D="$(cd "$(dirname "$0")" && pwd)"
echo "== TelefonAjan kurulumu =="
pkg install -y python python-pillow cloudflared curl >/dev/null
mkdir -p ~/.tajan ~/bin
cp "$D/server.py" ~/.tajan/server.py
for f in tajan-baslat tajan-durdur tajan-bekci tajan-kayit tajan-durum; do cp "$D/$f" ~/bin/$f; chmod +x ~/bin/$f; done
grep -q 'HOME/bin' ~/.bashrc 2>/dev/null || echo 'export PATH="$HOME/bin:$PATH"' >> ~/.bashrc

# Shizuku rish dosyalari: Shizuku > "Terminal uygulamalarinda kullan" > Disa aktar
if [ ! -f ~/bin/rish_shizuku.dex ]; then
  termux-setup-storage 2>/dev/null || true; sleep 2
  R=$(find /sdcard -maxdepth 3 -name rish_shizuku.dex 2>/dev/null | head -1)
  if [ -z "$R" ]; then
    echo "!! rish bulunamadi. Shizuku'da 'Terminal uygulamalarinda kullan' > 'Disa aktar' ile"
    echo "   dosyalari /sdcard altindaki bir klasore aktar, sonra bu betigi tekrar calistir."; exit 1
  fi
  cp "$(dirname "$R")/rish" "$R" ~/bin/
  sed -i 's/RISH_APPLICATION_ID="PKG"/RISH_APPLICATION_ID="com.termux"/' ~/bin/rish
  chmod 700 ~/bin/rish; chmod 400 ~/bin/rish_shizuku.dex
fi
export RISH_APPLICATION_ID=com.termux
if ~/bin/rish -c 'id' </dev/null 2>/dev/null | grep -q 'uid=2000'; then echo "Shizuku: tamam"
else echo "!! Shizuku calismiyor. Shizuku uygulamasini baslat ve Termux'a izin ver, sonra tekrar dene."; exit 1; fi

[ -s ~/.tajan/token ] || python -c "import secrets;print(secrets.token_urlsafe(32))" > ~/.tajan/token
chmod 600 ~/.tajan/token
echo
echo "Telefon tarafi hazir. Simdi: bash $D/cloudflare-kur.sh"
