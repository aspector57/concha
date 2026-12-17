package com.concha.dictation

import android.content.Context
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Whisper speech-to-text that runs on the phone (nothing is sent anywhere).
 * The model is too big to ship inside the app, so it is downloaded once,
 * on first use, from the public sherpa-onnx releases, and kept in the app's own folder.
 */
class SpeechModel(private val context: Context, val name: String) {

    private val folder = File(context.filesDir, "whisper-$name")
    private val encoder = File(folder, "encoder.onnx")
    private val decoder = File(folder, "decoder.onnx")
    private val tokens = File(folder, "tokens.txt")

    private var recognizer: OfflineRecognizer? = null
    private var builtFor: String? = null      // the language the loaded recognizer was built for

    fun isDownloaded() = encoder.exists() && decoder.exists() && tokens.exists()

    /** Frees the memory this model uses (when you switch to the other one). */
    @Synchronized
    fun release() { recognizer?.release(); recognizer = null; builtFor = null }

    /** For error messages: the size of each model file in MB, to spot a broken download. */
    fun describeFiles() = listOf(encoder, decoder, tokens).joinToString(", ") {
        "${it.name} ${it.length() / 1_000_000} MB"
    }

    /** Downloads and unpacks the model. progress(0..100) is called as it goes. */
    fun download(progress: (Int) -> Unit) {
        folder.mkdirs()
        val conn = URL(archiveUrl(name)).openConnection() as HttpURLConnection
        conn.connectTimeout = 20000
        conn.readTimeout = 30000
        val size = conn.contentLengthLong.coerceAtLeast(1L)

        // Count the bytes as they come in, so we can show a percentage.
        val counting = object : java.io.FilterInputStream(conn.inputStream) {
            var seen = 0L
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                val n = super.read(b, off, len)
                if (n > 0) { seen += n; progress((seen * 100 / size).toInt().coerceIn(0, 99)) }
                return n
            }
        }
        TarArchiveInputStream(BZip2CompressorInputStream(BufferedInputStream(counting, 1 shl 16))).use { tar ->
            while (true) {
                val entry = tar.nextTarEntry ?: break
                // Keep only the three small "int8" files we need out of the whole download.
                val target = when {
                    entry.name.endsWith("-encoder.int8.onnx") -> encoder
                    entry.name.endsWith("-decoder.int8.onnx") -> decoder
                    entry.name.endsWith("-tokens.txt") -> tokens
                    else -> null
                } ?: continue
                val part = File(folder, target.name + ".part")
                part.outputStream().use { out -> tar.copyTo(out) }
                part.renameTo(target)
            }
        }
        check(isDownloaded()) { "The speech model download was incomplete." }
        progress(100)
    }

    /** Turns recorded audio (16,000 samples a second) into text. */
    @Synchronized
    fun transcribe(samples: FloatArray, language: String = "en"): String {
        // Switching language needs a fresh recognizer.
        if (builtFor != language) { recognizer?.release(); recognizer = null }
        val rec = recognizer ?: createRecognizer(language).also { recognizer = it; builtFor = language }
        val stream = rec.createStream()
        stream.acceptWaveform(samples, 16000)
        rec.decode(stream)
        val text = rec.getResult(stream).text
        stream.release()
        return text.trim()
    }

    /** Loads the model. If it fails, wait a moment and try once more (the first try sometimes fails). */
    private fun createRecognizer(language: String): OfflineRecognizer {
        return try { buildRecognizer(language) } catch (e: Exception) {
            Thread.sleep(1000)
            buildRecognizer(language)
        }
    }

    private fun buildRecognizer(language: String): OfflineRecognizer {
        return OfflineRecognizer(
            config = OfflineRecognizerConfig(
                featConfig = FeatureConfig(sampleRate = 16000, featureDim = 80),
                modelConfig = OfflineModelConfig(
                    whisper = OfflineWhisperModelConfig(
                        encoder = encoder.absolutePath,
                        decoder = decoder.absolutePath,
                        language = language,
                        task = "transcribe",
                    ),
                    tokens = tokens.absolutePath,
                    modelType = "whisper",
                    numThreads = 4,
                    provider = "cpu",
                ),
            )
        )
    }

    companion object {
        @Volatile private var instance: SpeechModel? = null

        /** The shared model for the whole app, always the one chosen in Settings. */
        fun get(context: Context): SpeechModel {
            val wanted = Settings.model(context)
            instance?.takeIf { it.name == wanted }?.let { return it }
            return synchronized(this) {
                instance?.takeIf { it.name == wanted } ?: run {
                    instance?.release()
                    SpeechModel(context.applicationContext, wanted).also { instance = it }
                }
            }
        }

        /** A model of a given name, without switching to it (used to download it first). */
        fun named(context: Context, name: String) = SpeechModel(context.applicationContext, name)

        fun archiveUrl(name: String) =
            "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-whisper-$name.tar.bz2"
    }
}
