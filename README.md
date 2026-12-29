# TelefonAjan

Claude'un (veya MCP destekleyen başka bir yapay zekânın) Android telefonunu **bilgisayarsız** kullanmasını sağlar. Ekranı görür, dokunur, kaydırır, yazı yazar, uygulama açar. Root gerekmez.

Örnek: Claude, Çince bilmeyen biri için Alipay'de uçak bileti arar ya da Taobao'da ürün karşılaştırır.

```
Claude ──> Cloudflare Worker (sabit adres) ──> geçici tünel ──> Termux'ta MCP sunucusu ──> Shizuku ──> ekran
```

## Gerekenler

- Android 11 veya üstü bir telefon
- [Termux](https://github.com/termux/termux-app/releases) (GitHub veya F-Droid sürümü; Play Store sürümü eski)
- [Shizuku](https://shizuku.rikka.app/) (root olmadan "adb shell" yetkisi verir)
- Ücretsiz bir [Cloudflare](https://dash.cloudflare.com) hesabı (alan adı gerekmez)

## Kurulum (10 dakika)

**1. Shizuku'yu başlat.** Geliştirici seçenekleri → Kablosuz hata ayıklama açık olsun. Shizuku → "Kablosuz hata ayıklama ile başlat" → eşleştir.

**2. rish dosyalarını dışa aktar.** Shizuku → "Terminal uygulamalarında kullan" → Dışa aktar → `/sdcard` altında bir klasör seç (ör. `Download`).

**3. Termux'ta telefon tarafını kur.**
```bash
pkg install -y git && git clone https://github.com/mnzv-ai/telefon-ajan && bash telefon-ajan/termux/kur.sh
```
Shizuku, Termux'a izin isterse ver.

**4. Cloudflare API anahtarı oluştur.** dash.cloudflare.com → Profil → API Tokens → Create Token → Custom → *Account policy*:
- Workers Scripts → **Edit**
- Workers KV Storage → **Edit**

**5. Cloudflare tarafını kur.**
```bash
bash telefon-ajan/termux/cloudflare-kur.sh
```
Anahtarı yapıştır. Betik Worker'ı ve KV deposunu kendisi kurar, sonunda **bağlayıcı adresini** yazar.

**6. Başlat.**
```bash
tajan-baslat
```

**7. Claude'a ekle.** Ayarlar → Bağlayıcılar → Özel bağlayıcı ekle:
- Ad: `Telefon`
- Adres: 5. adımdaki adres (telefonda `~/.tajan/baglanti.txt` dosyasında da duruyor)
- Kimlik doğrulama: yok

Yeni bir sohbet aç ve "telefonda ekranda ne var?" diye sor. Sesli sohbette de çalışır: "Taobao'yu aç, PS5 fiyatına bak, bana söyle" demen yeterli.

**8. (İsteğe bağlı) Claude eklentisi.** `plugin/` klasörü Claude için **telefon-ajan** eklentisidir (üretici: mnzv). İki beceri getirir: Claude telefonu nasıl kullanacağını bilir ve kurulumda sana adım adım yol gösterir. Claude Code'da: `/plugin marketplace add mnzv-ai/telefon-ajan` → `/plugin install telefon-ajan@mnzv`. Claude uygulamasında: Releases sayfasındaki `telefon-ajan.plugin` dosyasını yükle (hesabın eklenti yüklemeye izin veriyorsa).

## Sadece Claude

Worker varsayılan olarak **yalnızca Claude'un sunucularından** gelen istekleri kabul eder ([Anthropic'in giden IP adresleri](https://platform.claude.com/docs/en/api/ip-addresses)). Adres başkasının eline geçse bile ChatGPT gibi başka servisler veya başka bir bilgisayar bağlanamaz, `403 sadece Claude` alır. Kapatmak istersen: `TAJAN_CLAUDE_ONLY=0 bash telefon-ajan/termux/cloudflare-kur.sh`.

Not: Bu, Anthropic'in yayımladığı IP aralıklarına dayanır. Anthropic bu aralıkları değiştirirse Worker'ı güncellemek gerekir.

## Günlük kullanım

| Komut | Ne yapar |
|---|---|
| `tajan-baslat` | Sunucuyu ve tüneli başlatır (1-2 dk) |
| `tajan-durdur` | Hepsini kapatır (pil için) |
| `tajan-durum` | Ne çalışıyor, son kayıtlar |

Telefon yeniden başladıysa önce Shizuku'yu başlat, sonra `tajan-baslat`.

## Xiaomi / HyperOS için

- Termux ve Shizuku: **Otomatik başlatma açık**, pil kısıtlaması **yok**.
- Son uygulamalarda Termux'u **kilitle**.
- **Pil tasarrufu modu** Termux'un arka plan ağını keser. Telefon kontrolü sırasında kapalı tut.

## Neden bu kadar parça var?

- **Geçici tünel (trycloudflare):** hesap ve alan adı istemez, ama adres her açılışta değişir.
- **Worker:** sabit bir adres verir ve isteği o anki tünele aktarır.
- **KV + Cloudflare API:** telefon yeni tünel adresini doğrudan `api.cloudflare.com` üzerinden kaydeder. Bazı internet sağlayıcıları (Türkiye dahil) `workers.dev` ve `trycloudflare.com` adreslerini telefondan erişime kapatıyor. Bu yöntem o engele takılmaz. Claude bağlantıyı yurt dışından kurduğu için onun tarafı etkilenmez.

## Güvenlik — oku

- Bağlayıcı adresindeki uzun anahtar **telefonunun tam kontrolü** demek (Claude dışındaki servisler engelli olsa da). Kimseyle paylaşma, ekran kaydında gösterme.
- Adres sızarsa: `rm ~/.tajan/token && bash telefon-ajan/termux/kur.sh && bash telefon-ajan/termux/cloudflare-kur.sh` ile anahtarı yenile.
- Sunucu sadece ekran araçlarını açar, rastgele komut çalıştırma aracı yoktur. Yine de dokunma yetkisi olan bir yapay zekâ ödeme yapabilir. Claude'a ödeme ve şifre ekranlarında durmasını söyle; sunucu da bunu ona bildirir.
- `~/.tajan/cftoken` sadece KV yazma yetkili ayrı bir anahtar olsun (kurulum bunu sorar).
- Aynı anda tek ajan kullan.

## Bilinen sınırlar

- `type_text` ASCII yazar. Çince için Gboard'a Pinyin ekle, pinyin yazıp adayı seçtir.
- Bazı uygulamalar (bankalar) ekran görüntüsünü engeller, o ekranlar siyah görünür.
- Cloudflare geçici tüneli çok sık açarsan bir süre engelliyor (429). Bekçi bu durumda kendisi bekliyor.

---

## English (short)

Lets Claude (or any MCP client) operate your Android phone with no PC and no root: Termux runs a tiny MCP server, Shizuku provides shell input/screencap, a Cloudflare quick tunnel exposes it, and a Worker + KV gives a stable URL. The phone writes the tunnel URL straight to Cloudflare's API, so it still works where ISPs block `workers.dev` and `trycloudflare.com`. Follow steps 1–7 above. The connector URL grants full control of the phone, so keep it secret.

Lisans: TelefonAjan Lisansı (sadece Claude ile, kişisel kullanım). Ayrıntı: LICENSE

## APK sürümü (deneme, `apk` dalı) — tünelsiz, bilgisayarsız

Telefon kendi Cloudflare Worker'ına WebSocket ile kendisi bağlanır; Claude da bağlayıcı olarak o Worker'a gelir. Termux, Shizuku, ADB ya da tünel gerekmez. Android 11 ve üstü.

### Kurulum (GitHub gerekmez)

1. [Son APK'yı](https://github.com/mnzv-ai/telefon-ajan/releases/tag/apk-son) telefona kur ve aç.
2. **Sunucumu kur:** Ücretsiz bir Cloudflare hesabı aç. Uygulamadaki "Cloudflare anahtar sayfasını aç" ile bir API anahtarı oluştur (izinler: Workers Scripts – Edit, Account Settings – Read; ya da "Edit Cloudflare Workers" şablonu), uygulamaya yapıştır, "Kur"a bas. Uygulama sunucuyu senin hesabına kendisi yükler, gizli anahtarı telefonda üretir ve bağlanır. API anahtarı saklanmaz.
3. **İzinler:** Uygulama sırayla ister: kısıtlı ayarlar (Android 13+), erişilebilirlik, pil, otomatik başlatma.
4. **Claude'a ekle:** Uygulamada "Adresi kopyala" → Claude → Ayarlar → Bağlayıcılar → Özel bağlayıcı ekle → yapıştır.

**Alternatif (GitHub hesabın varsa):** [![Deploy to Cloudflare](https://deploy.workers.cloudflare.com/button)](https://deploy.workers.cloudflare.com/?url=https://github.com/mnzv-ai/telefon-ajan/tree/apk/worker-v2) → Worker adresini aç → "Anahtarı oluştur" → telefonda "Telefonda aç" ya da QR. (Cloudflare senin GitHub hesabında bu kodla bir depo açar; varsayılan olarak herkese açıktır, içinde gizli bilgi yoktur.)

Güvenlik: Worker sadece token'ın SHA-256 özetini saklar; `/mcp` sadece Claude'un (Anthropic) giden IP adreslerinden kabul edilir. Anahtarı kaybedersen Worker'ı silip yeniden kur.

### Geliştirme

- `android/` — Kotlin uygulaması (erişilebilirlik servisi: ekran okuma, dokunma, ekran görüntüsü, Çince/Türkçe yazma).
- `worker-v2/` — Worker + Durable Object (kurulum sayfası, WebSocket aktarıcı). Yerel test: `cd worker-v2 && npm i && npx wrangler dev`.
- GitHub Actions: `apk.yml` APK'yı derler ve `apk-son` sürümüne koyar; `worker-v2.yml` (elle çalıştırılır) geliştiricinin kendi Worker'ını yükler. Sırlar: `CLOUDFLARE_API_TOKEN`, `CLOUDFLARE_ACCOUNT_ID`, isteğe bağlı `TAJAN_V2_HASH`, `ANDROID_KEYSTORE_B64`, `ANDROID_KEYSTORE_PASS`, `ANDROID_KEY_ALIAS`, `ANDROID_KEY_PASS`.
