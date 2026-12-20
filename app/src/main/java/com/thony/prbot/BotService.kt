package com.thony.prbot

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ClipData
import android.content.ContentValues
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.view.Display
import android.view.View
import android.view.Gravity
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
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

    /** Durée moyenne (ms) d'une lecture d'écran : sert à alléger le bot sur les téléphones lents. */
    @Volatile var snapMs: Long = 0L

    fun snap(): Snap? {
        // Sur certains téléphones (EMUI/Honor…), la fenêtre « active » est parfois introuvable : on parcourt alors toutes les fenêtres.
        val root = rootInActiveWindow?.takeIf { it.packageName != null } ?: fallbackRoot() ?: return null
        val t0 = System.currentTimeMillis()
        return try {
            Reader.snapshot(root, Bot.lite.value).also {
                val d = System.currentTimeMillis() - t0
                snapMs = if (snapMs == 0L) d else (snapMs * 7 + d * 3) / 10
                val lm = Cfg.state.value.liteMode
                if (lm == 1 && !Bot.lite.value) Bot.lite.value = true
                if (lm == 0 && snapMs > 250 && !Bot.lite.value) {
                    Bot.lite.value = true
                    Bot.log("Téléphone lent détecté (lecture ${snapMs} ms) : mode léger activé.", 2)
                }
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun fallbackRoot(): AccessibilityNodeInfo? = try {
        windows.filter { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION }
            .sortedByDescending { it.layer }
            .firstNotNullOfOrNull { w -> w.root?.takeIf { it.packageName != null && it.packageName.toString() != packageName } }
    } catch (_: Throwable) {
        null
    }

    fun activePkg(): String? = rootInActiveWindow?.packageName?.toString() ?: fallbackRoot()?.packageName?.toString()

    /** Toutes les fenêtres visibles (utile pour le diagnostic). */
    fun dumpAll(): String {
        val sb = StringBuilder()
        sb.append("GhostPR diagnostic — ${java.util.Date()}\n\n")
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
        Bot.awaitResume()
        if (!allowed(false)) return false
        Bot.setLed(Led.ACT, 700)
        if (clickNode(n)) return true
        return tap(n.cx, n.cy)
    }

    private var lastBlockLog = 0L

    /**
     * Garde-fou : le bot ne touche JAMAIS qu'au navigateur (pr.social).
     * Instagram n'est touché que pendant l'action demandée (Bot.igPhase) et n'est JAMAIS balayé
     * (sinon on change de reel ou on actualise le fil). Rien n'est touché dans les autres applis.
     */
    private suspend fun allowed(swipe: Boolean): Boolean {
        val act = activePkg() ?: return true
        val b = Bot.browserPkg
        val igp = Cfg.state.value.igPackage
        val raison: String? = when {
            swipe && act == packageName -> "Kaléidoscope est au premier plan"
            act == igp || act.contains("instagram") ->
                if (swipe) "balayage interdit dans Instagram" else if (!Bot.igPhase) "Instagram hors action demandée" else null
            swipe && b != null && act != b -> "balayage hors navigateur ($act)"
            swipe && b == null && (act.contains("launcher") || act.contains("systemui") || act.contains("home")) -> "balayage hors navigateur ($act)"
            else -> null
        }
        if (raison == null) return true
        val t = System.currentTimeMillis()
        if (t - lastBlockLog > 4000) {
            lastBlockLog = t
            Bot.log("Geste ignoré : $raison.", 0)
        }
        delay(350)
        return false
    }

    /**
     * Appui tactile. Certains téléphones (Huawei/Honor sous Android 8…) annulent un appui totalement immobile :
     * le doigt glisse donc d'un pixel, et un 2e essai plus long est fait si le geste est quand même annulé.
     */
    suspend fun tap(x: Int, y: Int, dur: Long = 100, bouge: Boolean = true): Boolean {
        Bot.awaitResume()
        if (!allowed(false)) return false
        Bot.setLed(Led.ACT, 700)
        fun chemin(d: Float) = Path().apply {
            moveTo(x.toFloat(), y.toFloat())
            if (bouge) lineTo(x.toFloat() + d, y.toFloat() + d)
        }
        if (gesture(chemin(1f), dur)) {
            gestFail = 0
            return true
        }
        delay(150)
        val ok = gesture(chemin(2f), dur + 40)
        if (ok) gestFail = 0 else gestFail++
        return ok
    }

    /** Nombre d'appuis tactiles refusés d'affilée par le téléphone (≥ 2 : on privilégie le clic d'accessibilité). */
    @Volatile var gestFail = 0

    /** Clic d'accessibilité complet : focus puis clic sur l'élément ou son premier parent cliquable. */
    fun clickDeep(n: N): Boolean {
        try {
            n.info.performAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS)
        } catch (_: Throwable) {
        }
        return clickNode(n)
    }

    suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, dur: Long = 250): Boolean {
        Bot.awaitResume()
        if (!allowed(true)) return false
        Bot.setLed(Led.ACT, 500)
        val p = Path().apply {
            moveTo(x1.toFloat(), y1.toFloat())
            lineTo(x2.toFloat(), y2.toFloat())
        }
        return gesture(p, dur)
    }

    suspend fun doubleTap(x: Int, y: Int): Boolean {
        Bot.awaitResume()
        if (!allowed(false)) return false
        val p1 = Path().apply { moveTo(x.toFloat(), y.toFloat()); lineTo(x + 1f, y + 1f) }
        val p2 = Path().apply { moveTo(x.toFloat(), y.toFloat()); lineTo(x + 1f, y + 1f) }
        val g = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(p1, 0, 50))
            .addStroke(GestureDescription.StrokeDescription(p2, 150, 50))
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

    /** Touche « Entrée » du clavier dans un champ (Android 11+). */
    fun imeEnter(n: N): Boolean {
        if (Build.VERSION.SDK_INT < 30) return false
        return try {
            n.info.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
        } catch (_: Throwable) {
            false
        }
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

    // ------------------------------------------------------------------ capture d'écran (preuve)

    /** Capture d'écran par le service d'accessibilité (Android 11+). null si indisponible. */
    suspend fun screenshot(): Bitmap? {
        if (Build.VERSION.SDK_INT < 30) return null
        return suspendCancellableCoroutine { cont ->
            try {
                takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
                    override fun onSuccess(r: ScreenshotResult) {
                        val bmp = try {
                            Bitmap.wrapHardwareBuffer(r.hardwareBuffer, r.colorSpace)?.copy(Bitmap.Config.ARGB_8888, false)
                        } catch (_: Throwable) {
                            null
                        }
                        try {
                            r.hardwareBuffer.close()
                        } catch (_: Throwable) {
                        }
                        if (cont.isActive) cont.resume(bmp)
                    }

                    override fun onFailure(errorCode: Int) {
                        Bot.log("Capture d'écran refusée (code $errorCode).", 2)
                        if (cont.isActive) cont.resume(null)
                    }
                })
            } catch (e: Throwable) {
                Bot.log("Capture d'écran impossible : ${e.message}", 2)
                if (cont.isActive) cont.resume(null)
            }
        }
    }

    /** Prend une capture (pastille masquée) et l'enregistre dans Images/PRSocial. */
    suspend fun captureProof(): Proof? {
        if (Build.VERSION.SDK_INT < 30) return null
        Overlay.hideForShot(true)
        kotlinx.coroutines.delay(150)
        var shot: Bitmap? = null
        try {
            shot = screenshot()
        } finally {
            Overlay.hideForShot(false)
        }
        val bmp = shot ?: return null
        return try {
            saveProof(bmp)
        } catch (e: Throwable) {
            Bot.log("Enregistrement de la capture impossible : ${e.message}", 2)
            null
        } finally {
            bmp.recycle()
        }
    }

    private fun saveProof(bmp: Bitmap): Proof? {
        val name = "preuve_${System.currentTimeMillis()}.jpg"
        val v = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            if (Build.VERSION.SDK_INT >= 29) {
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/PRSocial")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
        }
        val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v) ?: return null
        contentResolver.openOutputStream(uri)?.use { bmp.compress(Bitmap.CompressFormat.JPEG, 88, it) } ?: return null
        if (Build.VERSION.SDK_INT >= 29) {
            val done = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
            contentResolver.update(uri, done, null, null)
        }
        purgeProofs()
        return Proof(uri, name)
    }

    /** Garde les 30 dernières captures de l'appli, supprime les plus anciennes. */
    private fun purgeProofs() {
        try {
            val ids = ArrayList<Long>()
            contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.Images.Media._ID),
                "${MediaStore.Images.Media.DISPLAY_NAME} LIKE ?",
                arrayOf("preuve_%.jpg"),
                "${MediaStore.Images.Media.DATE_ADDED} DESC",
            )?.use { c -> while (c.moveToNext()) ids.add(c.getLong(0)) }
            for (id in ids.drop(30)) {
                contentResolver.delete(
                    android.content.ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id), null, null,
                )
            }
        } catch (_: Throwable) {
        }
    }

    val screenW: Int get() = resources.displayMetrics.widthPixels
    val screenH: Int get() = resources.displayMetrics.heightPixels
}

/** Capture de preuve enregistrée dans la galerie. */
class Proof(val uri: Uri, val name: String)

/** Icône dessinée (pas d'emoji) : pause, lecture, stop. */
class GlyphView(ctx: Context, var kind: Int) : View(ctx) {
    private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }

    override fun onMeasure(w: Int, h: Int) {
        val d = (28 * resources.displayMetrics.density).toInt()
        setMeasuredDimension(d, d)
    }

    override fun onDraw(c: android.graphics.Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val m = w * 0.28f
        when (kind) {
            0 -> { // pause
                val bw = w * 0.16f
                c.drawRoundRect(m, m, m + bw, h - m, 3f, 3f, paint)
                c.drawRoundRect(w - m - bw, m, w - m, h - m, 3f, 3f, paint)
            }
            1 -> { // lecture
                val p = Path().apply {
                    moveTo(m + w * 0.04f, m)
                    lineTo(w - m + w * 0.04f, h / 2)
                    lineTo(m + w * 0.04f, h - m)
                    close()
                }
                c.drawPath(p, paint)
            }
            else -> c.drawRoundRect(m, m, w - m, h - m, 4f, 4f, paint) // stop
        }
    }
}

/** Pastille flottante : témoin lumineux d'état + Pause/Reprise + Stop. Garde aussi l'écran allumé. */
object Overlay {
    private var wm: WindowManager? = null
    private var root: LinearLayout? = null
    private var scope: CoroutineScope? = null

    suspend fun hideForShot(hide: Boolean) {
        withContext(Dispatchers.Main) { root?.alpha = if (hide) 0f else 1f }
    }

    private fun round(color: Int): GradientDrawable = GradientDrawable().apply {
        cornerRadius = 60f
        setColor(color)
    }

    private fun glyphButton(svc: BotService, kind: Int, color: Int, onTap: () -> Unit): GlyphView =
        GlyphView(svc, kind).apply {
            background = round(color)
            setOnClickListener { onTap() }
        }

    fun attach(svc: BotService, ui: CoroutineScope) {
        if (root != null) return
        try {
            val w = svc.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            val d = svc.resources.displayMetrics.density
            val led = View(svc).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Led.IDLE.argb)
                    setStroke(3, 0x66FFFFFF)
                }
            }
            val label = TextView(svc).apply {
                text = "KALÉIDOSCOPE"
                setTextColor(0xFFFFE9E9.toInt())
                typeface = android.graphics.Typeface.DEFAULT_BOLD
                textSize = 11f
                setPadding((8 * d).toInt(), 0, (10 * d).toInt(), 0)
            }
            val pauseBtn = glyphButton(svc, 0, 0xFF8A6A00.toInt()) {
                if (Bot.running.value) Engine.togglePause()
            }
            val stopBtn = glyphButton(svc, 2, 0xFFA01830.toInt()) { Engine.stop() }
            val box = LinearLayout(svc).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding((12 * d).toInt(), (8 * d).toInt(), (8 * d).toInt(), (8 * d).toInt())
                background = GradientDrawable().apply {
                    cornerRadius = 80f
                    setColor(0xEE0B0205.toInt())
                    setStroke(3, 0xFFB3122B.toInt())
                }
                addView(led, LinearLayout.LayoutParams((18 * d).toInt(), (18 * d).toInt()))
                addView(label)
                addView(pauseBtn, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = (8 * d).toInt() })
                addView(stopBtn)
            }
            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    (if (Cfg.state.value.keepAwake) WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON else 0) or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.TOP or Gravity.END
                x = 10
                y = 70
            }
            w.addView(box, lp)
            wm = w
            root = box
            scope = ui
            ui.launch {
                combine(Bot.running, Bot.paused, Bot.stats, Bot.led, Cfg.state) { run, pau, st, l, cfg ->
                    arrayOf<Any>(run, pau, st, l, cfg.overlay)
                }.collect { a ->
                    val run = a[0] as Boolean
                    val pau = a[1] as Boolean
                    val st = a[2] as Stats
                    val l = if (pau) Led.PAUSE else if (!run) Led.IDLE else a[3] as Led
                    val show = a[4] as Boolean
                    box.visibility = if (show && run) View.VISIBLE else View.GONE
                    (led.background as? GradientDrawable)?.setColor(l.argb)
                    label.text = "${l.label}  ${st.ok}/${st.ok + st.fail}"
                    pauseBtn.kind = if (pau) 1 else 0
                    pauseBtn.invalidate()
                    (pauseBtn.background as? GradientDrawable)?.setColor(if (pau) 0xFF0F7A3A.toInt() else 0xFF8A6A00.toInt())
                }
            }
            // Le témoin doit aussi se remettre à « lecture/inactif » quand rien ne le met à jour.
            ui.launch {
                while (true) {
                    kotlinx.coroutines.delay(1500)
                    if (Bot.running.value && Bot.led.value != Led.IDLE) Bot.setLed(Led.READ)
                }
            }
        } catch (e: Throwable) {
            Bot.log("Pastille flottante indisponible : ${e.message}", 2)
        }
    }

    fun detach() {
        try {
            root?.let { wm?.removeView(it) }
        } catch (_: Throwable) {
        }
        root = null
        wm = null
    }
}
