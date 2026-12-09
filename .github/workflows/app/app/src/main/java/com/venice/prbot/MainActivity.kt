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
        Thread.setDefaultUncaughtExceptionHandler { _, e -> rapport(e) }
        try {
            demarrer()
        } catch (t: Throwable) {
            rapport(t)
        }
    }

    private fun rapport(t: Throwable) {
        val trace = Log.getStackTraceString(t)
        Log.e("PRBOT", trace)
        try {
            val f = File(getExternalFilesDir(null), "crash.txt")
            f.parentFile?.mkdirs()
            f.writeText(trace)
        } catch (e: Exception) {
        }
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
        setContentView(R.layout.activity_main)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        Bridge.activity = this
        logView = findViewById<TextView>(R.id.log)

        if (!Python.isStarted()) Python.start(AndroidPlatform(this))

        val w = findViewById<WebView>(R.id.web)
        web = w
        Bridge.web = w
        w.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            userAgentString = "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"
        }
        w.webViewClient = object : WebViewClient() {
            override fun onPageFinished(v: WebView?, u: String?) {
                try {
                    v?.evaluateJavascript(
                        assets.open("bot.js").bufferedReader().readText(), null)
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
        w.loadUrl("https://pr.social/tasks?net=instagram")

        findViewById<Button>(R.id.start).setOnClickListener { startBot() }
        findViewById<Button>(R.id.stop).setOnClickListener { stopBot() }
        findViewById<Button>(R.id.perm).setOnClickListener { openPerms() }

        if (Build.VERSION.SDK_INT >= 33)
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1)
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
                Python.getInstance().getModule("prsocial_bot").callAttr("main")
            } catch (t: Throwable) {
                appendLog("ERREUR: " + Log.getStackTraceString(t).take(2000))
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
