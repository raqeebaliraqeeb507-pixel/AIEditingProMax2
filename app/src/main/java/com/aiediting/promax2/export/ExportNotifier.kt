package com.aiediting.promax2.export

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.aiediting.promax2.R

/** Export progress notification with a Cancel action. */
internal class ExportNotifier(private val context: Context, private val onCancel: () -> Unit) {
    private val action = "${context.packageName}.CANCEL_EXPORT"
    private val manager = NotificationManagerCompat.from(context)
    private var last = -1
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) = onCancel()
    }

    init {
        if (Build.VERSION.SDK_INT >= 26) context.getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel("export", "Video export", NotificationManager.IMPORTANCE_LOW))
        ContextCompat.registerReceiver(context, receiver, IntentFilter(action), ContextCompat.RECEIVER_NOT_EXPORTED)
        progress(0f)
    }

    private fun builder(title: String) = NotificationCompat.Builder(context, "export")
        .setSmallIcon(R.drawable.ic_launcher_fg).setContentTitle(title).setOnlyAlertOnce(true)

    private fun post(b: NotificationCompat.Builder) {
        runCatching { if (manager.areNotificationsEnabled()) manager.notify(ID, b.build()) }
    }

    @Synchronized
    fun progress(p: Float) {
        val pct = (p * 100).toInt()
        if (pct == last) return
        last = pct
        val cancel = PendingIntent.getBroadcast(
            context, 0, Intent(action).setPackage(context.packageName), PendingIntent.FLAG_IMMUTABLE
        )
        post(builder("Exporting video $pct%").setProgress(100, pct, false).setOngoing(true).addAction(0, "Cancel", cancel))
    }

    @Synchronized
    fun close(success: Boolean) {
        last = 101
        runCatching { context.unregisterReceiver(receiver) }
        if (success) post(builder("Export finished")) else runCatching { manager.cancel(ID) }
    }

    private companion object {
        const val ID = 4201
    }
}
