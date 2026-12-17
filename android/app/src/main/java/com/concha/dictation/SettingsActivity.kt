package com.concha.dictation

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import kotlin.concurrent.thread

/**
 * Settings: which speech model to use (base is faster, small is more accurate),
 * the speech language, your personal word list, and your corrections.
 */
class SettingsActivity : Activity() {

    private val orange = Color.parseColor("#E8571A")
    private val panel = Color.parseColor("#17171A")
    private val muted = Color.parseColor("#9A9AA3")

    private lateinit var baseButton: Button
    private lateinit var smallButton: Button
    private lateinit var modelStatus: TextView
    private lateinit var languageSpinner: Spinner
    private lateinit var wordsField: EditText
    private lateinit var correctionsField: EditText

    private var chosenModel = "base"
    @Volatile private var downloading = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        chosenModel = Settings.model(this)

        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0A0A0B"))
            setPadding(48, 72, 48, 72)
        }
        column.addView(label("Settings", 30f, Color.WHITE, bold = true))

        // --- Speech accuracy ---
        column.addView(heading("Speech model"))
        column.addView(label("Base is faster. Small is more accurate but slower and a bigger download. Try both and keep the one you like.", 14f, muted))
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, 16, 0, 8) }
        baseButton = modelButton("Base (faster)") { chooseModel("base") }
        smallButton = modelButton("Small (more accurate)") { chooseModel("small") }
        row.addView(baseButton, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = 8 })
        row.addView(smallButton, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = 8 })
        column.addView(row)
        modelStatus = label("", 14f, muted)
        column.addView(modelStatus)

        // --- Language ---
        column.addView(heading("Speech language"))
        languageSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@SettingsActivity, android.R.layout.simple_spinner_dropdown_item,
                Settings.LANGUAGES.map { it.first })
            setSelection(Settings.LANGUAGES.indexOfFirst { it.second == Settings.language(this@SettingsActivity) }.coerceAtLeast(0))
        }
        column.addView(languageSpinner)
        column.addView(label("Picking your language makes it a little quicker and more reliable.", 13f, muted))

        // --- Word list ---
        column.addView(heading("My words"))
        column.addView(label("Names and terms you want spelled your way. One per line.", 14f, muted))
        wordsField = box(Settings.wordsText(this), "Tomasz\nConcha")
        column.addView(wordsField)

        // --- Corrections ---
        column.addView(heading("Corrections"))
        column.addView(label("When Concha writes the left word, change it to the right one. One per line, like: Zack -> Zach", 14f, muted))
        correctionsField = box(Settings.correctionsText(this), "Zack -> Zach")
        column.addView(correctionsField)

        // --- Buttons ---
        column.addView(Button(this).apply {
            text = "Save"; textSize = 17f; setTextColor(Color.WHITE); setBackgroundColor(orange)
            setOnClickListener { save() }
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 48 })
        column.addView(Button(this).apply {
            text = "Back"; textSize = 15f; setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#2E2E34"))
            setOnClickListener { finish() }
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 16 })

        setContentView(ScrollView(this).apply { setBackgroundColor(Color.parseColor("#0A0A0B")); addView(column) })
        refreshModelButtons()
    }

    private fun label(text: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        this.text = text; textSize = size; setTextColor(color)
        if (bold) setTypeface(null, Typeface.BOLD)
        setPadding(0, 8, 0, 8)
    }

    private fun heading(text: String) = label(text, 18f, Color.WHITE, bold = true).apply { setPadding(0, 56, 0, 8) }

    private fun modelButton(text: String, onClick: () -> Unit) = Button(this).apply {
        this.text = text; textSize = 14f; setTextColor(Color.WHITE); setOnClickListener { onClick() }
    }

    private fun box(value: String, hint: String) = EditText(this).apply {
        setText(value); this.hint = hint
        setTextColor(Color.WHITE); setHintTextColor(Color.parseColor("#55555C"))
        setBackgroundColor(panel); setPadding(24, 24, 24, 24)
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        minLines = 4; gravity = Gravity.TOP or Gravity.START
    }

    private fun refreshModelButtons() {
        baseButton.setBackgroundColor(if (chosenModel == "base") orange else Color.parseColor("#2E2E34"))
        smallButton.setBackgroundColor(if (chosenModel == "small") orange else Color.parseColor("#2E2E34"))
        if (!downloading) {
            val baseOk = SpeechModel.named(this, "base").isDownloaded()
            val smallOk = SpeechModel.named(this, "small").isDownloaded()
            modelStatus.text = "Base: " + (if (baseOk) "downloaded" else "not downloaded") +
                "   Small: " + (if (smallOk) "downloaded" else "not downloaded (640 MB download)")
        }
    }

    private fun chooseModel(name: String) {
        if (downloading || name == chosenModel) return
        if (SpeechModel.named(this, name).isDownloaded()) {
            chosenModel = name; refreshModelButtons(); return
        }
        val size = if (name == "small") "about 640 MB" else "about 200 MB"
        AlertDialog.Builder(this)
            .setTitle("Download the $name model?")
            .setMessage("It's $size. Use Wi-Fi if you can, and keep this screen open until it finishes.")
            .setPositiveButton("Download") { _, _ -> download(name) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun download(name: String) {
        downloading = true
        baseButton.isEnabled = false; smallButton.isEnabled = false
        modelStatus.text = "Downloading $name: 0%  (keep this screen open)"
        thread {
            try {
                SpeechModel.named(this, name).download { pct ->
                    runOnUiThread { modelStatus.text = "Downloading $name: $pct%  (keep this screen open)" }
                }
                runOnUiThread { chosenModel = name; Toast.makeText(this, "Downloaded. Press Save to use it.", Toast.LENGTH_LONG).show() }
            } catch (e: Exception) {
                runOnUiThread { modelStatus.text = "Download failed: ${e.message}" }
            } finally {
                downloading = false
                runOnUiThread { baseButton.isEnabled = true; smallButton.isEnabled = true; refreshModelButtons() }
            }
        }
    }

    private fun save() {
        if (downloading) { Toast.makeText(this, "Wait for the download to finish.", Toast.LENGTH_SHORT).show(); return }
        Settings.setModel(this, chosenModel)
        Settings.setLanguage(this, Settings.LANGUAGES[languageSpinner.selectedItemPosition].second)
        Settings.setWordsText(this, wordsField.text.toString())
        Settings.setCorrectionsText(this, correctionsField.text.toString())
        Toast.makeText(this, "Saved", Toast.LENGTH_SHORT).show()
        finish()
    }
}
