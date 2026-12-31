package com.blecenter.app.service

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import com.blecenter.app.data.CenterStateHolder

/**
 * Layer 4 zero-privacy keep-alive anchor (`canRetrieveWindowContent="false"`).
 * Never inspects any window or text content; solely holds a system-managed binding.
 */
class CenterAccessibilityService : AccessibilityService() {
    override fun onServiceConnected() {
        super.onServiceConnected()
        CenterStateHolder.update { it.copy(accessibilityServiceBound = true) }
        BleCenterForegroundService.startOrEnsureRunning(applicationContext, "零隐私无障碍防杀锚点拉起")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Intentionally empty: zero content inspection
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        super.onDestroy()
        CenterStateHolder.update { it.copy(accessibilityServiceBound = false) }
    }
}
