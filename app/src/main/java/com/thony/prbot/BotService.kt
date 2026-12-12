package com.thony.prbot

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.TextView
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * Le "robot" : un service d'accessibilité Android. Il lit l'écran (navigateur, Instagram)
 * et réalise les appuis, comme le ferait un doigt.
 */
class BotService : AccessibilityService() {

    companion object {
        @Volatile
        var inst: BotService? = null
    }

    private val ui = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onServiceConnected() {
        super.onServiceConnected()
        inst = this
        Bot.serviceOn.value = true
        Bot.log("Service d'accessibilité connecté", 1)
        Overlay.attach(this, ui)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        Engine.stop()
        Overlay.detach()
        Bot.serviceOn.value = false
        inst = null
        ui.cancel()
        return super.onUnbind(intent)
    }

    // ------------------------------------------------------------------ lecture

    fun snap(): Snap? {
        val root = rootInActiveWindow ?: return null
        return try {
            Reader.snapshot(root)
        } catch (_: Throwable) {
            null
        }
    }

    fun activePkg(): String? = rootInActiveWindow?.packageName?.toString()

    /** Toutes les fenêtres visibles (utile pour le diagnostic). */
    fun dumpAll(): String {
        val sb = StringBuilder()
        sb.append("PRBot diagnostic — ${java.util.Date()}\n\n")
        val ws = try {
            windows
        } catch (_: Throwable) {
            emptyList()
        }
        if (ws.isEmpty()) {
            snap()?.let { sb.append(Reader.dump(it)) } ?: sb.append("(aucune fenêtre lisible)\n")
        } else {
            for (w in ws) {
                sb.append("=== FENETRE type=${w.type} layer=${w.layer} actif=${w.isActive} titre=${w.title}\n")
                val r = w.root ?: continue
                try {
                    sb.append(Reader.dump(Reader.snapshot(r)))
                } catch (e: Throwable) {
                    sb.append("(erreur de lecture : ${e.message})\n")
                }
                sb.append('\n')
            }
        }
        return sb.toString()
    }

    // ------------------------------------------------------------------ actions

    /** Clique sur l'élément (ou son premier parent cliquable). */
    fun clickNode(n: N): Boolean {
        var cur: AccessibilityNodeInfo? = n.info
        var hops = 0
        while (cur != null && hops < 6) {
            if (cur.isClickable && cur.isEnabled) {
                if (cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
                break
            }
            cur = cur.parent
            hops++
        }
        return false
    }

    /** Clic par l'API, sinon appui tactile au centre de l'élément. */
    suspend fun click(n: N): Boolean {
        if (clickNode(n)) return true
        return tap(n.cx, n.cy)
    }

    suspend fun tap(x: Int, y: Int, dur: Long = 60): Boolean {
        val p = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
        return gesture(p, dur)
    }

    suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, dur: Long = 250): Boolean {
        val p = Path().apply {
            moveTo(x1.toFloat(), y1.toFloat())
            lineTo(x2.toFloat(), y2.toFloat())
        }
        return gesture(p, dur)
    }

    suspend fun doubleTap(x: Int, y: Int): Boolean {
        val p1 = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
        val p2 = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
        val g = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(p1, 0, 40))
            .addStroke(GestureDescription.StrokeDescription(p2, 130, 40))
            .build()
        return dispatch(g)
    }

    private suspend fun gesture(p: Path, dur: Long): Boolean {
        val g = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(p, 0, dur))
            .build()
        return dispatch(g)
    }

    private suspend fun dispatch(g: GestureDescription): Boolean = suspendCancellableCoroutine { cont ->
        val ok = dispatchGesture(g, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                if (cont.isActive) cont.resume(true)
            }

            override fun onCancelled(gestureDescription: GestureDescription?) {
                if (cont.isActive) cont.resume(false)
            }
        }, null)
        if (!ok && cont.isActive) cont.resume(false)
    }

    fun setText(n: N, text: String): Boolean {
        val b = Bundle()
        b.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        n.info.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        return n.info.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b)
    }

    fun back(): Boolean = performGlobalAction(GLOBAL_ACTION_BACK)

    fun launchPackage(pkg: String): Boolean {
        val i = packageManager.getLaunchIntentForPackage(pkg) ?: return false
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            startActivity(i)
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun openUrl(url: String, pkg: String? = null): Boolean {
        val i = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (pkg != null) i.setPackage(pkg)
        return try {
            startActivity(i)
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun isInstalled(pkg: String): Boolean = packageManager.getLaunchIntentForPackage(pkg) != null

    fun toast(msg: String) {
        ui.launch { Toast.makeText(applicationContext, msg, Toast.LENGTH_LONG).show() }
    }

    fun copyToClipboard(label: String, text: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
    }

    val screenW: Int get() = resources.displayMetrics.widthPixels
    val screenH: Int get() = resources.displayMetrics.heightPixels
}

/** Petite pastille flottante : touche = pause/reprise, appui long = arrêt. Garde aussi l'écran allumé. */
object Overlay {
    private var wm: WindowManager? = null
    private var tv: TextView? = null
    private var scope: CoroutineScope? = null

    fun attach(svc: BotService, ui: CoroutineScope) {
        if (tv != null) return
        try {
            val w = svc.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            val v = TextView(svc).apply {
                text = "PRBot"
                setTextColor(Color.WHITE)
                textSize = 12f
                setPadding(30, 14, 30, 14)
                background = GradientDrawable().apply {
                    cornerRadius = 80f
                    setColor(0xDD141A2B.toInt())
                    setStroke(3, 0xFF22D3EE.toInt())
                }
                setOnClickListener {
                    if (Bot.running.value) Engine.togglePause()
                }
                setOnLongClickListener {
                    Engine.stop()
                    true
                }
            }
            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.TOP or Gravity.END
                x = 12
                y = 70
            }
            w.addView(v, lp)
            wm = w
            tv = v
            scope = ui
            ui.launch {
                combine(Bot.running, Bot.paused, Bot.stats, Cfg.state) { run, pau, st, cfg ->
                    Triple(Triple(run, pau, st), cfg.overlay, 0)
                }.collect { (a, show, _) ->
                    val (run, pau, st) = a
                    v.visibility = if (show && (run || pau)) android.view.View.VISIBLE else android.view.View.GONE
                    v.text = (if (pau) "⏸ " else "● ") + "${st.ok} ✓  ${st.fail} ✗"
                }
            }
        } catch (e: Throwable) {
            Bot.log("Pastille flottante indisponible : ${e.message}", 2)
        }
    }

    fun detach() {
        try {
            tv?.let { wm?.removeView(it) }
        } catch (_: Throwable) {
        }
        tv = null
        wm = null
    }
}
