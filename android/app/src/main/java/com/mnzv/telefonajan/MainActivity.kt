package com.mnzv.telefonajan

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/**
 * Adim adim kurulum ekrani.
 * Baglanti ayari en kolay yoldan gelir: Worker'in kurulum sayfasindaki "Telefonda ac" butonu ya da QR kodu
 * telefonajan://kur?adres=...&token=... baglantisini acar. ADB ile de verilebilir:
 * adb shell am start -n com.mnzv.telefonajan/.MainActivity --es adres https://x.workers.dev --es token XXXX
 */
class MainActivity : Activity() {
    private class Adim(val baslik: TextView, val aciklama: TextView, val dugme: Button)

    private lateinit var adimlar: List<Adim>
    private lateinit var baglantiDurumu: TextView
    private lateinit var elleKutu: LinearLayout
    private lateinit var kurKutu: LinearLayout
    private lateinit var adres: EditText
    private lateinit var token: EditText
    private val ana = Handler(Looper.getMainLooper())
    private val yenile = object : Runnable {
        override fun run() { durumuGoster(); ana.postDelayed(this, 1500) }
    }
    private val p by lazy { (16 * resources.displayMetrics.density).toInt() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        disardanAyar(intent)
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1)

        val kok = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(p, p * 2, p, p * 2) }
        kok.addView(yazi("TelefonAjan", 28f, kalin = true))
        kok.addView(yazi("Claude'un bu telefonu senin adına kullanabilmesi için. Sadece senin kurduğun sunucuya bağlanır.", 14f, soluk = true))
        baglantiDurumu = yazi("", 18f, kalin = true).also { it.setPadding(0, p, 0, p / 2) }
        kok.addView(baglantiDurumu)

        adimlar = listOf(
            adim(kok, "Sunucunu kur", "Ücretsiz Cloudflare hesabına kendi sunucun kurulur (GitHub gerekmez). Sunucun zaten varsa kurulum sayfasındaki \"Telefonda aç\"a dokun ya da QR'ı okut.", "Sunucumu kur") {
                elleKutu.visibility = View.GONE
                kurKutu.visibility = if (kurKutu.visibility == View.VISIBLE) View.GONE else View.VISIBLE
            },
            adim(kok, "Kısıtlı ayarlara izin ver", "Android 13 ve üstünde gerekli: açılan sayfada sağ üstteki ⋮ menüsünden \"Kısıtlı ayarlara izin ver\"i seç, sonra geri dön.", "Uygulama bilgisini aç") {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
            },
            adim(kok, "Erişilebilirlik iznini aç", "Listede TelefonAjan'ı bul ve aç. Ekranı okumak ve dokunmak için gerekli.", "Erişilebilirlik ayarları") {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            },
            adim(kok, "Pil kısıtlamasını kaldır", "Telefon uygulamayı arka planda kapatmasın diye.", "Pil ayarı") {
                startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
            },
            adim(kok, "Otomatik başlatmaya izin ver", "Xiaomi, Oppo, Huawei gibi telefonlarda gerekli: listede TelefonAjan'ı aç.", "Otomatik başlatma") { otomatikBaslatma() },
            adim(kok, "Claude'a ekle", "Claude → Ayarlar → Bağlayıcılar → Özel bağlayıcı ekle. Ad: Telefon. Adresi buradan kopyalayıp yapıştır.", "Adresi kopyala") { adresiKopyala() },
        )

        elleKutu = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE; setPadding(0, p, 0, 0) }
        elleKutu.addView(yazi("Sunucu adresi (https://...workers.dev)", 14f, soluk = true))
        adres = EditText(this).apply { setSingleLine(); setText(Ayarlar.adres(this@MainActivity)); inputType = InputType.TYPE_TEXT_VARIATION_URI }
        elleKutu.addView(adres)
        elleKutu.addView(yazi("Gizli anahtar (token)", 14f, soluk = true))
        token = EditText(this).apply {
            setSingleLine(); setText(Ayarlar.token(this@MainActivity))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        elleKutu.addView(token)
        elleKutu.addView(Button(this).apply {
            text = "Kaydet ve bağlan"
            setOnClickListener {
                Ayarlar.kaydet(this@MainActivity, adres.text.toString(), token.text.toString())
                AjanService.aktif?.yenidenBaslat()
                elleKutu.visibility = View.GONE
                durumuGoster()
            }
        })
        kok.addView(elleKutu, 6) // 1. adimin dugmesinin hemen altina

        kurKutu = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE; setPadding(0, p / 2, 0, 0) }
        kurKutu.addView(yazi("a) Cloudflare hesabın yoksa ücretsiz aç (dash.cloudflare.com).\n" +
            "b) Aşağıdaki butonla anahtar sayfasını aç. İzinler hazır gelmezse \"Edit Cloudflare Workers\" şablonunu seç, " +
            "bölge kısmında \"All zones\" seç. Devam → Oluştur → anahtarı kopyala.\n" +
            "c) Anahtarı buraya yapıştır ve Kur'a bas. Anahtar telefonda saklanmaz; istersen kurulumdan sonra Cloudflare'den silebilirsin.", 14f, soluk = true))
        kurKutu.addView(Button(this).apply {
            text = "Cloudflare anahtar sayfasını aç"; isAllCaps = false
            setOnClickListener { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(SunucuKurulum.ANAHTAR_SAYFASI))) }
        })
        val cfAnahtar = EditText(this).apply {
            setSingleLine(); hint = "Cloudflare API anahtarı"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        kurKutu.addView(cfAnahtar)
        val kurDurum = yazi("", 14f)
        val kurDugme = Button(this).apply { text = "Kur"; isAllCaps = false }
        kurDugme.setOnClickListener {
            val a = cfAnahtar.text.toString()
            kurDugme.isEnabled = false
            Thread {
                val sonuc = try {
                    val adres = SunucuKurulum(this@MainActivity) { m -> runOnUiThread { kurDurum.text = m } }.kur(a)
                    "✅ Kuruldu: $adres\nŞimdi aşağıdaki izin adımlarını tamamla, en sonda \"Adresi kopyala\" ile Claude'a ekle." +
                        "\n(Daha önce kurduysan anahtar yenilendi: Claude'daki bağlayıcı adresini de güncelle.)"
                } catch (e: Exception) {
                    "❌ ${e.message}"
                }
                runOnUiThread {
                    kurDurum.text = sonuc
                    kurDugme.isEnabled = true
                    if (sonuc.startsWith("✅")) {
                        cfAnahtar.setText("")
                        adres.setText(Ayarlar.adres(this@MainActivity)); token.setText(Ayarlar.token(this@MainActivity))
                        AjanService.aktif?.yenidenBaslat()
                    }
                }
            }.start()
        }
        kurKutu.addView(kurDugme)
        kurKutu.addView(kurDurum)
        kurKutu.addView(Button(this).apply {
            text = "Sunucum var, bağlantıyı elle gir"; isAllCaps = false
            setOnClickListener { elleKutu.visibility = if (elleKutu.visibility == View.VISIBLE) View.GONE else View.VISIBLE }
        })
        kok.addView(kurKutu, 6)

        kok.addView(yazi("Sürüm ${surum()}", 12f, soluk = true).also { it.setPadding(0, p * 2, 0, 0) })

        setContentView(ScrollView(this).apply {
            addView(kok, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        })
    }

    private fun yazi(t: String, boyut: Float, kalin: Boolean = false, soluk: Boolean = false) = TextView(this).apply {
        text = t; textSize = boyut
        if (kalin) setTypeface(typeface, Typeface.BOLD)
        if (soluk) alpha = 0.7f
        setPadding(0, p / 4, 0, p / 4)
    }

    private fun adim(kok: LinearLayout, baslik: String, aciklama: String, dugmeYazi: String, is_: () -> Unit): Adim {
        val b = yazi(baslik, 17f, kalin = true).also { it.setPadding(0, p, 0, 0) }
        val a = yazi(aciklama, 14f, soluk = true)
        val d = Button(this).apply { text = dugmeYazi; isAllCaps = false; setOnClickListener { is_() } }
        kok.addView(b); kok.addView(a); kok.addView(d)
        return Adim(b, a, d)
    }

    private fun surum() = try { packageManager.getPackageInfo(packageName, 0).versionName } catch (e: Exception) { "?" }

    private fun otomatikBaslatma() {
        val adaylar = listOf(
            ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
            ComponentName("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"),
            ComponentName("com.oplus.safecenter", "com.oplus.safecenter.permission.startup.StartupAppListActivity"),
            ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
            ComponentName("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"),
        )
        for (c in adaylar) {
            try { startActivity(Intent().setComponent(c)); return } catch (e: Exception) {}
        }
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        Toast.makeText(this, "Bu telefonda ayrı bir otomatik başlatma ekranı bulunamadı; uygulama bilgisinden kontrol et.", Toast.LENGTH_LONG).show()
    }

    private fun adresiKopyala() {
        if (!Ayarlar.hazir(this)) {
            Toast.makeText(this, "Önce bağlantıyı al (1. adım).", Toast.LENGTH_SHORT).show(); return
        }
        val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("TelefonAjan", Ayarlar.mcpAdresi(this)).apply {
            description.extras = android.os.PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
        })
        Toast.makeText(this, "Kopyalandı. Claude'da bağlayıcı adresine yapıştır.", Toast.LENGTH_LONG).show()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        disardanAyar(intent)
        adres.setText(Ayarlar.adres(this))
        token.setText(Ayarlar.token(this))
    }

    /** ADB extra'lari ya da telefonajan://kur?adres=..&token=.. baglantisi. */
    private fun disardanAyar(i: Intent?) {
        var a = i?.getStringExtra("adres")
        var t = i?.getStringExtra("token")
        val veri = i?.data
        if (veri != null && veri.scheme == "telefonajan" && veri.host == "kur") {
            a = veri.getQueryParameter("adres"); t = veri.getQueryParameter("token")
        }
        if (!a.isNullOrBlank() && !t.isNullOrBlank() && a.startsWith("https://")) {
            Ayarlar.kaydet(this, a, t)
            AjanService.aktif?.yenidenBaslat()
            Toast.makeText(this, "Bağlantı bilgisi kaydedildi ✓", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onResume() { super.onResume(); ana.post(yenile) }
    override fun onPause() { super.onPause(); ana.removeCallbacks(yenile) }

    private fun durumuGoster() {
        val pm = getSystemService(POWER_SERVICE) as PowerManager
        val servis = AjanService.aktif != null
        val tamam = listOf(
            Ayarlar.hazir(this),
            servis || Build.VERSION.SDK_INT < 33,
            servis,
            pm.isIgnoringBatteryOptimizations(packageName),
            null, // otomatik baslatma: sistem bunu sorgulatmiyor
            null,
        )
        adimlar.forEachIndexed { i, a ->
            val isaret = when (tamam[i]) { true -> "✅ "; false -> "⬜ "; null -> "• " }
            a.baslik.text = isaret + "${i + 1}) " + a.baslik.text.toString().substringAfter(") ")
        }
        baglantiDurumu.text = when {
            !Ayarlar.hazir(this) -> "Durum: bağlantı bilgisi yok"
            !servis -> "Durum: erişilebilirlik izni kapalı"
            Baglanti.durum == "bagli" -> "Durum: bağlı ✅ Claude kullanabilir"
            else -> "Durum: ${Baglanti.durum}"
        }
    }
}
