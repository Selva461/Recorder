package com.example.powerrecorder

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private lateinit var status: TextView
    private lateinit var toggleBtn: Button
    private lateinit var list: LinearLayout
    private var player: MediaPlayer? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = (16 * resources.displayMetrics.density).toInt()

        status = TextView(this).apply { textSize = 18f; setPadding(0, 0, 0, pad) }
        toggleBtn = Button(this).apply { setOnClickListener { onToggleService() } }
        val help = TextView(this).apply {
            text = "When enabled, press the power button 3 times quickly (within 3 s) " +
                "to start recording. Press 3 times again to stop.\n\n" +
                "Feedback: 1 long buzz = started, 2 short buzzes = stopped.\n" +
                "Tip: disable battery optimisation for this app so it keeps running."
            setPadding(0, pad, 0, pad)
        }
        val header = TextView(this).apply { text = "Recordings (tap to play/stop)"; textSize = 16f }
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
            addView(status); addView(toggleBtn); addView(help); addView(header); addView(list)
        }
        setContentView(ScrollView(this).apply { addView(root) })
        requestPermissions()
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    override fun onDestroy() {
        player?.release()
        super.onDestroy()
    }

    private fun requestPermissions() {
        val perms = mutableListOf(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= 33) perms += Manifest.permission.POST_NOTIFICATIONS
        val missing = perms.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) requestPermissions(missing.toTypedArray(), 1)
    }

    private fun onToggleService() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(this, "Microphone permission is required", Toast.LENGTH_LONG).show()
            requestPermissions()
            return
        }
        val intent = Intent(this, PowerButtonService::class.java)
        if (PowerButtonService.isRunning) {
            startService(intent.setAction(PowerButtonService.ACTION_STOP_SERVICE))
        } else {
            // Must be started while the app is on screen so Android lets it use the mic later.
            startForegroundService(intent)
        }
        status.postDelayed({ refresh() }, 300)
    }

    private fun refresh() {
        val running = PowerButtonService.isRunning
        status.text = when {
            PowerButtonService.isRecording -> "● RECORDING"
            running -> "✅ Listening for 3 power presses"
            else -> "⏸ Disabled"
        }
        toggleBtn.text = if (running) "Disable" else "Enable power-button recording"

        list.removeAllViews()
        val files = PowerButtonService.recordingsDir(this).listFiles()
            ?.sortedByDescending { it.lastModified() }.orEmpty()
        if (files.isEmpty()) list.addView(TextView(this).apply { text = "No recordings yet" })
        files.forEach { f ->
            list.addView(Button(this).apply {
                text = "${f.name}  (${f.length() / 1024} KB)"
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                isAllCaps = false
                setOnClickListener { play(f.absolutePath) }
                setOnLongClickListener { f.delete(); refresh(); true }
            })
        }
    }

    private fun play(path: String) {
        player?.let { it.release(); player = null; return }
        player = MediaPlayer().apply {
            setDataSource(path)
            setOnCompletionListener { it.release(); player = null }
            prepare(); start()
        }
    }
}
