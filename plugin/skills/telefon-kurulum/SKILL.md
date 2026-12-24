---
name: telefon-kurulum
description: TelefonAjan kurulumunda kullaniciya adim adim rehberlik eder. "telefon ajanini kur", "telefonumu Claude'a bagla", "TelefonAjan kurulumu", "baglayici calismiyor", "502/503 hatasi" denildiginde ya da Telefon baglayicisi hic yokken telefonda is istendiginde kullan.
---

# TelefonAjan kurulum rehberi

Kullaniciyi asagidaki adimlardan gecir. Her adimda tek bir sey iste, sonucunu (ekran goruntusu veya cikti) bekle, sonra devam et. Kullanicinin yerine gizli anahtar, sifre veya baglayici adresi yazma; bunlari kullanicinin kendisi yapistirir.

## Gerekenler
Android 11+, Termux (GitHub/F-Droid surumu), Shizuku, ucretsiz Cloudflare hesabi.

## Adimlar
1. **Shizuku:** Gelistirici secenekleri > Kablosuz hata ayiklama acik. Shizuku > "Kablosuz hata ayiklama ile baslat" > eslestir.
2. **rish disa aktar:** Shizuku > "Terminal uygulamalarinda kullan" > Disa aktar > /sdcard altinda bir klasor (or. Download).
3. **Termux:** `pkg install -y git && git clone https://github.com/mnzv-ai/telefon-ajan && bash telefon-ajan/termux/kur.sh`. Sonunda "Telefon tarafi hazir" yazmali.
4. **Cloudflare API anahtari:** dash.cloudflare.com > Profil > API Tokens > Create Token > Custom > Account policy: Workers Scripts **Edit** + Workers KV Storage **Edit**. Anahtari kopyalasin, sohbete yapistirmasin.
5. **Cloudflare kurulumu:** `bash telefon-ajan/termux/cloudflare-kur.sh` > anahtari yapistir. Telefonda saklanacak anahtar icin sadece "Workers KV Storage: Edit" yetkili ikinci bir anahtar onerilir. Sonunda baglayici adresi yazar.
6. **Baslat:** `tajan-baslat`, 1-2 dk bekle, `tajan-durum` ile kontrol.
7. **Claude'a ekle:** Ayarlar > Baglayicilar > Ozel baglayici ekle. Ad: Telefon. Adres: 5. adimdaki adres (`~/.tajan/baglanti.txt`). Kimlik dogrulama: yok. Sonra yeni sohbette "telefonda ekranda ne var?" diye test et.

## Sorun giderme
- **502 / Bad Gateway:** telefon tarafi kapali ya da tunel kaydolmadi. `tajan-durum` ciktisini iste. Son satirda `kayit=ok-api` olmali.
- **"tunel: Cloudflare sinirina takildi (429)":** cok sik tunel acildi; bekci kendi bekler, 15-60 dk sabir.
- **`kayit=api-hata`:** telefondaki KV anahtari yanlis veya yetkisiz. `read -s CFT && printf %s "$CFT" > ~/.tajan/cftoken` ile yenile.
- **403 "sadece Claude":** Worker sadece Claude sunucularina acik (varsayilan). Baska bir istemciden deneniyordur.
- **Shizuku calismiyor:** telefon yeniden baslamis olabilir; Shizuku'yu tekrar baslat, sonra `tajan-baslat`.
- **Xiaomi/HyperOS:** Termux ve Shizuku icin otomatik baslatma acik, pil kisitlamasi yok, pil tasarrufu modu kapali.

## Guvenlik
Baglayici adresi telefonun tam kontrolunu verir: paylasilmamali, ekran kaydinda gorunmemeli. Sizarsa: `rm ~/.tajan/token`, sonra 3. ve 5. adimdaki betikleri tekrar calistir ve Claude'daki adresi guncelle.
