package com.concha.dictation

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.concurrent.thread
import kotlin.math.abs

/**
 * Concha for Android, step 1: one screen with a button.
 * Tap it, talk, tap again. It reports how long you talked and how loud,
 * which proves the microphone works. No speech-to-text or AI yet.
 */
class MainActivity : Activity() {

    private val sampleRate = 16000          // Whisper wants 16,000 samples a second
    private lateinit var button: Button
    private lateinit var status: TextView

    @Volatile private var recording = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val orange = Color.parseColor("#E8571A")
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#0A0A0B"))
            setPadding(48, 48, 48, 48)
        }
        val title = TextView(this).apply {
            text = "Concha"
            textSize = 34f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
        }
        status = TextView(this).apply {
            text = "Tap the button, talk, tap again."
            textSize = 16f
            setTextColor(Color.parseColor("#9A9AA3"))
            gravity = Gravity.CENTER
            setPadding(0, 24, 0, 48)
        }
        button = Button(this).apply {
            text = "Start talking"
            textSize = 18f
            setTextColor(Color.WHITE)
            setBackgroundColor(orange)
            setOnClickListener { onButton() }
        }
        layout.addView(title)
        layout.addView(status)
        layout.addView(button)
        setContentView(layout)
    }

    private fun onButton() {
        if (recording) {
            recording = false                      // the recording thread sees this and stops
            return
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
            return
        }
        startRecording()
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, results: IntArray) {
        if (code == 1 && results.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
            startRecording()
        } else {
            status.text = "Concha needs the microphone to hear you."
        }
    }

    private fun startRecording() {
        recording = true
        button.text = "Stop"
        status.text = "Listening..."
        thread {
            val minBuffer = AudioRecord.getMinBufferSize(
                sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
            )
            val mic = AudioRecord(
                MediaRecorder.AudioSource.MIC, sampleRate,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, minBuffer * 2
            )
            val chunk = ShortArray(sampleRate / 20)   // 50 ms at a time, like the Mac app
            var total = 0L
            var loudest = 0.0
            mic.startRecording()
            while (recording) {
                val n = mic.read(chunk, 0, chunk.size)
                if (n <= 0) continue
                total += n
                var sum = 0.0
                for (i in 0 until n) sum += abs(chunk[i] / 32768.0)
                loudest = maxOf(loudest, sum / n)
            }
            mic.stop()
            mic.release()
            val seconds = total / sampleRate.toDouble()
            runOnUiThread {
                button.text = "Start talking"
                status.text = "Heard %.1f seconds.\nLoudest moment: %.3f".format(seconds, loudest)
            }
        }
    }
}
