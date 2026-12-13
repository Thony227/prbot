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
    val detected: Int = 0,
    val started: Int = 0,
    val ok: Int = 0,
    val fail: Int = 0,
    val skipped: Int = 0,
    val review: Int = 0,
    val pending: Int = 0,
    val blocks: Int = 0,
    val hour: Int = 0,
    val startedAt: Long = 0L,
    val byType: Map<String, Int> = emptyMap(),
    val earned: Double = 0.0,
)

object PauseClock {
    fun now(realNow: Long, paused: Boolean, pauseStartedAt: Long, pausedDuration: Long): Long {
        val currentPause = if (paused && pauseStartedAt > 0L)
            (realNow - pauseStartedAt).coerceAtLeast(0L) else 0L
        return realNow - pausedDuration - currentPause
    }

    fun totalAfterResume(pausedDuration: Long, realNow: Long, pauseStartedAt: Long): Long =
        if (pauseStartedAt > 0L) pausedDuration + (realNow - pauseStartedAt).coerceAtLeast(0L) else pausedDuration
}

enum class BotActivity { IDLE, READING, NAVIGATING, ACTION, VERIFYING, SUCCESS, ERROR, PROTECTION, PAUSED }

/** État partagé entre le moteur, le service et l'interface. */
object Bot {
    val running = MutableStateFlow(false)
    val paused = MutableStateFlow(false)
    val pauseStartedAt = MutableStateFlow(0L)
    val pausedDuration = MutableStateFlow(0L)
    val serviceOn = MutableStateFlow(false)
    val status = MutableStateFlow("Prêt")
    val activity = MutableStateFlow(BotActivity.IDLE)
    val screenRevision = MutableStateFlow(0L)
    val stats = MutableStateFlow(Stats())
    val logs = MutableStateFlow<List<LogLine>>(emptyList())

    /** level : 0 info, 1 succès, 2 avertissement, 3 erreur */
    fun log(msg: String, level: Int = 0) {
        logs.update { (it + LogLine(System.currentTimeMillis(), level, msg)).takeLast(500) }
        CrashLog.appendLog(msg)
    }
}

data class Config(
    val speedPct: Int = 100,           // 100 = normal ; plus grand = plus rapide
    // Attentes (en dixièmes de seconde)
    val betweenMin: Int = 0,           // aucune pause artificielle entre deux tâches
    val betweenMax: Int = 0,
    val startDelay: Int = 0,           // avant d'appuyer sur Commencer
    val linkWait: Int = 90,            // attente max du lien Instagram après Commencer
    val igLoadWait: Int = 180,         // attente max d'ouverture d'Instagram
    val igSettle: Int = 0,             // l'interface est attendue par observation, pas par temporisation fixe
    val actionMax: Int = 180,          // durée max d'une action Instagram (suivre)
    val verifyDelay: Int = 0,          // l'état de validation est attendu par observation
    val refreshWait: Int = 40,         // délai entre deux actualisations quand il n'y a pas de tâche
    val pageLoadWait: Int = 150,       // attente max du chargement de pr.social
    val maxPerHour: Int = 120,
    val pauseEvery: Int = 0,           // 0 = désactivé ; seules les limites affichées par PR.SOCIAL déclenchent une attente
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
    val speed: Double get() = 100.0 / speedPct.coerceIn(20, 400)
}

object Cfg {
    private lateinit var sp: SharedPreferences
    val state = MutableStateFlow(Config())

    fun init(ctx: Context) {
        sp = ctx.getSharedPreferences("prbot_cfg", Context.MODE_PRIVATE)
        val d = Config()
        val configVersion = sp.getInt("configVersion", 0)
        state.value = Config(
            speedPct = sp.getInt("speedPct", d.speedPct).let { if (it == 182) 300 else it },
            betweenMin = if (configVersion < 2) 0 else sp.getInt("betweenMin", d.betweenMin),
            betweenMax = if (configVersion < 2) 0 else sp.getInt("betweenMax", d.betweenMax),
            startDelay = if (configVersion < 3) 0 else sp.getInt("startDelay", d.startDelay),
            linkWait = sp.getInt("linkWait", d.linkWait),
            igLoadWait = sp.getInt("igLoadWait", d.igLoadWait),
            igSettle = if (configVersion < 4) 0 else sp.getInt("igSettle", d.igSettle),
            actionMax = sp.getInt("actionMax", d.actionMax),
            verifyDelay = if (configVersion < 4) 0 else sp.getInt("verifyDelay", d.verifyDelay),
            refreshWait = sp.getInt("refreshWait", d.refreshWait),
            pageLoadWait = sp.getInt("pageLoadWait", d.pageLoadWait),
            maxPerHour = sp.getInt("maxPerHour", d.maxPerHour),
            pauseEvery = if (configVersion < 2) 0 else sp.getInt("pauseEvery", d.pauseEvery),
            longPauseMin = sp.getInt("longPauseMin", d.longPauseMin),
            longPauseMax = sp.getInt("longPauseMax", d.longPauseMax),
            types = sp.getStringSet("types", d.types)?.toSet() ?: d.types,
            testMode = sp.getBoolean("testMode", d.testMode),
            overlay = sp.getBoolean("overlay", d.overlay),
            igPackage = sp.getString("igPackage", d.igPackage) ?: d.igPackage,
            browser = sp.getString("browser", d.browser) ?: d.browser,
            siteUrl = sp.getString("siteUrl", d.siteUrl) ?: d.siteUrl,
        )
        if (configVersion < 2) {
            sp.edit()
                .putInt("configVersion", 2)
                .putInt("betweenMin", 0)
                .putInt("betweenMax", 0)
                .putInt("pauseEvery", 0)
                .apply()
        }
        if (configVersion < 3) {
            sp.edit().putInt("configVersion", 3).putInt("startDelay", 0).apply()
        }
        if (configVersion < 4) {
            sp.edit().putInt("configVersion", 4).putInt("igSettle", 0).putInt("verifyDelay", 0).apply()
        }
    }

    fun update(f: (Config) -> Config) {
        val c = f(state.value)
        state.value = c
        if (!::sp.isInitialized) return
        sp.edit()
            .putInt("speedPct", c.speedPct)
            .putInt("betweenMin", c.betweenMin)
            .putInt("betweenMax", c.betweenMax)
            .putInt("startDelay", c.startDelay)
            .putInt("linkWait", c.linkWait)
            .putInt("igLoadWait", c.igLoadWait)
            .putInt("igSettle", c.igSettle)
            .putInt("actionMax", c.actionMax)
            .putInt("verifyDelay", c.verifyDelay)
            .putInt("refreshWait", c.refreshWait)
            .putInt("pageLoadWait", c.pageLoadWait)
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

/** Navigateurs connus (nom d'affichage) : ceux qui sont installés sont proposés dans la config. */
object Browsers {
    val KNOWN = linkedMapOf(
        "com.android.chrome" to "Chrome",
        "com.chrome.beta" to "Chrome Beta",
        "com.chrome.dev" to "Chrome Dev",
        "org.mozilla.firefox" to "Firefox",
        "org.mozilla.firefox_beta" to "Firefox Beta",
        "org.mozilla.fenix" to "Firefox Nightly",
        "org.mozilla.focus" to "Firefox Focus",
        "com.UCMobile.intl" to "UC Browser",
        "com.uc.browser.en" to "UC Browser (en)",
        "com.opera.browser" to "Opera",
        "com.opera.mini.native" to "Opera Mini",
        "com.opera.mini.native.beta" to "Opera Mini Beta",
        "com.opera.gx" to "Opera GX",
        "com.sec.android.app.sbrowser" to "Samsung Internet",
        "com.microsoft.emmx" to "Edge",
        "com.brave.browser" to "Brave",
        "com.duckduckgo.mobile.android" to "DuckDuckGo",
        "com.kiwibrowser.browser" to "Kiwi",
        "com.vivaldi.browser" to "Vivaldi",
        "com.mi.globalbrowser" to "Mi Browser",
        "com.yandex.browser" to "Yandex",
        "com.cloudmosa.puffinFree" to "Puffin",
        "mark.via.gp" to "Via",
        "com.ecosia.android" to "Ecosia",
        "com.android.browser" to "Navigateur Android",
    )

    /** (paquet, nom) des navigateurs installés : connus + tout ce qui ouvre un lien https. */
    fun installed(ctx: Context): List<Pair<String, String>> {
        val out = LinkedHashMap<String, String>()
        try {
            val pm = ctx.packageManager
            for ((pkg, nom) in KNOWN) if (pm.getLaunchIntentForPackage(pkg) != null) out[pkg] = nom
            val i = android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://pr.social"))
            for (r in pm.queryIntentActivities(i, android.content.pm.PackageManager.MATCH_ALL)) {
                val pkg = r.activityInfo.packageName
                if (pkg == ctx.packageName || pkg == "com.instagram.android" || pkg in out) continue
                out[pkg] = r.loadLabel(pm).toString()
            }
        } catch (_: Throwable) {
        }
        return out.map { it.key to it.value }
    }
}
