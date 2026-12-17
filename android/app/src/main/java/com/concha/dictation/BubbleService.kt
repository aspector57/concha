package com.concha.dictation

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.TextView
import android.widget.Toast

/**
 * The floating Concha button. It sits over every app. Tap it, talk, tap again,
 * and the cleaned text is pasted into the box you were typing in.
 * Orange = ready, red = listening, grey = working on it.
 */
class BubbleService : Service() {

    private lateinit var windowManager: WindowManager
    private lateinit var dictator: Dictator
    private var bubble: TextView? = null
    private lateinit var params: WindowManager.LayoutParams
    private val main = Handler(Looper.getMainLooper())

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        running = true
        dictator = Dictator(this)
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        startAsForeground()
        addBubble()
    }

    override fun onDestroy() {
        running = false
        bubble?.let { windowManager.removeView(it) }
        bubble = null
        super.onDestroy()
    }

    // Android requires a visible notification while something listens to the microphone.
    private fun startAsForeground() {
        val channel = NotificationChannel("concha", "Concha floating button", NotificationManager.IMPORTANCE_LOW)
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(channel)
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val notification = Notification.Builder(this, "concha")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Concha is ready")
            .setContentText("Tap the orange button to dictate. Tap here to turn it off.")
            .setContentIntent(open)
            .setOngoing(true)
            .build()
        startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
    }

    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()

    private fun addBubble() {
        val size = dp(60)
        val view = TextView(this).apply {
            text = "C"
            textSize = 24f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            alpha = 0.92f
        }
        params = WindowManager.LayoutParams(
            size, size,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            // NOT_FOCUSABLE matters: tapping the bubble must not steal the cursor from your text box.
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = resources.displayMetrics.widthPixels - size - dp(8)
            y = resources.displayMetrics.heightPixels / 3
        }
        bubble = view
        look(Color.parseColor("#E8571A"))

        // Drag to move it; a short tap (no movement) starts or stops dictation.
        var downX = 0f; var downY = 0f; var startX = 0; var startY = 0; var dragged = false
        view.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { downX = e.rawX; downY = e.rawY; startX = params.x; startY = params.y; dragged = false }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX; val dy = e.rawY - downY
                    if (dragged || dx * dx + dy * dy > dp(10) * dp(10)) {
                        dragged = true
                        params.x = startX + dx.toInt(); params.y = startY + dy.toInt()
                        windowManager.updateViewLayout(view, params)
                    }
                }
                MotionEvent.ACTION_UP -> if (!dragged) onTap()
            }
            true
        }
        windowManager.addView(view, params)
    }

    private fun look(color: Int) {
        bubble?.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color) }
    }

    private fun onTap() {
        if (dictator.isRecording) {
            look(Color.parseColor("#6B6B73"))                       // grey: working
            dictator.stop { outcome -> main.post { finish(outcome) } }
        } else {
            val problem = dictator.start()
            if (problem != null) toast(problem) else look(Color.parseColor("#D32F2F"))   // red: listening
        }
    }

    private fun finish(outcome: Outcome) {
        look(Color.parseColor("#E8571A"))
        val text = outcome.text
        if (text == null) { toast(outcome.note); return }

        // Always leave it on the clipboard too, as a backup if typing is not possible.
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("Concha", text))

        val typed = ConchaAccessibilityService.instance?.pasteIntoFocusedField() ?: false
        when {
            typed && outcome.note.isEmpty() -> {}                    // success: no message needed
            typed -> toast(outcome.note)
            else -> toast("Copied: paste it yourself. (To type automatically: Concha > Allow typing.)" +
                    if (outcome.note.isEmpty()) "" else "\n" + outcome.note)
        }
    }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()

    companion object {
        @Volatile var running = false
    }
}
