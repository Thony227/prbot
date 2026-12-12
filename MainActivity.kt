package com.venice.prbot

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import android.view.WindowManager
import android.webkit.*
import android.widget.Button
import android.widget.ScrollView
import android.widget.TextView
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import java.io.File

class MainActivity : android.app.Activity() {

    @Volatile var resumed = false
    private var web: WebView? = null
    private var logView: TextView? = null
    private var thread: Thread? = null

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        try {
            demarrer()
        } catch (t: Throwable) {
            rapport(t)
        }
    }

    private fun rapport(t: Throwable) {
        val trace = Log.getStackTraceString(t)
        Log.e("PRBOT", trace)
        journal(this, "PLANTAGE\n$trace")
        try {
            val tv = TextView(this)
            tv.textSize = 10f
            tv.setTextColor(0xFF00FF88.toInt())
            tv.text = trace
            val sc = ScrollView(this)
            sc.addView(tv)
            setContentView(sc)
        } catch (e: Exception) {
        }
    }

    private fun demarrer() {
        journal(this, "1 onCreate")
        setContentView(R.layout.activity_main)
        journal(this, "2 layout charge")
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        Bridge.activity = this
        logView = findViewById<TextView>(R.id.log)

        val precedent = try {
            File(getExternalFilesDir(null), "journal.txt").readText().takeLast(3000)
        } catch (e: Exception) { "" }
        if (precedent.isNotBlank()) appendLog("--- journal precedent ---\n" + precedent)

        val w = findViewById<WebView>(R.id.web)
        web = w
        Bridge.web = w
        journal(this, "3 webview trouvee")
        w.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            setSupportMultipleWindows(true)
            javaScriptCanOpenWindowsAutomatically = true
            userAgentString = "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"
        }
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(w, true)
        w.webViewClient = object : WebViewClient() {
            // pr.social doit rester dans le WebView : tout lien externe (Instagram...) est
            // intercepté et confié au bot, qui l'ouvre dans l'appli Instagram.
            override fun shouldOverrideUrlLoading(v: WebView?, r: WebResourceRequest?): Boolean {
                val u = r?.url?.toString() ?: return false
                val host = r?.url?.host ?: ""
                if (host.endsWith("pr.social") || u.startsWith("about:") || u.startsWith("blob:")) return false
                Bridge.captureUrl(u)
                journal(this@MainActivity, "lien externe intercepte : ${u.take(120)}")
                return true
            }

            override fun onPageFinished(v: WebView?, u: String?) {
                try {
                    v?.evaluateJavascript(
                        assets.open("bot.js").bufferedReader().readText(), null)
                    journal(this@MainActivity, "4 bot.js injecte")
                } catch (e: Exception) {
                    appendLog("bot.js: ${e.message}")
                }
            }
        }
        w.webChromeClient = object : WebChromeClient() {
            override fun onCreateWindow(
                v: WebView?, isDialog: Boolean, isUserGesture: Boolean, msg: android.os.Message?
            ): Boolean {
                val t = msg?.obj as? WebView.WebViewTransport ?: return false
                val tmp = WebView(this@MainActivity)
                tmp.webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(x: WebView?, r: WebResourceRequest?): Boolean {
                        r?.url?.toString()?.let { Bridge.captureUrl(it) }
                        return true
                    }

                    override fun onPageStarted(x: WebView?, u: String?, f: android.graphics.Bitmap?) {
                        if (!u.isNullOrEmpty() && u != "about:blank") Bridge.captureUrl(u)
                        x?.stopLoading()
                    }
                }
                t.webView = tmp
                msg?.sendToTarget()
                return true
            }

            override fun onShowFileChooser(
                v: WebView?, cb: ValueCallback<Array<Uri>>?,
                p: FileChooserParams?
            ): Boolean {
                val f = Bridge.pendingFile ?: return false
                cb?.onReceiveValue(arrayOf(Uri.fromFile(f)))
                return true
            }
        }
        w.loadUrl("https://pr.social/tasks?net=instagram")
        journal(this, "5 loadUrl lance")

        findViewById<Button>(R.id.start).setOnClickListener { startBot() }
        findViewById<Button>(R.id.stop).setOnClickListener { stopBot() }
        findViewById<Button>(R.id.perm).setOnClickListener { openPerms() }

        if (Build.VERSION.SDK_INT >= 33)
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1)
        journal(this, "6 onCreate termine")
    }

    private fun openPerms() {
        startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:$packageName")))
        startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            Uri.parse("package:$packageName")))
    }

    private fun startBot() {
        if (thread?.isAlive == true) return
        try {
            startForegroundService(Intent(this, BotService::class.java))
        } catch (e: Exception) {
            appendLog("Service: ${e.message}")
        }
        thread = Thread {
            try {
                if (!Python.isStarted()) Python.start(AndroidPlatform(applicationContext))
                appendLog("Python demarre.")
                Python.getInstance().getModule("prsocial_bot").callAttr("main")
            } catch (t: Throwable) {
                appendLog("ERREUR: " + Log.getStackTraceString(t).take(2500))
            }
        }.also { it.start() }
    }

    private fun stopBot() {
        thread?.interrupt()
        thread = null
        stopService(Intent(this, BotService::class.java))
    }

    fun appendLog(m: String) {
        runOnUiThread {
            logView?.append("$m\n")
            findViewById<ScrollView>(R.id.logscroll)?.post {
                findViewById<ScrollView>(R.id.logscroll)?.fullScroll(ScrollView.FOCUS_DOWN)
            }
        }
    }

    override fun onResume() { super.onResume(); resumed = true }

    override fun onPause() { super.onPause(); resumed = false }

    override fun onNewIntent(i: Intent) { super.onNewIntent(i); Bridge.bringFront() }
}
