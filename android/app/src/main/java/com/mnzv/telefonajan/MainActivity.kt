package com.mnzv.telefonajan

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.text.InputType
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Basit ayar ekrani. ADB ile de ayarlanabilir:
 * adb shell am start -n com.mnzv.telefonajan/.MainActivity --es adres https://x.workers.dev --es token XXXX
 */
class MainActivity : Activity() {
    private lateinit var durum: TextView
    private lateinit var adres: EditText
    private lateinit var token: EditText
    private val ana = Handler(Looper.getMainLooper())
    private val yenile = object : Runnable {
        override fun run() { durumuGoster(); ana.postDelayed(this, 1500) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        disardanAyar(intent)

        val p = (16 * resources.displayMetrics.density).toInt()
        val kok = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(p, p * 2, p, p) }
        fun yazi(t: String, boyut: Float = 16f) = TextView(this).apply { text = t; textSize = boyut; setPadding(0, p / 2, 0, p / 2) }

        kok.addView(yazi("TelefonAjan", 26f))
        kok.addView(yazi("Claude'un bu telefonu senin adına kullanması için. Sadece aşağıdaki adrese bağlanır.", 14f))
        durum = yazi("", 16f)
        kok.addView(durum)

        kok.addView(yazi("Bağlantı adresi (https://...workers.dev)", 14f))
        adres = EditText(this).apply { setSingleLine(); setText(Ayarlar.adres(this@MainActivity)); inputType = InputType.TYPE_TEXT_VARIATION_URI }
        kok.addView(adres)
        kok.addView(yazi("Gizli anahtar (token)", 14f))
        token = EditText(this).apply {
            setSingleLine(); setText(Ayarlar.token(this@MainActivity))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        kok.addView(token)

        kok.addView(Button(this).apply {
            text = "Kaydet ve bağlan"
            setOnClickListener {
                Ayarlar.kaydet(this@MainActivity, adres.text.toString(), token.text.toString())
                AjanService.aktif?.yenidenBaslat()
                durumuGoster()
            }
        })
        kok.addView(Button(this).apply {
            text = "1) Erişilebilirlik iznini aç"
            setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        })
        kok.addView(Button(this).apply {
            text = "2) Pil kısıtlamasını kaldır"
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
            }
        })

        setContentView(ScrollView(this).apply {
            addView(kok, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        })
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        disardanAyar(intent)
        adres.setText(Ayarlar.adres(this))
        token.setText(Ayarlar.token(this))
    }

    private fun disardanAyar(i: Intent?) {
        val a = i?.getStringExtra("adres")
        val t = i?.getStringExtra("token")
        if (!a.isNullOrBlank() && !t.isNullOrBlank()) {
            Ayarlar.kaydet(this, a, t)
            AjanService.aktif?.yenidenBaslat()
        }
    }

    override fun onResume() { super.onResume(); ana.post(yenile) }
    override fun onPause() { super.onPause(); ana.removeCallbacks(yenile) }

    private fun durumuGoster() {
        val pm = getSystemService(POWER_SERVICE) as PowerManager
        val satirlar = listOf(
            "Erişilebilirlik izni: " + if (AjanService.aktif != null) "AÇIK ✅" else "KAPALI ❌",
            "Ayarlar: " + if (Ayarlar.hazir(this)) "tamam ✅" else "adres/anahtar eksik ❌",
            "Pil kısıtlaması: " + if (pm.isIgnoringBatteryOptimizations(packageName)) "kaldırıldı ✅" else "var ⚠️",
            "Bağlantı: " + Baglanti.durum + if (Baglanti.durum == "bagli") " ✅" else "",
        )
        durum.text = satirlar.joinToString("\n")
    }
}
