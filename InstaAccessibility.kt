package com.venice.prbot

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import org.json.JSONArray
import org.json.JSONObject

class InstaAccessibility : AccessibilityService() {

    companion object { @Volatile var instance: InstaAccessibility? = null }

    override fun onServiceConnected() { instance = this }

    override fun onDestroy() { instance = null; super.onDestroy() }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {}

    private fun champActif(): AccessibilityNodeInfo? {
        val root = rootInActiveWindow ?: return null
        return root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            ?: root.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY)
    }

    fun pasteFocused(): Boolean {
        val n = champActif() ?: return false
        return n.performAction(AccessibilityNodeInfo.ACTION_PASTE)
    }

    fun enterFocused(): Boolean {
        val n = champActif() ?: return false
        return n.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
    }

    fun dumpJson(): String {
        val root = rootInActiveWindow ?: return ""
        val arr = JSONArray()
        val r = Rect()

        fun walk(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > 40) return
            if (node.isVisibleToUser) {
                node.getBoundsInScreen(r)
                if (r.width() > 0 && r.height() > 0) {
                    val o = JSONObject()
                    o.put("x1", r.left); o.put("y1", r.top)
                    o.put("x2", r.right); o.put("y2", r.bottom)
                    o.put("txt", (node.text ?: "").toString())
                    o.put("desc", (node.contentDescription ?: "").toString())
                    o.put("resid", (node.viewIdResourceName ?: "").lowercase())
                    o.put("pkg", (node.packageName ?: "").toString().lowercase())
                    o.put("cls", (node.className ?: "").toString().lowercase())
                    o.put("selected", node.isSelected)
                    o.put("checked", node.isChecked)
                    o.put("clickable", node.isClickable)
                    o.put("cx", (r.left + r.right) / 2)
                    o.put("cy", (r.top + r.bottom) / 2)
                    arr.put(o)
                }
            }
            for (i in 0 until node.childCount) walk(node.getChild(i), depth + 1)
        }

        walk(root, 0)
        return arr.toString()
    }
}
