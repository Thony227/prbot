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
    val detected: Int = 0,   // tâches repérées dans la liste
    val started: Int = 0,    // « Commencer » touché (ou tâche en cours reprise)
    val review: Int = 0,     // tâches à vérifier / intervention nécessaire
    val ok: Int = 0,         // confirmées par PR.SOCIAL
    val fail: Int = 0,
    val skipped: Int = 0,
    val blocks: Int = 0,
    val hour: Int = 0,
    val startedAt: Long = 0L,
    val byType: Map<String, Int> = emptyMap(),
    val earned: Double = 0.0,
)

/** Témoin lumineux de la bulle flottante. */
enum class Led(val argb: Int, val label: String, val prio: Int) {
    IDLE(0xFF7A7A7A.toInt(), "INACTIF", 0),
    READ(0xFF2F8BFF.toInt(), "LECTURE", 1),
    WAIT(0xFFFF8A1F.toInt(), "ATTENTE", 2),
    ACT(0xFFFFD23F.toInt(), "ACTION", 3),
    OK(0xFF2ECC71.toInt(), "VALIDÉ", 4),
    ERR(0xFFFF3B3B.toInt(), "ERREUR", 5),
    PAUSE(0xFF9A9A9A.toInt(), "PAUSE", 6),
}

/** État partagé entre le moteur, le service et l'interface. */
object Bot {
    /** Navigateur utilisé pour pr.social (partagé avec le garde-fou des gestes). */
    @Volatile var browserPkg: String? = null
    /** Vrai uniquement pendant l'action Instagram demandée (suivre, aimer…) : seule fenêtre où l'on touche Instagram. */
    @Volatile var igPhase: Boolean = false
    val led = MutableStateFlow(Led.IDLE)
    /** Mode léger : lectures d'écran réduites et animations simplifiées (téléphones lents). */
    val lite = MutableStateFlow(false)
    @Volatile private var ledUntil = 0L

    /** Change le témoin ; un état plus important reste affiché pendant [holdMs]. */
    fun setLed(l: Led, holdMs: Long = 0L) {
        val now = System.currentTimeMillis()
        if (now < ledUntil && l.prio < led.value.prio) return
        led.value = l
        ledUntil = now + holdMs
    }

    /** Bloque tant que le bot est en pause (appelé avant chaque geste et chaque lecture). */
    suspend fun awaitResume() {
        while (paused.value && running.value) kotlinx.coroutines.delay(120)
    }

    val running = MutableStateFlow(false)
    val paused = MutableStateFlow(false)
    val serviceOn = MutableStateFlow(false)
    val status = MutableStateFlow("Prêt")
    val stats = MutableStateFlow(Stats())
    val logs = MutableStateFlow<List<LogLine>>(emptyList())

    /** level : 0 info, 1 succès, 2 avertissement, 3 erreur */
    fun log(msg: String, level: Int = 0) {
        when (level) {
            3 -> setLed(Led.ERR, 2500)
            2 -> setLed(Led.WAIT, 800)
            1 -> setLed(Led.OK, 1200)
        }
        logs.update { (it + LogLine(System.currentTimeMillis(), level, msg)).takeLast(500) }
        CrashLog.appendLog(msg)
    }
}

data class Config(
    val speedPct: Int = 100,           // 100 = normal ; plus grand = plus rapide
    // Attentes (en dixièmes de seconde)
    val betweenMin: Int = 10,          // pause entre deux tâches
    val betweenMax: Int = 30,
    val startDelay: Int = 1,           // avant d'appuyer sur Commencer
    val linkWait: Int = 90,            // attente max du lien Instagram après Commencer
    val igLoadWait: Int = 180,         // attente max d'ouverture d'Instagram
    val igSettle: Int = 2,             // pause une fois Instagram ouvert, avant d'agir
    val actionMax: Int = 180,          // durée max d'une action Instagram (suivre)
    val verifyDelay: Int = 2,          // pause au retour dans le navigateur, avant Vérifier
    val refreshWait: Int = 30,         // délai entre deux actualisations quand il n'y a pas de tâche
    val pageLoadWait: Int = 150,       // attente max du chargement de pr.social
    val maxPerHour: Int = 120,
    val pauseEvery: Int = 0,           // 0 = aucune pause périodique (seule la limite imposée par PR.SOCIAL s'applique)
    val longPauseMin: Int = 15,
    val longPauseMax: Int = 30,
    val types: Set<String> = setOf("follow", "like", "comment"),
    val testMode: Boolean = false,
    val overlay: Boolean = true,
    val igPackage: String = "com.instagram.android",
    val browser: String = "",          // "" = Chrome
    val siteUrl: String = "https://pr.social/tasks?net=instagram",
    val liteMode: Int = 0,             // 0 = auto, 1 = toujours léger (téléphone lent), 2 = jamais
    val clickMode: Int = 0,            // 0 = auto, 1 = appui tactile d'abord, 2 = clic d'accessibilité d'abord
    val reverifyMax: Int = 25,         // essais de « Revérifier » après « un peu trop vite »
    val reverifyDelay: Int = 7,        // délai avant Revérifier (dixièmes de s)
    val limitExtra: Int = 20,          // marge ajoutée à la fin d'une limite horaire (s)
    val unknownReload: Int = 15,       // écran inconnu : actualiser après N secondes
    val proofTasks: Boolean = true,    // faire aussi les tâches qui demandent une capture
    val keepAwake: Boolean = true,     // garder l'écran allumé pendant le bot
    val stopAfter: Int = 0,            // arrêter le bot après N tâches validées (0 = jamais)
    val dedupHours: Int = 6,
    val accounts: String = "",         // jusqu'à 4 lignes « paquet-navigateur|pseudo-instagram »
    val rotateEvery: Int = 25,         // changer de compte toutes les N tâches
    val refreshLen: Int = 60,          // force du tirage : longueur du geste (% de la hauteur)
    val refreshMs: Int = 500,          // force du tirage : durée du geste (ms)
    val takenRefresh: Int = 4,         // actualiser (tirer vers le bas) après N fiches indisponibles d'affilée           // ne pas refaire la même cible pendant N heures
) {
    /** Multiplicateur de délais : plus petit = plus rapide. */
    val speed: Double get() = 100.0 / speedPct.coerceIn(20, 600)
}

object Cfg {
    private lateinit var sp: SharedPreferences
    val state = MutableStateFlow(Config())

    fun init(ctx: Context) {
        sp = ctx.getSharedPreferences("prbot_cfg", Context.MODE_PRIVATE)
        val d = Config()
        // Version 2 : nouveaux délais rapides, plus de pause périodique artificielle.
        val ancien = sp.getInt("cfgv", 0) < 2
        fun t(k: String, def: Int) = if (ancien) def else sp.getInt(k, def)
        state.value = Config(
            speedPct = sp.getInt("speedPct", d.speedPct),
            betweenMin = t("betweenMin", d.betweenMin),
            betweenMax = t("betweenMax", d.betweenMax),
            startDelay = t("startDelay", d.startDelay),
            linkWait = sp.getInt("linkWait", d.linkWait),
            igLoadWait = sp.getInt("igLoadWait", d.igLoadWait),
            igSettle = t("igSettle", d.igSettle),
            actionMax = sp.getInt("actionMax", d.actionMax),
            verifyDelay = t("verifyDelay", d.verifyDelay),
            refreshWait = t("refreshWait", d.refreshWait),
            pageLoadWait = sp.getInt("pageLoadWait", d.pageLoadWait),
            maxPerHour = sp.getInt("maxPerHour", d.maxPerHour),
            pauseEvery = t("pauseEvery", d.pauseEvery),
            longPauseMin = t("longPauseMin", d.longPauseMin),
            longPauseMax = t("longPauseMax", d.longPauseMax),
            types = sp.getStringSet("types", d.types)?.toSet() ?: d.types,
            testMode = sp.getBoolean("testMode", d.testMode),
            overlay = sp.getBoolean("overlay", d.overlay),
            igPackage = sp.getString("igPackage", d.igPackage) ?: d.igPackage,
            browser = sp.getString("browser", d.browser) ?: d.browser,
            siteUrl = sp.getString("siteUrl", d.siteUrl) ?: d.siteUrl,
            liteMode = sp.getInt("liteMode", d.liteMode),
            clickMode = sp.getInt("clickMode", d.clickMode),
            reverifyMax = sp.getInt("reverifyMax", d.reverifyMax),
            reverifyDelay = sp.getInt("reverifyDelay", d.reverifyDelay),
            limitExtra = sp.getInt("limitExtra", d.limitExtra),
            unknownReload = sp.getInt("unknownReload", d.unknownReload),
            proofTasks = sp.getBoolean("proofTasks", d.proofTasks),
            keepAwake = sp.getBoolean("keepAwake", d.keepAwake),
            stopAfter = sp.getInt("stopAfter", d.stopAfter),
            dedupHours = sp.getInt("dedupHours", d.dedupHours),
            takenRefresh = sp.getInt("refreshGap", d.takenRefresh),
            accounts = sp.getString("accounts", d.accounts) ?: d.accounts,
            rotateEvery = sp.getInt("rotateEvery", d.rotateEvery),
            refreshLen = sp.getInt("refreshLen", d.refreshLen),
            refreshMs = sp.getInt("refreshMs", d.refreshMs),
        )
        if (ancien) update { it }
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
            .putInt("liteMode", c.liteMode)
            .putInt("clickMode", c.clickMode)
            .putInt("reverifyMax", c.reverifyMax)
            .putInt("reverifyDelay", c.reverifyDelay)
            .putInt("limitExtra", c.limitExtra)
            .putInt("unknownReload", c.unknownReload)
            .putBoolean("proofTasks", c.proofTasks)
            .putBoolean("keepAwake", c.keepAwake)
            .putInt("stopAfter", c.stopAfter)
            .putInt("dedupHours", c.dedupHours)
            .putInt("refreshGap", c.takenRefresh)
            .putString("accounts", c.accounts)
            .putInt("rotateEvery", c.rotateEvery)
            .putInt("refreshLen", c.refreshLen)
            .putInt("refreshMs", c.refreshMs)
            .putInt("cfgv", 2)
            .apply()
    }
}

/** Mémoire anti-doublon : on ne refait pas la même cible pendant 6 h. */
object Mem {
    private val DUREE: Long get() = Cfg.state.value.dedupHours.coerceIn(1, 72) * 3600 * 1000L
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
