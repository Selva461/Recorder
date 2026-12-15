package com.example.powerrecorder

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.app.Notification

/**
 * Android only lets the app use the microphone in the background if the listener was started
 * while the app was open. After a reboot, an app update, or if Android stopped the listener,
 * it can't restart itself, so we show a notification: one tap opens the app, which restarts it.
 */
object TriggerReminder {
    private const val CHANNEL_ID = "trigger_reminder"
    private const val NOTIFICATION_ID = 4

    fun show(context: Context) {
        AppSettings.init(context)
        if (!AppSettings.listenerEnabled.value) return
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Trigger reminders", NotificationManager.IMPORTANCE_DEFAULT)
        )
        val open = PendingIntent.getActivity(
            context, 10, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE
        )
        val n = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_mic)
            .setContentTitle("Quick-record trigger is off")
            .setContentText("Tap to turn it back on")
            .setStyle(Notification.BigTextStyle().bigText(
                "Android stopped the background listener (for example after a restart). " +
                    "Tap to open Power Recorder; the trigger turns back on automatically."
            ))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        runCatching { nm.notify(NOTIFICATION_ID, n) }
    }

    fun cancel(context: Context) {
        context.getSystemService(NotificationManager::class.java)?.cancel(NOTIFICATION_ID)
    }
}

/** After a reboot or an app update, remind the user to turn the trigger back on. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> TriggerReminder.show(context)
        }
    }
}
