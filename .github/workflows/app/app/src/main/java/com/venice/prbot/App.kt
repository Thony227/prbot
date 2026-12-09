package com.venice.prbot

import android.app.Application
import android.content.Context
import android.content.Intent
import android.util.Log
import java.io.File
import kotlin.system.exitProcess

fun journal(ctx: Context, m: String) {
    Log.d("PRBOT", m)
    try {
        val f = File(ctx.getExternalFilesDir(null), "journal.txt")
        f.parentFile?.mkdirs()
        f.appendText("$m\n")
    } catch (e: Exception) {
    }
}

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try {
                val trace = Log.getStackTraceString(e)
                journal(this, "PLANTAGE\n$trace")
                val i = Intent(this, CrashActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                    .putExtra("trace", trace.take(20000))
                startActivity(i)
            } catch (x: Throwable) {
                previous?.uncaughtException(t, e)
            }
            android.os.Process.killProcess(android.os.Process.myPid())
            exitProcess(10)
        }
        journal(this, "Application.onCreate OK")
    }
}
