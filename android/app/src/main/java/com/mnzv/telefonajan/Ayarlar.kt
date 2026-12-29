package com.mnzv.telefonajan

import android.content.Context

/** Baglanti ayarlari: worker adresi (https://...workers.dev) ve gizli token. */
object Ayarlar {
    private const val DOSYA = "ayarlar"

    fun adres(c: Context): String =
        c.getSharedPreferences(DOSYA, Context.MODE_PRIVATE).getString("adres", "") ?: ""

    fun token(c: Context): String =
        c.getSharedPreferences(DOSYA, Context.MODE_PRIVATE).getString("token", "") ?: ""

    fun kaydet(c: Context, adres: String, token: String) {
        c.getSharedPreferences(DOSYA, Context.MODE_PRIVATE).edit()
            .putString("adres", adres.trim().trimEnd('/'))
            .putString("token", token.trim())
            .apply()
    }

    fun hazir(c: Context) = adres(c).startsWith("https://") && token(c).length >= 20

    /** https://x.workers.dev + token -> wss://x.workers.dev/ws/token */
    fun wsAdresi(c: Context) = adres(c).replaceFirst("https://", "wss://") + "/ws/" + token(c)

    /** Claude'a eklenecek baglayici adresi. */
    fun mcpAdresi(c: Context) = adres(c) + "/mcp/" + token(c)
}
