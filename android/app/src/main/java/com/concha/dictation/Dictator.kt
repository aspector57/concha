package com.concha.dictation

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlin.concurrent.thread
import kotlin.math.sqrt

/** What came out of one dictation. [text] is null when there is nothing to type. */
data class Outcome(val text: String?, val note: String, val cleaned: Boolean = false,
                   val speechSeconds: Double = 0.0, val totalSeconds: Double = 0.0, val model: String = "",
                   val raw: String = "", val loudest: Double = 0.0, val audio: FloatArray? = null,
                   val emailApp: String? = null)

/**
 * The whole dictation pipeline, shared by the app screen and the floating button:
 * record -> Whisper (on the phone) -> Claude cleanup (text only) -> result.
 */
class Dictator(context: Context) {

    private val context = context.applicationContext
    private val sampleRate = 16000          // Whisper wants 16,000 samples a second
    private val audio = ArrayList<Float>()  // everything heard, as numbers between -1 and 1
    private var loudSlices = 0              // 50 ms slices that are clearly speech
    private var loudest = 0.0
    private var recorder: Thread? = null
    private var contextApp: String? = null

    @Volatile var isRecording = false; private set
    @Volatile var isWorking = false; private set
    /** How loud it is right now (0 to about 0.3), for the moving sound-wave on the main screen. */
    @Volatile var level = 0.0; private set

    // Words Whisper tends to invent out of faint noise (same idea as the Mac app).
    private val phantoms = setOf("thank you", "thanks for watching", "you", "bye", "thanks")

    /** True for text that is not speech: blank, a stock phantom phrase, or only a Whisper marker
     *  like [BLANK_AUDIO], [MUSIC] or (silence) (sometimes cut off, e.g. "[BLANK_"). */
    private fun isPhantom(text: String): Boolean {
        val t = text.trim(' ', '.', ',', '!', '?', ';', ':', '"', '\'')
        if (t.isBlank() || t.lowercase() in phantoms) return true
        return t.replace(Regex("\\[[^\\]]*\\]?|\\([^)]*\\)?"), "").isBlank()
    }

    companion object {
        /** The most recent dictation, from either the button or the floating logo. */
        @Volatile var last: Outcome? = null
    }

    fun savedKey(): String =
        context.getSharedPreferences("concha", Context.MODE_PRIVATE).getString("claude_key", "") ?: ""

    /** Starts listening. Returns a plain-English problem, or null if it started. */
    /** [app] is the name of the email app the text is going to, or null. */
    fun start(app: String? = null): String? {
        if (isWorking) return "Still finishing the last one."
        if (isRecording) return null
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
            return "Concha needs the microphone. Open Concha and allow it."
        if (!SpeechModel.get(context).isDownloaded())
            return "Open Concha once so it can download the speech model (Settings may have switched models)."
        audio.clear(); loudSlices = 0; loudest = 0.0
        contextApp = app
        isRecording = true
        recorder = thread { recordLoop() }
        return null
    }

    private fun recordLoop() {
        val minBuffer = AudioRecord.getMinBufferSize(
            sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val wanted = when (Settings.micSource(context)) {
            "voice" -> MediaRecorder.AudioSource.VOICE_RECOGNITION
            "unprocessed" -> MediaRecorder.AudioSource.UNPROCESSED
            else -> MediaRecorder.AudioSource.MIC
        }
        fun open(source: Int) = AudioRecord(source, sampleRate,
            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, minBuffer * 2)
        var mic = open(wanted)
        // If the phone does not offer that preset, quietly fall back to the standard one.
        if (mic.state != AudioRecord.STATE_INITIALIZED) { mic.release(); mic = open(MediaRecorder.AudioSource.MIC) }
        val chunk = ShortArray(sampleRate / 20)   // 50 ms at a time, like the Mac app
        mic.startRecording()
        while (isRecording) {
            val n = mic.read(chunk, 0, chunk.size)
            if (n <= 0) continue
            var sum = 0.0
            for (i in 0 until n) { val v = chunk[i] / 32768.0; audio.add(v.toFloat()); sum += v * v }
            val rms = sqrt(sum / n)
            loudest = maxOf(loudest, rms)
            level = rms
            if (rms > 0.012) loudSlices++
        }
        mic.stop()
        mic.release()
        level = 0.0
    }

    /** Stops listening and works on it in the background. [onResult] runs on a background thread. */
    fun stop(onResult: (Outcome) -> Unit) {
        if (!isRecording) return
        isRecording = false
        isWorking = true
        thread {
            recorder?.join()
            val outcome = try { process() } catch (e: Exception) { Outcome(null, "Problem: ${e.message}") }
            last = outcome            // kept so the main screen can show it (debug view)
            isWorking = false
            onResult(outcome)
        }
    }

    /**
     * Like [stop], but only returns what Whisper heard: no Claude, no corrections. Used by
     * "Teach a word". [onResult] gets the heard text (or null plus a plain reason). Runs on a background thread.
     */
    fun stopRawOnly(onResult: (heard: String?, note: String) -> Unit) {
        if (!isRecording) return
        isRecording = false
        isWorking = true
        thread {
            recorder?.join()
            var heard: String? = null
            var note = ""
            try {
                if (loudSlices < 4) {
                    note = "Didn't hear anything."
                } else {
                    val model = SpeechModel.get(context)
                    val language = if (model.name.endsWith(".en")) "en" else Settings.language(context)
                    val text = model.transcribe(audio.toFloatArray(), language)
                        .trim(' ', '.', ',', '!', '?', ';', ':', '"', '\'')
                    if (isPhantom(text)) note = "Didn't catch a word." else heard = text
                }
            } catch (e: Exception) {
                note = "Problem: ${e.message}"
            }
            isWorking = false
            onResult(heard, note)
        }
    }

    private fun process(): Outcome {
        val started = System.currentTimeMillis()
        val seconds = audio.size / sampleRate.toDouble()
        // If it was basically silence, do NOT ask Whisper: it invents words ("Thank you") from silence.
        if (loudSlices < 4) return Outcome(null, "Didn't hear anything.")

        val model = SpeechModel.get(context)
        // English-only models ignore the language setting.
        val language = if (model.name.endsWith(".en")) "en" else Settings.language(context)
        val samples = audio.toFloatArray()
        // Whisper reads at most 30 seconds at a time, so longer recordings go in pieces.
        val piece = 28 * sampleRate
        val raw = (samples.indices step piece).joinToString(" ") { from ->
            model.transcribe(samples.copyOfRange(from, minOf(samples.size, from + piece)), language)
        }.trim()

        if (isPhantom(raw))
            return Outcome(null, "Didn't catch any words.")

        val corrections = Settings.corrections(context)
        val emailApp = if (Settings.emailMode(context)) contextApp else null
        fun took() = (System.currentTimeMillis() - started) / 1000.0
        val key = savedKey()
        if (key.isEmpty())
            return Outcome(Settings.applyCorrections(raw, corrections),
                "Not cleaned up: open Concha and tap \"Claude key\" to add your key.",
                false, seconds, took(), model.name, raw, loudest, samples, emailApp)
        return try {
            val cleaned = Cleaner.clean(key, raw, Settings.vocabulary(context), emailApp = emailApp, tighten = Settings.tighten(context))
            Outcome(Settings.applyCorrections(cleaned, corrections), "", true, seconds, took(), model.name, raw, loudest, samples, emailApp)
        } catch (e: Exception) {
            Outcome(Settings.applyCorrections(raw, corrections),
                "Cleanup failed (${e.message}), so this is the uncleaned text.",
                false, seconds, took(), model.name, raw, loudest, samples, emailApp)
        }
    }
}
