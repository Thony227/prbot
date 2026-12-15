package com.thony.prbot

import android.app.ActivityManager
import android.content.Context
import android.net.TrafficStats
import android.os.Debug
import android.os.Process
import android.os.SystemClock

/** Mesures légères pour le tableau de bord : charge du bot, mémoire, débit réseau du téléphone. */
object Monitor {
    class Reading(
        val cpuApp: Int,        // % de la capacité CPU utilisée par Kaléidoscope
        val memPct: Int,        // % de la mémoire du téléphone utilisée
        val memUsedMb: Long,
        val memTotalMb: Long,
        val appMemMb: Long,
        val rxBps: Long,
        val txBps: Long,
        val rxSession: Long,
        val txSession: Long,
    )

    private var lastCpu = 0L
    private var lastWall = 0L
    private var lastRx = -1L
    private var lastTx = -1L
    private var startRx = -1L
    private var startTx = -1L

    fun sample(ctx: Context): Reading {
        val now = SystemClock.elapsedRealtime()
        val cpu = Process.getElapsedCpuTime()
        val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
        val cpuPct = if (lastWall > 0 && now > lastWall) {
            (((cpu - lastCpu).toDouble() / (now - lastWall)) * 100.0 / cores).toInt().coerceIn(0, 100)
        } else 0
        val dt = if (lastWall > 0) (now - lastWall).coerceAtLeast(1) else 1000L
        lastCpu = cpu
        lastWall = now

        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mi)
        val total = mi.totalMem
        val used = (total - mi.availMem).coerceAtLeast(0)
        val dbg = Debug.MemoryInfo()
        Debug.getMemoryInfo(dbg)

        val rx = TrafficStats.getTotalRxBytes()
        val tx = TrafficStats.getTotalTxBytes()
        if (startRx < 0 && rx >= 0) startRx = rx
        if (startTx < 0 && tx >= 0) startTx = tx
        val rxRate = if (lastRx >= 0 && rx >= 0) ((rx - lastRx) * 1000 / dt).coerceAtLeast(0) else 0L
        val txRate = if (lastTx >= 0 && tx >= 0) ((tx - lastTx) * 1000 / dt).coerceAtLeast(0) else 0L
        lastRx = rx
        lastTx = tx
        return Reading(
            cpuApp = cpuPct,
            memPct = if (total > 0) (used * 100 / total).toInt() else 0,
            memUsedMb = used / 1048576,
            memTotalMb = total / 1048576,
            appMemMb = dbg.totalPss / 1024L,
            rxBps = rxRate,
            txBps = txRate,
            rxSession = if (startRx >= 0 && rx >= 0) rx - startRx else 0,
            txSession = if (startTx >= 0 && tx >= 0) tx - startTx else 0,
        )
    }
}
