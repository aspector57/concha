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
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.ImageView
import android.widget.Toast

/**
 * The floating Concha button. It sits over every app. Tap it, talk, tap again,
 * and the cleaned text is pasted into the box you were typing in.
 * Faint = ready, green = listening, orange = working on it.
 */
class BubbleService : Service() {

    private lateinit var windowManager: WindowManager
    private lateinit var dictator: Dictator
    private var bubble: ImageView? = null
    private var shown = false                 // is the bubble currently on screen?
    private lateinit var params: WindowManager.LayoutParams
    private val main = Handler(Looper.getMainLooper())

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        running = true
        current = this
        dictator = Dictator(this)
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        startAsForeground()
        buildBubble()
        refreshVisibility()
    }

    override fun onDestroy() {
        running = false
        current = null
        hide()
        bubble = null
        super.onDestroy()
    }

    /**
     * The bubble only shows while the keyboard is open (so it is out of the way otherwise).
     * It also stays while a dictation is in progress. If the typing permission is off, we cannot
     * see the keyboard, so the bubble just stays visible.
     */
    fun refreshVisibility() {
        val service = ConchaAccessibilityService.instance
        val wanted = service == null || service.keyboardOpen() || dictator.isRecording || dictator.isWorking
        if (wanted) show() else hide()
    }

    private fun show() {
        val view = bubble ?: return
        if (shown) return
        windowManager.addView(view, params)
        shown = true
    }

    private fun hide() {
        val view = bubble ?: return
        if (!shown) return
        windowManager.removeView(view)
        shown = false
    }

    // Android requires a visible notification while something listens to the microphone.
    private fun startAsForeground() {
        val channel = NotificationChannel("concha", "Concha floating button", NotificationManager.IMPORTANCE_LOW)
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(channel)
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val notification = Notification.Builder(this, "concha")
            .setSmallIcon(R.drawable.notification_logo)
            .setContentTitle("Concha is ready")
            .setContentText("Tap the faint Concha logo to dictate. To turn it off, open Concha.")
            .setContentIntent(open)
            .setOngoing(true)
            .build()
        startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
    }

    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()

    private fun buildBubble() {
        val size = dp(64)
        // The Concha logo (white ear and microphone) on a coloured circle.
        val view = ImageView(this).apply {
            setImageResource(R.drawable.bubble_logo)
            scaleType = ImageView.ScaleType.FIT_CENTER
            setPadding(dp(13), dp(13), dp(13), dp(13))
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
        setMode(Mode.IDLE)

        // Drag to move it; a short tap (no movement) starts or stops dictation.
        var downX = 0f; var downY = 0f; var startX = 0; var startY = 0; var dragged = false
        view.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { downX = e.rawX; downY = e.rawY; startX = params.x; startY = params.y; dragged = false }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX; val dy = e.rawY - downY
                    // A finger always wobbles a little, so only count real movement as a drag.
                    if (dragged || dx * dx + dy * dy > dp(16) * dp(16)) {
                        dragged = true
                        params.x = startX + dx.toInt(); params.y = startY + dy.toInt()
                        windowManager.updateViewLayout(view, params)
                    }
                }
                MotionEvent.ACTION_UP -> if (!dragged) {
                    view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)   // a small buzz: "got it"
                    onTap()
                }
            }
            true
        }
    }

    private enum class Mode { IDLE, LISTENING, WORKING }

    /** Faint and see-through when idle; green while listening; orange while working. */
    private fun setMode(mode: Mode) {
        val (color, alpha) = when (mode) {
            Mode.IDLE -> Color.parseColor("#3A3A42") to 0.40f
            Mode.LISTENING -> Color.parseColor("#2E9E4F") to 1.0f
            Mode.WORKING -> Color.parseColor("#E8571A") to 1.0f
        }
        bubble?.apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color) }
            this.alpha = alpha
        }
    }

    private var frontApp: String? = null     // which app was in front when this dictation began

    private fun onTap() {
        if (dictator.isRecording) {
            setMode(Mode.WORKING)                       // orange: working
            dictator.stop { outcome -> main.post { finish(outcome) } }
        } else {
            frontApp = ConchaAccessibilityService.instance?.foregroundPackage()
            val app = EmailApps.nameFor(frontApp)
            val problem = dictator.start(app)
            if (problem != null) toast(problem) else setMode(Mode.LISTENING)   // green: listening
        }
    }

    private fun finish(original: Outcome) {
        setMode(Mode.IDLE)
        refreshVisibility()
        val outcome = TextingApps.adjust(this, original, frontApp)   // texting apps: no final period
        val text = outcome.text
        if (text == null) { toast(outcome.note); return }
        DictationLog.add(this, outcome, frontApp)      // only saves if the owner switched the log on

        // Always leave it on the clipboard too, as a backup if typing is not possible.
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("Concha", text))

        pasteWithRetry(outcome, 1)
    }

    // The text box is sometimes not ready the instant we try, so try up to 4 times.
    private fun pasteWithRetry(outcome: Outcome, attempt: Int) {
        val service = ConchaAccessibilityService.instance
        val typed = service?.pasteIntoFocusedField() ?: false
        when {
            typed && outcome.note.isEmpty() -> {}                    // success: no message needed
            typed -> toast(outcome.note)
            service != null && attempt < 4 -> main.postDelayed({ pasteWithRetry(outcome, attempt + 1) }, 250)
            else -> toast("Copied: paste it yourself. (To type automatically: Concha > Allow typing.)" +
                    if (outcome.note.isEmpty()) "" else "\n" + outcome.note)
        }
    }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()

    companion object {
        @Volatile var running = false
        @Volatile var current: BubbleService? = null
    }
}
