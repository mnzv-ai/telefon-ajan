package com.mnzv.telefonajan

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.view.accessibility.AccessibilityEvent

/**
 * Erisilebilirlik servisi: sistem tarafindan ayakta tutulur. Acildiginda worker'a baglanir,
 * Claude'dan gelen arac cagrilarini (ekran okuma, dokunma, ekran goruntusu) yerine getirir.
 */
class AjanService : AccessibilityService() {
    companion object {
        @Volatile var aktif: AjanService? = null
            private set
    }

    /** Ekran her degistiginde artar; canli mod ve "ekran oturdu mu" kontrolu icin. */
    @Volatile var olaySurum: Long = 0
        private set
    @Volatile var sonOlay: Long = 0
        private set

    private var baglanti: Baglanti? = null
    private var araclar: Araclar? = null
    @Volatile private var paket: String = ""
    private var agDinleyici: ConnectivityManager.NetworkCallback? = null

    fun sonPaket(): String = rootInActiveWindow?.packageName?.toString()?.takeIf { it.isNotEmpty() } ?: paket

    override fun onServiceConnected() {
        aktif = this
        yenidenBaslat()
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        agDinleyici = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { baglanti?.hemenDene() }
        }.also { cm.registerDefaultNetworkCallback(it) }
    }

    /** Ayarlar degisince (ya da ilk acilista) baglantiyi kur. */
    fun yenidenBaslat() {
        baglanti?.durdur()
        baglanti = null
        araclar?.kapat()
        araclar = null
        if (!Ayarlar.hazir(this)) return
        val a = Araclar(this).also { araclar = it }
        baglanti = Baglanti({ Ayarlar.wsAdresi(this) }, a).also { it.baslat() }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        if (event.packageName?.toString() != packageName) {
            olaySurum++
            sonOlay = android.os.SystemClock.uptimeMillis()
        }
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            event.packageName?.toString()?.let { if (it.isNotEmpty()) paket = it }
        }
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        agDinleyici?.let {
            try { (getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager).unregisterNetworkCallback(it) } catch (e: Exception) {}
        }
        baglanti?.durdur()
        araclar?.kapat()
        aktif = null
        super.onDestroy()
    }
}
