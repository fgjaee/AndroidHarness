package com.androidharness.app.phone

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent

/** User-enabled service. No event logging or background screen collection. */
class HarnessPhoneService : AccessibilityService() {
    override fun onServiceConnected() {
        super.onServiceConnected()
        current = this
    }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() { if (current === this) current = null }
    override fun onDestroy() {
        if (current === this) current = null
        super.onDestroy()
    }
    companion object {
        @Volatile var current: HarnessPhoneService? = null
            private set
    }
}
