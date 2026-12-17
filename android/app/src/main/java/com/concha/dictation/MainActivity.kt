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
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.ScrollView
import android.widget.Switch
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.concurrent.thread

/**
 * Concha for Android. The main screen (look saved in design/mockups/01-main-screen.jpg):
 *  - Quick Dictation: a test button (tap, talk, tap: shows and copies the cleaned text)
 *  - the last dictation, with the debug details one tap away
 *  - the floating button switch, plus the two permissions it needs
 *  - shortcuts to the log, the tests and Settings
 */
class MainActivity : Activity() {

    private val orange = Ui.orange
    private val muted = Ui.muted

    private lateinit var debugText: TextView
    private lateinit var lastSummary: TextView
    private lateinit var lastChips: LinearLayout
    private lateinit var lastToggle: ImageView
    private lateinit var button: PrimaryButton
    private lateinit var status: TextView
    private lateinit var wave: WaveformView
    private lateinit var bubbleSwitch: Switch
    private lateinit var overlayLink: TextView
    private lateinit var typingLink: TextView
    private lateinit var keyCard: LinearLayout
    private lateinit var logSubtitle: TextView
    private lateinit var dictator: Dictator
    private lateinit var model: SpeechModel
    @Volatile private var downloading = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        dictator = Dictator(this)
        model = SpeechModel.get(this)
        window.statusBarColor = Ui.bg
        window.navigationBarColor = Ui.bg
        val d = { v: Int -> Ui.dp(this, v) }

        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(d(20), d(28), d(20), d(28))
        }

        // --- Header: logo and name ---
        column.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, d(20))
            addView(ImageView(this@MainActivity).apply {
                setImageResource(R.drawable.bubble_logo)
                background = Ui.shape(this@MainActivity, Color.parseColor("#1E2029"), 14, Ui.border)
                setPadding(d(8), d(8), d(8), d(8))
            }, LinearLayout.LayoutParams(d(52), d(52)))
            addView(TextView(this@MainActivity).apply {
                text = "Concha"; textSize = 30f; setTypeface(null, Typeface.BOLD); setTextColor(Color.WHITE)
                setPadding(d(16), 0, 0, 0)
            })
        })

        // --- Reminder when there is no Claude key yet (cleanup needs it) ---
        keyCard = Ui.card(this, Color.parseColor("#2A1A12"), orange).apply {
            addView(Ui.title(this@MainActivity, "Add your Claude key", 17f))
            addView(Ui.body(this@MainActivity, "Without it, Concha types what you said but cannot clean it up. Tap to paste your key.").apply { setPadding(0, d(6), 0, 0) })
            setOnClickListener { askForKey() }
        }
        column.addView(keyCard)

        // --- Quick Dictation ---
        val quick = Ui.card(this)
        quick.addView(Ui.title(this, "Quick Dictation"))
        button = Ui.primaryButton(this, "Start talking", R.drawable.ic_mic).apply {
            setOnClickListener { onTestButton() }
        }
        quick.addView(button, LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, d(14), 0, 0) })
        status = Ui.body(this, "", 14f).apply { setPadding(0, d(12), 0, 0); visibility = View.GONE }
        quick.addView(status)
        wave = WaveformView(this).apply { level = { dictator.level } }
        quick.addView(wave, LinearLayout.LayoutParams(-1, d(32)).apply { setMargins(0, d(14), 0, 0) })
        column.addView(quick)

        // --- Last dictation (tap the arrow for the details) ---
        val last = Ui.card(this)
        lastToggle = Ui.icon(this, R.drawable.ic_chevron, muted, 24)
        last.addView(Ui.row(this, Ui.title(this, "Last dictation"), lastToggle))
        lastSummary = Ui.body(this, "Nothing yet. Tap Start talking.", 16f).apply { setPadding(0, d(8), 0, 0); maxLines = 2 }
        last.addView(lastSummary)
        lastChips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, d(10), 0, 0) }
        last.addView(lastChips)
        debugText = TextView(this).apply {
            textSize = 13f; setTextColor(Color.parseColor("#B5B5BE")); setPadding(0, d(14), 0, 0); visibility = View.GONE
        }
        last.addView(debugText)
        last.setOnClickListener {
            val open = debugText.visibility != View.VISIBLE
            debugText.visibility = if (open) View.VISIBLE else View.GONE
            lastToggle.rotation = if (open) 180f else 0f
        }
        column.addView(last)

        // --- Floating button ---
        val floating = Ui.card(this)
        bubbleSwitch = Ui.switch(this, BubbleService.running).apply { setOnClickListener { toggleBubble() } }
        floating.addView(Ui.row(this, Ui.title(this, "Floating button"), bubbleSwitch))
        floating.addView(Ui.body(this, "A faint logo over any app while the keyboard is open. Tap it, talk, tap again.", 13f)
            .apply { setPadding(0, d(6), 0, d(4)) })
        overlayLink = link { startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))) }
        typingLink = link { openTypingSettings() }
        floating.addView(overlayLink)
        floating.addView(typingLink)
        column.addView(floating)

        // --- Shortcut tiles (2 x 2) ---
        logSubtitle = Ui.body(this, "", 14f)
        val tiles = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun tile(iconRes: Int, name: String, sub: TextView, go: Class<*>) = Ui.card(this).apply {
            addView(Ui.icon(this@MainActivity, iconRes, Color.parseColor("#C8C8D0"), 26))
            addView(Ui.title(this@MainActivity, name, 17f).apply { setPadding(0, d(10), 0, 0) })
            addView(sub)
            layoutParams = LinearLayout.LayoutParams(0, -1, 1f).apply { setMargins(d(5), 0, d(5), 0) }
            setOnClickListener { startActivity(Intent(this@MainActivity, go)) }
        }
        fun sub(text: String) = Ui.body(this, text, 14f)
        fun tileRow(a: View, b: View) = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(a); addView(b)
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(-d(5), 0, -d(5), d(10)) }
        }
        tiles.addView(tileRow(tile(R.drawable.ic_log, "Dictation log", logSubtitle, LogActivity::class.java),
                              tile(R.drawable.ic_target, "Accuracy test", sub("Check accuracy"), TestActivity::class.java)))
        tiles.addView(tileRow(tile(R.drawable.ic_sparkle, "Cleanup check", sub("Verify cleanup"), CleanupCheckActivity::class.java),
                              tile(R.drawable.ic_sliders, "Settings", sub("Model, words, more"), SettingsActivity::class.java)))
        column.addView(tiles)

        // So we can always tell which build is installed.
        val version = packageManager.getPackageInfo(packageName, 0).versionName
        column.addView(TextView(this).apply {
            text = "Version $version"; textSize = 13f; setTextColor(muted)
            gravity = Gravity.CENTER; setPadding(0, d(20), 0, 0)
        })
        setContentView(ScrollView(this).apply { setBackgroundColor(Ui.bg); addView(column) })

        if (!model.isDownloaded()) downloadModel()
    }

    override fun onResume() {
        super.onResume()
        model = SpeechModel.get(this)      // may have been switched in Settings
        refreshControls()
        Dictator.last?.let { showDebug(it) }     // e.g. a dictation made with the floating logo
    }

    /** One small tappable setup line (the two permissions). */
    private fun link(onClick: () -> Unit) = TextView(this).apply {
        textSize = 14f; setTextColor(orange)
        setPadding(0, Ui.dp(this@MainActivity, 8), 0, Ui.dp(this@MainActivity, 4))
        setOnClickListener { onClick() }
    }

    private fun refreshControls() {
        bubbleSwitch.isChecked = BubbleService.running
        val overlayOk = Settings.canDrawOverlays(this)
        overlayLink.text = if (overlayOk) "✓ Allowed to show over other apps" else "1. Allow showing over other apps"
        overlayLink.setTextColor(if (overlayOk) muted else orange)
        val typingOk = ConchaAccessibilityService.instance != null
        typingLink.text = if (typingOk) "✓ Allowed to type for you" else "2. Allow typing for you (Accessibility)"
        typingLink.setTextColor(if (typingOk) muted else orange)
        keyCard.visibility = if (dictator.savedKey().isEmpty()) View.VISIBLE else View.GONE
        logSubtitle.text = if (com.concha.dictation.Settings.logOn(this)) "${DictationLog.all(this).size} saved" else "Off"
    }

    /** Shows a short message under the Start talking button (hidden when empty). */
    private fun say(message: String) {
        status.text = message
        status.visibility = if (message.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun toggleBubble() {
        if (BubbleService.running) {
            stopService(Intent(this, BubbleService::class.java))
            bubbleSwitch.postDelayed({ refreshControls() }, 300)
            return
        }
        if (!Settings.canDrawOverlays(this)) {
            say("First allow Concha to show over other apps, then come back.")
            refreshControls()
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            return
        }
        if (!model.isDownloaded()) { say("Wait for the speech model to finish downloading first."); refreshControls(); return }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS), 2)
            return
        }
        startForegroundService(Intent(this, BubbleService::class.java))
        say("The floating logo is on. Open any app, tap a text box, then tap the faint logo.")
        bubbleSwitch.postDelayed({ refreshControls() }, 300)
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
            button.text = "Working..."; button.isEnabled = false; button.alpha = 0.6f; wave.active = false
            say("Writing it out and cleaning it up...")
            dictator.stop { outcome -> runOnUiThread { showOutcome(outcome) } }
            return
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS), 1)
            return
        }
        val problem = dictator.start()
        if (problem != null) { say(problem); return }
        button.text = "Stop"; wave.active = true; say("Listening...")
    }

    /** The "Last dictation" card: a short summary, small chips, and the full debug details one tap away. */
    private fun showDebug(o: Outcome) {
        val language = if (o.model.endsWith(".en")) "en" else com.concha.dictation.Settings.language(this).ifEmpty { "auto" }
        lastSummary.text = o.text ?: o.note.ifEmpty { "(nothing)" }
        lastChips.removeAllViews()
        if (o.model.isNotEmpty()) lastChips.addView(Ui.chip(this, o.model))
        if (o.emailApp != null) lastChips.addView(Ui.chip(this, o.emailApp))
        if (o.totalSeconds > 0) lastChips.addView(Ui.chip(this, "%.1f s".format(o.totalSeconds)))
        debugText.text = "Model: ${o.model}, language: $language\n" +
            "Email mode: ${o.emailApp ?: "off (not an email app)"}\n" +
            "Heard %.1f s, loudest moment %.3f, total %.1f s\n\n".format(o.speechSeconds, o.loudest, o.totalSeconds) +
            "Whisper heard:\n${o.raw.ifEmpty { "(nothing)" }}\n\n" +
            "After cleanup and corrections:\n${o.text ?: "(nothing)"}" +
            (if (o.note.isEmpty()) "" else "\n\nNote: ${o.note}")
    }

    private fun showOutcome(o: Outcome) {
        showDebug(o)
        button.text = "Start talking"; button.isEnabled = true; button.alpha = 1f; wave.active = false
        val text = o.text
        if (text == null) { say(o.note); return }
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("Concha", text))
        say("Copied. Paste it anywhere." + (if (o.note.isEmpty()) "" else "\n${o.note}"))
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, results: IntArray) {
        val micOk = results.firstOrNull() == PackageManager.PERMISSION_GRANTED
        if (!micOk) { say("Concha needs the microphone to hear you."); return }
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
                if (key.isNotEmpty()) { prefs.edit().putString("claude_key", key).apply(); say("Key saved."); refreshControls() }
            }
            .setNeutralButton("Remove") { _, _ -> prefs.edit().remove("claude_key").apply(); say("Key removed."); refreshControls() }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // ----- First launch: fetch the speech model -----

    private fun downloadModel() {
        downloading = true
        button.isEnabled = false; button.alpha = 0.6f
        say("Downloading the speech model (one time, about 200 MB).\nKeep this screen open.")
        thread {
            try {
                model.download { pct ->
                    runOnUiThread { say("Downloading the speech model: $pct%\nKeep this screen open.") }
                }
                runOnUiThread { say("Ready. Tap the button, talk, tap again.") }
            } catch (e: Exception) {
                runOnUiThread { say("Download failed: ${e.message}\nClose and reopen Concha to try again.") }
            } finally {
                downloading = false
                runOnUiThread { button.isEnabled = true; button.alpha = 1f }
            }
        }
    }
}
