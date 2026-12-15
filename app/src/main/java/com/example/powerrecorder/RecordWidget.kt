package com.example.powerrecorder

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.view.View
import android.widget.RemoteViews

/**
 * Home-screen widget: one tap starts or stops a recording, with a live timer while recording.
 *
 * When the listener is running, the tap goes straight to it. Otherwise the tap opens the app
 * for a moment, because Android only lets the microphone start from the foreground.
 */
class RecordWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = update(context)

    companion object {
        const val EXTRA_TOGGLE_RECORD = "com.example.powerrecorder.extra.TOGGLE_RECORD"

        fun update(context: Context) {
            val manager = AppWidgetManager.getInstance(context) ?: return
            val ids = runCatching {
                manager.getAppWidgetIds(ComponentName(context, RecordWidget::class.java))
            }.getOrNull() ?: return
            if (ids.isEmpty()) return

            val recording = RecorderState.recording.value
            val paused = RecorderState.paused.value
            val views = RemoteViews(context.packageName, R.layout.widget_record)

            views.setInt(
                R.id.widget_button, "setBackgroundResource",
                if (recording) R.drawable.widget_button_rec else R.drawable.widget_button_idle
            )
            views.setImageViewResource(R.id.widget_icon, if (recording) R.drawable.ic_stop_white else R.drawable.ic_mic)
            if (recording) {
                val base = SystemClock.elapsedRealtime() - RecorderState.elapsedMs()
                views.setChronometer(R.id.widget_timer, base, null, !paused)
                views.setViewVisibility(R.id.widget_timer, View.VISIBLE)
                views.setTextViewText(R.id.widget_status, if (paused) "Paused · tap to stop" else "Recording · tap to stop")
            } else {
                views.setViewVisibility(R.id.widget_timer, View.GONE)
                views.setTextViewText(R.id.widget_status, "Tap to record")
            }

            val tap = if (RecorderState.serviceRunning.value) {
                PendingIntent.getForegroundService(
                    context, 30,
                    Intent(context, PowerButtonService::class.java).setAction(PowerButtonService.ACTION_TOGGLE_RECORDING),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                )
            } else {
                PendingIntent.getActivity(
                    context, 31,
                    Intent(context, MainActivity::class.java)
                        .putExtra(EXTRA_TOGGLE_RECORD, true)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                )
            }
            views.setOnClickPendingIntent(R.id.widget_root, tap)
            views.setOnClickPendingIntent(R.id.widget_button, tap)
            runCatching { manager.updateAppWidget(ids, views) }
        }
    }
}
