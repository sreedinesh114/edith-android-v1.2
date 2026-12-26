package com.edith.assistant

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.graphics.Rect
import android.media.AudioManager
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/** Lets the assistant press buttons and flip switches in other apps, only when you ask. */
class EdithAccessibilityService : AccessibilityService() {
    companion object {
        @Volatile
        var instance: EdithAccessibilityService? = null
    }

    override fun onServiceConnected() {
        instance = this
    }

    override fun onUnbind(intent: Intent?): Boolean {
        instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    fun perform(action: Int): Boolean = performGlobalAction(action)

    private fun walk(n: AccessibilityNodeInfo?, out: MutableList<AccessibilityNodeInfo>, depth: Int = 0) {
        if (n == null || depth > 40) return
        out.add(n)
        for (i in 0 until n.childCount) walk(n.getChild(i), out, depth + 1)
    }

    private fun labelOf(n: AccessibilityNodeInfo): String =
        (n.text?.toString() ?: "") + " " + (n.contentDescription?.toString() ?: "")

    private fun nearLabel(n: AccessibilityNodeInfo): String {
        val sb = StringBuilder(labelOf(n))
        var p = n.parent
        var d = 0
        while (p != null && d < 3) {
            sb.append(' ').append(labelOf(p))
            for (i in 0 until p.childCount) {
                val c = p.getChild(i)
                if (c != null) sb.append(' ').append(labelOf(c))
            }
            p = p.parent
            d++
        }
        return sb.toString().lowercase()
    }

    private fun clickNode(node: AccessibilityNodeInfo): Boolean {
        var n: AccessibilityNodeInfo? = node
        while (n != null && !n.isClickable) n = n.parent
        return n?.performAction(AccessibilityNodeInfo.ACTION_CLICK) ?: false
    }

    /** Clicks the first visible node whose text or description matches [rx]. */
    fun clickMatching(rx: Regex): Boolean {
        val root = rootInActiveWindow ?: return false
        val nodes = ArrayList<AccessibilityNodeInfo>()
        walk(root, nodes)
        val hit = nodes.firstOrNull {
            it.isVisibleToUser && (rx.containsMatchIn((it.text?.toString() ?: "").trim().lowercase()) ||
                rx.containsMatchIn((it.contentDescription?.toString() ?: "").trim().lowercase()))
        } ?: return false
        return clickNode(hit)
    }

    /**
     * On the open Settings screen, puts the switch next to a label matching [rx] into the wanted state.
     * Returns null when no switch was found.
     */
    fun setSwitch(rx: Regex, on: Boolean): Boolean? {
        val root = rootInActiveWindow ?: return null
        val nodes = ArrayList<AccessibilityNodeInfo>()
        walk(root, nodes)
        val switches = nodes.filter { it.isCheckable && it.isVisibleToUser }
        if (switches.isEmpty()) return null
        val pick = switches.firstOrNull { rx.containsMatchIn(nearLabel(it)) } ?: switches.first()
        if (pick.isChecked == on) return true
        clickNode(pick)
        return true
    }

    // ------------------------------------------------------------ reading and typing

    /** Visible text of the app in front, top to bottom. Returns null when my own app is in front. */
    fun screenText(maxChars: Int): String? {
        val root = rootInActiveWindow ?: return ""
        if (root.packageName?.toString() == packageName) return null
        val nodes = ArrayList<AccessibilityNodeInfo>()
        walk(root, nodes)
        val seen = LinkedHashSet<String>()
        val sb = StringBuilder()
        for (n in nodes) {
            if (!n.isVisibleToUser) continue
            val t = (n.text?.toString() ?: n.contentDescription?.toString() ?: "").trim()
            if (t.length < 2 || !seen.add(t)) continue
            sb.append(t).append(". ")
            if (sb.length >= maxChars) break
        }
        return sb.toString().take(maxChars)
    }

    /** Types into the field that has focus (or the first text box on screen). */
    fun typeText(text: String): Boolean {
        val root = rootInActiveWindow ?: return false
        var f: AccessibilityNodeInfo? = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        if (f == null || !f.isEditable) {
            val nodes = ArrayList<AccessibilityNodeInfo>()
            walk(root, nodes)
            f = nodes.firstOrNull { it.isEditable && it.isVisibleToUser }
        }
        if (f == null) return false
        val current = if (f.isShowingHintText) "" else (f.text?.toString() ?: "")
        val b = Bundle()
        b.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, if (current.isEmpty()) text else "$current $text")
        return f.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b)
    }

    fun scroll(forward: Boolean): Boolean {
        val root = rootInActiveWindow ?: return false
        val nodes = ArrayList<AccessibilityNodeInfo>()
        walk(root, nodes)
        val node = nodes.filter { it.isScrollable && it.isVisibleToUser }.maxByOrNull {
            val r = Rect()
            it.getBoundsInScreen(r)
            r.width() * r.height()
        } ?: return false
        return node.performAction(if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)
    }

    // ------------------------------------------------------------ playing a song
    private fun musicOn(): Boolean = (getSystemService(AUDIO_SERVICE) as AudioManager).isMusicActive

    /**
     * After a music app's search page is open: waits for results, taps the first one that matches the
     * words you said, and presses Play if it didn't start by itself.
     * Returns the title it tapped, or null if nothing on screen matched.
     */
    fun pickAndPlay(pkg: String, query: String): String? {
        val tokens = query.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length >= 3 }
        val need = if (tokens.isEmpty()) 0 else (tokens.size + 1) / 2
        val screenH = resources.displayMetrics.heightPixels
        val deadline = System.currentTimeMillis() + 14000
        var title: String? = null
        while (System.currentTimeMillis() < deadline && title == null) {
            Thread.sleep(800)
            val root = rootInActiveWindow ?: continue
            if (root.packageName?.toString() != pkg) continue
            val nodes = ArrayList<AccessibilityNodeInfo>()
            walk(root, nodes)
            var best: AccessibilityNodeInfo? = null
            var bestScore = 0
            var bestTop = Int.MAX_VALUE
            for (n in nodes) {
                if (!n.isVisibleToUser || (n.className?.toString() ?: "").contains("EditText")) continue
                val label = ((n.text?.toString() ?: "") + " " + (n.contentDescription?.toString() ?: "")).lowercase().trim()
                if (label.isEmpty()) continue
                val r = Rect()
                n.getBoundsInScreen(r)
                if (r.top < screenH * 0.14) continue
                val score = tokens.count { label.contains(it) }
                if (score < need || score == 0) continue
                if (score > bestScore || (score == bestScore && r.top < bestTop)) {
                    best = n; bestScore = score; bestTop = r.top
                }
            }
            if (best != null && clickNode(best)) {
                title = (best.text?.toString() ?: best.contentDescription?.toString() ?: query).trim()
            }
        }
        if (title == null) return null
        Thread.sleep(2500)
        if (!musicOn()) {
            clickMatching(Regex("^(?:play|shuffle play|play button|resume)$"))
            Thread.sleep(2000)
        }
        return title
    }

    fun isMusicPlaying(): Boolean = musicOn()
}
