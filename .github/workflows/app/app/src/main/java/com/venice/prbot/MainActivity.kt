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
import android.widget.FrameLayout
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
    private var pauseButton: Button? = null
    private var startButton: Button? = null
    private var loadSiteButton: Button? = null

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
            Log.e("PRBOT", "Impossible d'afficher le rapport", e)
        }
    }

    private fun demarrer() {
        journal(this, "1 onCreate")
        setContentView(R.layout.activity_main)
        journal(this, "2 layout charge")
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        Bridge.activity = this
        logView = findViewById(R.id.log)

        val precedent = try {
            File(getExternalFilesDir(null), "journal.txt").readText().takeLast(3000)
        } catch (e: Exception) { "" }
        if (precedent.isNotBlank()) appendLog("--- journal precedent ---\n" + precedent)

        startButton = findViewById(R.id.start)
        pauseButton = findViewById(R.id.pause)
        pauseButton?.isEnabled = false
        startButton?.isEnabled = false
        startButton?.setOnClickListener { startBot() }
        loadSiteButton = findViewById(R.id.load_site)
        loadSiteButton?.setOnClickListener { initialiserWebView() }
        pauseButton?.setOnClickListener {
            val next = !Bridge.isPaused()
            Bridge.setPaused(next)
            pauseButton?.text = if (next) "Reprendre" else "Pause"
            appendLog(if (next) "Pause demandée." else "Reprise demandée.")
        }
        findViewById<Button>(R.id.stop).setOnClickListener { stopBot() }
        findViewById<Button>(R.id.perm).setOnClickListener { openPerms() }

        // Do not create WebView during startup. It is loaded only after an explicit tap,
        // so a device WebView-provider/native failure cannot prevent the main screen opening.
        appendLog("Application prête. Appuie sur Charger PR.social pour ouvrir le navigateur.")

        if (Build.VERSION.SDK_INT >= 33) {
            try {
                requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1)
            } catch (e: Exception) {
                appendLog("Permission notifications: ${e.message}")
            }
        }
        journal(this, "6 onCreate termine")
    }

    private fun initialiserWebView() {
        if (isFinishing || isDestroyed || web != null) return
        try {
            val container = findViewById<FrameLayout>(R.id.web_container)
            val w = WebView(this).also { view ->
                view.layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
            }
            container.addView(w)
            web = w
            Bridge.web = w
            journal(this, "3 webview creee")
            w.settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                databaseEnabled = true
                userAgentString = "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 " +
                    " (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"
            }
            w.webViewClient = object : WebViewClient() {
                override fun onPageFinished(v: WebView?, u: String?) {
                    try {
                        v?.evaluateJavascript(
                            assets.open("bot.js").bufferedReader().use { it.readText() }, null)
                        journal(this@MainActivity, "4 bot.js injecte")
                    } catch (e: Exception) {
                        appendLog("bot.js: ${e.message}")
                    }
                }
            }
            w.webChromeClient = object : WebChromeClient() {
                override fun onShowFileChooser(
                    v: WebView?, cb: ValueCallback<Array<Uri>>?,
                    p: FileChooserParams?
                ): Boolean {
                    val f = Bridge.pendingFile ?: return false
                    cb?.onReceiveValue(arrayOf(Uri.fromFile(f)))
                    return true
                }
            }
            startButton?.isEnabled = true
            loadSiteButton?.isEnabled = false
            w.loadUrl("https://pr.social/tasks?net=instagram")
            journal(this, "5 loadUrl lance")
        } catch (t: Throwable) {
            Bridge.web = null
            web = null
            startButton?.isEnabled = false
            loadSiteButton?.isEnabled = true
            appendLog("WebView indisponible : ${t.javaClass.simpleName}: ${t.message}")
            Log.e("PRBOT", "Initialisation WebView impossible", t)
            journal(this, "ERREUR WEBVIEW\n" + Log.getStackTraceString(t))
        }
    }

    private fun openPerms() {
        startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:$packageName")))
        startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            Uri.parse("package:$packageName")))
    }

    private fun startBot() {
        if (web == null) {
            appendLog("Attends le chargement du navigateur intégré.")
            return
        }
        if (thread?.isAlive == true) return
        Bridge.setStopped(false)
        Bridge.setPaused(false)
        pauseButton?.text = "Pause"
        pauseButton?.isEnabled = true
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                startForegroundService(Intent(this, BotService::class.java))
            } else {
                startService(Intent(this, BotService::class.java))
            }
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
            } finally {
                Bridge.setPaused(false)
                runOnUiThread {
                    pauseButton?.text = "Pause"
                    pauseButton?.isEnabled = false
                    appendLog("Exécution terminée.")
                }
            }
        }.also { it.start() }
    }

    private fun stopBot() {
        Bridge.setStopped(true)
        Bridge.setPaused(false)
        pauseButton?.text = "Pause"
        pauseButton?.isEnabled = false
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

    override fun onDestroy() {
        Bridge.activity = null
        Bridge.web = null
        try { web?.stopLoading(); web?.destroy() } catch (e: Exception) {
            Log.w("PRBOT", "WebView cleanup", e)
        }
        web = null
        super.onDestroy()
    }

    override fun onNewIntent(i: Intent) { super.onNewIntent(i); Bridge.bringFront() }
}
