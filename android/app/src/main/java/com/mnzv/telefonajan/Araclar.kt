package com.mnzv.telefonajan

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.media.AudioManager
import android.net.Uri
import android.os.Bundle
import android.util.Base64
import android.view.Display
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit

/** MCP araclari. Termux surumuyle (termux/server.py) ayni ad ve parametreler. */
class Araclar(private val s: AjanService) {
    companion object {
        const val SURUM = "2.1-goz"
        const val TALIMAT = "Kullanicinin Android telefonu. Once ui_elements; oge yok ya da eksikse ocr (ekrandaki yazilari koordinatla okur, Cince dahil); " +
            "duzen/resim gormek gerekiyorsa screenshot. " +
            "Odeme/sifre ekranlarinda dur, kullaniciya birak. Is bitince Claude uygulamasina don."
        val TUSLAR = listOf("back", "home", "enter", "delete", "recent", "tab",
            "volume_up", "volume_down", "search", "power")
    }

    private val hemen = Executor { it.run() }

    // ---------------- JSON-RPC ----------------
    fun isle(msg: JSONObject): JSONObject? {
        if (!msg.has("id") || msg.isNull("id")) return null
        val id = msg.get("id")
        val yontem = msg.optString("method")
        return try {
            val sonuc: JSONObject = when (yontem) {
                "initialize" -> JSONObject()
                    .put("protocolVersion", msg.optJSONObject("params")?.optString("protocolVersion")
                        ?.takeIf { it.isNotEmpty() } ?: "2025-06-18")
                    .put("capabilities", JSONObject().put("tools", JSONObject()))
                    .put("serverInfo", JSONObject().put("name", "telefon-ajan").put("version", SURUM))
                    .put("instructions", TALIMAT)
                "ping" -> JSONObject()
                "tools/list" -> JSONObject().put("tools", liste())
                "tools/call" -> {
                    val p = msg.getJSONObject("params")
                    val a = p.optJSONObject("arguments") ?: JSONObject()
                    try {
                        JSONObject().put("content", cagir(p.getString("name"), a))
                    } catch (e: Exception) {
                        JSONObject().put("content", JSONArray().put(metin("Hata: ${e.message}")))
                            .put("isError", true)
                    }
                }
                else -> return JSONObject().put("jsonrpc", "2.0").put("id", id)
                    .put("error", JSONObject().put("code", -32601).put("message", "method not found"))
            }
            JSONObject().put("jsonrpc", "2.0").put("id", id).put("result", sonuc)
        } catch (e: Exception) {
            JSONObject().put("jsonrpc", "2.0").put("id", id)
                .put("error", JSONObject().put("code", -32603).put("message", e.message ?: "hata"))
        }
    }

    private fun tip(t: String, enum: List<String>? = null) = JSONObject().put("type", t)
        .also { o -> enum?.let { o.put("enum", JSONArray(it)) } }

    private fun arac(ad: String, aciklama: String, ozellik: Map<String, JSONObject>, gerekli: List<String>) =
        JSONObject().put("name", ad).put("description", aciklama).put("inputSchema",
            JSONObject().put("type", "object").put("properties", JSONObject(ozellik as Map<*, *>))
                .put("required", JSONArray(gerekli)))

    private fun liste(): JSONArray {
        val xy = mapOf("x" to tip("number"), "y" to tip("number"))
        return JSONArray(listOf(
            arac("screenshot", "Telefon ekraninin goruntusunu al (varsayilan 1000 px yukseklik, JPEG kalite 60). Yazi okumak icin once ocr dene.",
                mapOf("max_height" to tip("integer"), "quality" to tip("integer")), listOf()),
            arac("ocr", "Ekrandaki yazilari goruntu gondermeden oku: her satir metin ve dokunma koordinatiyla (Cince/Latin). ui_elements bos kalinca kullan.", mapOf(), listOf()),
            arac("ui_elements", "Ekrandaki ogeleri metin ve koordinatlariyla listele (Cince metin dahil). Once bunu dene.", mapOf(), listOf()),
            arac("tap", "Ekran koordinatina dokun (ekran pikseli).", xy, listOf("x", "y")),
            arac("tap_text", "Metni/aciklamasi eslesen ogeye dokun.", mapOf("text" to tip("string")), listOf("text")),
            arac("long_press", "Uzun bas.", xy + ("ms" to tip("integer")), listOf("x", "y")),
            arac("swipe", "Kaydir (x1,y1)->(x2,y2).", listOf("x1", "y1", "x2", "y2").associateWith { tip("number") } + ("ms" to tip("integer")), listOf("x1", "y1", "x2", "y2")),
            arac("press_key", "Tus bas.", mapOf("key" to tip("string", TUSLAR)), listOf("key")),
            arac("type_text", "Odaktaki alana yazi yaz (Cince/Turkce dahil).", mapOf("text" to tip("string")), listOf("text")),
            arac("launch_app", "Paket adiyla uygulama ac.", mapOf("package" to tip("string")), listOf("package")),
            arac("list_apps", "Yuklu uygulamalarin paket adlari.", mapOf("filter" to tip("string")), listOf()),
            arac("open_url", "Telefonda bir web adresi ac.", mapOf("url" to tip("string")), listOf("url")),
            arac("current_app", "On plandaki uygulama ve ekran boyutu.", mapOf(), listOf()),
            arac("wait", "Birkac saniye bekle (en fazla 10).", mapOf("seconds" to tip("number")), listOf()),
        ))
    }

    private fun metin(t: String) = JSONObject().put("type", "text").put("text", t)
    private fun tek(t: String) = JSONArray().put(metin(t))

    private fun cagir(ad: String, a: JSONObject): JSONArray = when (ad) {
        "screenshot" -> ekranGoruntusu(a.optInt("max_height", 1000), a.optInt("quality", 60).coerceIn(30, 95))
        "ocr" -> yaziOku()
        "ui_elements" -> ogeler()
        "tap" -> { dokun(a.getDouble("x"), a.getDouble("y"), 60); tek("Dokunuldu (${a.getInt("x")},${a.getInt("y")})") }
        "tap_text" -> metneDokun(a.getString("text"))
        "long_press" -> { dokun(a.getDouble("x"), a.getDouble("y"), a.optLong("ms", 700)); tek("Uzun basildi") }
        "swipe" -> {
            kaydir(a.getDouble("x1"), a.getDouble("y1"), a.getDouble("x2"), a.getDouble("y2"), a.optLong("ms", 300))
            tek("Kaydirildi")
        }
        "press_key" -> tus(a.getString("key"))
        "type_text" -> yaz(a.getString("text"))
        "launch_app" -> uygulamaAc(a.getString("package"))
        "list_apps" -> uygulamalar(a.optString("filter", ""))
        "open_url" -> adresAc(a.getString("url"))
        "current_app" -> tek("Paket: ${s.sonPaket()}\nEkran: ${ekranBoyutu().let { "${it.first}x${it.second}" }}")
        "wait" -> { Thread.sleep((a.optDouble("seconds", 1.0).coerceIn(0.0, 10.0) * 1000).toLong()); tek("Beklendi") }
        else -> throw IllegalArgumentException("bilinmeyen arac: $ad")
    }

    // ---------------- ekran ----------------
    private fun ekranBoyutu(): Pair<Int, Int> {
        val wm = s.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val b = wm.maximumWindowMetrics.bounds
        return b.width() to b.height()
    }

    private fun ms(t0: Long) = (System.nanoTime() - t0) / 1_000_000

    /** Ekran goruntusunu yazilim bitmap'i olarak al. Sure bilgisini de dondurur. */
    private fun yakala(): Pair<Bitmap, String> {
        val t0 = System.nanoTime()
        var bmp: Bitmap? = null
        var hata = "ekran goruntusu alinamadi"
        var deneme = 0
        var bekleme = 0L
        while (deneme < 4) {
            deneme++
            val bitti = CountDownLatch(1)
            s.takeScreenshot(Display.DEFAULT_DISPLAY, hemen, object : AccessibilityService.TakeScreenshotCallback {
                override fun onSuccess(r: AccessibilityService.ScreenshotResult) {
                    try {
                        val hb = r.hardwareBuffer
                        bmp = Bitmap.wrapHardwareBuffer(hb, r.colorSpace)?.copy(Bitmap.Config.ARGB_8888, false)
                        hb.close()
                    } catch (e: Exception) { hata = "goruntu cevrilemedi: ${e.message}" }
                    bitti.countDown()
                }
                override fun onFailure(kod: Int) { hata = "ekran goruntusu hatasi (kod $kod)"; bitti.countDown() }
            })
            val t1 = System.nanoTime()
            bitti.await(5, TimeUnit.SECONDS)
            bekleme += ms(t1)
            if (bmp != null) break
            Thread.sleep(400) // iki goruntu arasi en az ~1/3 sn olmali
        }
        val b = bmp ?: throw IllegalStateException("$hata ($deneme deneme, ${ms(t0)} ms)")
        return b to "yakalama ${ms(t0)} ms ($deneme deneme, sistem bekleme $bekleme ms)"
    }

    private fun ekranGoruntusu(maxH: Int, kalite: Int): JSONArray {
        val (b, yakalamaNot) = yakala()
        var not = "Koordinatlar: goruntu pikseli = ekran pikseli."
        var son = b
        val t1 = System.nanoTime()
        if (maxH in 100 until b.height) {
            val f = maxH.toDouble() / b.height
            son = Bitmap.createScaledBitmap(b, (b.width * f).toInt(), maxH, true)
            not = "Ekran ${b.width}x${b.height}. Dokunmak icin goruntu koordinatini ${"%.4f".format(java.util.Locale.US, 1 / f)} ile carp."
        }
        val kucultme = ms(t1)
        val t2 = System.nanoTime()
        val cikti = ByteArrayOutputStream()
        son.compress(Bitmap.CompressFormat.JPEG, kalite, cikti)
        val jpeg = ms(t2)
        val t3 = System.nanoTime()
        val veri = Base64.encodeToString(cikti.toByteArray(), Base64.NO_WRAP)
        val b64 = ms(t3)
        val sure = "Telefon suresi: $yakalamaNot, kucultme $kucultme ms, jpeg $jpeg ms, base64 $b64 ms, " +
            "boyut ${cikti.size() / 1024} KB (${son.width}x${son.height}, q$kalite)."
        return JSONArray()
            .put(JSONObject().put("type", "image").put("mimeType", "image/jpeg").put("data", veri))
            .put(metin("$not\n$sure"))
    }

    // ---------------- yazi okuma (OCR, cihaz ustunde) ----------------
    private val okuyucu by lazy { TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build()) }

    private fun yaziOku(): JSONArray {
        val (b, yakalamaNot) = yakala()
        val t1 = System.nanoTime()
        val sonuc = Tasks.await(okuyucu.process(InputImage.fromBitmap(b, 0)), 20, TimeUnit.SECONDS)
        val okuma = ms(t1)
        val satirlar = ArrayList<String>()
        for (blok in sonuc.textBlocks) for (satir in blok.lines) {
            val r = satir.boundingBox ?: continue
            val t = satir.text.trim()
            if (t.isEmpty()) continue
            satirlar.add("[${satirlar.size}] $t  (${r.centerX()},${r.centerY()})")
            if (satirlar.size >= 300) break
        }
        val govde = satirlar.joinToString("\n").ifEmpty { "Ekranda yazi bulunamadi." }
        return tek("$govde\n-- Koordinatlar ekran pikseli. Telefon suresi: $yakalamaNot, okuma $okuma ms.")
    }

    private data class Oge(val metin: String, val aciklama: String, val kimlik: String,
                           val tiklanir: Boolean, val x: Int, val y: Int)

    private fun kokler(): List<AccessibilityNodeInfo> {
        val l = s.windows.mapNotNull { it.root }
        return l.ifEmpty { listOfNotNull(s.rootInActiveWindow) }
    }

    private fun topla(): List<Oge> {
        val sonuc = ArrayList<Oge>()
        val r = Rect()
        fun gez(n: AccessibilityNodeInfo?, derinlik: Int) {
            if (n == null || derinlik > 60 || sonuc.size > 600) return
            n.getBoundsInScreen(r)
            if (r.width() > 0 && r.height() > 0 && n.isVisibleToUser) {
                sonuc.add(Oge(n.text?.toString() ?: "", n.contentDescription?.toString() ?: "",
                    n.viewIdResourceName?.substringAfterLast('/') ?: "", n.isClickable, r.centerX(), r.centerY()))
            }
            for (i in 0 until n.childCount) gez(n.getChild(i), derinlik + 1)
        }
        kokler().forEach { gez(it, 0) }
        return sonuc
    }

    private fun ogeler(): JSONArray {
        val satirlar = ArrayList<String>()
        for (o in topla()) {
            if (o.metin.isEmpty() && o.aciklama.isEmpty() && !o.tiklanir) continue
            val etiket = listOf(o.metin, o.aciklama).filter { it.isNotEmpty() }.joinToString(" | ")
                .ifEmpty { "#${o.kimlik}" }
            satirlar.add("[${satirlar.size}] $etiket  (${o.x},${o.y})${if (o.tiklanir) " [tikla]" else ""}")
            if (satirlar.size >= 200) break
        }
        return tek(satirlar.joinToString("\n").ifEmpty { "Ekranda okunabilir oge yok (gorsel kullan)." })
    }

    private fun metneDokun(aranan: String): JSONArray {
        val q = aranan.trim().lowercase()
        if (q.isEmpty()) return tek("Bulunamadi.")
        val l = topla()
        val o = l.firstOrNull { q == it.metin.lowercase() || q == it.aciklama.lowercase() }
            ?: l.firstOrNull { q in it.metin.lowercase() || q in it.aciklama.lowercase() }
            ?: return tek("Bulunamadi.")
        dokun(o.x.toDouble(), o.y.toDouble(), 60)
        return tek("'${o.metin.ifEmpty { o.aciklama }}' dokunuldu (${o.x},${o.y})")
    }

    // ---------------- hareketler ----------------
    private fun hareket(yol: Path, ms: Long) {
        val g = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(yol, 0, ms.coerceIn(1, 10000))).build()
        val bitti = CountDownLatch(1)
        var tamam = false
        val gonderildi = s.dispatchGesture(g, object : AccessibilityService.GestureResultCallback() {
            override fun onCompleted(d: GestureDescription?) { tamam = true; bitti.countDown() }
            override fun onCancelled(d: GestureDescription?) { bitti.countDown() }
        }, null)
        if (!gonderildi) throw IllegalStateException("hareket gonderilemedi")
        bitti.await(ms + 3000, TimeUnit.MILLISECONDS)
        if (!tamam) throw IllegalStateException("hareket iptal edildi")
    }

    private fun dokun(x: Double, y: Double, ms: Long) =
        hareket(Path().apply { moveTo(x.toFloat(), y.toFloat()) }, ms)

    private fun kaydir(x1: Double, y1: Double, x2: Double, y2: Double, ms: Long) =
        hareket(Path().apply { moveTo(x1.toFloat(), y1.toFloat()); lineTo(x2.toFloat(), y2.toFloat()) }, ms)

    private fun odak(): AccessibilityNodeInfo? =
        kokler().firstNotNullOfOrNull { it.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) }

    private fun metniAyarla(n: AccessibilityNodeInfo, t: String) = n.performAction(
        AccessibilityNodeInfo.ACTION_SET_TEXT,
        Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, t) })

    private fun mevcutMetin(n: AccessibilityNodeInfo) =
        if (n.isShowingHintText) "" else n.text?.toString() ?: ""

    private fun tus(k: String): JSONArray {
        val ses = s.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val ok = when (k) {
            "back" -> s.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
            "home" -> s.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
            "recent" -> s.performGlobalAction(AccessibilityService.GLOBAL_ACTION_RECENTS)
            "power" -> s.performGlobalAction(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN)
            "volume_up" -> { ses.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI); true }
            "volume_down" -> { ses.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI); true }
            "enter", "search" -> odak()?.performAction(
                AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id) ?: false
            "delete" -> odak()?.let { n -> metniAyarla(n, mevcutMetin(n).dropLast(1)) } ?: false
            "tab" -> odak()?.performAction(AccessibilityNodeInfo.ACTION_NEXT_HTML_ELEMENT) ?: false
            else -> throw IllegalArgumentException("bilinmeyen tus: $k")
        }
        return tek(if (ok) "Tus: $k" else "Tus: $k (etkisiz olabilir; odakli alan yok)")
    }

    private fun yaz(t: String): JSONArray {
        val n = odak() ?: return tek("Odakli yazi alani yok. Once alana dokun.")
        val ok = metniAyarla(n, mevcutMetin(n) + t)
        return tek(if (ok) "Yazildi" else "Yazilamadi (alan yazmaya izin vermiyor).")
    }

    // ---------------- uygulamalar ----------------
    private fun uygulamaAc(paket: String): JSONArray {
        val i = s.packageManager.getLaunchIntentForPackage(paket) ?: return tek("Uygulama bulunamadi: $paket")
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        s.startActivity(i)
        return tek("Acildi")
    }

    private fun uygulamalar(f: String): JSONArray {
        val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val l = s.packageManager.queryIntentActivities(i, 0).map { it.activityInfo.packageName }
            .distinct().sorted().filter { f.isEmpty() || it.contains(f, ignoreCase = true) }
        return tek(l.joinToString("\n"))
    }

    private fun adresAc(u: String): JSONArray {
        if (!Regex("^https?://").containsMatchIn(u)) return tek("Sadece http/https.")
        s.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return tek("Acildi")
    }
}
