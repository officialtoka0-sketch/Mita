package com.mita.ai.phone

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo

/** Phone actions requested by the model via [act:...] tags. Runs only when phone control is enabled in settings. */
object PhoneActions {
    fun run(ctx: Context, cmdRaw: String): Boolean {
        val cmd = cmdRaw.trim()
        Log.i("PhoneActions", "act: $cmd")
        val svc = ScreenReaderService.instance
        return when {
            cmd == "home" -> svc?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME) ?: false
            cmd == "back" -> svc?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK) ?: false
            cmd == "recents" -> svc?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_RECENTS) ?: false
            cmd == "notifications" -> svc?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS) ?: false
            cmd == "scroll_down" -> scroll(svc, true)
            cmd == "scroll_up" -> scroll(svc, false)
            cmd.startsWith("click:") -> click(svc, cmd.removePrefix("click:").trim())
            cmd.startsWith("open:") -> openApp(ctx, cmd.removePrefix("open:").trim())
            else -> false
        }
    }

    private fun scroll(svc: ScreenReaderService?, forward: Boolean): Boolean {
        val root = svc?.rootInActiveWindow ?: return false
        fun find(n: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
            if (n == null) return null
            if (n.isScrollable) return n
            for (i in 0 until n.childCount) find(n.getChild(i))?.let { return it }
            return null
        }
        val s = find(root) ?: return false
        return s.performAction(if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)
    }

    private fun click(svc: ScreenReaderService?, text: String): Boolean {
        val root = svc?.rootInActiveWindow ?: return false
        val nodes = root.findAccessibilityNodeInfosByText(text)
        for (n in nodes) {
            var cur: AccessibilityNodeInfo? = n
            while (cur != null) {
                if (cur.isClickable) return cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                cur = cur.parent
            }
        }
        return false
    }

    private fun openApp(ctx: Context, name: String): Boolean {
        val pm = ctx.packageManager
        val q = name.lowercase()
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val match = pm.queryIntentActivities(intent, 0).firstOrNull { it.loadLabel(pm).toString().lowercase().contains(q) } ?: return false
        val launch = pm.getLaunchIntentForPackage(match.activityInfo.packageName) ?: return false
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try { ctx.startActivity(launch); true } catch (e: Exception) { false }
    }
}
