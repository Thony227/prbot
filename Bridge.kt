package com.venice.prbot

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.ActivityManager
import android.app.Instrumentation
import android.content.*
import android.graphics.Bitmap
import android.graphics.Path
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.*
import android.view.Display
import android.webkit.WebView
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

object Bridge {
    @Volatile var activity: MainActivity? = null
    @Volatile var web: WebView? = null
    @Volatile var pendingFile: File? = null
    @Volatile private var capturedUrl: String = ""
    private val main = Handler(Looper.getMainLooper())

    @JvmStatic fun js(code: String): String {
        val latch = CountDownLatch(1)
        val out = arrayOfNulls<String>(1)
        main.post {
            val w = web
            if (w == null) latch.countDown()
            else w.evaluateJavascript(code) { v -> out[0] = v; latch.countDown() }
        }
        latch.await(8, TimeUnit.SECONDS)
        return out[0] ?: ""
    }

    @JvmStatic fun dump(): String {
        val svc = InstaAccessibility.instance ?: return ""
        val latch = CountDownLatch(1)
        val out = arrayOfNulls<String>(1)
        main.post { out[0] = svc.dumpJson(); latch.countDown() }
        latch.await(9, TimeUnit.SECONDS)
        return out[0] ?: ""
    }

    @JvmStatic fun tap(x: Int, y: Int, method: Int): Boolean {
        val svc = InstaAccessibility.instance ?: return false
        val strokes = ArrayList<GestureDescription.StrokeDescription>()
        if (method == 3) {
            val p1 = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
            val p2 = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
            strokes.add(GestureDescription.StrokeDescription(p1, 0, 60))
            strokes.add(GestureDescription.StrokeDescription(p2, 120, 60))
        } else {
            val p = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
            strokes.add(GestureDescription.StrokeDescription(p, 0, if (method == 1) 80 else 60))
        }
        val b = GestureDescription.Builder()
        strokes.forEach { b.addStroke(it) }
        val latch = CountDownLatch(1)
        var ok = false
        svc.dispatchGesture(b.build(), object : AccessibilityService.GestureResultCallback() {
            override fun onCompleted(g: GestureDescription?) { ok = true; latch.countDown() }
            override fun onCancelled(g: GestureDescription?) { latch.countDown() }
        }, null)
        latch.await(5, TimeUnit.SECONDS)
        return ok
    }

    @JvmStatic fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, ms: Int): Boolean {
        val svc = InstaAccessibility.instance ?: return false
        val p = Path().apply {
            moveTo(x1.toFloat(), y1.toFloat()); lineTo(x2.toFloat(), y2.toFloat())
        }
        val latch = CountDownLatch(1)
        var ok = false
        svc.dispatchGesture(
            GestureDescription.Builder().addStroke(
                GestureDescription.StrokeDescription(p, 0, ms.toLong())).build(),
            object : AccessibilityService.GestureResultCallback() {
                override fun onCompleted(g: GestureDescription?) { ok = true; latch.countDown() }
                override fun onCancelled(g: GestureDescription?) { latch.countDown() }
            }, null)
        latch.await(5, TimeUnit.SECONDS)
        return ok
    }

    @JvmStatic fun screenshot(): String {
        val svc = InstaAccessibility.instance ?: return ""
        val latch = CountDownLatch(1)
        val out = arrayOfNulls<String>(1)
        svc.takeScreenshot(Display.DEFAULT_DISPLAY, { r -> main.post(r) },
            object : AccessibilityService.TakeScreenshotCallback {
                override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
                    try {
                        val buffer = result.hardwareBuffer
                        try {
                            val bmp = Bitmap.wrapHardwareBuffer(buffer, result.colorSpace)
                                ?.copy(Bitmap.Config.ARGB_8888, false)
                            if (bmp != null) out[0] = save(bmp)
                        } finally {
                            buffer.close()
                        }
                    } catch (e: Exception) {
                    } finally {
                        latch.countDown()
                    }
                }

                override fun onFailure(errorCode: Int) { latch.countDown() }
            })
        latch.await(9, TimeUnit.SECONDS)
        return out[0] ?: ""
    }

    private fun save(bmp: Bitmap): String {
        val a = activity ?: return ""
        val dir = File(a.getExternalFilesDir("preuves"), "").apply { mkdirs() }
        val f = File(dir, "preuve_${System.currentTimeMillis()}.png")
        FileOutputStream(f).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        MediaScannerConnection.scanFile(a, arrayOf(f.absolutePath), null, null)
        return f.absolutePath
    }

    @JvmStatic fun openUrl(url: String, pkg: String): Boolean {
        val a = activity ?: return false
        val i = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (pkg.isNotEmpty()) i.setPackage(pkg)
        return try {
            a.startActivity(i); true
        } catch (e: Exception) {
            try {
                i.setPackage(null); a.startActivity(i); true
            } catch (e2: Exception) { false }
        }
    }

    @JvmStatic fun launch(pkg: String): Boolean {
        val a = activity ?: return false
        val i = a.packageManager.getLaunchIntentForPackage(pkg) ?: return false
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try { a.startActivity(i); true } catch (e: Exception) { false }
    }

    @JvmStatic fun bringFront() {
        val a = activity ?: return
        main.post {
            try {
                (a.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager)
                    .moveTaskToFront(a.taskId, 0)
            } catch (e: Exception) {
            }
            // Android 10+ bloque souvent moveTaskToFront depuis l'arrière-plan : second chemin.
            if (activity?.resumed != true) {
                try {
                    val i = Intent(a, MainActivity::class.java).addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or
                            Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    (InstaAccessibility.instance ?: a).startActivity(i)
                } catch (e: Exception) {
                }
            }
        }
    }

    @JvmStatic fun isForeground(): Boolean = activity?.resumed == true

    @JvmStatic fun url(): String {
        val w = web ?: return ""
        val l = arrayOfNulls<String>(1)
        val latch = CountDownLatch(1)
        main.post { l[0] = w.url; latch.countDown() }
        latch.await(4, TimeUnit.SECONDS)
        return l[0] ?: ""
    }

    /** Lien Instagram que le site a tenté d'ouvrir dans le WebView (intercepté, jamais chargé). */
    fun captureUrl(url: String) { capturedUrl = url }

    @JvmStatic fun takeCapturedUrl(): String {
        val u = capturedUrl
        capturedUrl = ""
        return u
    }

    /**
     * Instrumentation ne peut pas injecter de touches dans une autre appli (Instagram) :
     * on passe par le service d'accessibilité pour Retour / Coller / Entrée.
     */
    @JvmStatic fun key(code: Int) {
        val svc = InstaAccessibility.instance
        when (code) {
            4 -> { svc?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK); return }
            279 -> if (svc != null && svc.pasteFocused()) return
            66 -> if (svc != null && svc.enterFocused()) return
        }
        try {
            Instrumentation().sendKeyDownUpSync(code)
        } catch (e: Exception) {
        }
    }

    @JvmStatic fun clipboard(txt: String) {
        val a = activity ?: return
        val cm = a.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("bot", txt))
    }

    @JvmStatic fun setPendingFile(path: String) { pendingFile = File(path) }

    @JvmStatic fun screenWidth(): Int = activity?.resources?.displayMetrics?.widthPixels ?: 1080

    @JvmStatic fun screenHeight(): Int = activity?.resources?.displayMetrics?.heightPixels ?: 2400

    @JvmStatic fun log(msg: String) {
        main.post { activity?.appendLog(msg) }
    }
}
