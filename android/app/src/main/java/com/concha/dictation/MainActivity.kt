package com.concha.dictation

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.concurrent.thread

/**
 * Concha for Android. The main screen:
 *  - a test button (tap, talk, tap: shows and copies the cleaned text)
 *  - the floating button controls, plus the two permissions it needs
 *  - where you paste your Claude key
 */
class MainActivity : Activity() {

    private val orange = Color.parseColor("#E8571A")
    private val muted = Color.parseColor("#9A9AA3")

    private lateinit var debugText: TextView
    private lateinit var button: Button
    private lateinit var status: TextView
    private lateinit var bubbleButton: Button
    private lateinit var overlayLink: TextView
    private lateinit var typingLink: TextView
    private lateinit var dictator: Dictator
    private lateinit var model: SpeechModel
    @Volatile private var downloading = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        dictator = Dictator(this)
        model = SpeechModel.get(this)

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#0A0A0B"))
            setPadding(48, 48, 48, 48)
        }
        layout.addView(TextView(this).apply {
            text = "Concha"; textSize = 34f; setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE); gravity = Gravity.CENTER
        })
        status = TextView(this).apply {
            text = "Tap the button, talk, tap again."
            textSize = 16f; setTextColor(muted); gravity = Gravity.CENTER
            setPadding(0, 24, 0, 40)
        }
        layout.addView(status)
        debugText = TextView(this).apply {
            textSize = 12f; setTextColor(Color.parseColor("#7D7D86")); setPadding(0, 0, 0, 32)
        }
        layout.addView(debugText)
        button = Button(this).apply {
            text = "Start talking"; textSize = 18f
            setTextColor(Color.WHITE); setBackgroundColor(orange)
            setOnClickListener { onTestButton() }
        }
        layout.addView(button)

        // Floating button section
        layout.addView(TextView(this).apply {
            text = "Floating button (works in any app)"
            textSize = 15f; setTextColor(Color.WHITE); setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER; setPadding(0, 72, 0, 16)
        })
        bubbleButton = Button(this).apply {
            textSize = 16f; setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#2E2E34"))
            setOnClickListener { toggleBubble() }
        }
        layout.addView(bubbleButton)
        overlayLink = link { startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))) }
        typingLink = link { openTypingSettings() }
        layout.addView(overlayLink)
        layout.addView(typingLink)
        layout.addView(link { startActivity(Intent(this, TestActivity::class.java)) }.apply { text = "Accuracy test" })
        layout.addView(link { startActivity(Intent(this, CleanupCheckActivity::class.java)) }.apply { text = "Cleanup check" })
        layout.addView(link { startActivity(Intent(this, LogActivity::class.java)) }.apply { text = "Dictation log" })
        layout.addView(link { startActivity(Intent(this, SettingsActivity::class.java)) }.apply { text = "Settings" })
        layout.addView(link { askForKey() }.apply { text = "Claude key" })
        // So we can always tell which build is installed.
        val version = packageManager.getPackageInfo(packageName, 0).versionName
        layout.addView(TextView(this).apply {
            text = "Version $version"; textSize = 12f; setTextColor(muted)
            gravity = Gravity.CENTER; setPadding(0, 48, 0, 0)
        })
        setContentView(layout)

        if (!model.isDownloaded()) downloadModel()
    }

    override fun onResume() {
        super.onResume()
        model = SpeechModel.get(this)      // may have been switched in Settings
        refreshControls()
        Dictator.last?.let { showDebug(it) }     // e.g. a dictation made with the floating logo
    }

    private fun link(onClick: () -> Unit) = TextView(this).apply {
        textSize = 15f; setTextColor(orange); gravity = Gravity.CENTER
        setPadding(0, 28, 0, 8); setOnClickListener { onClick() }
    }

    private fun refreshControls() {
        bubbleButton.text = if (BubbleService.running) "Hide the floating button" else "Show the floating button"
        overlayLink.text = if (Settings.canDrawOverlays(this)) "✓ Allowed to show over other apps"
                           else "1. Allow showing over other apps"
        typingLink.text = if (ConchaAccessibilityService.instance != null) "✓ Allowed to type for you"
                          else "2. Allow typing for you (Accessibility)"
    }

    private fun toggleBubble() {
        if (BubbleService.running) {
            stopService(Intent(this, BubbleService::class.java))
            bubbleButton.postDelayed({ refreshControls() }, 300)
            return
        }
        if (!Settings.canDrawOverlays(this)) {
            status.text = "First allow Concha to show over other apps, then come back."
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            return
        }
        if (!model.isDownloaded()) { status.text = "Wait for the speech model to finish downloading first."; return }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS), 2)
            return
        }
        startForegroundService(Intent(this, BubbleService::class.java))
        status.text = "The floating logo is on. Open any app, tap a text box, then tap the faint logo."
        bubbleButton.postDelayed({ refreshControls() }, 300)
    }

    private fun openTypingSettings() {
        AlertDialog.Builder(this)
            .setTitle("Allow typing for you")
            .setMessage(
                "Concha types by pasting into the box you are using, using Android's Accessibility feature. " +
                "It does not read or collect anything on your screen.\n\n" +
                "Because Concha was installed from a file, Android may grey the switch out. If so:\n" +
                "1. Press OK, go back, and open Settings > Apps > Concha.\n" +
                "2. Tap the three dots at the top right, then \"Allow restricted settings\".\n" +
                "3. Then come back here, tap this again, find Concha under Installed apps, and turn it on."
            )
            .setPositiveButton("OK") { _, _ -> startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
            .setNeutralButton("App info") { _, _ ->
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // ----- The test button on this screen -----

    private fun onTestButton() {
        if (downloading) return
        if (dictator.isWorking) return
        if (dictator.isRecording) {
            button.text = "Working..."; button.isEnabled = false
            status.text = "Writing it out and cleaning it up..."
            dictator.stop { outcome -> runOnUiThread { showOutcome(outcome) } }
            return
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS), 1)
            return
        }
        val problem = dictator.start()
        if (problem != null) { status.text = problem; return }
        button.text = "Stop"; status.text = "Listening..."
    }

    /** Debug view: what Whisper heard word for word, next to what came out after cleanup. */
    private fun showDebug(o: Outcome) {
        val language = if (o.model.endsWith(".en")) "en" else com.concha.dictation.Settings.language(this).ifEmpty { "auto" }
        debugText.text = "DEBUG: last dictation\n" +
            "Model: ${o.model}, language: $language\n" +
            "Email mode: ${o.emailApp ?: "off (not an email app)"}\n" +
            "Heard %.1f s, loudest moment %.3f, total %.1f s\n\n".format(o.speechSeconds, o.loudest, o.totalSeconds) +
            "Whisper heard:\n${o.raw.ifEmpty { "(nothing)" }}\n\n" +
            "After cleanup and corrections:\n${o.text ?: "(nothing)"}" +
            (if (o.note.isEmpty()) "" else "\n\nNote: ${o.note}")
    }

    private fun showOutcome(o: Outcome) {
        showDebug(o)
        button.text = "Start talking"; button.isEnabled = true
        val text = o.text
        if (text == null) { status.text = o.note; return }
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("Concha", text))
        status.text = "$text\n\nCopied. Paste it anywhere." +
            (if (o.note.isEmpty()) "" else "\n${o.note}") +
            "\n(%s model: %.1f s of speech, total %.1f s)".format(o.model, o.speechSeconds, o.totalSeconds)
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, results: IntArray) {
        val micOk = results.firstOrNull() == PackageManager.PERMISSION_GRANTED
        if (!micOk) { status.text = "Concha needs the microphone to hear you."; return }
        if (code == 1) onTestButton() else toggleBubble()
    }

    // ----- Claude key -----

    private fun askForKey() {
        val input = EditText(this).apply {
            hint = if (dictator.savedKey().isEmpty()) "Paste your Claude key" else "A key is saved. Paste a new one to replace it."
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine(true)
        }
        val prefs = getSharedPreferences("concha", MODE_PRIVATE)
        AlertDialog.Builder(this)
            .setTitle("Claude key")
            .setMessage("Used only to clean up your text. Stays on this phone.")
            .setView(input)
            .setPositiveButton("Save") { _, _ ->
                val key = input.text.toString().trim()
                if (key.isNotEmpty()) { prefs.edit().putString("claude_key", key).apply(); status.text = "Key saved." }
            }
            .setNeutralButton("Remove") { _, _ -> prefs.edit().remove("claude_key").apply(); status.text = "Key removed." }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // ----- First launch: fetch the speech model -----

    private fun downloadModel() {
        downloading = true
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
                downloading = false
                runOnUiThread { button.isEnabled = true }
            }
        }
    }
}
