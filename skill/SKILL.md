---
name: telefon-ajan
description: Kullanıcının Android telefonunu Telefon (TelefonAjan) MCP bağlayıcısıyla kullanma — uygulama açma, ekranı okuma, dokunma, Çince uygulamalarda (Alipay, Taobao) arama. Telefonda bir iş istendiğinde kullan.
---

# Telefonu kullanma (TelefonAjan)

Araçlar `Telefon` bağlayıcısından gelir: current_app, ui_elements, screenshot, tap, tap_text, long_press, swipe, press_key, type_text, launch_app, list_apps, open_url, wait.

## Başlamadan
1. `current_app` ile bağlantıyı test et.
2. Hata (502/503, Bad Gateway) gelirse telefon tarafı kapalıdır. Kullanıcıya Termux'ta `tajan-baslat` yazmasını, 1-2 dk sonra haber vermesini söyle. Kendi kendine onarmaya çalışma, sistem dosyası değiştirme önerme.
3. "Ekran kapalı/kilitli olabilir" hatasında kullanıcıdan kilidi açmasını iste.

## Ekranı okuma ve dokunma
- Önce `ui_elements` (metin + koordinat, Çince dahil). Boş ya da yetersizse `screenshot`.
- `screenshot` küçültülmüş gelir. Dönen nottaki çarpanla (ör. "2.2133 ile çarp") görüntü koordinatını çarp, `tap`'e **ekran pikseli** ver.
- Her dokunuştan sonra `wait` 1–3 sn, sonra tekrar bak. Körlemesine art arda dokunma.
- Ekranın beklenmedik bir yere gitmesi (ana ekran, başka uygulama) genelde kullanıcının telefonu aynı anda kullandığı anlamına gelir. Dur ve sor.

## Yazı yazma
- `type_text` ASCII yazar. Türkçe karakterleri sadeleştir (ş→s, ğ→g, ı→i).
- Çince: Gboard'da Pinyin varsa önce dünya tuşuyla klavyeyi değiştir, pinyin yaz (ör. "beijing"), aday listesinden karaktere dokun.
- Taobao/Alipay aramalarında İngilizce terimler çoğu zaman yeterli ("MIDI guitar", "DDR5 64GB").

## Sık paketler
Taobao `com.taobao.taobao` · Alipay `com.eg.android.AlipayGphone` · Claude `com.anthropic.claude` · ChatGPT `com.openai.chatgpt`. Bilmediğin uygulama için `list_apps` (filter ile).

## Kesin kurallar
- Ödeme, şifre, doğrulama kodu ekranlarında (支付, 确认付款, 立即支付, 密码) **dur**, işi kullanıcıya bırak.
- Sepete ekleme, sipariş, mesaj gönderme gibi geri alınamaz adımlar için önce kullanıcıdan açık onay al.
- Sonuçları yazarken fiyatları gördüğün haliyle ver (¥), kampanya fiyatı ve satış sayısını belirt. Görmediğin bir ayrıntıyı uydurma.
- İş bitince `launch_app com.anthropic.claude` ile Claude'a dön.
