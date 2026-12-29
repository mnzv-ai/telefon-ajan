package com.mnzv.telefonajan

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Settings

/**
 * Uygulama guncellendiginde ya da telefon yeniden basladiginda erisilebilirlik servisi kapalysa
 * (bazi Xiaomi surumleri guncellemede kapatiyor) bildirimle haber verir.
 */
class GuncellemeAlici : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        if (i.action != Intent.ACTION_MY_PACKAGE_REPLACED && i.action != Intent.ACTION_BOOT_COMPLETED) return
        uyarGerekirse(c)
    }

    companion object {
        private const val KANAL = "uyari"

        fun servisAcik(c: Context): Boolean {
            val l = Settings.Secure.getString(c.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
            return l.split(':').any { it.equals("${c.packageName}/${AjanService::class.java.name}", true) ||
                it.equals("${c.packageName}/.AjanService", true) }
        }

        fun uyarGerekirse(c: Context) {
            if (servisAcik(c) || !Ayarlar.hazir(c)) return
            val nm = c.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(KANAL, "TelefonAjan uyarıları", NotificationManager.IMPORTANCE_HIGH))
            val pi = PendingIntent.getActivity(c, 0,
                Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE)
            val n = android.app.Notification.Builder(c, KANAL)
                .setSmallIcon(R.drawable.ic_on)
                .setContentTitle("TelefonAjan kapalı")
                .setContentText("Claude telefonunu kullanamıyor. Dokun ve erişilebilirlikte TelefonAjan'ı yeniden aç.")
                .setContentIntent(pi).setAutoCancel(true).build()
            try { nm.notify(1, n) } catch (e: SecurityException) {}
        }
    }
}
