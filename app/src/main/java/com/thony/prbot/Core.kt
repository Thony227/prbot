package com.thony.prbot

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONObject
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class LogLine(val t: Long, val level: Int, val msg: String)

data class Stats(
    val ok: Int = 0,
    val fail: Int = 0,
    val skipped: Int = 0,
    val blocks: Int = 0,
    val hour: Int = 0,
    val startedAt: Long = 0L,
    val byType: Map<String, Int> = emptyMap(),
)

/** État partagé entre le moteur, le service et l'interface. */
object Bot {
    val running = MutableStateFlow(false)
    val paused = MutableStateFlow(false)
    val serviceOn = MutableStateFlow(false)
    val status = MutableStateFlow("Prêt")
    val stats = MutableStateFlow(Stats())
    val logs = MutableStateFlow<List<LogLine>>(emptyList())

    /** level : 0 info, 1 succès, 2 avertissement, 3 erreur */
    fun log(msg: String, level: Int = 0) {
        logs.update { (it + LogLine(System.currentTimeMillis(), level, msg)).takeLast(500) }
        CrashLog.appendLog(msg)
    }
}

data class Config(
    val profile: Int = 1,              // 0 prudent, 1 normal, 2 rapide
    val maxPerHour: Int = 120,
    val pauseEvery: Int = 10,
    val longPauseMin: Int = 15,
    val longPauseMax: Int = 30,
    val types: Set<String> = Tasks.ALL_TYPES.toSet(),
    val testMode: Boolean = false,
    val overlay: Boolean = true,
    val igPackage: String = "com.instagram.android",
    val browser: String = "",          // "" = Chrome
    val siteUrl: String = "https://pr.social/tasks?net=instagram",
) {
    /** Multiplicateur de délais : plus petit = plus rapide. */
    val speed: Double
        get() = when (profile) {
            0 -> 1.6
            2 -> 0.55
            else -> 1.0
        }
}

object Cfg {
    private lateinit var sp: SharedPreferences
    val state = MutableStateFlow(Config())

    fun init(ctx: Context) {
        sp = ctx.getSharedPreferences("prbot_cfg", Context.MODE_PRIVATE)
        val d = Config()
        state.value = Config(
            profile = sp.getInt("profile", d.profile),
            maxPerHour = sp.getInt("maxPerHour", d.maxPerHour),
            pauseEvery = sp.getInt("pauseEvery", d.pauseEvery),
            longPauseMin = sp.getInt("longPauseMin", d.longPauseMin),
            longPauseMax = sp.getInt("longPauseMax", d.longPauseMax),
            types = sp.getStringSet("types", d.types)?.toSet() ?: d.types,
            testMode = sp.getBoolean("testMode", d.testMode),
            overlay = sp.getBoolean("overlay", d.overlay),
            igPackage = sp.getString("igPackage", d.igPackage) ?: d.igPackage,
            browser = sp.getString("browser", d.browser) ?: d.browser,
            siteUrl = sp.getString("siteUrl", d.siteUrl) ?: d.siteUrl,
        )
    }

    fun update(f: (Config) -> Config) {
        val c = f(state.value)
        state.value = c
        if (!::sp.isInitialized) return
        sp.edit()
            .putInt("profile", c.profile)
            .putInt("maxPerHour", c.maxPerHour)
            .putInt("pauseEvery", c.pauseEvery)
            .putInt("longPauseMin", c.longPauseMin)
            .putInt("longPauseMax", c.longPauseMax)
            .putStringSet("types", c.types)
            .putBoolean("testMode", c.testMode)
            .putBoolean("overlay", c.overlay)
            .putString("igPackage", c.igPackage)
            .putString("browser", c.browser)
            .putString("siteUrl", c.siteUrl)
            .apply()
    }
}

/** Mémoire anti-doublon : on ne refait pas la même cible pendant 6 h. */
object Mem {
    private const val DUREE = 6 * 3600 * 1000L
    private lateinit var sp: SharedPreferences
    private var map = HashMap<String, Long>()

    @Synchronized
    fun init(ctx: Context) {
        sp = ctx.getSharedPreferences("prbot_mem", Context.MODE_PRIVATE)
        map = HashMap()
        try {
            val j = JSONObject(sp.getString("m", "{}") ?: "{}")
            for (k in j.keys()) map[k] = j.getLong(k)
        } catch (_: Exception) {
        }
    }

    @Synchronized
    fun dejaFait(cle: String): Boolean {
        val t = map[cle.lowercase()] ?: return false
        return System.currentTimeMillis() - t < DUREE
    }

    @Synchronized
    fun memoriser(cle: String) {
        val now = System.currentTimeMillis()
        map[cle.lowercase()] = now
        map.entries.removeAll { now - it.value > DUREE }
        save()
    }

    @Synchronized
    fun vider() {
        map.clear()
        save()
    }

    @Synchronized
    fun taille(): Int = map.size

    private fun save() {
        if (!::sp.isInitialized) return
        val j = JSONObject()
        for ((k, v) in map) j.put(k, v)
        sp.edit().putString("m", j.toString()).apply()
    }
}

/** Journal sur fichier + rapport de plantage (visible au prochain lancement). */
object CrashLog {
    private var dir: File? = null
    private val fmt = SimpleDateFormat("HH:mm:ss", Locale.US)

    fun init(ctx: Context) {
        dir = ctx.filesDir
    }

    fun install() {
        val old = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try {
                write(e, "Thread ${t.name}")
            } catch (_: Throwable) {
            }
            old?.uncaughtException(t, e)
        }
    }

    fun write(e: Throwable, contexte: String = "") {
        val d = dir ?: return
        val sw = StringWriter()
        e.printStackTrace(PrintWriter(sw))
        val txt = "GhostPR ${Date()}\n$contexte\n$sw"
        File(d, "crash.txt").writeText(txt)
    }

    fun readCrash(): String? {
        val f = File(dir ?: return null, "crash.txt")
        return if (f.exists()) f.readText() else null
    }

    fun clearCrash() {
        File(dir ?: return, "crash.txt").delete()
    }

    @Synchronized
    fun appendLog(msg: String) {
        val d = dir ?: return
        try {
            val f = File(d, "prbot.log")
            if (f.exists() && f.length() > 300_000) f.delete()
            f.appendText("[${fmt.format(Date())}] $msg\n")
        } catch (_: Throwable) {
        }
    }

    fun readLog(): String {
        val f = File(dir ?: return "", "prbot.log")
        return if (f.exists()) f.readText() else ""
    }
}

/** Navigateurs installés (ceux qui savent ouvrir un lien https). */
object Browsers {
    fun installed(ctx: Context): List<Pair<String, String>> {
        return try {
            val pm = ctx.packageManager
            val i = android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://pr.social"))
            pm.queryIntentActivities(i, android.content.pm.PackageManager.MATCH_ALL)
                .map { it.activityInfo.packageName to it.loadLabel(pm).toString() }
                .distinctBy { it.first }
                .filter { it.first != ctx.packageName && it.first != "com.instagram.android" }
                .sortedBy { it.second.lowercase() }
        } catch (_: Throwable) {
            emptyList()
        }
    }
}
