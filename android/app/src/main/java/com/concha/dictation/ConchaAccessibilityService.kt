package com.concha.dictation

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo

/**
 * Types the dictated text into the box you were using, by pasting from the clipboard.
 * It does nothing else: it ignores screen events and never reads what is on your screen.
 * It also refuses to paste into password boxes.
 */
class ConchaAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() { instance = this; BubbleService.current?.refreshVisibility() }

    // The only thing we watch is whether the keyboard window is on screen, so the floating
    // button can show and hide with it. Nothing on the screen is read.
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED) BubbleService.current?.refreshVisibility()
    }

    override fun onInterrupt() {}
    override fun onUnbind(intent: Intent?): Boolean {
        instance = null
        BubbleService.current?.refreshVisibility()
        return super.onUnbind(intent)
    }

    /** The package name of the app in front (for example "com.google.android.gm"). Only the name, never its contents. */
    fun foregroundPackage(): String? = rootInActiveWindow?.packageName?.toString()

    /** True while the on-screen keyboard is showing. */
    fun keyboardOpen(): Boolean =
        windows.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }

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
