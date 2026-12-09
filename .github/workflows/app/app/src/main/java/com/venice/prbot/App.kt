package com.venice.prbot

import android.app.Application
import android.content.Context
import android.util.Log
import java.io.File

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
        journal(this, "Application.onCreate OK")
    }
}
