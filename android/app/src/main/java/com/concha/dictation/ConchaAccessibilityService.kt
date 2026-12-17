package com.concha.dictation

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Types the dictated text into the box you were using, by pasting from the clipboard.
 * It does nothing else: it ignores screen events and never reads what is on your screen.
 * It also refuses to paste into password boxes.
 */
class ConchaAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() { instance = this }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}   // deliberately ignored
    override fun onInterrupt() {}
    override fun onUnbind(intent: Intent?): Boolean { instance = null; return super.onUnbind(intent) }

    /** Pastes whatever is on the clipboard into the focused text box. Returns true if it worked. */
    fun pasteIntoFocusedField(): Boolean {
        val root = rootInActiveWindow ?: return false
        val field = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return false
        if (field.isPassword) return false
        return field.performAction(AccessibilityNodeInfo.ACTION_PASTE)
    }

    companion object {
        @Volatile var instance: ConchaAccessibilityService? = null
    }
}
