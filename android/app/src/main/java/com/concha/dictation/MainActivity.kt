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
import kotlin.math.sqrt

/**
 * Concha for Android, step 2a: one screen with a button.
 * Tap it, talk, tap again. Whisper (running on the phone) turns what you said into text
 * and shows it. No Claude cleanup yet; that is the next step.
 */
class MainActivity : Activity() {

    private val sampleRate = 16000          // Whisper wants 16,000 samples a second
    private lateinit var button: Button
    private lateinit var status: TextView

    @Volatile private var recording = false
    private lateinit var model: SpeechModel
    @Volatile private var busy = false      // downloading the model or turning speech into text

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

        model = SpeechModel(this)
        if (!model.isDownloaded()) downloadModel()
    }

    /** First launch only: fetch the speech model (about 200 MB), then keep it. */
    private fun downloadModel() {
        busy = true
        button.isEnabled = false
        status.text = "Downloading the speech model (one time, about 200 MB).\nKeep this screen open."
        thread {
            try {
                model.download { pct ->
                    runOnUiThread { status.text = "Downloading the speech model: $pct%\nKeep this screen open." }
                }
                runOnUiThread { status.text = "Ready. Tap the button, talk, tap again." }
            } catch (e: Exception) {
                runOnUiThread { status.text = "Download failed: ${e.message}\nClose and reopen Concha to try again." }
            } finally {
                busy = false
                runOnUiThread { button.isEnabled = true }
            }
        }
    }

    private fun onButton() {
        if (busy) return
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
            val all = ArrayList<Float>()              // everything we heard, as numbers between -1 and 1
            var loudSlices = 0                        // 50 ms slices that are clearly speech
            var loudest = 0.0
            mic.startRecording()
            while (recording) {
                val n = mic.read(chunk, 0, chunk.size)
                if (n <= 0) continue
                var sum = 0.0
                for (i in 0 until n) { val v = chunk[i] / 32768.0; all.add(v.toFloat()); sum += v * v }
                val rms = sqrt(sum / n)
                loudest = maxOf(loudest, rms)
                if (rms > 0.012) loudSlices++
            }
            mic.stop()
            mic.release()
            val seconds = all.size / sampleRate.toDouble()
            // Same safety rule as the Mac app: if it was basically silence, do NOT ask Whisper,
            // because Whisper invents words (like "Thank you") when it is given silence.
            if (loudSlices < 4) {
                runOnUiThread {
                    button.text = "Start talking"
                    status.text = "Didn't hear anything. (%.1f seconds, loudest %.3f)".format(seconds, loudest)
                }
                return@thread
            }
            busy = true
            runOnUiThread { button.text = "Start talking"; status.text = "Writing it out..." }
            val started = System.currentTimeMillis()
            val text = try {
                model.transcribe(all.toFloatArray())
            } catch (e: Exception) {
                "Problem: ${e.message}\n(${model.describeFiles()})"
            }
            val took = (System.currentTimeMillis() - started) / 1000.0
            busy = false
            runOnUiThread {
                status.text = "$text\n\n(%.1f s of speech, written in %.1f s)".format(seconds, took)
            }
        }
    }
}
