package com.mnzv.telefonajan

import android.os.Handler
import android.os.Looper
import android.util.Log
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Worker'a giden kalici WebSocket baglantisi. Koparsa kendini yeniden kurar.
 * Gelen mesaj: {"k": "...", "m": <JSON-RPC istek ya da dizi>}
 * Giden cevap: {"k": "...", "r": <JSON-RPC cevap ya da dizi>}
 */
class Baglanti(private val adres: () -> String, private val araclar: Araclar) {
    companion object {
        const val TAG = "TelefonAjan"
        @Volatile var durum: String = "kapali"
            private set
    }

    private val istemci = OkHttpClient.Builder()
        .pingInterval(25, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .connectTimeout(20, TimeUnit.SECONDS)
        .build()
    private val isci = Executors.newSingleThreadExecutor()
    private val ana = Handler(Looper.getMainLooper())
    @Volatile private var ws: WebSocket? = null
    @Volatile private var calisiyor = false
    private var bekleme = 2000L
    @Volatile private var aktifNesil = 0

    fun baslat() {
        if (calisiyor) return
        calisiyor = true
        baglan()
    }

    fun durdur() {
        calisiyor = false
        ana.removeCallbacksAndMessages(null)
        aktifNesil++
        ws?.close(1000, "durduruldu")
        ws = null
        durum = "kapali"
    }

    /** Ag geri geldiginde beklemeden yeniden dene. */
    fun hemenDene() {
        if (!calisiyor || durum == "bagli") return
        ana.removeCallbacksAndMessages(null)
        bekleme = 2000L
        baglan()
    }

    private fun baglan() {
        if (!calisiyor) return
        durum = "baglaniyor"
        val istek = try { Request.Builder().url(adres()).build() } catch (e: Exception) {
            durum = "adres hatali"; return
        }
        val nesil = ++aktifNesil
        ws?.cancel()
        ws =istemci.newWebSocket(istek, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (nesil != aktifNesil) return
                durum = "bagli"
                bekleme = 2000L
                Log.i(TAG, "baglandi")
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                isci.execute { isle(webSocket, text) }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (nesil == aktifNesil) yenidenDene("kapandi: $reason")
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (nesil == aktifNesil) yenidenDene("hata: ${response?.code ?: t.javaClass.simpleName}")
            }
        })
    }

    private fun yenidenDene(neden: String) {
        Log.w(TAG, neden)
        if (!calisiyor) return
        durum = "yeniden deneniyor ($neden)"
        ana.removeCallbacksAndMessages(null)
        ana.postDelayed({ baglan() }, bekleme)
        bekleme = (bekleme * 2).coerceAtMost(30000L)
    }

    private fun isle(webSocket: WebSocket, text: String) {
        val o = try { JSONObject(text) } catch (e: Exception) { return }
        val k = o.optString("k")
        val m = o.opt("m")
        val cevap: Any? = when (m) {
            is JSONArray -> JSONArray().also { dizi ->
                for (i in 0 until m.length()) araclar.isle(m.getJSONObject(i))?.let { dizi.put(it) }
            }
            is JSONObject -> araclar.isle(m)
            else -> null
        }
        if (o.optBoolean("cevapsiz") || cevap == null) return
        webSocket.send(JSONObject().put("k", k).put("r", cevap).toString())
    }
}
