package cz.skigroup.app

import android.app.*
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat

/** Drží aplikaci na pozadí, aby zprávy od party chodily i bez lyžování. Polohu nesleduje. */
class ListenService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel("listen", "Čekání na zprávy", NotificationManager.IMPORTANCE_MIN))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val note = NotificationCompat.Builder(this, "listen").setSmallIcon(R.drawable.ic_mountain)
            .setContentTitle("Skigroup čeká na zprávy").setContentIntent(open).setOngoing(true).build()
        try {
            ServiceCompat.startForeground(this, 2, note,
                if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0)
        } catch (e: Exception) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (!Group.background || Group.code.value.isEmpty()) {
            stopSelf()
            return START_NOT_STICKY
        }
        Group.online(true)
        return START_STICKY
    }

    companion object {
        /** Spustí nebo zastaví službu podle nastavení. */
        fun sync(c: Context) {
            val intent = Intent(c, ListenService::class.java)
            if (Group.background && Group.code.value.isNotEmpty()) runCatching { c.startForegroundService(intent) }
            else c.stopService(intent)
        }
    }
}

/** Po restartu telefonu nebo aktualizaci aplikace se čekání na zprávy obnoví. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) ListenService.sync(context)
    }
}
