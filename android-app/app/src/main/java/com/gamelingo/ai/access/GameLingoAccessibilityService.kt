package com.gamelingo.ai.access

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import com.gamelingo.ai.DiagnosticsLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Optional helper. GameLingo never reads or acts on other apps' content through this service.
 * It is used for exactly two things:
 *  1. Its overlay windows (TYPE_ACCESSIBILITY_OVERLAY) are "trusted" by Android, so translation boxes
 *     can be 100% opaque and still let taps pass through to the game (Android 12+ blocks taps through
 *     opaque ordinary overlays).
 *  2. Knowing which app is in the foreground, so translations hide automatically when you leave the game.
 */
class GameLingoAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        _connected.value = true
        DiagnosticsLog.add("Accessibility helper connected (trusted overlay available)")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            val pkg = event.packageName?.toString() ?: return
            if (pkg == packageName || pkg == "com.android.systemui") return
            _foreground.value = pkg
        }
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        instance = null
        _connected.value = false
        super.onDestroy()
    }

    companion object {
        @Volatile var instance: GameLingoAccessibilityService? = null
            private set
        private val _connected = MutableStateFlow(false)
        val connected: StateFlow<Boolean> = _connected.asStateFlow()
        private val _foreground = MutableStateFlow<String?>(null)
        val foregroundPackage: StateFlow<String?> = _foreground.asStateFlow()

        fun isEnabled(ctx: Context): Boolean {
            val enabled = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
            return enabled.split(':').any { it.startsWith(ctx.packageName + "/") }
        }
    }
}
