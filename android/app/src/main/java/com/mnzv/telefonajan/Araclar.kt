package com.mnzv.telefonajan

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.media.AudioManager
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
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
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** MCP araclari. Termux surumuyle (termux/server.py) ayni ad ve parametreler. */
class Araclar(private val s: AjanService) {
    companion object {
        const val SURUM = "2.2-canli"
        const val TALIMAT = "Kullanicinin Android telefonu. Hizli calis: ekrani gormek icin look (anlik, gerekirse OCR'li); " +
            "tap/type_text/swipe/press_key/launch_app zaten hareketten sonraki yeni ekrani dondurur, ayrica bakma. " +
            "Yuklenme beklerken watch_until, son saniyelerde ne oldugunu gormek icin recent_screen, duzen/resim icin screenshot. " +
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

    private val EK get() = mapOf("ekran" to tip("boolean"))

    private fun liste(): JSONArray {
        val xy = mapOf("x" to tip("number"), "y" to tip("number"))
        return JSONArray(listOf(
            arac("screenshot", "Telefon ekraninin goruntusunu al (varsayilan 1000 px yukseklik, JPEG kalite 60). Yazi okumak icin once ocr dene.",
                mapOf("max_height" to tip("integer"), "quality" to tip("integer")), listOf()),
            arac("look", "Ekrani anlik oku: oge listesi; erisilebilirlik agaci bossa otomatik OCR (Cince dahil). Canli modda beklemeden doner.", mapOf(), listOf()),
            arac("watch_until", "Ekran degisene ya da verilen yazi gorunene kadar bekle (varsayilan 10 sn, en fazla 30), sonra yeni ekrani dondur.",
                mapOf("text" to tip("string"), "timeout" to tip("number")), listOf()),
            arac("recent_screen", "Son saniyelerde ekranda ne oldu: son karelerin tek goruntude dizisi (canli mod, en fazla 8 kare).", mapOf(), listOf()),
            arac("ocr", "Ekrandaki yazilari goruntu gondermeden oku: her satir metin ve dokunma koordinatiyla (Cince/Latin). ui_elements bos kalinca kullan.", mapOf(), listOf()),
            arac("ui_elements", "Ekrandaki ogeleri metin ve koordinatlariyla listele (Cince metin dahil). Once bunu dene.", mapOf(), listOf()),
            arac("tap", "Ekran koordinatina dokun (ekran pikseli). Yeni ekrani dondurur (ekran=false ile kapat).", xy + EK, listOf("x", "y")),
            arac("tap_text", "Metni/aciklamasi eslesen ogeye dokun. Yeni ekrani dondurur.", mapOf("text" to tip("string")) + EK, listOf("text")),
            arac("long_press", "Uzun bas. Yeni ekrani dondurur.", xy + ("ms" to tip("integer")) + EK, listOf("x", "y")),
            arac("swipe", "Kaydir (x1,y1)->(x2,y2). Yeni ekrani dondurur.", listOf("x1", "y1", "x2", "y2").associateWith { tip("number") } + ("ms" to tip("integer")) + EK, listOf("x1", "y1", "x2", "y2")),
            arac("press_key", "Tus bas. Yeni ekrani dondurur.", mapOf("key" to tip("string", TUSLAR)) + EK, listOf("key")),
            arac("type_text", "Odaktaki alana yazi yaz (Cince/Turkce dahil). Yeni ekrani dondurur.", mapOf("text" to tip("string")) + EK, listOf("text")),
            arac("launch_app", "Paket adiyla uygulama ac. Acilan ekrani dondurur.", mapOf("package" to tip("string")) + EK, listOf("package")),
            arac("list_apps", "Yuklu uygulamalarin paket adlari.", mapOf("filter" to tip("string")), listOf()),
            arac("open_url", "Telefonda bir web adresi ac. Acilan ekrani dondurur.", mapOf("url" to tip("string")) + EK, listOf("url")),
            arac("current_app", "On plandaki uygulama ve ekran boyutu.", mapOf(), listOf()),
            arac("wait", "Birkac saniye bekle (en fazla 10).", mapOf("seconds" to tip("number")), listOf()),
        ))
    }

    private fun metin(t: String) = JSONObject().put("type", "text").put("text", t)
    private fun tek(t: String) = JSONArray().put(metin(t))

    private fun cagir(ad: String, a: JSONObject): JSONArray {
        sonCagri = SystemClock.uptimeMillis()
        canliBaslat()
        val sonuc = calistir(ad, a)
        // Hareketlerden sonra yeni ekrani da gonder: Claude'un ayrica bakmasina gerek kalmasin
        if (ad in HAREKETLER && a.optBoolean("ekran", true)) {
            val t0 = System.nanoTime()
            ekranOtursun(if (ad == "launch_app" || ad == "open_url") 900 else 150)
            val d = durum(120)
            sonuc.put(metin("--- Yeni ekran (${ms(t0)} ms) ---\n$d"))
        }
        return sonuc
    }

    private val HAREKETLER = setOf("tap", "tap_text", "long_press", "swipe", "press_key", "type_text", "launch_app", "open_url")

    private fun calistir(ad: String, a: JSONObject): JSONArray = when (ad) {
        "screenshot" -> ekranGoruntusu(a.optInt("max_height", 1000), a.optInt("quality", 60).coerceIn(30, 95))
        "ocr" -> yaziOku()
        "look" -> { val t0 = System.nanoTime(); val d = durum(200); tek("$d\n-- ${ms(t0)} ms") }
        "watch_until" -> izle(a.optString("text", ""), a.optDouble("timeout", 10.0).coerceIn(1.0, 30.0))
        "recent_screen" -> sonKareler()
        "ui_elements" -> tek(ogeListesi(200))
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
    private val ekranKilit = Object()
    @Volatile private var sonYakalama = 0L

    /** Sistem iki goruntu arasinda ~1/3 sn ister; arka plan ve arac cagrilari ayni kilidi kullanir. */
    private fun yakala(): Pair<Bitmap, String> = synchronized(ekranKilit) {
        val fark = 350 - (SystemClock.uptimeMillis() - sonYakalama)
        if (fark > 0) Thread.sleep(fark)
        try { yakalaIc() } finally { sonYakalama = SystemClock.uptimeMillis() }
    }

    private fun yakalaIc(): Pair<Bitmap, String> {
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

    private val ocrKilit = Object()

    private fun ocrMetni(b: Bitmap, sinir: Int): String = synchronized(ocrKilit) {
        val sonuc = Tasks.await(okuyucu.process(InputImage.fromBitmap(b, 0)), 20, TimeUnit.SECONDS)
        val satirlar = ArrayList<String>()
        for (blok in sonuc.textBlocks) for (satir in blok.lines) {
            val r = satir.boundingBox ?: continue
            val t = satir.text.trim()
            if (t.isEmpty()) continue
            satirlar.add("[${satirlar.size}] $t  (${r.centerX()},${r.centerY()})")
            if (satirlar.size >= sinir) break
        }
        satirlar.joinToString("\n").ifEmpty { "Ekranda yazi bulunamadi." }
    }

    private fun yaziOku(): JSONArray {
        val (b, yakalamaNot) = yakala()
        val t1 = System.nanoTime()
        val govde = ocrMetni(b, 300)
        return tek("$govde\n-- Koordinatlar ekran pikseli. Telefon suresi: $yakalamaNot, okuma ${ms(t1)} ms.")
    }

    // ---------------- canli mod ----------------
    // Son arac cagrisindan sonra 90 sn boyunca telefon ekrani kendisi izler: degisince (ekran oturunca)
    // kucuk bir kare saklar, agac bossa OCR'i onceden yapar. Boylece look/hareket cevaplari beklemeden gelir.
    @Volatile private var sonCagri = 0L
    private val arka = Executors.newSingleThreadScheduledExecutor()
    @Volatile private var canliGorev: java.util.concurrent.ScheduledFuture<*>? = null
    private val kareler = ArrayDeque<Triple<Long, String, Bitmap>>() // zaman, paket, kare
    @Volatile private var kareSurum = -1L
    @Volatile private var sonKare = 0L
    @Volatile private var ocrOnbellek: Pair<Long, String>? = null // olaySurum, metin
    private val CANLI_MS = 90_000L

    private fun canliBaslat() {
        if (canliGorev?.isDone == false) return
        canliGorev = arka.scheduleWithFixedDelay({ try { canliAdim() } catch (e: Throwable) {} },
            0, 400, TimeUnit.MILLISECONDS)
    }

    fun kapat() {
        canliGorev?.cancel(false)
        arka.shutdownNow()
        synchronized(kareler) { kareler.forEach { it.third.recycle() }; kareler.clear() }
    }

    private fun canliAdim() {
        val simdi = SystemClock.uptimeMillis()
        if (simdi - sonCagri > CANLI_MS) {
            synchronized(kareler) { kareler.forEach { it.third.recycle() }; kareler.clear() }
            ocrOnbellek = null
            kareSurum = -1
            canliGorev?.cancel(false)
            return
        }
        val surum = s.olaySurum
        if (surum == kareSurum) return
        if (simdi - s.sonOlay < 250 || simdi - sonKare < 1000) return // ekran oturmadi ya da cok sik
        val (b, _) = yakala()
        sonKare = SystemClock.uptimeMillis()
        kareSurum = surum
        if (seyrek()) ocrOnbellek = surum to ocrMetni(b, 200)
        val f = 700.0 / b.height
        val kucuk = Bitmap.createScaledBitmap(b, (b.width * f).toInt(), 700, true)
        if (kucuk !== b) b.recycle()
        synchronized(kareler) {
            kareler.addLast(Triple(System.currentTimeMillis(), s.sonPaket(), kucuk))
            while (kareler.size > 8) kareler.removeFirst().third.recycle()
        }
    }

    /** Erisilebilirlik agacinda okunacak yazi az mi (WebView/oyun/Flutter ekranlari)? */
    private fun seyrek(): Boolean = topla().count { it.metin.isNotBlank() || it.aciklama.isNotBlank() } < 8

    /** Son olaydan beri ekran durdu mu; en az "enAz" ms bekler, en fazla 2,5 sn. */
    private fun ekranOtursun(enAz: Long) {
        val bas = SystemClock.uptimeMillis()
        Thread.sleep(enAz)
        while (SystemClock.uptimeMillis() - bas < 2500) {
            if (SystemClock.uptimeMillis() - s.sonOlay >= 300) return
            Thread.sleep(80)
        }
    }

    /** Ekranin metin ozeti: oge listesi; agac bossa OCR (canli moddaysa onbellekten). */
    private fun durum(sinir: Int): String {
        val paket = "Uygulama: ${s.sonPaket()}"
        if (!seyrek()) return "$paket\n${ogeListesi(sinir)}"
        val surum = s.olaySurum
        ocrOnbellek?.let { (v, m) -> if (v == surum) return "$paket (OCR, hazir)\n$m" }
        val (b, _) = yakala()
        val m = ocrMetni(b, sinir)
        ocrOnbellek = surum to m
        val agac = ogeListesi(40)
        return "$paket (OCR)\n$m" + if (agac.startsWith("Ekranda okunabilir")) "" else "\n-- Erisilebilirlik ogeleri:\n$agac"
    }

    private fun izle(aranan: String, sureSn: Double): JSONArray {
        val bas = SystemClock.uptimeMillis()
        val bitis = bas + (sureSn * 1000).toLong()
        val ilkSurum = s.olaySurum
        val q = aranan.trim().lowercase()
        while (SystemClock.uptimeMillis() < bitis) {
            if (q.isEmpty()) {
                if (s.olaySurum != ilkSurum && SystemClock.uptimeMillis() - s.sonOlay >= 300) {
                    return tek("Ekran degisti (${SystemClock.uptimeMillis() - bas} ms).\n${durum(150)}")
                }
                Thread.sleep(120)
            } else {
                val agacta = topla().any { q in it.metin.lowercase() || q in it.aciklama.lowercase() }
                val d = if (agacta) durum(150) else if (seyrek()) durum(150) else null
                if (d != null && q in d.lowercase()) return tek("'$aranan' gorundu (${SystemClock.uptimeMillis() - bas} ms).\n$d")
                Thread.sleep(if (seyrek()) 700 else 200)
            }
        }
        return tek("Zaman doldu (${"%.0f".format(sureSn)} sn), " +
            (if (q.isEmpty()) "ekran degismedi." else "'$aranan' gorunmedi.") + "\n${durum(150)}")
    }

    private fun sonKareler(): JSONArray {
        val liste = synchronized(kareler) { kareler.map { Triple(it.first, it.second, it.third.copy(Bitmap.Config.ARGB_8888, false)) } }
            .ifEmpty {
                val (b, _) = yakala()
                val f = 700.0 / b.height
                listOf(Triple(System.currentTimeMillis(), s.sonPaket(), Bitmap.createScaledBitmap(b, (b.width * f).toInt(), 700, true)))
            }
        val w = liste[0].third.width
        val h = 700
        val sutun = minOf(liste.size, 4)
        val satir = (liste.size + 3) / 4
        val tuval = Bitmap.createBitmap(w * sutun, h * satir, Bitmap.Config.ARGB_8888)
        val c = Canvas(tuval)
        c.drawColor(Color.BLACK)
        val yazi = Paint().apply { color = Color.YELLOW; textSize = 30f; isAntiAlias = true; isFakeBoldText = true }
        val zemin = Paint().apply { color = Color.argb(170, 0, 0, 0) }
        val simdi = System.currentTimeMillis()
        val log = StringBuilder()
        liste.forEachIndexed { i, (zaman, paket, kare) ->
            val x = (i % 4) * w.toFloat()
            val y = (i / 4) * h.toFloat()
            c.drawBitmap(kare, x, y, null)
            val etiket = "#${i + 1}  -${"%.1f".format(java.util.Locale.US, (simdi - zaman) / 1000.0)}s"
            c.drawRect(x, y, x + w, y + 42, zemin)
            c.drawText(etiket, x + 8, y + 32, yazi)
            log.append("#${i + 1}: ${"%.1f".format(java.util.Locale.US, (simdi - zaman) / 1000.0)} sn once, $paket\n")
            kare.recycle()
        }
        val cikti = ByteArrayOutputStream()
        tuval.compress(Bitmap.CompressFormat.JPEG, 55, cikti)
        tuval.recycle()
        return JSONArray()
            .put(JSONObject().put("type", "image").put("mimeType", "image/jpeg")
                .put("data", Base64.encodeToString(cikti.toByteArray(), Base64.NO_WRAP)))
            .put(metin("Son ${liste.size} kare (soldan saga, eskiden yeniye; ekran degistikce en fazla saniyede 1). " +
                "Bu kareler kucuk: dokunmak icin look koordinatlarini kullan.\n$log"))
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

    private fun ogeListesi(sinir: Int): String {
        val satirlar = ArrayList<String>()
        for (o in topla()) {
            if (o.metin.isEmpty() && o.aciklama.isEmpty() && !o.tiklanir) continue
            val etiket = listOf(o.metin, o.aciklama).filter { it.isNotEmpty() }.joinToString(" | ")
                .ifEmpty { "#${o.kimlik}" }
            satirlar.add("[${satirlar.size}] $etiket  (${o.x},${o.y})${if (o.tiklanir) " [tikla]" else ""}")
            if (satirlar.size >= sinir) break
        }
        return satirlar.joinToString("\n").ifEmpty { "Ekranda okunabilir oge yok (gorsel kullan)." }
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
