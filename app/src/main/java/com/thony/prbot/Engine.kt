package com.thony.prbot

import android.content.Context
import android.os.PowerManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import kotlin.random.Random

/** Point d'entrée : démarre / arrête / met en pause la boucle principale. */
object Engine {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null
    private var wake: PowerManager.WakeLock? = null

    fun start(ctx: Context) {
        if (job?.isActive == true) return
        val svc = BotService.inst
        if (svc == null) {
            Bot.log("Active d'abord le service d'accessibilité (onglet Accueil).", 2)
            return
        }
        try {
            val pm = ctx.applicationContext.getSystemService(Context.POWER_SERVICE) as PowerManager
            wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "prbot:run").also { it.acquire(6 * 3600 * 1000L) }
        } catch (_: Throwable) {
        }
        Bot.running.value = true
        Bot.paused.value = false
        job = scope.launch {
            try {
                Runner(svc).run()
            } catch (e: CancellationException) {
                Bot.log("Arrêt demandé.", 0)
            } catch (e: Throwable) {
                Bot.log("Erreur fatale : ${e.javaClass.simpleName} ${e.message}", 3)
                CrashLog.write(e, "Engine.run")
            } finally {
                Bot.running.value = false
                Bot.paused.value = false
                Bot.status.value = "Arrêté"
                try {
                    wake?.let { if (it.isHeld) it.release() }
                } catch (_: Throwable) {
                }
            }
        }
    }

    fun stop() {
        job?.cancel()
    }

    fun togglePause() {
        Bot.paused.value = !Bot.paused.value
        Bot.log(if (Bot.paused.value) "Mis en pause." else "Reprise.", 0)
    }

    /** Capture l'arbre d'accessibilité de l'écran actif après [seconds] s (le temps d'ouvrir l'appli voulue). */
    fun dumpLater(ctx: Context, seconds: Int) {
        val svc = BotService.inst
        if (svc == null) {
            Bot.log("Diagnostic impossible : service d'accessibilité inactif.", 2)
            return
        }
        scope.launch {
            Bot.log("Diagnostic dans $seconds s : ouvre l'écran à capturer.", 0)
            delay(seconds * 1000L)
            val txt = svc.dumpAll()
            try {
                File(ctx.filesDir, "dump.txt").writeText(txt)
            } catch (_: Throwable) {
            }
            svc.copyToClipboard("GhostPR diagnostic", txt)
            svc.toast("Diagnostic copié (${txt.length} caractères)")
            Bot.log("Diagnostic capturé (${txt.length} car.) et copié dans le presse-papiers.", 1)
        }
    }
}

private enum class Res { OK, FAIL, SKIP, NONE, LOGIN, BLOCKED, REVIEW }

private class Mission(val id: String?, val pseudo: String?, val enCours: Boolean, val panel: Panel)

private class Row(val id: String, val text: String, val node: N)

/** Preuve (capture d'écran) liée à la tâche en cours. */
private class ProofBox(var need: Boolean, var proof: Proof? = null, var attached: Boolean = false)

private class PanelInfo(val root: Int, val panel: Panel, val snap: Snap) {
    fun hasButton(re: Regex): Boolean = snap.descendants(root).any {
        it.buttonLike && re.containsMatchIn(snap.subNorm(it.idx)) && snap.subNorm(it.idx).length <= 40
    }
}

private val RX_COMMENCER = rx("\\b(commencer|d[ée]marrer|prendre (la|cette) t[âa]che|start|begin|take (the|this) task|iniciar|comenzar|empezar|tomar (la|esta) tarea|come[cç]ar|iniciar tarefa)\\b")
private val RX_VERIFIER = rx("\\b((re|r[ée])?v[ée]rifier|re-?verify|verify|(re)?verificar|comprobar)\\b")
/** « Un peu trop vite — Veuillez patienter quelques secondes, puis vérifiez de nouveau. » */
private val RX_TROP_VITE = rx("trop vite|patienter quelques secondes|v[ée]rifiez de nouveau|too fast|a few seconds|demasiado r[aá]pido|unos segundos")
private val RX_SUIVANTE = rx("t[âa]che suivante|next task|siguiente tarea|pr[óo]xima tarea|pr[óo]xima tarefa|tarea siguiente")
private val RX_CONTINUER = rx("^\\s*(continuer|reprendre|continue|resume|continuar|reanudar|retomar)\\b.{0,25}$")
private val RX_CONTINUER_LARGE = rx("\\b(continuer|continue|reprendre|continuar|reanudar|retomar)\\b")
private val RX_PLACES_PRIX = rx("(places?|plazas?|slots?|vagas?|lugares)\\s*:|\\$\\s*\\d|\\d\\s*(places?|plazas?|slots?|vagas?)\\b")
private val RX_PAYANT = rx("essai gratuit|contenu exclusif|abonnement [àa] |free trial|exclusive content|subscribe to |google play|code d.erreur|une erreur s.est produite|something went wrong|avantages")
private val RX_ANNULER_OK = rx("^\\s*(annuler (la |cette )?t[âa]che|oui,?\\s*annuler|cancel (the |this )?task|yes,?\\s*cancel)\\s*$")
private val RX_SIGNALER = rx("signaler|report")
private val RX_COMPTE_INDISPO = rx("(cette page n.est pas disponible|page isn.t available|ce contenu n.est pas disponible|ce compte n.existe pas|utilisateur introuvable|user not found|sorry, this page|le lien que vous avez suivi est peut-[êe]tre bris[ée])")
private val RX_SEUL_ABONNER = rx("^\\s*(s.abonner|subscribe)( [àa] .{0,30})?\\s*$")
private val RX_DANGER = rx("annuler|signaler|ne fonctionne pas|cancel|report|doesn.t work|no funciona|cancelar")
private val RX_PAGE_LIMITE = rx("limite horaire atteinte|pause pour prot[ée]ger vos comptes|hourly limit (reached|hit)|l[ií]mite (horaria|por hora) alcanzad")

/** Durée (secondes) lue dans un texte : « 45 min », « 1 h 20 », « 2 min 30 s », « 12:30 ». Null si aucune. */
private fun parseDuree(t: String): Int? {
    val hms = Regex("(?<!\\d)(\\d{1,2}):(\\d{2})(?::(\\d{2}))?(?!\\d)").find(t)
    if (hms != null) {
        val a = hms.groupValues[1].toInt()
        val b = hms.groupValues[2].toInt()
        val c = hms.groupValues[3]
        return if (c.isNotEmpty()) a * 3600 + b * 60 + c.toInt() else a * 60 + b
    }
    val h = Regex("(\\d{1,2})\\s*h(?:eures?|rs?)?\\b").find(t)?.groupValues?.get(1)?.toInt()
    val m = Regex("(\\d{1,3})\\s*(?:min|minutes?)\\b").find(t)?.groupValues?.get(1)?.toInt()
    val sec = Regex("(\\d{1,3})\\s*(?:s|sec|secondes?)\\b").find(t)?.groupValues?.get(1)?.toInt()
    if (h == null && m == null && sec == null) return null
    return (h ?: 0) * 3600 + (m ?: 0) * 60 + (sec ?: 0)
}

private val RX_IG_HREF = Regex("(https?://)?(www\\.)?(l\\.)?instagram\\.com/[^\\s\"'<>)]*", RegexOption.IGNORE_CASE)
private val RX_FILE_BTN = rx("choisir un fichier|choose file|parcourir|browse|ajouter (une |la )?(photo|capture|image|preuve)|joindre|importer|t[ée]l[ée]verser|upload|capture d.[ée]cran|screenshot|select (a )?(file|image|photo)")
private val RX_PICK_CONFIRM = rx("^(ajouter|add|terminer|termin[ée]|ok|valider|done|ouvrir|open|s[ée]lectionner|select|choisir|choose)( \\(?\\d+\\)?)?$")
private val RX_PICK_SOURCE = rx("^(images?|photos?|galerie|gallery|r[ée]cents?|recent|toutes les images|all images)$")
private val RX_PICK_APP = rx("^(mes fichiers|my files|fichiers|files|documents|galerie|gallery|photos?)$")
private val RX_ONCE = rx("^(une seule fois|just once|seulement cette fois)$")
private val RX_NOT_THUMB = rx("appareil photo|camera|cam[ée]ra|parcourir|browse|dossier|folder|retour|navigate up|fermer|close|rechercher|search")
private val RX_ECRAN_ERREUR = rx("une erreur|erreur survenue|r[ée]essayez|something went wrong|try again|session expir|veuillez patienter|please wait|trop de (requ[êe]tes|tentatives)|hors ligne|offline|aucune connexion|no connection|impossible de charger|failed to load")
private val RX_EN_COURS_MSG = rx("(t[âa]che en cours|tarea en curso|tarefa em andamento|vous avez (d[ée]j[àa] )?une t[âa]che|terminez (d'abord )?(votre|la) t[âa]che|finish your current task|task in progress)")
private val RX_TITRE_RESEAU = rx("\\b(sur|on)\\s+(instagram|linkedin|tiktok|twitter|youtube|facebook|github|telegram|spotify|snapchat|threads|pinterest|reddit|twitch|discord|soundcloud)\\b")
private val RX_AUTRE_RESEAU = rx("\\b(github|linkedin|tiktok|twitter|x \\(twitter\\)|youtube|facebook|telegram|spotify|snapchat|threads|pinterest|reddit|twitch|discord|soundcloud)\\b")

/** Vrai si le texte parle d'un autre réseau que Instagram (et pas d'Instagram). */
private fun autreReseau(t: String): Boolean {
    // Le titre « … sur <réseau> » fait foi (premier trouvé) ; sinon, on regarde les mots-clés d'autres réseaux.
    val titre = RX_TITRE_RESEAU.find(t)?.groupValues?.get(2)
    if (titre != null) return titre != "instagram"
    return !t.contains("instagram") && RX_AUTRE_RESEAU.containsMatchIn(t)
}

private val RX_ENVOYEE = rx("envoy[ée]e? pour v[ée]rification|envoy[ée]e? .{0,12}v[ée]rification|sent for (verification|review)|t[âa]che (envoy[ée]e|termin[ée]e|valid[ée]e)")
private val RX_FICHIER = rx("choisir un fichier|choose file|parcourir|aucun fichier|no file chosen")

private class Runner(private val svc: BotService) {
    private val cfg get() = Cfg.state.value
    private val ig get() = cfg.igPackage
    private val own: String = svc.packageName
    private val det get() = IgDetect(ig, svc.screenW, svc.screenH)

    private var browserPkg: String?
        get() = Bot.browserPkg
        set(v) { Bot.browserPkg = v }
    private var lastRecover = 0L

    init {
        Bot.browserPkg = null
        Bot.igPhase = false
    }
    private val ignorees = HashSet<String>()
    private val limitesType = HashMap<String, Long>()
    private var limiteGlobale = 0L
    private val hourStamps = ArrayDeque<Long>()
    private var echecsEnCours = 0
    private val detectees = HashSet<String>()
    private var bannerIgnoreUntil = 0L
    private var lastDebug = 0L
    private var lastAutoDump = 0L

    /** Enregistre (et copie) l'arbre complet de l'écran, au plus une fois par minute. */
    private fun autoDump() {
        if (now() - lastAutoDump < 60_000) return
        lastAutoDump = now()
        try {
            val txt = svc.dumpAll()
            File(svc.filesDir, "dump.txt").writeText(txt)
            try {
                svc.copyToClipboard("GhostPR diagnostic", txt)
            } catch (_: Throwable) {
            }
            Bot.log("Dump de l'écran enregistré (${txt.length} car.) : onglet tools > COPY LAST.", 1)
        } catch (e: Throwable) {
            Bot.log("Dump impossible : ${e.message}", 2)
        }
    }

    // ----------------------------------------------------------------- utilitaires

    /** Page web (Chrome) : vrai appui tactile, car le clic d'accessibilité est ignoré. Instagram : clic d'accessibilité. */
    private var jitterFirst = false
    private var autoriseAnnuler = false

    private suspend fun click(n0: N): Boolean {
        if (n0.pkg == ig) return svc.click(n0)
        var n = n0
        val s0 = svc.snap()
        // Garde-fou : jamais « Annuler la tâche », « Le lien ne fonctionne pas », « Signaler »… ni par erreur de position.
        val permis = autoriseAnnuler && n.label.length <= 30 && RX_ANNULER_OK.containsMatchIn(n.label)
        if (!permis && RX_DANGER.containsMatchIn(n.label) && n.label.length <= 40) {
            Bot.log("Bouton dangereux ignoré : « ${n.label.take(30)} ».", 2)
            return false
        }
        // Vitesse élevée : la fiche s'anime, les boutons bougent. On n'appuie que lorsque deux lectures successives
        // montrent le même écran et le bouton au même endroit.
        if (s0 != null && cfg.speedPct >= 150 && n.label.isNotEmpty()) {
            var prevH = s0.allText().hashCode()
            var prevX = n.cx
            var prevY = n.cy
            for (k in 0 until 12) {
                delay(if (cfg.speedPct >= 300) 50L else 100L)
                val s1 = svc.snap() ?: break
                val m = s1.nodes.filter { it.enabled && it.label == n.label && it.pkg == n.pkg }.maxByOrNull { it.cy } ?: break
                val h1 = s1.allText().hashCode()
                val stable = h1 == prevH && Math.abs(m.cx - prevX) <= 3 && Math.abs(m.cy - prevY) <= 3
                n = m
                if (stable) break
                prevH = h1; prevX = m.cx; prevY = m.cy
            }
        }
        val nowSnap = svc.snap()
        if (nowSnap != null && nowSnap.pkg == n.pkg) {
            val piege = nowSnap.nodes.firstOrNull {
                it.label.length in 3..40 && it.label != n.label && (if (permis) RX_SIGNALER else RX_DANGER).containsMatchIn(it.label) && it.r.contains(n.cx, n.cy)
            }
            if (piege != null) {
                Bot.log("Appui évité : « ${piege.label.take(30)} » est sous le doigt, j'attends que l'écran se stabilise.", 2)
                delay(400)
                return false
            }
        }
        // Page web : vrai appui tactile ; si l'écran ne change pas, on essaie d'autres méthodes l'une après l'autre
        // (certains téléphones / versions d'Android ignorent l'une ou l'autre) et on le note dans le journal.
        val avant = svc.snap()?.allText()?.hashCode()
        if (avant != null && (svc.gestFail >= 2 || cfg.clickMode == 2)) {
            // Ce téléphone refuse les appuis tactiles : le clic d'accessibilité passe en premier.
            if (svc.clickDeep(n)) {
                nap(900L)
                if (changed(n, avant)) return true
            }
        }
        val ok = if (jitterFirst) svc.tap(n.cx, n.cy, 110, bouge = true) else svc.tap(n.cx, n.cy)
        if (avant == null) return ok
        if (!ok) {
            Bot.log("Appui tactile refusé par le téléphone (geste annulé) à (${n.cx},${n.cy}).", 2)
            nap(500L)
            if (changed(n, avant)) return true
        } else {
            // On laisse à la page le temps de réagir avant d'essayer autre chose (évite un double appui).
            if (waitChanged(n, avant, if (Bot.lite.value) 2600L else 1300L)) return true
        }
        Bot.log("Appui sans effet à (${n.cx},${n.cy}) zone=${n.r.toShortString()} écran=${svc.screenW}x${svc.screenH} : autre méthode.", 2)
        // Les méthodes de secours ne servent que si le bouton est toujours exactement au même endroit.
        if (!encorePresent(n)) return true
        if (svc.clickDeep(n)) {
            nap(650L)
            if (changed(n, avant)) {
                Bot.log("Le clic d'accessibilité a fonctionné sur ce téléphone.", 1)
                return true
            }
        }
        if (!encorePresent(n)) return true
        svc.tap(n.cx, n.cy, 110, bouge = true)
        nap(650L)
        if (changed(n, avant)) {
            if (!jitterFirst) Bot.log("L'appui avec léger glissement a fonctionné sur ce téléphone : je l'utilise d'abord désormais.", 1)
            jitterFirst = true
            return true
        }
        if (!encorePresent(n)) return true
        svc.tap(n.cx, n.cy, 700)
        nap(500L)
        return true
    }

    /** Vrai si le même bouton (même texte) est encore à la même place : sinon l'écran a bougé, on n'appuie plus. */
    private fun encorePresent(n: N): Boolean {
        val s = svc.snap() ?: return true
        if (s.pkg != n.pkg || n.label.isEmpty()) return s.pkg == n.pkg
        return s.nodes.any { it.label == n.label && Math.abs(it.cx - n.cx) <= 6 && Math.abs(it.cy - n.cy) <= 6 }
    }

    /** Attend que l'écran change (téléphone lent : jusqu'à 2,6 s) au lieu de conclure trop vite « sans effet ». */
    private suspend fun waitChanged(n: N, avant: Int, maxMs: Long): Boolean {
        val fin = now() + maxMs
        while (now() < fin) {
            nap(250L)
            if (changed(n, avant)) return true
        }
        return false
    }

    private fun changed(n: N, avant: Int): Boolean {
        val apres = svc.snap()
        return apres == null || apres.pkg != n.pkg || apres.allText().hashCode() != avant
    }

    /** Clé d'une action : un lien « touché à l'écran » (tap:…) est identique d'une lecture à l'autre. */
    private fun cleAct(a: Act): Pair<String, String> =
        (if (a.href.startsWith("tap:")) "tap" else a.href.lowercase()) to a.action

    private fun status(s: String) {
        Bot.status.value = s
    }

    private fun stat(f: (Stats) -> Stats) = Bot.stats.update(f)

    private fun now() = System.currentTimeMillis()

    private suspend fun waitIfPaused() {
        while (Bot.paused.value) {
            status("En pause")
            nap(300L)
        }
    }

    /** Pause aléatoire (secondes), mise à l'échelle par le profil de vitesse. */
    private suspend fun pause(min: Double, max: Double = min) {
        Bot.setLed(Led.WAIT, 300)
        val s = (if (max > min) Random.nextDouble(min, max) else min) * cfg.speed
        delay((s * 1000).toLong().coerceAtLeast(40))
        waitIfPaused()
    }

    /** Attend la fin de la limite horaire de pr.social, sans rien toucher ; recharge la page à la fin du minuteur. */
    // ------------------------------------------------------------- rotation de comptes (jusqu'à 4)

    private class Acc(val pkg: String, val pseudo: String)
    private var accIdx = 0
    private var tachesCompte = 0
    private val accLimit = HashMap<Int, Long>()

    private fun mk(k: String) = (if (accounts().size >= 2) "$accIdx|" else "") + k

    private fun accounts(): List<Acc> = cfg.accounts.lines().mapNotNull { l ->
        val p = l.split("|")
        if (p.size >= 2 && p[0].isNotBlank() && p[1].isNotBlank()) Acc(p[0].trim(), p[1].trim().removePrefix("@").lowercase()) else null
    }.take(4)

    /** Passe au compte suivant (navigateur + compte Instagram) ; [limitSec] > 0 : le compte actuel est en limite horaire. */
    private suspend fun rotateAccount(raison: String, limitSec: Int = 0): Boolean {
        val accs = accounts()
        if (accs.size < 2) return false
        val cur = accIdx.coerceIn(0, accs.size - 1)
        if (limitSec > 0) accLimit[cur] = now() + limitSec * 1000L
        val j = (1 until accs.size).map { (cur + it) % accs.size }.firstOrNull { (accLimit[it] ?: 0L) <= now() }
        if (j == null) {
            Bot.log("Rotation ($raison) : tous les comptes sont en limite, j'attends sur celui-ci.", 2)
            return false
        }
        val acc = accs[j]
        Bot.log("Changement de compte ($raison) : compte ${j + 1}/${accs.size} → @${acc.pseudo}.", 1)
        status("Changement de compte")
        if (!switchInstagram(acc.pseudo)) {
            Bot.log("Impossible de passer sur @${acc.pseudo} dans Instagram : je reste sur le compte actuel.", 3)
            returnBrowser()
            return false
        }
        accIdx = j
        tachesCompte = 0
        browserPkg = acc.pkg
        ignorees.clear()
        if (!ensureBrowser()) return false
        nap(1500L)
        refreshPage()
        nap(2500L)
        waitSnap((cfg.pageLoadWait + 30) * 100L, 250) { Page(it).webCount() >= 4 }
        return true
    }

    /** Change de compte dans l'appli Instagram en LISANT l'écran : onglet Profil → pseudo en haut → compte voulu. */
    private suspend fun switchInstagram(pseudo: String): Boolean {
        repeat(2) { k ->
            if (switchInstagramUne(pseudo)) return true
            if (k == 0) { Bot.log("Nouvel essai de changement de compte Instagram…", 2); svc.back(); nap(800L) }
        }
        return false
    }

    private suspend fun switchInstagramUne(pseudo: String): Boolean {
        Bot.igPhase = true
        try {
            svc.launchPackage(ig)
            var s = waitSnap(10000, 250) { it.pkg == ig && it.nodes.size > 8 } ?: return false
            fun haut(sn: Snap) = sn.nodes.filter { it.pkg == ig && it.w > 0 && it.cy < svc.screenH * 0.20 }
            fun affiche(sn: Snap) = haut(sn).any { val l = Txt.norm(it.label).removePrefix("@"); l == pseudo || (l.length < 60 && Regex("(^|[^a-z0-9._])" + Regex.escape(pseudo) + "($|[^a-z0-9._])").containsMatchIn(l)) }
            if (det.loginScreen(s.nodes)) { Bot.log("Instagram est déconnecté (écran de connexion) : impossible de passer sur @$pseudo.", 3); return false }
            val rxProfil = rx("^(profil|profile|perfil)$")
            val tab = s.nodes.firstOrNull { it.pkg == ig && it.cy > svc.screenH * 0.85 && it.w > 0 && rxProfil.containsMatchIn(Txt.norm(it.label)) }
            if (tab != null) { click(tab); nap(900L) }
            s = waitSnap(5000, 200) { it.pkg == ig } ?: return false
            if (affiche(s)) { Bot.log("Instagram est déjà sur @$pseudo.", 0); return true }
            val rxNon = rx("cr[ée]er|plus d.options|more options|notifications?|menu|param[èe]tres|settings|retour|back|ajouter|add|t[ée]l[ée]charger")
            val nom = haut(s).filter { (it.clickable || it.buttonLike) && it.label.length in 2..40 && !rxNon.containsMatchIn(Txt.norm(it.label)) }
                .maxByOrNull { it.w } ?: run { Bot.log("Instagram : nom de profil introuvable en haut de l'écran.", 2); return false }
            click(nom)
            nap(900L)
            s = waitSnap(5000, 200) { sn -> sn.pkg == ig && sn.nodes.any { Txt.norm(it.label).removePrefix("@").contains(pseudo) && it.cy > svc.screenH * 0.2 } } ?: run {
                Bot.log("Instagram : @$pseudo absent de la liste des comptes (connecte-le dans Instagram d'abord).", 3)
                svc.back(); return false
            }
            val cands = s.nodes.filter { it.pkg == ig && it.w > 0 && it.cy > svc.screenH * 0.2 && Txt.norm(it.label).removePrefix("@").contains(pseudo) }
            val cible = cands.firstOrNull { Txt.norm(it.label).removePrefix("@") == pseudo } ?: cands.maxByOrNull { it.w } ?: return false
            click(cible)
            val ok = waitSnap(8000, 250) { sn -> sn.pkg == ig && affiche(sn) } != null
            if (!ok) Bot.log("Instagram : le compte @$pseudo n'est pas affiché après le changement.", 3)
            return ok
        } finally {
            Bot.igPhase = false
        }
    }

    private suspend fun attendreFinLimite(secondes: Int) {
        val total = secondes.coerceIn(10, 3 * 3600) + cfg.limitExtra
        if (rotateAccount("limite horaire", total)) return
        Bot.log("Limite horaire de pr.social détectée : j'attends ${total / 60} min ${total % 60} s sans rien toucher.", 2)
        Bot.setLed(Led.PAUSE, 1500)
        val fin = now() + total * 1000L
        var dernierControle = now()
        while (now() < fin) {
            val reste = ((fin - now()) / 1000).toInt()
            status("Limite horaire — ${reste / 60}:${"%02d".format(reste % 60)}")
            nap(1000L)
            waitIfPaused()
            // Toutes les 30 s : si la limite a disparu (ou la page a changé), on repart sans attendre la fin.
            if (now() - dernierControle > 30_000) {
                dernierControle = now()
                if (!ensureBrowser()) return
                val p = page()
                if (p != null && p.limitSeconds() == null && p.webCount() >= 4) {
                    Bot.log("La limite horaire a disparu : je reprends.", 0)
                    return
                }
            }
        }
        Bot.log("Fin du minuteur : j'actualise la page.", 0)
        if (ensureBrowser()) {
            reloadSameTab()
            nap(2500L)
            waitSnap((cfg.pageLoadWait + 50) * 100L, 250) { Page(it).webCount() >= 4 }
        }
    }

    private suspend fun longPause(reason: String, minS: Double, maxS: Double) {
        val total = Random.nextDouble(minS, maxOf(maxS, minS + 1))
        Bot.log("$reason : attente de ${(total / 60).toInt()} min ${(total % 60).toInt()} s.", 0)
        val end = now() + (total * 1000).toLong()
        while (now() < end) {
            val left = ((end - now()) / 1000).toInt()
            status("$reason — ${left / 60}:${"%02d".format(left % 60)}")
            nap(1000L)
            waitIfPaused()
        }
        Bot.log("Reprise.", 0)
    }

    /** Attente courte mise à l'échelle par le réglage de vitesse (300 % = ~3x plus court). */
    private suspend fun nap(ms: Long) {
        delay((ms * cfg.speed).toLong().coerceAtLeast(minOf(ms, 120L)).coerceAtMost(ms))
    }

    private suspend fun waitSnap(timeoutMs: Long, stepMs: Long = 120, cond: (Snap) -> Boolean): Snap? {
        val end = now() + timeoutMs
        while (now() < end) {
            Bot.awaitResume()
            val s = svc.snap()
            if (s != null && cond(s)) return s
            // Sur un téléphone lent, inutile de relire l'écran plus vite qu'il ne se lit.
            delay(maxOf((stepMs * cfg.speed).toLong().coerceAtLeast(40L), svc.snapMs / 2))
        }
        return null
    }

    private fun noteAction() {
        val t = now()
        hourStamps.addLast(t)
        while (hourStamps.isNotEmpty() && t - hourStamps.first() > 3600_000) hourStamps.removeFirst()
        stat { it.copy(hour = hourStamps.size) }
    }

    private suspend fun waitHourlyCap() {
        while (true) {
            while (hourStamps.isNotEmpty() && now() - hourStamps.first() > 3600_000) hourStamps.removeFirst()
            stat { it.copy(hour = hourStamps.size) }
            if (hourStamps.size < cfg.maxPerHour) return
            longPause("Plafond horaire atteint", 120.0, 240.0)
        }
    }

    private suspend fun respectGlobalLimit() {
        while (limiteGlobale > now()) {
            val left = (limiteGlobale - now()) / 1000.0
            longPause("Limite imposée par pr.social", left, left + 15)
        }
    }

    private fun applyLimit(p: Panel, type: String?) {
        val sec = maxOf(p.delaiLimite, 60)
        if (p.limiteGlobale || type == null) {
            limiteGlobale = now() + maxOf(sec, 120) * 1000L
            Bot.log("Limite globale affichée : pause de ${maxOf(sec, 120) / 60} min.", 2)
        } else {
            limitesType[type] = now() + sec * 1000L
            Bot.log("Limite horaire pour '$type' : type écarté ${sec / 60} min.", 2)
        }
    }

    private fun typeBloque(t: String): Boolean {
        val fin = limitesType[t] ?: return false
        if (now() >= fin) {
            limitesType.remove(t)
            Bot.log("Type '$t' de nouveau disponible.", 0)
            return false
        }
        return true
    }

    // ----------------------------------------------------------------- lecture de la page pr.social

    private inner class Page(val s: Snap) {
        fun find(re: Regex, maxLen: Int = 40, enabledOnly: Boolean = true): N? {
            var best: N? = null
            var bestLen = Int.MAX_VALUE
            for (n in s.nodes) {
                if (!n.buttonLike) continue
                if (enabledOnly && !n.enabled) continue
                val st = s.subNorm(n.idx)
                if (st.isEmpty() || st.length > maxLen || !re.containsMatchIn(st)) continue
                if (st.length < bestLen) {
                    best = n
                    bestLen = st.length
                }
            }
            if (best != null) return best
            for (n in s.nodes) {
                val l = n.label
                if (l.isNotEmpty() && l.length <= maxLen && re.containsMatchIn(l)) return n
            }
            return null
        }

        /** Vrai pour le contenu de la page web ; faux pour l'interface de Chrome (onglets, barre d'adresse, menu). */
        fun isWeb(n: N): Boolean = n.id.isEmpty() || !n.id.startsWith(n.pkg.lowercase() + ":id/")

        /** Nombre de boutons/liens lisibles dans la page web : > 3 = la page est chargée. */
        fun webCount(): Int = s.nodes.count { isWeb(it) && it.buttonLike && it.label.isNotEmpty() }

        /** Échantillon de boutons visibles de la page, pour le journal de diagnostic. */
        fun sample(max: Int = 14): String {
            val l = s.nodes.filter { isWeb(it) && it.buttonLike && it.label.isNotEmpty() }
                .map { s.subNorm(it.idx).take(32) }.distinct().take(max)
            return if (l.isEmpty()) "(aucun)" else l.joinToString(" | ")
        }

        fun igHref(n: N): String? {
            for (str in listOf(n.url, n.text, n.desc)) {
                if (str.isEmpty()) continue
                val m = RX_IG_HREF.find(str)
                if (m != null) return m.value
            }
            return null
        }

        fun rows(): List<Row> {
            // Certaines versions de PR.social exposent le texte de la carte sans marquer
            // le nœud comme clickable. On lit donc les nœuds visibles, puis on touche
            // leur centre (comme pour les boutons web) au lieu d'exiger clickable=true.
            val base = s.nodes.filter { it.enabled && isWeb(it) && it.w > 20 && it.h > 10 && it.h < svc.screenH * 0.28 }
                .map { it to s.subNorm(it.idx) }
                .filter { (_, st) -> st.length in 12..260 && st.contains("instagram") && st.contains("@") && !autreReseau(st) && Tasks.type(st) != null }
            // Idéal : la carte affiche aussi les places ou le prix. Sinon (autre langue / autre mise en page) on accepte quand même.
            val strict = base.filter { (_, st) -> RX_PLACES_PRIX.containsMatchIn(st) }
            val cands = if (strict.isNotEmpty()) strict else base
            val ids = cands.map { it.first.idx }.toSet()
            return cands.filter { (n, _) -> s.descendants(n.idx).none { it.idx in ids } }
                .map { (n, st) -> Row(st.take(90), st, n) }
        }

        /**
         * Page « Une pause pour protéger vos comptes / Limite horaire atteinte : 50 » avec un minuteur (« 1 min », « 45 min »).
         * Rend les secondes à attendre (le plus petit minuteur affiché), ou null si ce n'est pas cette page.
         */
        fun limitSeconds(): Int? {
            val tout = Txt.norm(s.allText())
            if (!RX_PAGE_LIMITE.containsMatchIn(tout)) return null
            val delais = ArrayList<Int>()
            for (n in s.nodes) {
                if (!isWeb(n)) continue
                val st = s.subNorm(n.idx)
                if (st.length > 220 || !RX_PAGE_LIMITE.containsMatchIn(st)) continue
                parseDuree(st)?.let { delais.add(it) }
            }
            if (delais.isEmpty()) {
                // Minuteur affiché hors de la carte : on prend ceux qui suivent « limite horaire » dans le texte.
                val i = tout.indexOf("limite horaire")
                if (i >= 0) parseDuree(tout.substring(maxOf(0, i - 60), minOf(tout.length, i + 120)))?.let { delais.add(it) }
            }
            return delais.minOrNull() ?: 120
        }

        fun panelInfo(): PanelInfo? {
            val anchor = find(RX_COMMENCER) ?: find(RX_VERIFIER) ?: find(RX_CONTINUER) ?: return null
            var cur = anchor.parent
            var hops = 0
            var withType = -1
            var withLink = -1
            while (cur >= 0 && hops < 14) {
                val txt = s.sub(cur)
                if (txt.length > 3000) break
                if (Tasks.type(txt) != null) {
                    if (withType < 0) withType = cur
                    if ((listOf(s.nodes[cur]) + s.descendants(cur)).any { igHref(it) != null }) {
                        withLink = cur
                        break
                    }
                }
                cur = s.nodes[cur].parent
                hops++
            }
            val root = if (withLink >= 0) withLink else withType
            if (root < 0) return null
            val all = listOf(s.nodes[root]) + s.descendants(root)
            // Une adresse tronquée (« … » ou « ... ») n'est pas exploitable telle quelle : on touchera le lien affiché.
            val hrefs = all.mapNotNull { igHref(it) }.filter { !it.contains("...") && !it.contains("…") }
            val texte = s.sub(root)
            val boutons = all.filter { it.buttonLike }.map { s.sub(it.idx) }
            var p = Tasks.lirePanneau(
                texte = texte,
                liens = hrefs,
                commentaire = Tasks.extraireCommentaire(s.lines(root)),
                champFichier = RX_FICHIER.containsMatchIn(texte),
                boutons = boutons,
            )
            // Jamais de lien fabriqué depuis un pseudo : PR.social n'affiche le vrai lien qu'après « Commencer ».
            // Si ce lien est réellement affiché (mais illisible/tronqué), on le désigne par « tap:lien » :
            // le Runner touchera exactement ce lien-là dans pr.social.
            if (p.liens.isEmpty() && p.type != null) {
                val affiche = all.any { n -> estLienAffiche(n) }
                val demarree = find(RX_VERIFIER) != null
                val titreEtape = all.any { n -> isWeb(n) && rx("\\bouvr(ez|ir)\\b").containsMatchIn(s.subNorm(n.idx)) && s.subNorm(n.idx).length < 160 }
                val href = when {
                    affiche -> "tap:lien"
                    demarree && titreEtape -> "tap:#curseur"
                    else -> null
                }
                if (href != null) {
                    val kind = when (p.type) {
                        "follow" -> "profil"
                        "story" -> "story"
                        else -> "publication"
                    }
                    val pseudo = Regex("@([A-Za-z0-9._]+)").find(texte)?.groupValues?.get(1)
                    p = p.copy(liens = listOf(InstaLink(href, kind, pseudo)))
                }
            }
            return PanelInfo(root, p, s)
        }

        /** Nœud web qui est le lien Instagram affiché dans pr.social (pas le bouton « copier »). */
        fun estLienAffiche(n: N): Boolean {
            if (!isWeb(n) || n.w <= 20 || n.h <= 10) return false
            if (rx("copier|copy").containsMatchIn(n.label)) return false
            val st = s.subNorm(n.idx)
            return st.contains("instagram.com") && st.length < 120
        }

        fun bannerCard(btn: N): String {
            var cur = btn.parent
            var hops = 0
            while (cur >= 0 && hops < 6) {
                val t = s.subNorm(cur)
                if (t.contains("en cours")) return t
                cur = s.nodes[cur].parent
                hops++
            }
            return ""
        }
    }

    private suspend fun page(): Page? {
        Bot.awaitResume()
        Bot.setLed(Led.READ)
        val s = svc.snap() ?: return null
        if (s.pkg == ig && !Bot.igPhase && browserPkg != null && now() - lastRecover > 2500) {
            // Instagram au premier plan en dehors de l'action demandée : on revient au navigateur, sans rien toucher.
            lastRecover = now()
            Bot.log("Instagram est resté ouvert : retour au navigateur.", 0)
            ensureBrowser()
        }
        if (s.pkg == ig || s.pkg == own) return null
        return Page(s)
    }

    private fun looksLikePrSocial(s: Snap): Boolean {
        val txt = Txt.norm(s.allText())
        if (txt.contains("pr.social")) return true
        val p = Page(s)
        return p.find(RX_COMMENCER) != null || p.find(RX_VERIFIER) != null || p.find(RX_SUIVANTE) != null || p.rows().isNotEmpty()
    }

    private suspend fun clickBtn(re: Regex, label: String, timeoutMs: Long = 4000, maxLen: Int = 40): Boolean {
        val end = now() + timeoutMs
        val hints = listOf(label.lowercase().drop(2).take(6))
        while (now() < end) {
            // Mode léger : lecture ciblée (très rapide) avant la lecture complète de l'écran.
            if (Bot.lite.value) {
                Bot.awaitResume()
                val q = svc.quickFind(hints, re, maxLen, browserPkg)
                if (q != null && click(q)) {
                    Bot.log("Bouton '$label' touché (lecture rapide).", 0)
                    return true
                }
            }
            val pg = page()
            val n = pg?.find(re, maxLen)
            if (n != null) {
                if (click(n)) {
                    Bot.log("Bouton '$label' touché.", 0)
                    return true
                }
            }
            nap(150L)
        }
        // Certains téléphones signalent à tort le bouton comme « désactivé » : on le touche quand même (sans danger s'il l'est vraiment).
        page()?.find(re, maxLen, enabledOnly = false)?.let { n ->
            Bot.log("Bouton '$label' vu (état désactivé non fiable) : je le touche.", 0)
            if (click(n)) return true
        }
        // Le bouton n'est pas dans l'arbre d'accessibilité : on le cherche à l'écran par lecture de texte.
        if (ocrTap(re, label)) return true
        // Jamais de clic à l'aveugle : si le bouton n'est ni dans l'arbre ni à l'écran, on ne touche à rien.
        Bot.log("Bouton '$label' introuvable.", 2)
        return false
    }

    /** Vue par capture : détecte la page « limite horaire » même quand l'arbre d'accessibilité est illisible. Android 11+. */
    private suspend fun visionLimitSeconds(): Int? {
        if (android.os.Build.VERSION.SDK_INT < 30) return null
        Overlay.hideForShot(true)
        nap(120L)
        val bmp = try { svc.screenshot() } finally { Overlay.hideForShot(false) } ?: return null
        try {
            val txt = Txt.norm(Ocr.read(bmp).joinToString(" ") { it.text })
            if (!RX_PAGE_LIMITE.containsMatchIn(txt)) return null
            Bot.log("Vue par lecture d'écran : page « limite horaire » reconnue.", 1)
            val i = txt.indexOf("limite horaire")
            return (if (i >= 0) parseDuree(txt.substring(maxOf(0, i - 80), minOf(txt.length, i + 120))) else null) ?: 120
        } finally {
            bmp.recycle()
        }
    }

    /** Lit l'écran (capture + reconnaissance de texte) et touche la ligne qui correspond. Android 11+. */
    private suspend fun ocrTap(re: Regex, label: String): Boolean {
        if (android.os.Build.VERSION.SDK_INT < 30) return false
        Overlay.hideForShot(true)
        nap(120L)
        val bmp: android.graphics.Bitmap?
        try {
            bmp = svc.screenshot()
        } finally {
            Overlay.hideForShot(false)
        }
        if (bmp == null) return false
        try {
            val lignes = Ocr.read(bmp)
            val h = bmp.height
            val hit = lignes.filter { re.containsMatchIn(Txt.norm(it.text)) && it.text.length <= 40 }
                .filter { it.box.centerY() > h * 0.10 && it.box.centerY() < h * 0.97 }
                .maxByOrNull { it.box.centerY() } ?: return false
            Bot.log("Vue par lecture d'écran : '$label' repéré, je le touche.", 0)
            return svc.tap(hit.box.centerX(), hit.box.centerY())
        } finally {
            bmp.recycle()
        }
    }

    /** Repère par capture le grand bouton orange du bas de page et le touche. */
    private suspend fun blindTapPrimary(): Boolean {
        val bmp = svc.screenshot() ?: return false
        try {
            val w = bmp.width
            val h = bmp.height
            val bandes = ArrayList<IntArray>()
            var debut = -1
            var fin = -1
            var y = (h * 0.55).toInt()
            val yMax = (h * 0.98).toInt()
            while (y < yMax) {
                var hits = 0
                var tot = 0
                var x = (w * 0.10).toInt()
                while (x < (w * 0.90).toInt()) {
                    val c = bmp.getPixel(x, y)
                    val r = (c shr 16) and 0xFF
                    val g = (c shr 8) and 0xFF
                    val b = c and 0xFF
                    tot++
                    if (r > 190 && g in 25..150 && b < 80 && r - g > 80) hits++
                    x += 12
                }
                if (hits * 2 > tot) {
                    if (debut < 0) debut = y
                    fin = y
                } else if (debut >= 0) {
                    if (fin - debut >= 40) bandes.add(intArrayOf(debut, fin))
                    debut = -1
                }
                y += 4
            }
            if (debut >= 0 && fin - debut >= 40) bandes.add(intArrayOf(debut, fin))
            val b = bandes.filter { (it[0] + it[1]) / 2 <= (h * 0.93).toInt() }.lastOrNull() ?: bandes.lastOrNull() ?: return false
            return svc.tap(w / 2, (b[0] + b[1]) / 2)
        } finally {
            bmp.recycle()
        }
    }

    private suspend fun clickSuivante(): Boolean {
        val before = page()?.s?.allText()?.hashCode()
        if (!clickBtn(RX_SUIVANTE, "Tâche suivante", 3000)) return false
        val end = now() + 5000
        while (now() < end) {
            val pg = page()
            if (pg != null) {
                val changed = pg.s.allText().hashCode() != before
                if (changed || pg.rows().isNotEmpty() || pg.panelInfo() != null) break
            }
            nap(150L)
            waitIfPaused()
        }
        return true
    }

    // ----------------------------------------------------------------- navigateur

    private fun isOwnOrSystem(pkg: String) =
        pkg == own || pkg == ig || pkg.contains("systemui") || pkg.contains("launcher")

    private suspend fun ensureBrowser(): Boolean {
        val b = browserPkg
        val active = svc.activePkg()
        if (b != null) {
            if (active == b) return true
            svc.launchPackage(b)
            if (waitSnap(4000) { it.pkg == b } != null) return true
            repeat(3) {
                svc.back()
                nap(700L)
                if (svc.activePkg() == b) return true
            }
            return false
        }
        // Pas encore de navigateur connu : on adopte l'écran actif s'il montre pr.social.
        svc.snap()?.let {
            if (!isOwnOrSystem(it.pkg) && (cfg.browser.isEmpty() || it.pkg == cfg.browser) && looksLikePrSocial(it)) {
                browserPkg = it.pkg
                Bot.log("Navigateur détecté : ${it.pkg}", 1)
                return true
            }
        }
        status("Ouverture de PR.SOCIAL")
        Bot.log("Ouverture de PR.SOCIAL…", 0)
        val voulu = cfg.browser.ifEmpty { "com.android.chrome" }
        val opened = svc.openUrl(cfg.siteUrl, if (svc.isInstalled(voulu)) voulu else null)
        if (!opened) return false
        val s = waitSnap(20000, 300) { !isOwnOrSystem(it.pkg) && it.nodes.size > 5 }
        if (s != null) {
            browserPkg = s.pkg
            val ver = try { svc.packageManager.getPackageInfo(s.pkg, 0).versionName } catch (_: Throwable) { "?" }
            Bot.log("Navigateur : ${s.pkg} v$ver", 1)
            nap(1500L)
            // Diagnostic : la page web est-elle lisible par l'accessibilité ?
            val s2 = svc.snap()
            if (s2 != null) {
                val pg2 = Page(s2)
                Bot.log("Lecture écran : ${s2.nodes.size} éléments, ${pg2.webCount()} boutons web, ${svc.snapMs} ms.", 0)
                if (pg2.webCount() < 2) {
                    Bot.log("La page web semble peu lisible : mets Chrome et Android System WebView à jour, et attends la fin du chargement.", 2)
                }
            }
            return true
        }
        return false
    }

    private suspend fun returnBrowser(): Boolean {
        val ok = ensureBrowser()
        if (!ok) return false
        nap(300L)
        // Si le lien s'est ouvert dans un onglet Chrome (au lieu de l'appli), on referme cet onglet.
        for (i in 0 until 3) {
            val s = svc.snap() ?: break
            if (s.pkg != browserPkg) break
            val url = s.nodes.firstOrNull { it.id.endsWith(":id/url_bar") }?.let { Txt.norm(it.text.ifEmpty { it.desc }) } ?: ""
            if (url.contains("instagram.com") && !url.contains("pr.social")) {
                Bot.log("Chrome affiche Instagram : je ferme cet onglet.", 0)
                svc.back()
                nap(800L)
            } else break
        }
        return true
    }

    /** Recharge pr.social dans l'onglet courant (menu ⋮ → Actualiser), sans ouvrir d'autre onglet. */
    private var dernierMenu = 0L
    private var dernierRelache = 0L

    private suspend fun reloadSameTab() {
        // Jamais le menu ⋮ ni la barre d'adresse : on actualise uniquement en tirant l'écran vers le bas.
        refreshPage()
        nap(1200L)
        if ((page()?.webCount() ?: 0) < 4) refreshPage()
    }

    private suspend fun refreshPage() {
        val w = svc.screenW
        val h = svc.screenH
        // Force réglable : départ haut de page, arrivée plus bas (longueur), durée plus longue = geste plus « appuyé ».
        val len = cfg.refreshLen.coerceIn(30, 85) / 100.0
        val y0 = (h * 0.22).toInt()
        val y1 = (h * (0.22 + len)).toInt().coerceAtMost((h * 0.92).toInt())
        svc.swipe(w / 2, y0, w / 2, y1, cfg.refreshMs.toLong())
    }

    /** Ferme la fiche en LISANT l'écran : jamais de toucher à une position devinée (barre d'adresse et menu de Chrome intouchés). */
    private suspend fun closePanel(): Boolean {
        val pg = page() ?: return false
        if (pg.panelInfo() == null) return true
        val rxX = rx("^\\s*(fermer|close|cerrar|fechar|dismiss|[x×✕✖])\\s*$")
        val cible = pg.find(rxX, 12) ?: pg.s.nodes.firstOrNull {
            pg.isWeb(it) && it.w > 0 && it.h > 0 && it.enabled && rxX.containsMatchIn(Txt.norm(it.d)) && it.w < svc.screenW * 0.3
        }
        if (cible != null) {
            click(cible)
            nap(350L)
            if (page()?.panelInfo() == null) return true
        }
        return false
    }

    // ----------------------------------------------------------------- boucle principale

    suspend fun run() {
        Bot.stats.value = Stats(startedAt = now())
        Bot.log("Appareil : ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL} · Android ${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT}) · version k26", 0)
        Bot.log("Démarrage" + if (cfg.testMode) " — MODE TEST (aucune action réelle)" else "", 1)
        if (!ensureBrowser()) {
            Bot.log("Impossible d'atteindre PR.SOCIAL. Ouvre-le dans ton navigateur, puis relance.", 3)
            return
        }
        Bot.log("[1/9] Chrome ouvert sur les tâches Instagram.", 1)
        accounts().let { accs ->
            if (accs.size >= 2) {
                accIdx = accs.indexOfFirst { it.pkg == browserPkg }.let { if (it < 0) 0 else it }
                Bot.log("Rotation de comptes : compte ${accIdx + 1}/${accs.size} (@${accs[accIdx].pseudo}), vérification d'Instagram…", 1)
                if (!switchInstagram(accs[accIdx].pseudo)) Bot.log("Je n'ai pas pu confirmer que Instagram est sur @${accs[accIdx].pseudo}.", 3)
                returnBrowser()
            }
        }
        var echecs = 0
        var reinits = 0
        var blocages = 0
        var valides = 0
        var rafraichissements = 0
        while (true) {
            waitIfPaused()
            respectGlobalLimit()
            waitHourlyCap()
            accounts().let { accs ->
                if (accs.size >= 2) {
                    val a = accs[accIdx.coerceIn(0, accs.size - 1)]
                    if (browserPkg != a.pkg) {
                        Bot.log("Le navigateur actif n'est pas celui du compte ${accIdx + 1} : je reviens sur le bon.", 2)
                        browserPkg = a.pkg
                        ensureBrowser()
                    }
                }
            }
            status("Recherche d'une tâche")
            val res = try {
                processOne()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Bot.log("Erreur sur cette tâche : ${e.javaClass.simpleName} ${e.message?.take(120)}", 3)
                CrashLog.write(e, "processOne")
                Res.FAIL
            }
            when (res) {
                Res.LOGIN -> {
                    val accs = accounts()
                    if (accs.size >= 2) {
                        Bot.log("Instagram est déconnecté pour le compte ${accIdx + 1} : je le mets de côté 3 h et je passe au suivant.", 3)
                        if (rotateAccount("Instagram déconnecté", 3 * 3600)) continue
                    }
                    Bot.log("Instagram demande une connexion : connecte-toi puis relance.", 3)
                    return
                }
                Res.BLOCKED -> {
                    blocages++
                    stat { it.copy(blocks = it.blocks + 1) }
                    if (blocages >= 3) {
                        Bot.log("Instagram a limité l'action 3 fois d'affilée : arrêt de sécurité.", 3)
                        return
                    }
                    longPause("Instagram limite temporairement les actions", 180.0, 360.0)
                }
                Res.NONE -> {
                    rafraichissements++
                    refreshUntilTask(rafraichissements)
                }
                Res.FAIL -> {
                    echecs++
                    stat { it.copy(fail = it.fail + 1) }
                    if (echecs >= 6) {
                        reinits++
                        Bot.log("$echecs échecs d'affilée : réinitialisation $reinits/5.", 2)
                        ignorees.clear()
                        bannerIgnoreUntil = 0
                        reloadSameTab()
                        echecs = 0
                        if (reinits >= 5) {
                            Bot.log("Arrêt : les réinitialisations n'ont rien changé.", 3)
                            return
                        }
                        longPause("Pause avant de reprendre", 15.0, 30.0)
                    } else {
                        pause(0.5, 1.0)
                    }
                }
                Res.REVIEW -> {
                    pause(0.1, 0.3)
                }
                Res.SKIP -> {
                    stat { it.copy(skipped = it.skipped + 1) }
                    pause(0.1, 0.3)
                }
                Res.OK -> {
                    echecs = 0
                    reinits = 0
                    blocages = 0
                    valides++
                    tachesCompte++
                    Bot.log("Tâche validée (#$valides).", 1)
                    if (accounts().size >= 2 && tachesCompte >= cfg.rotateEvery) rotateAccount("${cfg.rotateEvery} tâches faites")
                    if (cfg.stopAfter > 0 && valides >= cfg.stopAfter) {
                        Bot.log("Objectif de ${cfg.stopAfter} tâches atteint : j'arrête le bot.", 1)
                        Engine.stop()
                        return
                    }
                    if (cfg.pauseEvery > 0 && valides % cfg.pauseEvery == 0) {
                        longPause("Palier de $valides tâches", cfg.longPauseMin.toDouble(), cfg.longPauseMax.toDouble().coerceAtLeast(cfg.longPauseMin + 1.0))
                    } else {
                        pause(cfg.betweenMin / 10.0, maxOf(cfg.betweenMax, cfg.betweenMin) / 10.0)
                    }
                }
            }
        }
    }

    private suspend fun taskAvailable(pg: Page): Boolean {
        if (pg.find(RX_SUIVANTE) != null || pg.find(RX_VERIFIER) != null || pg.find(RX_COMMENCER) != null) return true
        if (now() > bannerIgnoreUntil && pg.find(RX_CONTINUER) != null) return true
        for (r in pg.rows()) {
            if (r.id in ignorees || !rowAccessible(r)) continue
            val t = Tasks.typeActif(r.text, cfg.types) ?: continue
            if (typeBloque(t)) continue
            if (t == "follow" && dejaFaitRow(r)) continue
            return true
        }
        return false
    }

    /** Ligne touchable : ni sous la barre du bas (Accueil / Mes tâches…), ni sous la barre d'adresse. */
    private fun rowAccessible(r: Row): Boolean = r.node.cy > svc.screenH * 0.14 && r.node.cy < svc.screenH * 0.86

    private fun dejaFaitRow(r: Row): Boolean {
        val pseudo = Regex("@[A-Za-z0-9._]+").find(r.text)?.value ?: return false
        if (rx("\\b(continuer|en cours)\\b").containsMatchIn(r.text)) return false
        return Mem.dejaFait(mk("https://www.instagram.com/${pseudo.removePrefix("@")}/"))
    }

    private fun urlOf(s: Snap): String? =
        s.nodes.firstOrNull { it.id.endsWith(":id/url_bar") }?.let { Txt.norm(it.text.ifEmpty { it.desc }) }

    /**
     * Reste sur la liste des tâches Instagram, dans l'onglet déjà ouvert. Si le navigateur est sur une autre page
     * (Mes tâches, portefeuille…), on remet l'adresse de la liste dans la barre d'adresse du MÊME onglet.
     */
    private var mauvaisePage = 0

    private suspend fun ensureTasksPage(): Boolean {
        val s = svc.snap() ?: return true
        if (s.pkg != browserPkg) return true
        val url = urlOf(s) ?: return true
        val u = url.lowercase()
        // Une fiche de tâche ouverte (Commencer / Vérifier / Continuer) est toujours légitime, quelle que soit l'adresse.
        val pgx = Page(s)
        if (pgx.panelInfo() != null || pgx.find(RX_VERIFIER) != null || pgx.find(RX_COMMENCER) != null || pgx.find(RX_CONTINUER) != null) return true
        // Page de pause « limite horaire » : on n'y touche pas (même adresse /tasks).
        if (pgx.limitSeconds() != null) return true
        val surListe = u.contains("pr.social/tasks") && !u.contains("pr.social/tasks/") &&
            (!u.contains("net=") || u.contains("net=insta"))
        if (surListe) { mauvaisePage = 0; return true }
        // Anti-faux positif : l'adresse doit être mauvaise 3 lectures de suite avant de toucher la barre d'adresse.
        if (++mauvaisePage < 5) return true
        mauvaisePage = 0
        Bot.log("Page « $url » au lieu de la liste des tâches Instagram : retour dans le même onglet.", 2)
        // Pas de toucher sur la barre d'adresse : retour arrière (lecture de l'écran ensuite), sinon on attend.
        svc.back()
        nap(900L)
        val ok = urlOf(svc.snap() ?: return false)?.contains("pr.social/tasks") == true
        if (!ok) Bot.log("Je ne suis pas sur la liste des tâches : je n'ai rien touché, j'attends.", 2)
        return ok
    }

    private suspend fun refreshUntilTask(round: Int) {
        var n = 0
        val start = now()
        while (true) {
            waitIfPaused()
            n++
            status("Attente de tâches (#$n)")
            if (!ensureBrowser()) return
            ensureTasksPage()

            // 1) Laisser la page finir de charger (sans la recharger) : pr.social peut être lent.
            val loaded = waitSnap(cfg.pageLoadWait * 100L, 250) { Page(it).webCount() >= 4 }
            var pg = page()
            if (pg != null && taskAvailableScrolling(pg)) {
                Bot.log("Tâche trouvée après $n tour(s) (${(now() - start) / 1000} s).", 0)
                return
            }
            // Page « limite horaire atteinte » : on ne touche à rien et on attend la fin du minuteur (parfois 45 min).
            val limite = pg?.limitSeconds()
            if (limite != null) {
                attendreFinLimite(limite)
                continue
            }
            if (loaded == null) {
                val vl = visionLimitSeconds()
                if (vl != null) {
                    attendreFinLimite(vl)
                    continue
                }
                Bot.log("Page pas chargée après ${cfg.pageLoadWait / 10} s : rechargement dans le même onglet.", 2)
                reloadSameTab()
                nap(5000L)
                continue
            }

            // 2) Page chargée mais aucune tâche : on la recharge, puis on attend la fin du chargement.
            if (n <= 4 || n % 5 == 0) {
                val rr = pg?.rows()?.size ?: -1
                Bot.log("Aucune tâche exploitable (tour #$n, ${(now() - start) / 1000} s, lignes=$rr) : actualisation.", 0)
            }
            if (pg?.panelInfo() != null) closePanel()
            // Toujours dans l'onglet déjà ouvert : jamais de nouvel onglet.
            if (n % 6 == 0) reloadSameTab() else refreshPage()
            if (now() - dernierRelache > 30_000L) { dernierRelache = now(); ignorees.removeAll(indispoIds); indispoIds.clear() }
            nap(2500L)
            waitSnap((cfg.pageLoadWait + 50) * 100L, 250) { Page(it).webCount() >= 4 }
            nap(600L)
            pg = page()
            if (pg != null && taskAvailableScrolling(pg)) {
                Bot.log("Tâche trouvée après $n actualisation(s) (${(now() - start) / 1000} s).", 0)
                return
            }

            if (n % 25 == 0) {
                ignorees.clear()
                bannerIgnoreUntil = 0
                Bot.log("Liste des tâches ignorées réinitialisée.", 0)
            }
            if (limitesType.isNotEmpty()) {
                val reste = limitesType.values.minOf { it - now() } / 1000.0
                if (reste > 0) {
                    longPause("Attente de fin de limite horaire", reste, reste + 20)
                    continue
                }
            }
            if (limiteGlobale > now()) return
            delay((Random.nextDouble(cfg.refreshWait * 0.8, cfg.refreshWait * 1.25) * 100).toLong())
        }
    }

    // ----------------------------------------------------------------- une tâche

    private var inconnuDepuis = 0L

    /** Message « déjà prise » : on actualise la page (même onglet) puis on cherche Continuer. */
    private var dejaPrisN = 0

    private suspend fun handleDejaPris() {
        if (++dejaPrisN > 3) {
            Bot.log("Le message « déjà prise » persiste : je ferme la fiche et continue.", 2)
            dejaPrisN = 0
            closePanel()
            return
        }
        Bot.log("PR.SOCIAL : tâche déjà prise → je reprends la tâche en cours (actualisation puis Continuer).", 0)
        // Si la fiche propose directement « Ouvrir l'autre tâche », c'est le plus court.
        if (page()?.find(rx("^\\s*ouvrir l.autre t[âa]che\\s*$"), 40) != null && continueIfInProgress(force = true)) return
        reloadSameTab()
        nap(1200L)
        if (!continueIfInProgress(force = true)) Bot.log("Continuer pas trouvé après actualisation.", 2)
    }

    /**
     * Garde-fou : un message que le bot ne sait pas traiter (déjà pris, erreur, chargement…) ne déclenche AUCUN clic.
     * Il attend, relit l'écran, et actualise au bout de 15 s.
     */
    private suspend fun guardScreen(): Res? {
        val pg = page() ?: return null
        val txt = Txt.norm(pg.s.allText())
        pg.limitSeconds()?.let {
            attendreFinLimite(it)
            return Res.REVIEW
        }
        if (Tasks.dejaPrise(txt) && pg.find(RX_VERIFIER) == null) {
            handleDejaPris()
            return Res.REVIEW
        }
        if (!Tasks.dejaPrise(txt)) dejaPrisN = 0
        // Écran « terminal » (erreur, plus de place, plus de texte, succès…) avec « Tâche suivante » : on la touche toujours.
        if (pg.find(RX_SUIVANTE) != null && pg.find(RX_COMMENCER) == null && pg.find(RX_VERIFIER) == null && pg.find(RX_CONTINUER) == null) {
            Bot.log("Écran terminé (erreur ou fin) avec « Tâche suivante » : je la touche.", 0)
            if (Tasks.placesVides(txt, strict = false) || Tasks.dejaPrise(txt)) compterPrise()
            clickSuivante()
            return Res.REVIEW
        }
        if (RX_ECRAN_ERREUR.containsMatchIn(txt) && pg.find(RX_COMMENCER) == null && pg.find(RX_VERIFIER) == null) {
            if (inconnuDepuis == 0L) {
                inconnuDepuis = now()
                Bot.log("Message à l'écran que je ne traite pas : je ne touche à rien, j'attends.", 2)
            }
            if (now() - inconnuDepuis > cfg.unknownReload * 1000L) {
                Bot.log("Toujours le même message après ${cfg.unknownReload} s : j'actualise la page.", 2)
                reloadSameTab()
                inconnuDepuis = 0L
                nap(2000L)
            } else nap(1000L)
            return Res.REVIEW
        }
        inconnuDepuis = 0L
        // Arbre d'accessibilité muet (Chrome n'expose rien) : on lit l'écran par capture + reconnaissance de texte.
        if (txt.length < 60 && now() - dernierVision > 4000L) {
            dernierVision = now()
            visionGuard()?.let { return it }
        }
        return null
    }

    private var dernierVision = 0L

    private suspend fun visionGuard(): Res? {
        if (android.os.Build.VERSION.SDK_INT < 30) return null
        visionLimitSeconds()?.let { attendreFinLimite(it); return Res.REVIEW }
        Overlay.hideForShot(true)
        nap(120L)
        val bmp = try { svc.screenshot() } finally { Overlay.hideForShot(false) } ?: return null
        val vu = try { Txt.norm(Ocr.read(bmp).joinToString(" ") { it.text }) } finally { bmp.recycle() }
        if (vu.isBlank()) return null
        val suivante = RX_SUIVANTE.containsMatchIn(vu)
        val actif = RX_COMMENCER.containsMatchIn(vu) || RX_VERIFIER.containsMatchIn(vu) || RX_CONTINUER.containsMatchIn(vu)
        if (suivante && !actif) {
            Bot.log("Lecture par image : écran de fin avec « Tâche suivante », je la touche.", 0)
            if (ocrTap(RX_SUIVANTE, "Tâche suivante")) {
                if (Tasks.placesVides(vu, strict = false) || Tasks.dejaPrise(vu)) compterPrise()
                nap(1200L)
                return Res.REVIEW
            }
        }
        return null
    }

    private fun compterValidee(actions: List<Act>, panel: Panel) {
        for (a in actions) if (!a.href.startsWith("tap:")) Mem.memoriser(mk(a.href))
        echecsEnCours = 0
        prisesDeSuite = 0
        stat { s ->
            val t = panel.type ?: "autre"
            val gain = Regex("r[ée]compense\\s*\\$?\\s*([0-9]+[.,][0-9]+)", RegexOption.IGNORE_CASE)
                .find(panel.texte)?.groupValues?.get(1)?.replace(',', '.')?.toDoubleOrNull() ?: 0.0
            s.copy(ok = s.ok + 1, earned = s.earned + gain, byType = s.byType + (t to ((s.byType[t] ?: 0) + 1)))
        }
    }

    private suspend fun processOne(): Res {
        if (!ensureBrowser()) return Res.FAIL
        ensureTasksPage()
        guardScreen()?.let { return it }
        if (!cfg.testMode) {
            val reprise = resumePending()
            if (reprise != null) return reprise
        }

        val mission = openMission() ?: return Res.NONE
        var panel = mission.panel
        var enCours = mission.enCours
        val journal = ArrayList<String>()

        if (cfg.testMode) {
            val acts = Tasks.construireActions(panel)
            Bot.log("[TEST] ${Tasks.decrire(panel)}", 1)
            Bot.log("[TEST] Actions prévues : " + (acts.joinToString(", ") { "${it.action} ${it.href.substringAfter("instagram.com")}" }.ifEmpty { "aucune" }), 1)
            Bot.log("[TEST] Le lien Instagram n'apparaît qu'après « Commencer » : en mode test rien n'est ouvert ni touché.", 1)
            if (panel.preuve) Bot.log("[TEST] Cette tâche demande une capture d'écran de preuve.", 1)
            mission.id?.let { ignorees.add(it) }
            closePanel()
            return Res.SKIP
        }

        if (panel.type == "comment" && !enCours && panel.commentaire.trim().let { it.isEmpty() || Txt.norm(it) in setOf("fermer", "close", "cerrar", "fechar") }) {
            Bot.log("Commentaire sans texte lisible : tâche mise de côté (non annulée), Tâche suivante.", 0)
            skipTaken(mission.id)
            return Res.SKIP
        }
        if (panel.placesVides && !enCours) {
            Bot.log("Fiche déjà complète (plus de texte / plus de place) : Tâche suivante tout de suite.", 0)
            skipTaken(mission.id)
            return Res.SKIP
        }
        val box = ProofBox(panel.preuve)
        if (box.need && !cfg.proofTasks) {
            Bot.log("Tâche avec capture d'écran : désactivée dans les réglages, sautée.", 0)
            mission.id?.let { ignorees.add(it) }
            closePanel()
            return Res.SKIP
        }
        if (box.need && android.os.Build.VERSION.SDK_INT < 30) {
            Bot.log("Tâche avec capture d'écran : il faut Android 11 ou plus, sautée.", 2)
            stat { it.copy(review = it.review + 1) }
            mission.id?.let { ignorees.add(it) }
            closePanel()
            return Res.SKIP
        }

        suspend fun abandon(annuler: Boolean = false): Res {
            // Jamais d'annulation automatique : annuler fait perdre la tâche et l'argent. On laisse la tâche en cours.
            if (annuler) Bot.log("Annulation désactivée : la tâche est laissée telle quelle (aucun « Annuler » touché).", 0)
            mission.id?.let { ignorees.add(it) }
            closePanel()
            pause(0.1, 0.2)
            return Res.SKIP
        }

        suspend fun echec(): Res {
            Bot.log("Actions faites : " + journal.joinToString(", ").ifEmpty { "aucune" }, 2)
            if (enCours && mission.id == null) {
                echecsEnCours++
                if (echecsEnCours >= 3) {
                    Bot.log("Tâche en cours impossible à terminer 3 fois : je la laisse (non annulée), à terminer toi-même si besoin.", 2)
                    stat { it.copy(review = it.review + 1) }
                    bannerIgnoreUntil = now() + 180_000
                    echecsEnCours = 0
                    abandon(annuler = true)
                    return Res.FAIL
                }
            }
            abandon()
            return Res.FAIL
        }

        var pg = page() ?: return Res.FAIL
        if (!enCours && pg.find(RX_COMMENCER) != null) {
            val liens = panel.liens
            if (liens.isNotEmpty() && liens.all { Mem.dejaFait(mk(it.href)) }) {
                Bot.log("Actions déjà faites récemment : sautée.", 0)
                return abandon()
            }
        }

        var attente = 0L
        if (pg.find(RX_COMMENCER) != null && autreReseau(Txt.norm(pg.panelInfo()?.let { pg.s.sub(it.root) } ?: ""))) {
            Bot.log("Fiche d'un autre réseau que Instagram : je ne la commence pas.", 2)
            mission.id?.let { ignorees.add(it) }
            closePanel()
            return Res.SKIP
        }
        if (pg.find(RX_COMMENCER) != null) {
            status("Démarrage de la tâche")
            if (!clickCommencer()) return echec()
            stat { it.copy(started = it.started + 1) }
            attente = cfg.linkWait * 100L + 3000
        } else if (pg.find(RX_VERIFIER) != null) {
            enCours = true
            stat { it.copy(started = it.started + 1) }
            attente = 5000
        } else if (pg.find(RX_CONTINUER) != null) {
            enCours = true
            stat { it.copy(started = it.started + 1) }
            clickBtn(RX_CONTINUER, "Continuer (étape)")
            attente = 5000
        } else if (panel.liens.isEmpty()) {
            return echec()
        }

        // Après « Commencer », le lien Instagram met un instant à apparaître : on l'attend.
        // Places prises → Tâche suivante ; autre tâche en cours → Continuer ; pas de lien → Instagram n'est PAS ouvert.
        if (attente > 0) {
            when (waitAfterStart(attente)) {
                "prise" -> {
                    Bot.log("Toutes les places sont déjà prises : tâche suivante.", 0)
                    skipTaken(mission.id)
                    return Res.SKIP
                }
                "conflit" -> {
                    Bot.log("Une autre tâche est en cours : je la termine d'abord.", 0)
                    mission.id?.let { ignorees.add(it) }
                    if (!continueIfInProgress(force = true)) closePanel()
                    return Res.SKIP
                }
                "sans-lien" -> {
                    Bot.log("[4/9] Le lien Instagram n'apparaît pas dans pr.social : je n'ouvre pas Instagram.", 2)
                    autoDump()
                    return echec()
                }
            }
        }

        // La perte de place doit être vue AVANT de dépenser l'action.
        val lu = waitPanelOrPlace(6000)
        if (lu is String) {
            Bot.log("Toutes les places sont déjà prises : tâche suivante.", 0)
            skipTaken(mission.id)
            return Res.SKIP
        }
        if (lu is PanelInfo) panel = lu.panel
        if (panel.preuve) box.need = true
        if (panel.placesVides) {
            Bot.log("Toutes les places sont déjà prises : tâche suivante.", 0)
            skipTaken(mission.id)
            return Res.SKIP
        }
        if (panel.limite) {
            applyLimit(panel, panel.type)
            return abandon()
        }
        prisesDeSuite = 0
        Bot.log("Consigne : " + Tasks.decrire(panel), 0)

        val done = HashSet<Pair<String, String>>()

        for (tour in 0 until 6) {
            waitIfPaused()
            val actions = Tasks.construireActions(panel)
            if (actions.isEmpty()) {
                Bot.log("Aucune action exploitable sur cette consigne.", 2)
                return echec()
            }
            val restantes = actions.filter { cleAct(it) !in done }
            if (restantes.isNotEmpty()) {
                for (a in restantes) {
                    waitIfPaused()
                    waitHourlyCap()
                    // Relecture avant chaque geste : consigne, place et limite bougent.
                    val fresh = page()?.panelInfo()?.panel
                    if (fresh != null) {
                        panel = fresh
                        if (panel.preuve) box.need = true
                        if (panel.placesVides) {
                            Bot.log("Plus de place : tâche suivante.", 0)
                            skipTaken(mission.id)
                            return Res.SKIP
                        }
                        if (panel.limite) {
                            applyLimit(panel, panel.type)
                            return abandon()
                        }
                        val demandees = Tasks.construireActions(panel).map { cleAct(it) }
                        if (cleAct(a) !in demandees) {
                            Bot.log("Consigne modifiée : '${a.action}' n'est plus demandée, sautée.", 0)
                            done.add(cleAct(a))
                            continue
                        }
                    }
                    status("Instagram : ${Tasks.TYPE_LABELS[a.action] ?: a.action}")
                    val res = igDo(a, panel)
                    when (res) {
                        "login" -> {
                            returnBrowser()
                            return Res.LOGIN
                        }
                        "bloque" -> {
                            returnBrowser()
                            return Res.BLOCKED
                        }
                    }
                    var resultat = res
                    if (resultat == "deja") {
                        if (enCours) resultat = "ok"
                        else {
                            // Déjà fait avant « Commencer » : on laisse PR.SOCIAL trancher avec Vérifier, sans annuler.
                            Bot.log("Action déjà présente : je touche Vérifier sans annuler la tâche.", 0)
                            resultat = "ok"
                        }
                    }
                    if (resultat.startsWith("annuler:")) {
                        Bot.log("[Lecture] ${resultat.removePrefix("annuler:")} : annulation justifiée de la tâche.", 2)
                        returnBrowser()
                        waitSnap(4000, 100) { Page(it).panelInfo() != null || Page(it).find(RX_SUIVANTE) != null }
                        annulerTache(resultat.removePrefix("annuler:"))
                        mission.id?.let { ignorees.add(it) }
                        return Res.SKIP
                    }
                    if (resultat != "ok") {
                        returnBrowser()
                        return echec()
                    }
                    if (box.need) {
                        nap(350L)
                        val pr = svc.captureProof()
                        if (pr != null) {
                            box.proof = pr
                            box.attached = false
                            Bot.log("Capture de preuve prise (${pr.name}).", 1)
                        } else {
                            Bot.log("Capture de preuve impossible : désactive puis réactive le service d'accessibilité (nouvelle autorisation de capture).", 2)
                        }
                    }
                    Bot.log("[6/9] Action faite dans Instagram : ${Tasks.TYPE_LABELS[a.action] ?: a.action}.", 1)
                    done.add(cleAct(a))
                    journal.add("${a.action} ${if (a.href.startsWith("tap:")) "(lien affiché)" else a.href.substringAfter("instagram.com")}")
                    noteAction()
                }
                Bot.log("[7/9] Retour dans Chrome.", 0)
                returnBrowser()
                // On attend que pr.social soit réellement prêt (fiche affichée), au lieu d'une pause fixe.
                waitSnap(4000, 100) { Page(it).panelInfo() != null || Page(it).find(RX_SUIVANTE) != null }
                delay(cfg.verifyDelay * 100L)
                val p2 = page()?.panelInfo()?.panel
                if (p2 != null) {
                    panel = p2
                    if (panel.placesVides) {
                        Bot.log("La place a été prise entre-temps : tâche suivante.", 0)
                        skipTaken(mission.id)
                        return Res.SKIP
                    }
                    if (panel.limite) applyLimit(panel, panel.type)
                }
                val reste = Tasks.construireActions(panel).filter { cleAct(it) !in done }
                if (reste.isNotEmpty()) continue
            }

            // Rien à faire de plus : soit une étape suivante, soit la vérification.
            val pi = page()?.panelInfo()
            if (pi != null && pi.panel.continuer && !pi.panel.verifier) {
                clickBtn(RX_CONTINUER, "Continuer (étape)")
                waitSnap(4000) { Page(it).panelInfo() != null }
                page()?.panelInfo()?.panel?.let { panel = it }
                continue
            }

            if (box.need && box.proof == null) {
                Bot.log("Preuve demandée mais aucune capture disponible : tâche abandonnée.", 2)
                stat { it.copy(review = it.review + 1) }
                return echec()
            }
            status("Vérification")
            Bot.setLed(Led.ACT, 1500)
            var compte = false
            surValidation = {
                if (!compte) {
                    compte = true
                    compterValidee(actions, panel)
                }
            }
            val verdict = try { verify(box) } finally { surValidation = null }
            when (verdict) {
                "prise" -> return Res.SKIP
                "incertain" -> {
                    stat { it.copy(review = it.review + 1) }
                    for (a in actions) if (!a.href.startsWith("tap:")) Mem.memoriser(mk(a.href))
                    return Res.REVIEW
                }
                "ok" -> {
                    if (!compte) { compte = true; compterValidee(actions, panel) }
                    Bot.setLed(Led.OK, 1500)
                    return Res.OK
                }
                "suite" -> {
                    enCours = true
                    page()?.panelInfo()?.panel?.let { panel = it }
                    continue
                }
                else -> break
            }
        }
        return echec()
    }

    // ----------------------------------------------------------------- preuve : joindre la capture

    /** Touche le champ fichier du panneau pr.social puis choisit la capture dans le sélecteur Android. */
    private suspend fun attachProof(proof: Proof): Boolean {
        val b = browserPkg ?: return false
        val nameN = Txt.norm(proof.name)
        var node: N? = null
        for (essai in 0 until 4) {
            val pg = page() ?: return false
            if (Txt.norm(pg.s.allText()).contains(nameN)) return true
            val scope = pg.panelInfo()?.root
            var best: N? = null
            var bestLen = Int.MAX_VALUE
            for (n in pg.s.nodes) {
                if (!pg.isWeb(n) || !n.enabled) continue
                if (scope != null && !pg.s.isInside(n.idx, scope)) continue
                val st = pg.s.subNorm(n.idx)
                if (st.isEmpty() || st.length > 70 || !RX_FILE_BTN.containsMatchIn(st)) continue
                if (!(n.buttonLike || n.cls.contains("edittext") || n.cls.contains("view"))) continue
                if (st.length < bestLen) {
                    best = n
                    bestLen = st.length
                }
            }
            if (best != null) {
                node = best
                break
            }
            // Champ hors écran : on fait défiler un peu le panneau.
            svc.swipe(svc.screenW / 2, (svc.screenH * 0.72).toInt(), svc.screenW / 2, (svc.screenH * 0.42).toInt(), 300)
            nap(500L)
        }
        if (node == null) {
            Bot.log("Champ de capture introuvable dans le panneau.", 2)
            page()?.let { Bot.log("  boutons vus : ${it.sample()}", 2) }
            autoDump()
            return false
        }
        Bot.log("Je touche le champ fichier : '${node.label.take(30)}'", 0)
        click(node)
        val ok = pickFile(proof, b)
        if (!ok) {
            repeat(2) {
                val s = svc.snap()
                if (s != null && s.pkg != b) {
                    svc.back()
                    nap(500L)
                }
            }
            ensureBrowser()
        }
        nap(400L)
        return ok
    }

    private suspend fun pickFile(proof: Proof, b: String): Boolean {
        val nameN = Txt.norm(proof.name)
        val t0 = now()
        val end = t0 + 35000
        var sawPicker = false
        var taps = 0
        var lastTap = 0L
        var guide = 0
        var vide = 0L
        val sourcesVues = HashSet<String>()
        while (now() < end) {
            waitIfPaused()
            nap(600L)
            val s = svc.snap() ?: continue
            val pgx = Page(s)
            val inPage = s.pkg == b && (pgx.panelInfo() != null || pgx.find(RX_VERIFIER) != null ||
                pgx.find(RX_COMMENCER) != null || pgx.find(RX_SUIVANTE) != null || pgx.find(RX_CONTINUER) != null)
            if (inPage) {
                if (sawPicker || Txt.norm(s.allText()).contains(nameN)) return true
                if (now() - t0 > 6000) {
                    Bot.log("Le sélecteur de fichiers ne s'est pas ouvert.", 2)
                    return false
                }
                continue
            }
            sawPicker = true
            val ns = s.nodes
            fun tapNode(n: N) {
                taps++
                lastTap = now()
            }

            // 1) fenêtre « Une seule fois / Toujours »
            val once = ns.firstOrNull { it.buttonLike && RX_ONCE.containsMatchIn(it.label) }
            if (once != null) {
                svc.click(once)
                continue
            }
            // 2) après une sélection : bouton de confirmation
            if (taps > 0) {
                val conf = ns.firstOrNull { it.buttonLike && it.enabled && RX_PICK_CONFIRM.containsMatchIn(it.label) }
                if (conf != null) {
                    Bot.log("Sélecteur : '${conf.label}'.", 0)
                    svc.click(conf)
                    nap(900L)
                    continue
                }
                if (now() - lastTap < 4500) continue
                if (taps >= 3) break
            }
            // 3) le fichier lui-même (par son nom)
            val byName = ns.firstOrNull { Txt.norm(if (it.text.isNotEmpty()) it.text else it.desc).contains(nameN) }
                ?: ns.firstOrNull { (it.text + " " + it.desc).lowercase().contains("preuve_") && it.w > 40 }
            if (byName != null) {
                Bot.log("Sélecteur : fichier choisi par son nom.", 0)
                svc.click(byName)
                tapNode(byName)
                continue
            }
            // 4) première vignette (la plus récente)
            val minSide = (svc.screenW * 0.12).toInt()
            val maxSide = (svc.screenW * 0.65).toInt()
            val thumbs = ns.filter { n ->
                n.enabled && n.w in minSide..maxSide && n.h in minSide..maxSide &&
                    n.cy > svc.screenH * 0.14 && n.cy < svc.screenH * 0.97 &&
                    (n.clickable || n.cls.contains("imageview")) &&
                    n.w.toDouble() / n.h in 0.6..1.7 && !RX_NOT_THUMB.containsMatchIn(n.label)
            }.sortedWith(compareBy({ it.cy / 40 }, { it.cx }))
            val rowsF = ns.filter { n ->
                n.clickable && n.enabled && n.w > svc.screenW * 0.6 && n.h in 80..360 && n.cy > svc.screenH * 0.14 &&
                    rx("\\.(jpe?g|png)").containsMatchIn(s.subNorm(n.idx))
            }.sortedBy { it.cy }
            val pick = thumbs.firstOrNull() ?: rowsF.firstOrNull()
            if (pick != null) {
                Bot.log("Sélecteur : j'appuie sur la première image.", 0)
                svc.click(pick)
                tapNode(pick)
                continue
            }
            // 5) liste d'applications ou de dossiers
            if (guide < 4) {
                val cible = ns.firstOrNull { n ->
                    n.cy > svc.screenH * 0.1 && (RX_PICK_APP.containsMatchIn(n.label) || RX_PICK_SOURCE.containsMatchIn(n.label)) &&
                        n.label !in sourcesVues
                }
                if (cible != null) {
                    sourcesVues.add(cible.label)
                    guide++
                    Bot.log("Sélecteur : j'ouvre '${cible.label}'.", 0)
                    svc.click(cible)
                    nap(900L)
                    continue
                }
            }
            if (vide == 0L) vide = now()
            if (now() - vide > 9000) {
                Bot.log("Sélecteur de fichiers non compris (${s.pkg}).", 2)
                Bot.log("  éléments : " + det.buttonsSummary(ns, 12), 2)
                autoDump()
                return false
            }
        }
        return false
    }

    /**
     * PR.social peut afficher une nouvelle fiche avec l'avertissement
     * « Vous avez une autre tâche en cours ». Ce n'est pas une tâche à démarrer :
     * on ferme cette fiche (X), puis on reprend la bannière « Tâche en cours ».
     */
    private suspend fun continueIfInProgress(force: Boolean = false): Boolean {
        var pg = page() ?: return false
        val text = Txt.norm(pg.s.allText())
        val rxConflit = rx("vous avez une autre t[âa]che en cours|terminez la t[âa]che|another task in progress|finish the task|d[ée]j[àa] pris cette t[âa]che")
        val conflict = force || rxConflit.containsMatchIn(text)
        val inProgress = RX_EN_COURS_MSG.containsMatchIn(text)
        if (!conflict && !inProgress) return false

        // Le panneau de la nouvelle tâche masque la bannière : on ferme sa fiche avec le petit X
        // (au-dessus de « places restantes »), jamais avec « Tâche suivante ».
        // Cas de ta capture : la fiche affiche « Vous avez une autre tâche en cours » avec un bouton orange
        // « Ouvrir l'autre tâche » : c'est le chemin direct pour reprendre la tâche en cours.
        val autre = pg.find(rx("^\\s*ouvrir l.autre t[âa]che\\s*$"), 40) ?: pg.find(rx("open the other task"), 40)
        if (autre != null) {
            Bot.log("Une autre tâche est en cours : je touche « Ouvrir l'autre tâche ».", 0)
            if (click(autre)) {
                waitSnap(6000, 150) { sn ->
                    val q = Page(sn)
                    q.find(RX_VERIFIER) != null || (q.panelInfo() != null && q.find(RX_COMMENCER) == null && !rxConflit.containsMatchIn(Txt.norm(sn.allText())))
                }
                return true
            }
        }
        if (conflict && pg.panelInfo() != null) {
            val rxX = rx("^\\s*[x×✕✖]\\s*$")
            val rxFermer = rx("^\\s*(fermer|close|dismiss|annuler la s[ée]lection)\\s*$")
            val close = pg.s.nodes.firstOrNull {
                pg.isWeb(it) && it.w > 0 && it.h > 0 && it.cy > svc.screenH * 0.12 &&
                    (rxX.containsMatchIn(it.text) || rxFermer.containsMatchIn(it.desc) || rxFermer.containsMatchIn(it.text) || rxX.containsMatchIn(it.desc))
            }
            Bot.log("Une autre tâche est déjà en cours : je ferme la nouvelle fiche (X).", 0)
            if (close != null) {
                click(close)
            } else {
                Bot.log("Croix de fermeture introuvable à l'écran : je ne touche à rien de deviné.", 2)
            }
            nap(600L)
            pg = page() ?: return false
            if (rxConflit.containsMatchIn(Txt.norm(pg.s.allText())) && pg.find(RX_CONTINUER, 30) == null) {
                // Fiche toujours ouverte : on actualise la page (même onglet) pour retrouver la bannière.
                reloadSameTab()
                nap(2500L)
                waitSnap(8000, 250) { Page(it).webCount() >= 4 }
                pg = page() ?: return false
            }
        }

        var banner = pg.find(RX_CONTINUER, 30) ?: pg.find(RX_CONTINUER_LARGE, 30)
        if (banner == null && !conflict) return false
        if (banner == null) {
            // Après la fermeture : on actualise (même onglet) puis on cherche Continuer jusqu'à ce qu'il apparaisse.
            reloadSameTab()
            nap(1500L)
            val fin = now() + 14_000
            var montee = false
            while (now() < fin && banner == null) {
                waitIfPaused()
                val p2 = page()
                if (p2 != null) {
                    pg = p2
                    banner = p2.find(RX_CONTINUER, 30) ?: p2.find(RX_CONTINUER_LARGE, 30)
                    if (banner == null && !montee && p2.webCount() >= 4) {
                        // La bannière est en haut de la liste : on remonte une fois.
                        montee = true
                        scrollList(up = true)
                        continue
                    }
                }
                if (banner == null) nap(350L)
            }
            if (banner == null) {
                // Dernier recours : lecture de l'écran par capture (le bouton peut ne pas être dans l'arbre d'accessibilité).
                if (ocrTap(RX_CONTINUER, "Continuer")) {
                    waitSnap(5000, 150) { Page(it).panelInfo() != null || Page(it).find(RX_VERIFIER) != null }
                    return true
                }
                Bot.log("Bouton Continuer introuvable. Boutons vus : ${pg.sample(30)}", 2)
                autoDump()
                return false
            }
        }
        val card = pg.bannerCard(banner)
        if (card.isNotEmpty() && !rx("t[âa]che en cours|continue|reprendre").containsMatchIn(card)) {
            return false
        }
        Bot.log("Tâche déjà en cours : je touche Continuer dans la bannière.", 0)
        if (!click(banner)) return false
        waitSnap(5000, 150) { Page(it).panelInfo() != null || Page(it).find(RX_VERIFIER) != null }
        return true
    }

    private suspend fun takenScreenNow(): Boolean = page()?.let { takenScreen(it) } == true

    /** Écran « Toutes les places sont prises » avec le bouton Tâche suivante. */
    private fun takenScreen(pg: Page): Boolean =
        pg.find(RX_SUIVANTE) != null && Tasks.placesVides(Txt.norm(pg.s.allText()), strict = true)

    /** Clique « Tâche suivante » ; "prise" si c'était l'écran « places prises », sinon "ok" (tâche validée). */
    private suspend fun clickNext(): String {
        val pg = page()
        val taken = pg != null && takenScreen(pg)
        clickSuivante()
        Bot.log(if (taken) "Toutes les places sont prises : [9/9] Tâche suivante." else "[9/9] Tâche suivante touchée.", 0)
        return if (taken) "prise" else "ok"
    }

    private var prisesDeSuite = 0
    private var dernierRefresh = 0L
    private var nbRefresh = 0
    private val vusIndispo = HashSet<String>()
    private val indispoIds = HashSet<String>()
    private var lastSig: String? = null

    /**
     * Tâche indisponible (places prises, plus de texte de commentaire…). On passe à la suivante SANS actualiser
     * et SANS l'oublier : ces tâches (bug fréquent de pr.social) reviendront quand le bug sera corrigé.
     * Quand la même fiche indisponible revient dans la même passe, la liste est épuisée : on ferme la fiche (x),
     * puis on actualise la liste (au plus toutes les N×10 s) et on rend leur chance aux tâches mises de côté.
     */
    private suspend fun compterPrise() {
        prisesDeSuite++
        val sig = page()?.panelInfo()?.panel?.texte?.let { Txt.norm(it).take(200) } ?: lastSig ?: return
        lastSig = sig
        if (vusIndispo.add(sig)) {
            if (vusIndispo.size > 60) vusIndispo.clear()
            return
        }
        // Deuxième vue de la même fiche indisponible : il ne reste que des tâches bloquées.
        val gap = cfg.takenRefresh.coerceAtLeast(2) * 10_000L
        if (now() - dernierRefresh < gap) {
            nap(2500L)
            return
        }
        dernierRefresh = now()
        nbRefresh++
        vusIndispo.clear()
        prisesDeSuite = 0
        Bot.log("Il ne reste que des tâches indisponibles : je ferme la fiche (x) et j'actualise la liste (#$nbRefresh).", 1)
        repeat(2) { if (page()?.panelInfo() != null) closePanel() }
        ignorees.removeAll(indispoIds)
        indispoIds.clear()
        if (ensureBrowser()) {
            if (nbRefresh % 3 == 0) reloadSameTab() else refreshPage()
            nap(2200L)
            waitSnap((cfg.pageLoadWait + 30) * 100L, 250) { Page(it).webCount() >= 4 }
        }
    }

    private suspend fun skipTaken(id: String?) {
        id?.let { ignorees.add(it); indispoIds.add(it) }
        compterPrise()
        // Bug de pr.social : « Tâche suivante » rouvre souvent la même fiche. On ferme (x) pour que le bot choisisse une AUTRE tâche
        // dans la liste ; sans croix lisible, on touche « Tâche suivante ».
        if (!closePanel()) clickSuivante()
    }

    @Suppress("UNUSED_PARAMETER")
    private suspend fun cancelTask() {
        // Volontairement désactivé : le bot ne touche JAMAIS « Annuler la tâche ».
        if (true) return
        val pg = page() ?: return
        if (pg.find(rx("oui,?\\s*annuler")) == null) {
            val b = pg.find(rx("^\\s*annuler (la|cette) t[âa]che\\s*$"), 40) ?: return
            click(b)
            nap(500L)
        }
        if (clickBtn(rx("oui,?\\s*annuler"), "Oui, annuler", 2000)) {
            nap(500L)
            Bot.log("Tâche annulée.", 0)
        }
    }

    private suspend fun clickCommencer(): Boolean {
        // Le bouton est parfois grisé quelques secondes : on attend qu'il s'active.
        val end = now() + 12000
        while (now() < end) {
            val pg = page()
            val n = pg?.find(RX_COMMENCER, 40, enabledOnly = true)
            if (n != null && n.enabled) break
            nap(120L)
        }
        delay((cfg.startDelay * 100 * cfg.speed.coerceAtLeast(0.4)).toLong())
        if (!clickBtn(RX_COMMENCER, "Commencer", 6000)) return false
        Bot.log("[3/9] Bouton Commencer touché.", 0)
        // Si le bouton est toujours actif après 2,5 s, l'appui n'a pas pris : on réessaie une fois.
        val gone = waitSnap(2500, 150) { Page(it).find(RX_COMMENCER, 40, enabledOnly = true) == null }
        if (gone == null) {
            Bot.log("Commencer toujours visible : nouvel appui.", 0)
            clickBtn(RX_COMMENCER, "Commencer", 2000)
            nap(800L)
        }
        return true
    }

    /** "prise" (String) dès qu'une place est perdue, sinon le panneau lu, sinon null. */
    private suspend fun waitPanelOrPlace(timeoutMs: Long): Any? {
        val end = now() + timeoutMs
        while (now() < end) {
            val s = svc.snap()
            if (s != null && s.pkg != ig && s.pkg != own) {
                val pg = Page(s)
                val pi = pg.panelInfo()
                val texte = if (pi != null) s.sub(pi.root) else s.allText()
                if (Tasks.placesVides(texte, strict = pi == null)) return "prise"
                if (pi != null) return pi
            }
            nap(100L)
        }
        return null
    }

    /**
     * Attend, après « Commencer », que pr.social affiche le lien Instagram.
     * Rend "prise" (places prises), "conflit" (autre tâche en cours), "lien" (lien affiché) ou "sans-lien" (délai dépassé).
     */
    private suspend fun waitAfterStart(timeoutMs: Long): String {
        val end = now() + timeoutMs
        val rxConflit = rx("vous avez une autre t[âa]che en cours|terminez la t[âa]che|another task in progress|finish the task")
        var lienVu = 0L
        while (now() < end) {
            waitIfPaused()
            val s = svc.snap()
            if (s != null && s.pkg != ig && s.pkg != own) {
                val pg = Page(s)
                if (takenScreen(pg)) {
                    // On relit l'écran une 2e fois : jamais « prise » sur un état passager (il reste des places).
                    nap(350L)
                    if (page()?.let { takenScreen(it) } == true) return "prise"
                }
                val txt = Txt.norm(s.allText())
                if (rxConflit.containsMatchIn(txt) || Tasks.dejaPrise(txt)) return "conflit"
                val pi = pg.panelInfo()
                if (pi == null && Tasks.placesVides(txt, strict = true)) {
                    nap(300L)
                    if (svc.snap()?.let { Tasks.placesVides(it.allText(), strict = true) } == true) return "prise"
                }
                if (pi != null) {
                    if (Tasks.placesVides(s.sub(pi.root), strict = false)) return "prise"
                    val l = pi.panel.liens
                    // Un lien réellement lisible est pris tout de suite ; le « curseur » attend un peu plus longtemps.
                    if (l.any { !it.href.startsWith("tap:#") }) return "lien"
                    if (l.isNotEmpty()) {
                        if (lienVu == 0L) lienVu = now()
                        if (now() - lienVu > 2500) return "lien"
                    }
                }
            }
            nap(150L)
        }
        return "sans-lien"
    }

    // ----------------------------------------------------------------- reprise / vérification

    private suspend fun resumePending(): Res? {
        for (essai in 0 until 4) {
            val pg = page() ?: return null
            if (pg.find(RX_SUIVANTE) != null) {
                // « Tâche suivante » restant à l'écran : on l'enchaîne, SANS compter de validation
                // (seule la confirmation lue après Vérifier compte).
                val r = clickNext()
                return if (r == "prise") Res.SKIP else Res.REVIEW
            }
            // Fiche déjà démarrée (Vérifier visible) : on ne vérifie PAS tout de suite,
            // le déroulé normal rouvre le lien, fait l'action dans Instagram puis touche Vérifier.
            if (pg.find(RX_VERIFIER) != null && pg.panelInfo() != null) return null
            if (continueIfInProgress()) {
                waitSnap(3000) { Page(it).panelInfo() != null || Page(it).find(RX_VERIFIER) != null }
                continue
            }
            val banner = pg.find(RX_CONTINUER)
            if (banner != null && pg.panelInfo() == null) {
                if (now() < bannerIgnoreUntil) return null
                val card = pg.bannerCard(banner)
                if (card.isNotEmpty() && Tasks.typeActif(card, cfg.types) == null) {
                    Bot.log("Bannière 'Tâche en cours' ignorée (type non supporté).", 0)
                    bannerIgnoreUntil = now() + 180_000
                    return null
                }
                click(banner)
                Bot.log("Tâche en cours reprise.", 0)
                waitSnap(3000) { Page(it).panelInfo() != null || Page(it).find(RX_VERIFIER) != null }
                continue
            }
            val pi = pg.panelInfo()
            if (pi != null && pg.find(RX_CONTINUER) != null) {
                clickBtn(RX_CONTINUER, "Continuer (étape)")
                waitSnap(3000) { Page(it).find(RX_VERIFIER) != null }
                continue
            }
            return null
        }
        return null
    }

    private fun stateOf(pg: Page): String? {
        if (pg.find(RX_SUIVANTE) != null) return "suivante"
        if (pg.find(RX_VERIFIER) != null) return "verifier"
        val pi = pg.panelInfo()
        if (pi != null && (pg.find(RX_COMMENCER) != null || pg.find(RX_CONTINUER) != null)) return "etape"
        if (pg.find(RX_CONTINUER) != null) return "banniere"
        return null
    }

    /** Compte la tâche (et le gain) dès que PR.SOCIAL accepte « Vérifier », avant « Tâche suivante ». */
    private var surValidation: (() -> Unit)? = null

    private suspend fun verify(box: ProofBox? = null): String {
        var clics = 0
        var tropVite = 0
        var inconnus = 0
        for (essai in 1..30) {
            val end = now() + if (essai == 1) 4500 else 2500
            var etat: String? = null
            while (now() < end && etat == null) {
                etat = page()?.let { stateOf(it) }
                if (etat == null) nap(150L)
            }
            when (etat) {
                "suivante" -> {
                    if (!takenScreenNow()) surValidation?.invoke()
                    return clickNext()
                }
                "verifier" -> {
                    if (clics >= 3) {
                        Bot.log("Vérification refusée 3 fois par pr.social.", 2)
                        return "echec"
                    }
                    if (box != null && box.need && !box.attached) {
                        box.attached = true
                        val pr = box.proof
                        if (pr == null) Bot.log("Preuve demandée mais aucune capture disponible.", 2)
                        else if (attachProof(pr)) Bot.log("Capture d'écran jointe à la tâche.", 1)
                        else Bot.log("Impossible de joindre la capture : je tente quand même Vérifier.", 2)
                    }
                    // « Un peu trop vite » déjà affiché : on laisse passer quelques secondes avant de revérifier.
                    if (page()?.let { RX_TROP_VITE.containsMatchIn(Txt.norm(it.s.allText())) } == true) {
                        pauseTropVite(++tropVite)
                    }
                    clics++
                    Bot.log("[8/9] Je touche ${if (tropVite > 0) "Revérifier" else "Vérifier"}.", 0)
                    if (!clickBtn(RX_VERIFIER, "Vérifier")) continue
                    val fin = now() + 6000
                    var apres: String? = null
                    var vite = false
                    while (now() < fin) {
                        val pg = page()
                        apres = pg?.let { stateOf(it) }
                        if (pg != null && RX_TROP_VITE.containsMatchIn(Txt.norm(pg.s.allText())) && pg.find(RX_VERIFIER) != null &&
                            !RX_ENVOYEE.containsMatchIn(Txt.norm(pg.s.allText()))) {
                            vite = true
                            break
                        }
                        if (pg != null && RX_ENVOYEE.containsMatchIn(Txt.norm(pg.s.allText()))) {
                            Bot.log("PR.SOCIAL confirme : « envoyée pour vérification ».", 1)
                            surValidation?.invoke()
                            return "ok"
                        }
                        if (apres == "suivante" || apres == "etape") break
                        if (pg != null && pg.panelInfo() == null && pg.find(RX_VERIFIER) == null) break
                        nap(200L)
                    }
                    if (vite) {
                        // Pas une vraie erreur : PR.SOCIAL demande d'attendre quelques secondes, puis de toucher « Revérifier ».
                        if (tropVite >= cfg.reverifyMax) {
                            Bot.log("PR.SOCIAL répond « trop vite » même après plusieurs attentes : j'arrête cette tâche.", 2)
                            return "echec"
                        }
                        clics--
                        pauseTropVite(++tropVite)
                        continue
                    }
                    if (apres == "suivante") {
                        surValidation?.invoke()
                        return clickNext()
                    }
                    if (apres == "etape") return "suite"
                    val pg = page()
                    if (pg != null && pg.panelInfo() == null && pg.find(RX_VERIFIER) == null) {
                        // Le message de confirmation peut arriver une ou deux secondes après la fermeture de la fiche.
                        val conf = waitSnap(3500, 150) { Page(it).find(RX_SUIVANTE) != null || RX_ENVOYEE.containsMatchIn(Txt.norm(it.allText())) }
                        if (conf != null) {
                            Bot.log("PR.SOCIAL confirme la tâche.", 1)
                            surValidation?.invoke()
                            if (Page(conf).find(RX_SUIVANTE) != null) clickSuivante()
                            return "ok"
                        }
                        Bot.log("Panneau fermé après Vérifier, sans confirmation de PR.SOCIAL : à vérifier (non comptée).", 2)
                        return "incertain"
                    }
                    Bot.log("Vérification pas encore acceptée ($clics/3), nouvel essai…", 0)
                    nap(600L)
                    continue
                }
                "etape" -> return "suite"
                "banniere" -> {
                    page()?.find(RX_CONTINUER)?.let {
                        click(it)
                        waitSnap(2500) { s -> Page(s).panelInfo() != null || Page(s).find(RX_VERIFIER) != null }
                    }
                    continue
                }
            }
            if (++inconnus > 6) break
            refreshPage()
            nap(600L)
        }
        return "echec"
    }

    /** « Un peu trop vite » : on retouche « Revérifier » tout de suite (juste le temps que le bouton se réactive). */
    private suspend fun pauseTropVite(fois: Int) {
        Bot.log("PR.SOCIAL : « un peu trop vite » → je touche Revérifier immédiatement (essai $fois).", 0)
        status("Revérifier (essai $fois)")
        nap(cfg.reverifyDelay * 100L)
        waitIfPaused()
    }

    // ----------------------------------------------------------------- Mission : choisir une ligne

    private suspend fun openMission(): Mission? {
        var pg = page() ?: return null
        if (pg.find(RX_SUIVANTE) != null) {
            clickSuivante()
            pg = page() ?: return null
        }
        var pi = pg.panelInfo()
        if (pi != null) {
            if (Tasks.dejaPrise(pg.s.sub(pi.root))) {
                handleDejaPris()
                return null
            } else if (autreReseau(Txt.norm(pg.s.sub(pi.root)))) {
                // Fiche d'un autre réseau (GitHub, LinkedIn, TikTok…) : jamais traitée. Si elle est déjà démarrée, on l'annule.
                Bot.log("Fiche qui n'est pas Instagram : je l'ignore.", 2)
                if (pg.find(RX_COMMENCER) == null && (pg.find(RX_VERIFIER) != null || pg.find(RX_CONTINUER) != null)) {
                    // Tâche déjà démarrée d'un autre réseau : on ne l'annule pas (argent perdu). On met le bot en pause.
                    Bot.log("Une tâche en cours n'est pas Instagram : je ne l'annule pas. Termine-la ou annule-la toi-même, puis reprends.", 2)
                    bannerIgnoreUntil = now() + 180_000
                    if (!Bot.paused.value) Engine.togglePause()
                }
                closePanel()
            } else if (pg.find(RX_COMMENCER) != null || pg.find(RX_VERIFIER) != null || pg.find(RX_CONTINUER) != null) {
                if (pi.panel.type != null) {
                    val enCours = (pg.find(RX_CONTINUER) != null || pg.find(RX_VERIFIER) != null) && pg.find(RX_COMMENCER) == null
                    if (!enCours && pi.panel.type !in cfg.types) {
                        Bot.log("Type « ${pi.panel.type} » décoché dans les réglages : je passe (Tâche suivante).", 0)
                        compterPrise()
                        if (pg.find(RX_SUIVANTE) != null) clickSuivante() else closePanel()
                    } else {
                        Bot.log("Panneau lu : " + Tasks.decrire(pi.panel), 0)
                        return Mission(null, null, enCours, pi.panel)
                    }
                } else {
                    Bot.log("Tâche écartée : " + Tasks.decrire(pi.panel), 0)
                    closePanel()
                }
            } else closePanel()
        }

        var scrolls = 0
        while (true) {
        pg = page() ?: return null
        val rowsRaw = pg.rows()
        if (rowsRaw.isEmpty() && scrolls == 0 && now() - lastDebug > 20_000) {
            lastDebug = now()
            Bot.log("Aucune ligne de tâche lue. Boutons vus sur la page : ${pg.sample()}", 2)
        }
        val rows = rowsRaw.sortedBy { if (rx("\\b(continuer|en cours)\\b").containsMatchIn(it.text)) 0 else 1 }
        for (row in rows) {
            waitIfPaused()
            if (row.id in ignorees) continue
            if (!rowAccessible(row)) continue
            val enCours = rx("\\b(continuer|en cours)\\b").containsMatchIn(row.text)
            val type = Tasks.typeActif(row.text, cfg.types)
            if (type == null) {
                ignorees.add(row.id)
                continue
            }
            if (detectees.add(row.id)) stat { it.copy(detected = it.detected + 1) }
            if (typeBloque(type)) continue
            val pseudo = Regex("@[A-Za-z0-9._]+").find(row.text)?.value
            if (pseudo != null && !enCours && type == "follow" &&
                Mem.dejaFait(mk("https://www.instagram.com/${pseudo.removePrefix("@")}/"))
            ) {
                Bot.log("Déjà fait récemment, sautée : $pseudo", 0)
                ignorees.add(row.id)
                continue
            }
            status("Ouverture d'une mission")
            click(row.node)
            var lu = waitPanelOrPlace(2800)
            if (lu == null && continueIfInProgress()) lu = waitPanelOrPlace(4000)
            if (lu == null) {
                // Le clic "accessibilité" n'a rien ouvert : on touche l'écran à la place.
                Bot.log("Panneau non ouvert : appui tactile sur la ligne.", 0)
                click(row.node)
                lu = waitPanelOrPlace(4500)
            }
            if (lu is String) {
                skipTaken(row.id)
                continue
            }
            val info = lu as? PanelInfo
            if (info == null) {
                Bot.log("Panneau illisible, ligne sautée : ${pseudo ?: row.id.take(30)}", 2)
                page()?.let { pgx ->
                    val tail = (if (pgx.s.nodes.isEmpty()) emptyList() else pgx.s.lines(0)).takeLast(14).joinToString(" | ") { it.take(40) }
                    Bot.log("  ligne = « ${row.text.take(70)} »", 2)
                    Bot.log("  fin de page : $tail", 2)
                }
                autoDump()
                ignorees.add(row.id)
                closePanel()
                continue
            }
            val p = info.panel
            if (Tasks.dejaPrise(info.snap.sub(info.root))) {
                Bot.log("Tâche déjà prise : ${pseudo ?: row.id.take(30)}", 0)
                handleDejaPris()
                return null
            }
            val pgFiche = Page(info.snap)
            if (p.liens.isEmpty() && pgFiche.find(RX_COMMENCER) == null && pgFiche.find(RX_VERIFIER) == null && pgFiche.find(RX_CONTINUER) == null) {
                Bot.log("Fiche sans bouton Commencer ni lien : ignorée, sans ouvrir Instagram.", 2)
                ignorees.add(row.id)
                closePanel()
                continue
            }
            if (p.placesVides) {
                skipTaken(row.id)
                continue
            }
            if (p.limite) {
                applyLimit(p, type)
                ignorees.add(row.id)
                closePanel()
                continue
            }
            if (!Tasks.estValide(p)) {
                Bot.log("Tâche écartée : " + Tasks.decrire(p), 0)
                ignorees.add(row.id)
                closePanel()
                continue
            }
            Bot.log("[2/9] Tâche choisie" + (if (enCours) " (en cours)" else "") + " : " + Tasks.decrire(p), 0)
            return Mission(row.id, pseudo, enCours, p)
        }
        // Plus rien d'exploitable à l'écran : la liste continue plus bas, on fait défiler.
        if (scrolls >= 8 || !scrollList(up = false)) break
        scrolls++
        if (scrolls == 1) Bot.log("Liste défilée pour chercher d'autres tâches…", 0)
        }
        if (scrolls > 0) repeat(scrolls + 1) { scrollList(up = true) }
        Bot.log("Aucune mission exploitable dans la liste (${scrolls} défilement(s)).", 0)
        return null
    }

    /** Fait défiler la page pr.social. Rend vrai si le contenu a bougé (donc pas encore au bout). */
    private suspend fun scrollList(up: Boolean): Boolean {
        val before = page()?.s?.allText()?.hashCode()
        val w = svc.screenW
        val h = svc.screenH
        if (up) svc.swipe(w / 2, (h * 0.35).toInt(), w / 2, (h * 0.82).toInt(), 260)
        else svc.swipe(w / 2, (h * 0.80).toInt(), w / 2, (h * 0.32).toInt(), 300)
        nap(650L)
        val after = page()?.s?.allText()?.hashCode()
        return before != after
    }

    /** Cherche une tâche exploitable à l'écran, puis plus bas dans la liste ; remonte si rien. */
    private suspend fun taskAvailableScrolling(pg: Page): Boolean {
        if (taskAvailable(pg)) return true
        if (pg.panelInfo() != null) return false
        var k = 0
        while (k < 8 && scrollList(up = false)) {
            k++
            val p = page() ?: break
            if (taskAvailable(p)) return true
        }
        repeat(k + 1) { scrollList(up = true) }
        return false
    }

    // ----------------------------------------------------------------- Instagram

    private suspend fun igNodes(): List<N>? {
        val s = svc.snap() ?: return null
        return if (s.pkg == ig) s.nodes else null
    }

    private suspend fun scrollTop(ns: List<N>) {
        val z = det.zone(ns)
        val cx = (z[0] + z[2]) / 2
        val hh = z[3] - z[1]
        svc.swipe(cx, z[1] + (hh * 0.35).toInt(), cx, z[1] + (hh * 0.75).toInt(), 200)
    }

    /**
     * Ouvre Instagram UNIQUEMENT en touchant le lien affiché dans pr.social (celui qui apparaît après « Commencer »).
     * Si ce lien n'est pas affiché, Instagram n'est jamais ouvert.
     */
    private suspend fun igOpen(a: Act): Pair<String?, List<N>?> {
        val pseudo = if (a.action == "follow") a.pseudo?.lowercase() else null

        suspend fun tapLink(): Boolean {
            val pg = page() ?: return false
            val pi = pg.panelInfo()
            val zone = if (pi != null) listOf(pg.s.nodes[pi.root]) + pg.s.descendants(pi.root) else pg.s.nodes
            val web = zone.filter { pg.isWeb(it) && it.w > 20 && it.h > 10 }
            fun estCopie(n: N) = rx("copier|copy").containsMatchIn(n.label)
            val exacts = if (a.href.startsWith("tap:")) emptyList() else web.filter { n ->
                val h = pg.igHref(n)
                h != null && !estCopie(n) && Tasks.analyserLien(h)?.href.equals(a.href, ignoreCase = true)
            }
            val tous = web.filter { n ->
                !estCopie(n) && (pg.igHref(n) != null || pg.s.subNorm(n.idx).let { it.contains("instagram.com") && it.length < 120 })
            }
            // Le nœud qui porte lui-même le texte « instagram.com/… » d'abord, puis le plus petit.
            val node = (exacts.ifEmpty { tous }).minByOrNull {
                val propre = Txt.norm(it.text.ifEmpty { it.desc }).contains("instagram.com")
                (if (propre) 0 else 1) * 2_000_000 + (if (it.clickable) 0 else 1) * 1_000_000 + it.w * it.h
            }
            if (node != null) {
                Bot.log("[4/9] Je touche le lien Instagram entouré dans pr.social.", 0)
                return click(node)
            }
            if (a.href == "tap:#curseur") {
                // Écran non lisible : « curseur » sous le titre « Ouvrez… » où s'affiche le lien entouré.
                val titre = web.firstOrNull { rx("\\bouvr(ez|ir)\\b").containsMatchIn(pg.s.subNorm(it.idx)) && pg.s.subNorm(it.idx).length < 160 }
                if (titre != null) {
                    Bot.log("[4/9] Lien illisible : je touche l'endroit où s'affiche le lien entouré (curseur).", 0)
                    return svc.tap((svc.screenW * 0.30).toInt(), titre.cy + (svc.screenH * 0.05).toInt())
                }
            }
            return false
        }

        // Le lien met parfois un instant à apparaître après « Commencer » : on l'attend, sans jamais ouvrir Instagram autrement.
        var touche = false
        val finLien = now() + cfg.linkWait * 100L
        while (now() < finLien && !touche) {
            waitIfPaused()
            touche = tapLink()
            if (!touche) nap(400L)
        }
        if (!touche) {
            Bot.log("[4/9] Le lien Instagram n'est pas affiché dans pr.social : je n'ouvre pas Instagram.", 2)
            autoDump()
            return "introuvable" to null
        }
        delay((300 * cfg.speed).toLong())

        val end = now() + cfg.igLoadWait * 100L
        var sansIg = 0L
        var relances = 0
        var essaiIg = 0
        while (now() < end) {
            val s = svc.snap()
            if (s == null) {
                nap(150L)
                continue
            }
            if (s.pkg != ig) {
                if (sansIg == 0L) sansIg = now()
                if (now() - sansIg > 3500 && relances < 2) {
                    relances++
                    val barre = if (s.pkg == browserPkg)
                        s.nodes.firstOrNull { it.id.endsWith(":id/url_bar") }?.let { Txt.norm(it.text.ifEmpty { it.desc }) }
                    else null
                    if (barre != null && barre.contains("instagram.com/") && !barre.contains("pr.social")) {
                        Bot.log("Le lien s'est ouvert dans un onglet Chrome et non dans l'appli Instagram : j'abandonne cette tâche.", 2)
                        svc.back()
                        nap(600L)
                        return "echec" to null
                    }
                    Bot.log("Instagram n'est pas encore ouvert : je retouche le lien ($relances/2).", 2)
                    if (s.pkg == browserPkg) tapLink()
                    sansIg = now()
                }
                nap(150L)
                continue
            }
            sansIg = 0L
            essaiIg++
            val ns = s.nodes
            val d = det
            if (d.blocked(ns)) return "bloque" to null
            if (d.loginScreen(ns)) return "login" to null
            val pop = d.popup(ns)
            if (pop != null) {
                Bot.log("Fenêtre parasite fermée : '${pop.label}'", 0)
                click(pop)
                nap(300L)
                continue
            }
            if (pseudo != null) {
                val textes = d.textOf(ns)
                if (!textes.contains(pseudo) && essaiIg < 10) {
                    nap(180L)
                    continue
                }
            }
            Bot.log("[5/9] Instagram est ouvert sur la cible.", 0)
            delay((cfg.igSettle * 100 * cfg.speed).toLong())
            return null to (igNodes() ?: ns)
        }
        return "echec" to null
    }

    private val lienKO = HashMap<String, Int>()

    /**
     * Annulation encadrée : uniquement pour compte indisponible / lien KO / bouton Suivre absent.
     * Lit l'écran à chaque étape : « Annuler la tâche » puis « Oui, annuler ». Jamais « Signaler ».
     */
    private suspend fun annulerTache(raison: String): Boolean {
        if (!ensureBrowser()) return false
        autoriseAnnuler = true
        try {
            val rxA = rx("^\\s*(annuler (la |cette )?t[âa]che|cancel (the |this )?task)\\s*$")
            val rxO = rx("^\\s*(oui,?\\s*annuler|yes,?\\s*cancel)\\s*$")
            if (page()?.find(rxA, 30) == null) {
                Bot.log("Annulation ($raison) : bouton « Annuler la tâche » non visible, je ne touche à rien.", 2)
                return false
            }
            if (!clickBtn(rxA, "Annuler la tâche", 3000, 30)) return false
            if (waitSnap(4000, 150) { Page(it).find(rxO, 30) != null } == null) {
                Bot.log("Annulation : pas de fenêtre de confirmation, j'arrête là.", 2)
                return false
            }
            if (!clickBtn(rxO, "Oui, annuler", 3000, 30)) return false
            Bot.log("Tâche annulée ($raison).", 1)
            nap(1500L)
            return true
        } finally {
            autoriseAnnuler = false
        }
    }

    private suspend fun igDo(a: Act, panel: Panel): String {
        Bot.igPhase = true
        try {
            return igDoInner(a, panel)
        } finally {
            Bot.igPhase = false
        }
    }

    private suspend fun igDoInner(a: Act, panel: Panel): String {
        val (err, ns0) = igOpen(a)
        if (err == "echec") {
            val k = (lienKO[a.href] ?: 0) + 1
            lienKO[a.href] = k
            if (k >= 2) { lienKO.remove(a.href); return "annuler:le lien ne fonctionne pas (Instagram ne s'ouvre pas, 2 essais)" }
        } else if (err == null) lienKO.remove(a.href)
        if (err != null) return err
        var ns = ns0 ?: return "echec"
        val res = when (a.action) {
            "follow" -> actFollow(ns)
            "like" -> actLike(a, ns)
            "comment" -> actComment(panel.commentaire, ns)
            "save" -> actSave(ns)
            "vue", "story" -> actView(a.duree, ns)
            "repost" -> actRepost(ns)
            else -> "echec"
        }
        return res
    }

    private fun ecranPayant(ns: List<N>): Boolean =
        RX_PAYANT.containsMatchIn(Txt.norm(ns.joinToString(" ") { it.label }))

    private suspend fun actFollow(ns0: List<N>): String {
        var ns = ns0
        var clics = 0
        var tClic = 0L
        var scrollFait = false
        val ecarts = ArrayList<Pair<Int, Int>>()
        val start = now()
        val end = now() + cfg.actionMax * 100L
        while (now() < end) {
            val (etat, node0) = det.follow(ns)
            var node: N? = node0
            val n0 = node0
            if (etat == "suivre" && n0 != null && ecarts.any { Math.abs(it.first - n0.cx) < 70 && Math.abs(it.second - n0.cy) < 70 }) {
                // Ce bouton ouvre l'abonnement payant : on cherche un vrai bouton Suivre ailleurs, sinon on abandonne.
                val autre = ns.firstOrNull { x ->
                    x.buttonLike && x.label in Tasks.TEXTES_SUIVRE && ecarts.none { Math.abs(it.first - x.cx) < 70 && Math.abs(it.second - x.cy) < 70 }
                }
                if (autre == null) {
                    Bot.log("Seul un bouton d'abonnement payant est visible : je n'y touche pas, tâche abandonnée.", 2)
                    return "echec"
                }
                node = autre
            }
            var e = etat
            if (e == null && clics > 0 && det.messageButton(ns)) e = "suivi"
            if (e == "suivi") return if (clics > 0) "ok" else "deja"
            val cible = node
            if (e == "suivre" && cible != null && clics < 3) {
                if (clics > 0 && now() - tClic < 600) {
                    nap(150L)
                    ns = igNodes() ?: ns
                    continue
                }
                clics++
                Bot.log("Appui sur 'Suivre' ($clics/3)…", 0)
                click(cible)
                tClic = now()
                nap(500L)
                ns = igNodes() ?: ns
                if (ecranPayant(ns)) {
                    Bot.log("Page d'abonnement payant / erreur Google Play : j'esquive (OK puis retour).", 2)
                    ecarts.add(cible.cx to cible.cy)
                    for (k in 0 until 4) {
                        ns.firstOrNull { it.buttonLike && it.label == "ok" }?.let { click(it) }
                        nap(300L)
                        svc.back()
                        nap(600L)
                        ns = igNodes() ?: ns
                        if (!ecranPayant(ns)) break
                    }
                    clics--
                }
                continue
            }
            val ecoule = now() - (if (tClic > 0) tClic else start)
            if (e == null && clics == 0 && ecoule >= 1200) {
                val txtIg = Txt.norm(ns.joinToString(" ") { it.label })
                if (RX_COMPTE_INDISPO.containsMatchIn(txtIg)) {
                    nap(500L)
                    ns = igNodes() ?: ns
                    val t2 = Txt.norm(ns.joinToString(" ") { it.label })
                    if (RX_COMPTE_INDISPO.containsMatchIn(t2) && det.follow(ns).first == null) return "annuler:compte indisponible"
                }
            }
            if (e == null && clics == 0) {
                if (!scrollFait && ecoule >= 1800) {
                    scrollFait = true
                    Bot.log("Bouton Suivre introuvable : retour en haut du profil…", 0)
                    scrollTop(ns)
                    nap(350L)
                    ns = igNodes() ?: ns
                    continue
                }
                if (scrollFait && ecoule >= 3600) {
                    Bot.log("Bouton Suivre introuvable. Boutons vus : ${det.buttonsSummary(ns, 8)}", 2)
                    val seulAbonner = ns.any { it.buttonLike && RX_SEUL_ABONNER.containsMatchIn(it.label) }
                    return if (seulAbonner) "annuler:seul « S'abonner » (abonnement payant), pas de Suivre" else "annuler:bouton Suivre absent"
                }
            }
            nap(200L)
            ns = igNodes() ?: return "echec"
        }
        val (etat, _) = det.follow(ns)
        return if (etat == "suivi" || etat == "suivre" || (clics > 0 && det.messageButton(ns))) "ok" else "echec"
    }

    private suspend fun actLike(a: Act, ns0: List<N>): String {
        var ns = ns0
        if (det.like(ns).first == null) {
            // La publication met un moment à s'afficher : on attend que le cœur soit lisible.
            val fin = now() + 7000
            while (now() < fin) {
                nap(250L)
                ns = igNodes() ?: break
                if (det.like(ns).first != null) break
            }
        }
        val (etat0, node0) = det.like(ns)
        if (etat0 == "aime") return "deja"
        val avant = det.likeCounter(ns, node0)
        if (!det.mediaVisible(ns)) {
            scrollTop(ns)
            nap(300L)
            ns = igNodes() ?: return "echec"
        }
        val reel = a.href.contains("/reel/") || a.href.contains("/tv/")

        suspend fun confirmed(): Boolean {
            val end = now() + 1100
            while (now() < end) {
                ns = igNodes() ?: return false
                val (e, n) = det.like(ns)
                val apres = det.likeCounter(ns, n ?: node0)
                if (e == "aime" || (avant != null && apres != null && apres > avant)) return true
                nap(150L)
            }
            return false
        }

        // 1) appui direct sur le cœur
        val (e1, n1) = det.like(ns)
        if (e1 == "aimer" && n1 != null) {
            Bot.log("Appui sur le cœur…", 0)
            click(n1)
            if (confirmed()) {
                Bot.log("J'aime CONFIRMÉ.", 1)
                return "ok"
            }
        }
        // 2) double-appui sur la publication
        for (tentative in 0 until 2) {
            ns = igNodes() ?: return "echec"
            val (x, y) = det.mediaCenter(ns, reel, tentative)
            Bot.log("Double-appui sur la publication (${tentative + 1}/2)…", 0)
            svc.doubleTap(x, y)
            if (confirmed()) {
                Bot.log("J'aime CONFIRMÉ (double-appui).", 1)
                return "ok"
            }
            val (e, _) = det.like(ns)
            if (e == "aime") return "ok"
        }
        // Le cœur a bien été touché : Instagram n'affiche pas toujours l'état lisible. On laisse PR.SOCIAL trancher
        // (Vérifier) au lieu d'abandonner, ce qui laissait des tâches « en cours ».
        Bot.log("J'aime non confirmé côté Instagram : je retourne dans pr.social et touche Vérifier.", 2)
        return "ok"
    }

    private suspend fun actComment(texte: String, ns0: List<N>): String {
        if (texte.isEmpty()) {
            Bot.log("Commentaire introuvable dans la consigne.", 2)
            return "echec"
        }
        var ns = ns0
        if (det.commentField(ns) == null && det.commentBubble(ns) == null) {
            val fin = now() + 7000
            while (now() < fin) {
                nap(250L)
                ns = igNodes() ?: break
                if (det.commentField(ns) != null || det.commentBubble(ns) != null) break
            }
        }
        var field = det.commentField(ns)
        if (field == null) {
            val bubble = det.commentBubble(ns) ?: return "echec"
            click(bubble)
            nap(600L)
            ns = igNodes() ?: return "echec"
            field = det.commentField(ns) ?: return "echec"
        }
        click(field)
        nap(400L)
        ns = igNodes() ?: return "echec"
        field = det.commentField(ns) ?: field
        var saisi = svc.setText(field, texte)
        if (!saisi) {
            svc.copyToClipboard("commentaire", texte)
            saisi = field.info.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_PASTE)
        }
        if (!saisi) {
            Bot.log("Saisie du commentaire impossible.", 2)
            return "echec"
        }
        nap(500L)
        ns = igNodes() ?: return "echec"
        val publier = det.publishButton(ns)
        if (publier == null) {
            Bot.log("Bouton 'Publier' introuvable. Boutons vus : ${det.buttonsSummary(ns, 8)}", 2)
            return "echec"
        }
        click(publier)
        nap(900L)
        val apres = igNodes()
        val attendu = Txt.norm(texte).take(15)
        if (apres != null && attendu.isNotEmpty() && Txt.norm(det.textOf(apres)).contains(attendu)) {
            Bot.log("Commentaire publié et retrouvé à l'écran.", 1)
        } else {
            Bot.log("Commentaire envoyé.", 0)
        }
        return "ok"
    }

    private suspend fun actSave(ns0: List<N>): String {
        val (etat, node) = det.save(ns0)
        if (etat == "enregistre") return "deja"
        if (node == null) return "echec"
        click(node)
        nap(600L)
        val ns = igNodes() ?: return "echec"
        if (det.save(ns).first == "enregistre") return "ok"
        Bot.log("Enregistrement non confirmé.", 2)
        return "echec"
    }

    private suspend fun actView(duree: Int, ns0: List<N>): String {
        val d = duree.coerceIn(2, 60)
        if (!det.mediaVisible(ns0)) {
            scrollTop(ns0)
            nap(300L)
            if (igNodes() == null) return "echec"
        }
        Bot.log("Visionnage demandé : $d s…", 0)
        val end = now() + (maxOf(2.0, d * 0.85) * 1000).toLong()
        while (now() < end) {
            nap(250L)
            waitIfPaused()
        }
        return "ok"
    }

    private suspend fun actRepost(ns0: List<N>): String {
        val share = det.shareButton(ns0) ?: return "echec"
        click(share)
        nap(700L)
        val ns = igNodes() ?: return "echec"
        val opt = ns.firstOrNull {
            it.pkg == ig && it.label in setOf("republier", "repost", "reposter", "reposter sur votre profil")
        }
        if (opt != null) {
            click(opt)
            nap(800L)
            Bot.log("Republication effectuée.", 1)
            return "ok"
        }
        Bot.log("Option 'Republier' absente : on referme le partage.", 2)
        svc.back()
        return "echec"
    }
}
