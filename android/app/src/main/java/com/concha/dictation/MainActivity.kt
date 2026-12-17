package com.concha.dictation

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.text.InputType
import android.widget.EditText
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
 * Concha for Android, step 2b: one screen with a button.
 * Tap it, talk, tap again. Whisper (on the phone) turns your voice into text, Claude cleans
 * the text up (only text is sent), and the result is copied to the clipboard so you can paste it.
 */
class MainActivity : Activity() {

    private val sampleRate = 16000          // Whisper wants 16,000 samples a second
    private lateinit var button: Button
    private lateinit var status: TextView

    @Volatile private var recording = false
    // Words Whisper tends to invent out of faint noise (same idea as the Mac app).
    private val PHANTOMS = setOf("thank you", "thanks for watching", "you", "bye", "thanks")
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
        val keyButton = TextView(this).apply {
            text = "Claude key"
            textSize = 15f
            setTextColor(orange)
            gravity = Gravity.CENTER
            setPadding(0, 48, 0, 24)
            setOnClickListener { askForKey() }
        }
        layout.addView(keyButton)
        setContentView(layout)

        model = SpeechModel(this)
        if (!model.isDownloaded()) downloadModel()
    }

    /** Your Claude key lives only in this app's private storage on the phone. */
    private fun savedKey() = getSharedPreferences("concha", MODE_PRIVATE).getString("claude_key", "") ?: ""

    private fun askForKey() {
        val input = EditText(this).apply {
            hint = if (savedKey().isEmpty()) "Paste your Claude key" else "A key is saved. Paste a new one to replace it."
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine(true)
        }
        AlertDialog.Builder(this)
            .setTitle("Claude key")
            .setMessage("Used only to clean up your text. Stays on this phone.")
            .setView(input)
            .setPositiveButton("Save") { _, _ ->
                val key = input.text.toString().trim()
                if (key.isNotEmpty()) {
                    getSharedPreferences("concha", MODE_PRIVATE).edit().putString("claude_key", key).apply()
                    status.text = "Key saved."
                }
            }
            .setNeutralButton("Remove") { _, _ ->
                getSharedPreferences("concha", MODE_PRIVATE).edit().remove("claude_key").apply()
                status.text = "Key removed."
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun copyToClipboard(text: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("Concha", text))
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
            val raw = try {
                model.transcribe(all.toFloatArray())
            } catch (e: Exception) {
                busy = false
                runOnUiThread { status.text = "Problem: ${e.message}\n(${model.describeFiles()})" }
                return@thread
            }
            val whisperTook = (System.currentTimeMillis() - started) / 1000.0

            // Whisper sometimes writes a made-up phrase for faint noise. Drop the common ones.
            if (raw.isBlank() || raw.trim(' ', '.', '!', '?', ',').lowercase() in PHANTOMS) {
                busy = false
                runOnUiThread { status.text = "Didn't catch any words." }
                return@thread
            }

            val key = savedKey()
            if (key.isEmpty()) {
                copyToClipboard(raw)
                busy = false
                runOnUiThread {
                    status.text = "$raw\n\nCopied (not cleaned up: tap \"Claude key\" below to add your key)."
                }
                return@thread
            }
            runOnUiThread { status.text = "Cleaning it up..." }
            val cleaned = try {
                Cleaner.clean(key, raw)
            } catch (e: Exception) {
                copyToClipboard(raw)
                busy = false
                runOnUiThread {
                    status.text = "$raw\n\nCopied the uncleaned text. Cleanup failed: ${e.message}"
                }
                return@thread
            }
            copyToClipboard(cleaned)
            val total = (System.currentTimeMillis() - started) / 1000.0
            busy = false
            runOnUiThread {
                status.text = "$cleaned\n\nCopied. Paste it anywhere.\n(writing %.1f s, total %.1f s)".format(whisperTook, total)
            }
        }
    }
}
