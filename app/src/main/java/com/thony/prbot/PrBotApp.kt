package com.thony.prbot

import android.app.Application

class PrBotApp : Application() {
    override fun onCreate() {
        super.onCreate()
        try {
            CrashLog.init(this)
            CrashLog.install()
            Cfg.init(this)
            Mem.init(this)
        } catch (e: Throwable) {
            try {
                CrashLog.write(e, "PrBotApp.onCreate")
            } catch (_: Throwable) {
            }
        }
    }
}
