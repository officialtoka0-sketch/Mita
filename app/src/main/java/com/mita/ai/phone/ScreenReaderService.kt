package com.mita.ai.phone

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/** Lets Mita read the text on the screen and perform actions. Active only after the owner enables it in Accessibility settings. */
class ScreenReaderService : AccessibilityService() {
    companion object {
        @Volatile var instance: ScreenReaderService? = null
        val isEnabled get() = instance != null

        fun readScreen(): String? {
            val svc = instance ?: return null
            val root = svc.rootInActiveWindow ?: return null
            if (root.packageName?.toString() == svc.packageName) return null     // do not read Mita's own UI
            val sb = StringBuilder()
            sb.append("App: ").append(root.packageName).append('\n')
            var budget = 500
            fun walk(n: AccessibilityNodeInfo?, depth: Int) {
                if (n == null || budget <= 0 || depth > 30 || sb.length > 2200) return
                budget--
                val t = n.text?.toString()?.trim().orEmpty()
                val d = n.contentDescription?.toString()?.trim().orEmpty()
                val s = if (t.isNotEmpty()) t else d
                if (s.isNotEmpty() && n.isVisibleToUser) sb.append(s.take(200)).append('\n')
                for (i in 0 until n.childCount) walk(n.getChild(i), depth + 1)
            }
            walk(root, 0)
            return sb.toString().take(2400)
        }
    }

    override fun onServiceConnected() { instance = this }
    override fun onUnbind(intent: android.content.Intent?): Boolean { instance = null; return super.onUnbind(intent) }
    override fun onDestroy() { instance = null; super.onDestroy() }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}
}
