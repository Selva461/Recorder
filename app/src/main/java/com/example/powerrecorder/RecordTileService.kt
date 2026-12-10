package com.example.powerrecorder

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/** Quick Settings tile: one tap from the notification shade to start/stop recording. */
class RecordTileService : TileService() {

    override fun onStartListening() = update()

    override fun onClick() {
        if (RecorderState.serviceRunning.value) {
            startService(
                Intent(this, PowerButtonService::class.java)
                    .setAction(PowerButtonService.ACTION_TOGGLE_RECORDING)
            )
            Handler(Looper.getMainLooper()).postDelayed({ update() }, 400)
        } else {
            // The listener is off; open the app so it can be turned on.
            val intent = Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (Build.VERSION.SDK_INT >= 34) {
                startActivityAndCollapse(
                    PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE)
                )
            } else {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(intent)
            }
        }
    }

    private fun update() {
        val tile = qsTile ?: return
        val recording = RecorderState.recording.value
        tile.state = if (recording) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = if (recording) "Stop recording" else "Record"
        tile.updateTile()
    }
}
