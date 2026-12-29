package com.mnzv.telefonajan

import android.content.Context
import android.util.Base64
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.TimeUnit

/**
 * GitHub'siz kurulum: kullanicinin Cloudflare API anahtariyla, uygulamanin icindeki Worker kodunu
 * (assets/worker.js) kullanicinin kendi Cloudflare hesabina yukler. API anahtari SAKLANMAZ;
 * sadece bu kurulum icin kullanilir. Gizli token telefonda uretilir, Worker'a sadece SHA-256 ozeti gider.
 */
class SunucuKurulum(private val c: Context, private val ilerleme: (String) -> Unit) {
    companion object {
        const val WORKER_ADI = "tajan"
        private const val API = "https://api.cloudflare.com/client/v4"

        /** Gerekli izinleri hazir secili getiren anahtar olusturma sayfasi. */
        const val ANAHTAR_SAYFASI = "https://dash.cloudflare.com/profile/api-tokens?" +
            "permissionGroupKeys=%5B%7B%22key%22%3A%22workers_scripts%22%2C%22type%22%3A%22edit%22%7D%2C" +
            "%7B%22key%22%3A%22account_settings%22%2C%22type%22%3A%22read%22%7D%5D" +
            "&name=TelefonAjan%20kurulum&accountId=*&zoneId=all"
    }

    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()

    class Hata(m: String) : Exception(m)

    private fun istek(anahtar: String, yontem: String, yol: String, govde: RequestBody? = null): JSONObject {
        val r = Request.Builder().url(API + yol).header("Authorization", "Bearer $anahtar")
            .method(yontem, govde).build()
        http.newCall(r).execute().use { cevap ->
            val metin = cevap.body?.string() ?: ""
            val o = try { JSONObject(metin) } catch (e: Exception) {
                throw Hata("Cloudflare beklenmeyen cevap verdi (HTTP ${cevap.code}).")
            }
            return o
        }
    }

    private fun hataMetni(o: JSONObject): String {
        val e = o.optJSONArray("errors") ?: return "bilinmeyen hata"
        return (0 until e.length()).joinToString("; ") { e.getJSONObject(it).let { x -> "${x.optInt("code")}: ${x.optString("message")}" } }
    }

    private fun tamam(o: JSONObject, ne: String): JSONObject {
        if (!o.optBoolean("success")) throw Hata("$ne başarısız: ${hataMetni(o)}")
        return o
    }

    /** Kurar ve worker adresini dondurur. Uzun surer: arka planda cagir. */
    fun kur(anahtarHam: String): String {
        // Yapistirilan metinden anahtari ayikla: bosluk/gorunmez karakter, "Bearer " ya da
        // Cloudflare'in gosterdigi curl ornegi yapistirilsa bile en uzun anahtar parcasini al.
        val temiz = anahtarHam.replace(Regex("[\\u200B-\\u200D\\uFEFF]"), "")
        val anahtar = Regex("[A-Za-z0-9_\\-]{30,}").findAll(temiz).map { it.value }.maxByOrNull { it.length }
            ?: throw Hata("API anahtarı bulunamadı. Cloudflare'de \"Kopyala\" ile sadece anahtarı kopyalayıp yapıştır.")

        ilerleme("Anahtar alındı (${anahtar.take(5)}…, ${anahtar.length} karakter). Cloudflare hesabı bulunuyor…")
        val hesaplar = tamam(istek(anahtar, "GET", "/accounts?per_page=5"),
            "Hesap listesi (${anahtar.take(5)}…, ${anahtar.length} karakter)").optJSONArray("result")
        if (hesaplar == null || hesaplar.length() == 0)
            throw Hata("Bu anahtarla hesap görünmüyor. Anahtarda 'Account Settings: Read' izni olmalı.")
        val hesap = hesaplar.getJSONObject(0).getString("id")

        ilerleme("Gizli anahtar üretiliyor…")
        val token = yeniToken()
        val ozet = sha256(token)
        val kod = c.assets.open("worker.js").use { it.readBytes() }

        ilerleme("Sunucu yükleniyor…")
        fun yukle(gocIle: Boolean): JSONObject {
            val meta = JSONObject()
                .put("main_module", "worker.js")
                .put("compatibility_date", "2025-04-01")
                .put("bindings", JSONArray()
                    .put(JSONObject().put("type", "durable_object_namespace").put("name", "TELEFON").put("class_name", "Telefon"))
                    .put(JSONObject().put("type", "plain_text").put("name", "HASH").put("text", ozet))
                    .put(JSONObject().put("type", "plain_text").put("name", "CLAUDE_ONLY").put("text", "1")))
            if (gocIle) meta.put("migrations", JSONObject().put("new_tag", "v1").put("new_sqlite_classes", JSONArray().put("Telefon")))
            val govde = MultipartBody.Builder().setType(MultipartBody.FORM)
                .addFormDataPart("metadata", null, meta.toString().toRequestBody("application/json".toMediaType()))
                .addFormDataPart("worker.js", "worker.js", kod.toRequestBody("application/javascript+module".toMediaType()))
                .build()
            return istek(anahtar, "PUT", "/accounts/$hesap/workers/scripts/$WORKER_ADI", govde)
        }
        var y = yukle(true)
        if (!y.optBoolean("success") && Regex("migration|tag", RegexOption.IGNORE_CASE).containsMatchIn(hataMetni(y))) {
            y = yukle(false) // daha once kurulmus: Durable Object zaten var, sadece kodu/anahtari guncelle
        }
        tamam(y, "Sunucu yükleme")

        ilerleme("workers.dev adresi açılıyor…")
        var alt = istek(anahtar, "GET", "/accounts/$hesap/workers/subdomain").optJSONObject("result")?.optString("subdomain").orEmpty()
        if (alt.isEmpty()) {
            val oneri = "tajan-" + yeniToken().lowercase().filter { it in 'a'..'z' || it in '0'..'9' }.take(6)
            tamam(istek(anahtar, "PUT", "/accounts/$hesap/workers/subdomain",
                JSONObject().put("subdomain", oneri).toString().toRequestBody("application/json".toMediaType())), "workers.dev alt alan adı")
            alt = oneri
        }
        tamam(istek(anahtar, "POST", "/accounts/$hesap/workers/scripts/$WORKER_ADI/subdomain",
            JSONObject().put("enabled", true).put("previews_enabled", false).toString()
                .toRequestBody("application/json".toMediaType())), "workers.dev adresini açma")

        val adres = "https://$WORKER_ADI.$alt.workers.dev"
        Ayarlar.kaydet(c, adres, token)
        ilerleme("Tamam: $adres")
        return adres
    }

    private fun yeniToken(): String {
        val b = ByteArray(32).also { SecureRandom().nextBytes(it) }
        return Base64.encodeToString(b, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
    }

    private fun sha256(s: String) = MessageDigest.getInstance("SHA-256").digest(s.toByteArray())
        .joinToString("") { "%02x".format(it) }
}
