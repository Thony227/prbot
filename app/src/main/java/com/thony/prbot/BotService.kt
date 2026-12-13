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
import android.graphics.Rect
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
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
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

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val type = event?.eventType ?: return
        // Ignorer les événements de focus/hover sans changement visuel.
        // Les événements utiles réveillent la lecture et l'OCR sans les relancer
        // pour chaque notification d'accessibilité secondaire.
        when (type) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED,
            AccessibilityEvent.TYPE_VIEW_SCROLLED,
            AccessibilityEvent.TYPE_VIEW_CLICKED,
            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED,
            AccessibilityEvent.TYPE_WINDOWS_CHANGED -> Bot.screenRevision.update { it + 1L }
        }
    }

    override fun onInterrupt() {
        Bot.log("Service d'accessibilité interrompu : arrêt du moteur pour éviter les gestes aveugles.", 2)
        Bot.serviceOn.value = false
        Engine.stop()
    }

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

    private var ocrRevision = -1L
    private var ocrAt = 0L
    private var ocrNodes: List<N> = emptyList()
    private val recognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }

    /**
     * Lecture hybride : accessibilité Android + OCR ML Kit.
     * L'OCR complète l'arbre avec des zones de texte cliquables par coordonnées.
     */
    suspend fun snapSmart(): Snap? {
        val base = snap() ?: return null
        val revision = Bot.screenRevision.value
        val now = android.os.SystemClock.elapsedRealtime()

        // OCR limitée à une lecture par fenêtre d'environ 900 ms pour éviter de
        // relancer ML Kit sur chaque événement d'accessibilité.
        if (revision != ocrRevision && now - ocrAt >= 900L) {
            ocrAt = now
            // Les index OCR dépendent du nombre de nœuds de CET écran.
            // Ne jamais réutiliser les anciens index avec un nouvel arbre.
            ocrNodes = emptyList()
            val bitmap = screenshot()
            if (bitmap != null) {
                try {
                    val image = InputImage.fromBitmap(bitmap, 0)
                    ocrNodes = suspendCancellableCoroutine { cont ->
                        recognizer.process(image)
                            .addOnSuccessListener { result ->
                                val found = result.textBlocks.flatMap { block ->
                                    block.lines.mapNotNull { line ->
                                        val box = line.boundingBox ?: return@mapNotNull null
                                        if (line.text.isBlank()) return@mapNotNull null
                                        N(0, -1, 0, base.pkg, "ocr_text", "ocr/text", line.text, "", "",
                                            false, false, false, true, false, Rect(box), null)
                                    }
                                }.mapIndexed { index, n ->
                                    val parent = base.nodes
                                        .filter { it.r.contains(n.r.centerX(), n.r.centerY()) }
                                        .minByOrNull { it.w.toLong() * it.h.toLong() }?.idx ?: -1
                                    val depth = if (parent >= 0) base.nodes[parent].depth + 1 else 0
                                    N(index + base.nodes.size, parent, depth, n.pkg, n.cls, n.id, n.text, n.desc, n.url,
                                        false, false, false, true, false, n.r, null)
                                }
                                if (cont.isActive) cont.resume(found)
                            }
                            .addOnFailureListener { if (cont.isActive) cont.resume(emptyList()) }
                    }
                    ocrRevision = revision
                    if (ocrNodes.isNotEmpty()) Bot.log("OCR : ${ocrNodes.size} lignes de texte reconnues à l'écran.", 0)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    Bot.log("OCR indisponible : ${e.message}", 2)
                } finally {
                    bitmap.recycle()
                }
            }
        }

        // Si l'écran a changé pendant le délai OCR, on rend seulement l'arbre courant.
        // Les anciens nœuds OCR ne sont fusionnés qu'avec leur révision exacte.
        return if (revision == ocrRevision && ocrNodes.isNotEmpty()) {
            Snap(base.pkg, base.nodes + ocrNodes)
        } else {
            base
        }
    }

    fun activePkg(): String? = rootInActiveWindow?.packageName?.toString()

    /** Toutes les fenêtres visibles (utile pour le diagnostic). */
    fun dumpAll(): String {
        val sb = StringBuilder()
        sb.append("Kaleidoscope diagnostic — ${java.util.Date()}\n\n")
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

    private suspend fun awaitUnpaused() {
        if (Bot.running.value && Bot.paused.value) {
            Bot.activity.value = BotActivity.PAUSED
            Bot.paused.first { paused -> !paused }
        }
    }

    /** Clique sur l'élément (ou son premier parent cliquable). */
    fun clickNode(n: N): Boolean {
        var cur: AccessibilityNodeInfo? = n.info ?: return false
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
        awaitUnpaused()
        if (clickNode(n)) return true
        return tap(n.cx, n.cy)
    }

    suspend fun tap(x: Int, y: Int, dur: Long = 60): Boolean {
        awaitUnpaused()
        val p = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
        return gesture(p, dur)
    }

    suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, dur: Long = 250): Boolean {
        awaitUnpaused()
        val p = Path().apply {
            moveTo(x1.toFloat(), y1.toFloat())
            lineTo(x2.toFloat(), y2.toFloat())
        }
        return gesture(p, dur)
    }

    suspend fun doubleTap(x: Int, y: Int): Boolean {
        awaitUnpaused()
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

    suspend fun setText(n: N, text: String): Boolean {
        awaitUnpaused()
        val b = Bundle()
        b.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        val info = n.info ?: return false
        info.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        return info.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b)
    }

    suspend fun back(): Boolean {
        awaitUnpaused()
        return performGlobalAction(GLOBAL_ACTION_BACK)
    }

    suspend fun launchPackage(pkg: String): Boolean {
        awaitUnpaused()
        val i = packageManager.getLaunchIntentForPackage(pkg) ?: return false
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            startActivity(i)
            true
        } catch (_: Throwable) {
            false
        }
    }

    suspend fun openUrl(url: String, pkg: String? = null): Boolean {
        awaitUnpaused()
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
        if (activePkg() != Cfg.state.value.igPackage) {
            Bot.log("Capture refusée : l'écran actif n'est pas Instagram.", 2)
            return null
        }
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

/** Pastille flottante : état + bouton Pause/Reprise + bouton Stop. Garde aussi l'écran allumé. */
object Overlay {
    private var wm: WindowManager? = null
    private var root: LinearLayout? = null
    private var scope: CoroutineScope? = null

    suspend fun hideForShot(hide: Boolean) {
        withContext(Dispatchers.Main) { root?.alpha = if (hide) 0f else 1f }
    }

    private fun button(svc: BotService, icon: Int, color: Int, onTap: () -> Unit): ImageView =
        ImageView(svc).apply {
            setImageResource(icon)
            setColorFilter(Color.WHITE)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            minimumWidth = 64
            minimumHeight = 64
            setPadding(20, 20, 20, 20)
            background = GradientDrawable().apply {
                cornerRadius = 50f
                setColor(color)
            }
            setOnClickListener { onTap() }
        }

    fun attach(svc: BotService, ui: CoroutineScope) {
        if (root != null) return
        try {
            val w = svc.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            val status = TextView(svc).apply {
                text = "Kaleidoscope"
                setTextColor(0xFF00FF9C.toInt())
                typeface = android.graphics.Typeface.MONOSPACE
                textSize = 12f
                setPadding(10, 0, 18, 0)
            }
            val indicator = View(svc).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(0xFF757575.toInt())
                }
                layoutParams = LinearLayout.LayoutParams(18, 18).apply { marginEnd = 8 }
            }
            val pauseBtn = button(svc, android.R.drawable.ic_media_pause, 0xFF8A6A00.toInt()) {
                if (Bot.running.value) Engine.togglePause()
            }.apply { contentDescription = "Pause ou reprise" }
            val stopBtn = button(svc, android.R.drawable.ic_menu_close_clear_cancel, 0xFFA01830.toInt()) {
                Engine.stop()
            }.apply { contentDescription = "Arrêter Kaleidoscope" }
            val box = LinearLayout(svc).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(22, 12, 14, 12)
                background = GradientDrawable().apply {
                    cornerRadius = 80f
                    setColor(0xEE03070A.toInt())
                    setStroke(3, 0xFF00FF9C.toInt())
                }
                addView(indicator)
                addView(status)
                addView(pauseBtn, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = 10 })
                addView(stopBtn)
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
                x = 10
                y = 70
            }
            w.addView(box, lp)
            wm = w
            root = box
            scope = ui
            ui.launch {
                combine(Bot.running, Bot.paused, Bot.stats, Cfg.state, Bot.activity) { run, pau, st, cfg, activity ->
                    Triple(Triple(run, pau, st), cfg.overlay, activity)
                }.collect { (a, show, activity) ->
                    val (run, pau, st) = a
                    box.visibility = if (show && (run || pau)) View.VISIBLE else View.GONE
                    status.text = "${st.ok} OK · ${st.fail} ERR"
                    pauseBtn.setImageResource(if (pau) android.R.drawable.ic_media_play else android.R.drawable.ic_media_pause)
                    (pauseBtn.background as? GradientDrawable)?.setColor(if (pau) 0xFF0F7A3A.toInt() else 0xFF8A6A00.toInt())
                    val light = when (activity) {
                        BotActivity.SUCCESS -> 0xFF00C853.toInt()
                        BotActivity.NAVIGATING, BotActivity.READING -> 0xFF00B0FF.toInt()
                        BotActivity.ACTION, BotActivity.VERIFYING -> 0xFFFFD600.toInt()
                        BotActivity.ERROR -> 0xFFD50000.toInt()
                        BotActivity.PROTECTION -> 0xFFFF6D00.toInt()
                        BotActivity.PAUSED, BotActivity.IDLE -> 0xFF757575.toInt()
                    }
                    (indicator.background as? GradientDrawable)?.setColor(light)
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
