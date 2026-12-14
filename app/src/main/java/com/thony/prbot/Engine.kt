package com.thony.prbot

import android.content.Context
import android.os.PowerManager
import android.os.SystemClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull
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
        Bot.pauseStartedAt.value = 0L
        Bot.pausedDuration.value = 0L
        Bot.activity.value = BotActivity.READING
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
                Bot.pauseStartedAt.value = 0L
                Bot.pausedDuration.value = 0L
                Bot.status.value = "Arrêté"
                Bot.activity.value = BotActivity.IDLE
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
        val pause = !Bot.paused.value
        val instant = SystemClock.elapsedRealtime()
        if (pause) {
            Bot.pauseStartedAt.value = instant
        } else {
            Bot.pausedDuration.value = PauseClock.totalAfterResume(
                Bot.pausedDuration.value, instant, Bot.pauseStartedAt.value,
            )
            Bot.pauseStartedAt.value = 0L
        }
        Bot.paused.value = pause
        Bot.activity.value = if (pause) BotActivity.PAUSED else BotActivity.READING
        Bot.status.value = if (pause) "En pause" else "Reprise"
        Bot.log(if (pause) "Mis en pause." else "Reprise.", 0)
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

private enum class Res { OK, FAIL, SKIP, NONE, LOGIN, BLOCKED, REVIEW, PENDING }

private class Mission(val id: String?, val pseudo: String?, val enCours: Boolean, val panel: Panel)

private class Row(val id: String, val text: String, val node: N)

/** Preuve (capture d'écran) liée à la tâche en cours. */
private class ProofBox(var need: Boolean, var proof: Proof? = null, var attached: Boolean = false)

private class PanelInfo(val root: Int, val panel: Panel, val snap: Snap) {
    fun hasButton(re: Regex): Boolean = snap.descendants(root).any {
        it.buttonLike && re.containsMatchIn(snap.subNorm(it.idx)) && snap.subNorm(it.idx).length <= 40
    }
}

private val RX_COMMENCER = rx("\\b(commencer|d[ée]marrer|prendre (la|cette) t[âa]che)\\b")
private val RX_VERIFIER = rx("\\bv[ée]rifier\\b")
private val RX_SUIVANTE = rx("t[âa]che suivante")
private val RX_CONTINUER = rx("^\\s*continuer\\s*$")
private val RX_CONTINUER_LARGE = rx("\\b(continuer|continue|reprendre)\\b")
private val RX_IG_HREF = Regex("(https?://)?(www\\.)?(l\\.)?instagram\\.com/[^\\s\"'<>)]*", RegexOption.IGNORE_CASE)
private val RX_FILE_BTN = rx("choisir un fichier|choose file|parcourir|browse|ajouter (une |la )?(photo|capture|image|preuve)|joindre|importer|t[ée]l[ée]verser|upload|capture d.[ée]cran|screenshot|select (a )?(file|image|photo)")
private val RX_PICK_CONFIRM = rx("^(ajouter|add|terminer|termin[ée]|ok|valider|done|ouvrir|open|s[ée]lectionner|select|choisir|choose)( \\(?\\d+\\)?)?$")
private val RX_PICK_SOURCE = rx("^(images?|photos?|galerie|gallery|r[ée]cents?|recent|toutes les images|all images)$")
private val RX_PICK_APP = rx("^(mes fichiers|my files|fichiers|files|documents|galerie|gallery|photos?)$")
private val RX_ONCE = rx("^(une seule fois|just once|seulement cette fois)$")
private val RX_NOT_THUMB = rx("appareil photo|camera|cam[ée]ra|parcourir|browse|dossier|folder|retour|navigate up|fermer|close|rechercher|search")
private val RX_EN_COURS_MSG = rx("(t[âa]che en cours|vous avez (d[ée]j[àa] )?une t[âa]che|terminez (d'abord )?(votre|la) t[âa]che|finish your current task|task in progress)")
private val RX_CONFLIT_EN_COURS = rx("vous avez (d[ée]j[àa] )?une autre t[âa]che en cours|vous avez une t[âa]che en cours|terminez (d'abord )?(votre|la) t[âa]che")
private val RX_FICHIER = rx("choisir un fichier|choose file|parcourir|aucun fichier|no file chosen")

private class Runner(private val svc: BotService) {
    private val cfg get() = Cfg.state.value
    private val ig get() = cfg.igPackage
    private val own: String = svc.packageName
    private val det get() = IgDetect(ig, svc.screenW, svc.screenH)

    private var browserPkg: String? = null
    private val ignorees = HashSet<String>()
    private val limitesType = HashMap<String, Long>()
    private var limiteGlobale = 0L
    private var limiteAverifier = false
    private var delaiBlocage: Int = 0
    private val hourStamps = ArrayDeque<Long>()
    private val detectedIds = HashSet<String>()
    private val startedIds = HashSet<String>()
    private var echecsEnCours = 0
    private var bannerIgnoreUntil = 0L
    private var lastContinueTapAt = 0L
    private var lastDebug = 0L
    private var lastAutoDump = 0L
    // Empêche toute double soumission pendant que PR.SOCIAL traite déjà « Vérifier ».
    private var lastVerifySubmittedAt = 0L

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
    private suspend fun click(n: N): Boolean =
        if (n.pkg == ig) svc.click(n) else svc.tap(n.cx, n.cy)

    private fun status(s: String) {
        Bot.status.value = s
        Bot.activity.value = when {
            Bot.paused.value || s.contains("pause", true) -> BotActivity.PAUSED
            s.contains("erreur", true) || s.contains("échec", true) || s.contains("echec", true) ||
                s.contains("à vérifier", true) || s.contains("incertain", true) -> BotActivity.ERROR
            s.contains("limite", true) || s.contains("limit", true) || s.contains("restriction", true) ||
                s.contains("protection", true) || s.contains("attente de fin", true) || s.contains("bloqu", true) -> BotActivity.PROTECTION
            s.contains("vérification", true) || s.contains("verification", true) -> BotActivity.VERIFYING
            s.contains("instagram :", true) -> BotActivity.ACTION
            s.contains("ouverture", true) || s.contains("retour", true) || s.contains("navigateur", true) -> BotActivity.NAVIGATING
            s.contains("recherche", true) || s.contains("lecture", true) -> BotActivity.READING
            else -> BotActivity.READING
        }
    }

    private fun stat(f: (Stats) -> Stats) = Bot.stats.update(f)

    private fun now(): Long = PauseClock.now(
        SystemClock.elapsedRealtime(),
        Bot.paused.value,
        Bot.pauseStartedAt.value,
        Bot.pausedDuration.value,
    )

    private fun markDetected(id: String) {
        if (detectedIds.add(id)) stat { it.copy(detected = it.detected + 1) }
    }

    private fun markStarted(mission: Mission) {
        val key = mission.id ?: mission.panel.liens.firstOrNull()?.href ?: mission.panel.texte.hashCode().toString()
        if (startedIds.add(key)) stat { it.copy(started = it.started + 1) }
    }

    private suspend fun waitIfPaused() {
        if (!Bot.paused.value) return
        status("En pause")
        Bot.activity.value = BotActivity.PAUSED
        Bot.paused.first { paused -> !paused }
        status("Reprise")
    }

    /** Temporisation active : le temps écoulé pendant une pause n'est pas consommé. */
    private suspend fun activeDelay(durationMs: Long) {
        var remaining = durationMs.coerceAtLeast(0L)
        while (remaining > 0L) {
            waitIfPaused()
            val before = now()
            delay(minOf(remaining, 100L))
            remaining = (remaining - (now() - before).coerceAtLeast(0L)).coerceAtLeast(0L)
        }
    }

    /** Pause aléatoire (secondes), mise à l'échelle par le profil de vitesse. */
    private suspend fun pause(min: Double, max: Double = min) {
        val s = (if (max > min) Random.nextDouble(min, max) else min) * cfg.speed
        activeDelay((s * 1000).toLong().coerceAtLeast(40))
    }

    private suspend fun longPause(reason: String, minS: Double, maxS: Double) {
        val total = if (maxS <= minS) minS else Random.nextDouble(minS, maxS)
        Bot.log("$reason : attente de ${(total / 60).toInt()} min ${(total % 60).toInt()} s.", 0)
        val end = now() + (total * 1000).toLong()
        while (now() < end) {
            val left = ((end - now()) / 1000).toInt()
            status("$reason — ${left / 60}:${"%02d".format(left % 60)}")
            delay(1000)
            waitIfPaused()
        }
        Bot.log("Reprise.", 0)
    }

    private suspend fun waitSnap(timeoutMs: Long, stepMs: Long = 120, cond: (Snap) -> Boolean): Snap? {
        val end = now() + timeoutMs
        while (now() < end) {
            waitIfPaused()
            val revision = Bot.screenRevision.value
            val s = svc.snapSmart()
            if (s != null && cond(s)) return s
            val left = (end - now()).coerceAtLeast(1L)
            withTimeoutOrNull(minOf(stepMs, left)) {
                Bot.screenRevision.first { it != revision }
            }
        }
        return null
    }

    private fun noteAction() {
        val t = now()
        hourStamps.addLast(t)
        while (hourStamps.isNotEmpty() && t - hourStamps.first() > 3600_000) hourStamps.removeFirst()
        stat { it.copy(hour = hourStamps.size) }
    }

    private suspend fun respectGlobalLimit() {
        while (limiteGlobale > now()) {
            val left = (limiteGlobale - now()) / 1000.0
            longPause("Limite imposée par pr.social", left, left)
        }
    }

    private fun applyLimit(p: Panel, type: String?) {
        val sec = p.delaiLimite
        if (sec <= 0) {
            limiteAverifier = true
            Bot.log("PR.SOCIAL signale une restriction, mais sa durée n'est pas lisible : arrêt pour vérification manuelle.", 3)
            return
        }
        if (p.limiteGlobale || type == null) {
            limiteGlobale = now() + sec * 1000L
            Bot.log("Limite globale affichée : attente exacte de ${sec}s.", 2)
        } else {
            limitesType[type] = now() + sec * 1000L
            Bot.log("Limite horaire pour '$type' : type écarté ${sec}s.", 2)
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
                // OCR supplies text, never a standalone hit target. Match it through
                // the containing accessibility node so an OCR word cannot be tapped
                // as if it were an actual button or link.
                if (n.info == null) continue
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
            // 1) Priorité aux vraies cartes exposées par l'arbre d'accessibilité.
            val cands = s.nodes.filter { it.clickable && it.enabled && isWeb(it) }
                .map { it to s.subNorm(it.idx) }
                .filter { (_, st) ->
                    st.length in 12..260 && Tasks.type(st) != null &&
                        rx("places?\\s*:|\\$\\s*\\d").containsMatchIn(st)
                }
            val ids = cands.map { it.first.idx }.toSet()
            val accessible = cands.filter { (n, _) -> s.descendants(n.idx).none { it.idx in ids } }
                .map { (n, st) -> Row(st.take(260), st, n) }

            // 2) Chrome n'expose pas toujours les cartes comme éléments cliquables.
            //    Dans ce cas, l'OCR fournit le titre + ses coordonnées : on regroupe
            //    les lignes visibles sous chaque titre et on touche le titre de la carte.
            val ocr = s.nodes.filter {
                it.cls == "ocr_text" && it.pkg == s.pkg && it.enabled &&
                    it.w > 12 && it.h > 5 && it.cy > 0
            }.sortedBy { it.cy }
            val titleRx = rx(
                "^(abonnement|j'aime|commentaire|commenter|comment|enregistrer|sauvegarder|" +
                    "story|stories|repost|republication)\\s+sur\\s+instagram\\b"
            )
            val titles = ocr.filter { titleRx.containsMatchIn(Txt.norm(it.text)) }
            val ocrRows = ArrayList<Row>()
            for ((index, title) in titles.withIndex()) {
                val nextTitleTop = titles.getOrNull(index + 1)?.r?.top ?: Int.MAX_VALUE
                val bottom = minOf(title.cy + 105, nextTitleTop - 8)
                val related = ocr.filter { line ->
                    line.idx != title.idx && line.cy >= title.cy - 28 &&
                        line.cy <= bottom && line.cy < nextTitleTop - 5
                }
                val combined = (listOf(title.text) + related.map { it.text })
                    .distinct().joinToString(" ").trim()
                val pseudo = Regex("@[A-Za-z0-9._]+").find(combined)?.value
                val hasCardMetadata = rx("@[A-Za-z0-9._]+|places?\\s*:|\\$\\s*\\d")
                    .containsMatchIn(combined)
                if (!hasCardMetadata || Tasks.type(title.text) == null) continue

                // Ne pas ajouter une deuxième fois une carte déjà lue par accessibilité.
                val alreadyFound = accessible.any { row ->
                    val existingPseudo = Regex("@[A-Za-z0-9._]+").find(row.text)?.value
                    pseudo != null && existingPseudo?.equals(pseudo, ignoreCase = true) == true
                }
                if (alreadyFound) continue

                val stableId = pseudo?.lowercase() ?: "ocr:${Txt.norm(title.text)}:${title.cy / 20}"
                ocrRows.add(Row(stableId, combined.take(260), title))
            }
            return accessible + ocrRows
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
            val hrefs = all.mapNotNull { igHref(it) }
            val texte = s.sub(root)
            val boutons = all.filter { it.buttonLike }.map { s.sub(it.idx) }
            var p = Tasks.lirePanneau(
                texte = texte,
                liens = hrefs,
                commentaire = Tasks.extraireCommentaire(s.lines(root)),
                champFichier = RX_FICHIER.containsMatchIn(texte),
                boutons = boutons,
            )
            if (p.liens.isEmpty() && p.type != null) {
                // Pas d'adresse lisible : on construit la cible depuis le @pseudo, sinon on touchera le lien.
                // Ne jamais fabriquer une URL Instagram à partir d'un pseudo :
                // seule l'URL réellement affichée dans le panneau PR.SOCIAL est autorisée.
                val pseudo = Regex("@([A-Za-z0-9._]+)").find(texte)?.groupValues?.get(1)
                val tapNode = all.firstOrNull {
                        it.clickable && s.subNorm(it.idx).length < 100 &&
                            rx("instagram\\.com/|lien instagram|link instagram").containsMatchIn(s.subNorm(it.idx)) &&
                            !rx("commencer|v[ée]rifier|continuer|fermer|annuler|suivante").containsMatchIn(s.subNorm(it.idx))
                    }
                if (tapNode != null) {
                    val kind = when (p.type) {
                        "follow" -> "profil"
                        "story" -> "story"
                        else -> "publication"
                    }
                    p = p.copy(liens = listOf(InstaLink("tap:" + s.subNorm(tapNode.idx), kind, pseudo)))
                }
            }
            return PanelInfo(root, p, s)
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
        val s = svc.snapSmart() ?: return null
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
        var attempts = 0
        while (now() < end && attempts < 3) {
            val left = (end - now()).coerceAtLeast(1L)
            val found = waitSnap(minOf(1000L, left), 150) { Page(it).find(re, maxLen) != null }
            val n = found?.let { Page(it).find(re, maxLen) }
            if (n != null) {
                attempts++
                if (click(n)) {
                    Bot.log("Bouton '$label' touché.", 0)
                    return true
                }
            }
        }
        Bot.log("Bouton '$label' introuvable ou non cliquable après $attempts tentative(s).", 2)
        return false
    }

    private suspend fun clickSuivante(): Boolean {
        return clickBtn(RX_SUIVANTE, "Tâche suivante", 1800)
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
                delay(700)
                if (svc.activePkg() == b) return true
            }
            return false
        }
        // Pas encore de navigateur connu : on adopte l'écran actif s'il montre pr.social.
        svc.snapSmart()?.let {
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
            Bot.log("Navigateur : ${s.pkg}", 1)
            delay(1500)
            return true
        }
        return false
    }

    private suspend fun returnBrowser(): Boolean {
        val ok = ensureBrowser()
        if (!ok) return false
        delay(300)
        // Si le lien s'est ouvert dans un onglet Chrome (au lieu de l'appli), on referme cet onglet.
        for (i in 0 until 3) {
            val s = svc.snapSmart() ?: break
            if (s.pkg != browserPkg) break
            val url = s.nodes.firstOrNull { it.id.endsWith(":id/url_bar") }?.let { Txt.norm(it.text.ifEmpty { it.desc }) } ?: ""
            if (url.contains("instagram.com") && !url.contains("pr.social")) {
                Bot.log("Chrome affiche Instagram : je ferme cet onglet.", 0)
                svc.back()
                delay(800)
            } else break
        }
        return true
    }

    private suspend fun refreshPage() {
        if (browserPkg != null && svc.activePkg() != browserPkg) {
            if (!ensureBrowser()) return
        }
        val snap = svc.snapSmart()
        val refresh = snap?.nodes?.firstOrNull { node ->
            node.pkg == browserPkg && node.enabled &&
                (node.id.contains("refresh", true) || node.id.contains("reload", true) ||
                    rx("^(actualiser|recharger|refresh|reload)$").containsMatchIn(node.label)) &&
                (node.clickable || node.buttonLike)
        }
        if (refresh != null && click(refresh)) {
            Bot.log("Actualisation de l'onglet PR.SOCIAL existant.", 0)
            return
        }
        // Repli navigateur : pull-to-refresh dans l'onglet actif, jamais d'Intent ACTION_VIEW.
        val w = svc.screenW
        val h = svc.screenH
        svc.swipe(w / 2, (h * 0.30).toInt(), w / 2, (h * 0.78).toInt(), 380)
    }

    private suspend fun closePanel(): Boolean {
        val pg = page() ?: return false
        if (pg.panelInfo() == null) return true
        pg.find(rx("^\\s*(fermer|close|[x×✕✖])\\s*$"), 12)?.let {
            click(it)
            delay(400)
            if (page()?.panelInfo() == null) return true
        }
        val w = svc.screenW
        val h = svc.screenH
        for (x in listOf(8, w - 8)) {
            svc.tap(x, (h * 0.18).toInt())
            delay(450)
            if (page()?.panelInfo() == null) return true
        }
        return false
    }

    // ----------------------------------------------------------------- boucle principale

    suspend fun run() {
        limiteAverifier = false
        delaiBlocage = 0
        Bot.stats.value = Stats(startedAt = now())
        Bot.log("Démarrage" + if (cfg.testMode) " — MODE TEST (aucune action réelle)" else "", 1)
        if (!ensureBrowser()) {
            Bot.log("Impossible d'atteindre PR.SOCIAL. Ouvre-le dans ton navigateur, puis relance.", 3)
            return
        }
        Bot.log("[1/9] Chrome ouvert sur les tâches Instagram.", 1)
        var echecs = 0
        var reinits = 0
        var blocages = 0
        var valides = 0
        var rafraichissements = 0
        while (true) {
            waitIfPaused()
            respectGlobalLimit()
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
                    stat { it.copy(review = it.review + 1) }
                    Bot.activity.value = BotActivity.ERROR
                    Bot.log("Instagram demande une connexion : connecte-toi puis relance.", 3)
                    return
                }
                Res.BLOCKED -> {
                    Bot.activity.value = BotActivity.PROTECTION
                    blocages++
                    stat { it.copy(blocks = it.blocks + 1) }
                    if (blocages >= 3) {
                        stat { it.copy(review = it.review + 1) }
                        Bot.log("Instagram a limité l'action 3 fois d'affilée : arrêt de sécurité.", 3)
                        return
                    }
                    if (delaiBlocage <= 0) {
                        stat { it.copy(review = it.review + 1) }
                        Bot.log("Instagram a détecté une restriction sans durée explicite : arrêt, aucune attente estimée.", 3)
                        return
                    }
                    longPause("Restriction Instagram affichée", delaiBlocage.toDouble(), delaiBlocage.toDouble())
                    delaiBlocage = 0
                    blocages = 0
                }
                Res.NONE -> {
                    if (limiteGlobale > now()) {
                        respectGlobalLimit()
                    } else {
                        rafraichissements++
                        refreshUntilTask(rafraichissements)
                    }
                }
                Res.FAIL -> {
                    Bot.activity.value = BotActivity.ERROR
                    echecs++
                    stat { it.copy(fail = it.fail + 1) }
                    if (echecs >= 6) {
                        reinits++
                        Bot.log("$echecs échecs d'affilée : réinitialisation $reinits/5.", 2)
                        ignorees.clear()
                        bannerIgnoreUntil = 0
                        if (ensureBrowser()) refreshPage()
                        echecs = 0
                        if (reinits >= 5) {
                            Bot.log("Arrêt : les réinitialisations n'ont rien changé.", 3)
                            return
                        }
                        // Pas de délai arbitraire : la prochaine itération attend l'état réel de la page.
                    } else {
                        pause(0.5, 1.0)
                    }
                }
                Res.REVIEW -> {
                    stat { it.copy(review = it.review + 1) }
                    Bot.activity.value = BotActivity.READING
                    Bot.log("Écran non confirmé : je ne compte pas la tâche, je relis PR.SOCIAL et poursuis sans répéter l'action Instagram.", 2)
                    if (ensureBrowser()) {
                        refreshPage()
                        waitSnap(8000, 180) { snap ->
                            val p = Page(snap)
                            p.find(RX_SUIVANTE) != null || p.find(RX_VERIFIER) != null ||
                                p.find(RX_CONTINUER) != null || p.rows().isNotEmpty()
                        }
                    }
                    pause(0.8, 1.4)
                    echecs = 0
                }
                Res.PENDING -> {
                    // Compteur OK = soumission de Vérifier suivie du passage à la tâche suivante.
                    // pending garde la distinction avec l'acceptation définitive côté PR.SOCIAL.
                    stat { it.copy(ok = it.ok + 1, pending = it.pending + 1) }
                    valides++
                    Bot.activity.value = BotActivity.SUCCESS
                    status("Soumise — validation PR.SOCIAL en attente")
                    Bot.log("Vérification soumise et tâche suivante ouverte (#$valides OK opérationnel, validation PR.SOCIAL en attente).", 1)
                    echecs = 0
                    reinits = 0
                    blocages = 0
                }
                Res.SKIP -> {
                    stat { it.copy(skipped = it.skipped + 1) }
                }
                Res.OK -> {
                    Bot.activity.value = BotActivity.SUCCESS
                    echecs = 0
                    reinits = 0
                    blocages = 0
                    valides++
                    Bot.log("Tâche validée (#$valides).", 1)

                }
            }
        }
    }

    private suspend fun taskAvailable(pg: Page): Boolean {
        if (pg.find(RX_SUIVANTE) != null || pg.find(RX_VERIFIER) != null || pg.find(RX_COMMENCER) != null) return true
        if (now() > bannerIgnoreUntil && pg.find(RX_CONTINUER) != null) return true
        for (r in pg.rows()) {
            if (r.id in ignorees) continue
            val t = Tasks.typeActif(r.text, cfg.types) ?: continue
            markDetected(r.id)
            if (typeBloque(t)) continue
            return true
        }
        return false
    }

    private suspend fun refreshUntilTask(round: Int) {
        var n = 0
        val start = now()
        while (true) {
            waitIfPaused()
            n++
            status("Attente de tâches (#$n)")
            if (!ensureBrowser()) return

            // 1) Laisser la page finir de charger (sans la recharger) : pr.social peut être lent.
            val loaded = waitSnap(cfg.pageLoadWait * 100L, 250) { Page(it).webCount() >= 4 }
            var pg = page()
            if (pg != null && taskAvailableScrolling(pg)) {
                Bot.log("Tâche trouvée après $n tour(s) (${(now() - start) / 1000} s).", 0)
                return
            }
            if (loaded == null) {
                Bot.log("Page pas chargée après ${cfg.pageLoadWait / 10} s : rechargement.", 2)
                refreshPage()
                waitSnap(cfg.pageLoadWait * 100L, 250) { Page(it).webCount() >= 4 }
                continue
            }

            // 2) Page chargée mais aucune tâche : on la recharge, puis on attend la fin du chargement.
            if (n <= 4 || n % 5 == 0) {
                val rr = pg?.rows()?.size ?: -1
                Bot.log("Aucune tâche exploitable (tour #$n, ${(now() - start) / 1000} s, lignes=$rr) : actualisation.", 0)
            }
            if (pg?.panelInfo() != null) closePanel()
            // Actualise l'onglet courant : ne relance jamais une URL par Intent.
            refreshPage()
            delay(350)
            waitSnap((cfg.pageLoadWait + 50) * 100L, 250) { Page(it).webCount() >= 4 }
            delay(600)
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
                    longPause("Attente de fin de limite horaire", reste, reste)
                    continue
                }
            }
            if (limiteGlobale > now()) return
            delay((Random.nextDouble(cfg.refreshWait * 0.8, cfg.refreshWait * 1.25) * 100).toLong())
        }
    }

    // ----------------------------------------------------------------- une tâche

    private suspend fun processOne(): Res {
        if (!ensureBrowser()) return Res.FAIL
        if (!cfg.testMode) {
            val reprise = resumePending()
            if (reprise != null) return reprise
        }

        val mission = openMission() ?: return if (limiteAverifier) Res.REVIEW else Res.NONE
        var panel = mission.panel
        var enCours = mission.enCours
        if (enCours) markStarted(mission)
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

        val box = ProofBox(panel.preuve)
        if (box.need && android.os.Build.VERSION.SDK_INT < 30) {
            Bot.log("Tâche avec capture d'écran : il faut Android 11 ou plus, sautée.", 2)
            mission.id?.let { ignorees.add(it) }
            closePanel()
            return Res.SKIP
        }

        suspend fun abandon(annuler: Boolean = false): Res {
            if (annuler) cancelTask()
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
                    Bot.log("Tâche en cours impossible à terminer 3 fois : annulation.", 2)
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
            if (liens.isNotEmpty() && liens.all { Mem.dejaFait(it.href) }) {
                Bot.log("Actions déjà faites récemment : sautée.", 0)
                return abandon()
            }
        }

        if (pg.find(RX_COMMENCER) != null) {
            status("Démarrage de la tâche")
            if (!clickCommencer()) return echec()
            markStarted(mission)
        } else if (pg.find(RX_VERIFIER) != null) {
            enCours = true
        } else if (pg.find(RX_CONTINUER) != null) {
            enCours = true
            clickBtn(RX_CONTINUER, "Continuer (étape)")
        }

        // Après Commencer, le lien peut apparaître avec un léger délai.
        // Si PR.social signale une autre tâche active, on reprend sa bannière Continuer.
        val lu = waitStartedPanel(maxOf(5000L, cfg.linkWait * 100L))
        if (lu is String) {
            Bot.log("Toutes les places sont déjà prises : tâche suivante.", 0)
            skipTaken(mission.id)
            return Res.SKIP
        }
        if (lu is PanelInfo) panel = lu.panel
        if (panel.preuve) box.need = true
        if (panel.liens.isEmpty()) {
            Bot.log("Le lien Instagram n'est toujours pas visible après le démarrage : aucune ouverture externe ne sera tentée.", 2)
            autoDump()
            return echec()
        }
        if (panel.placesVides) {
            Bot.log("Toutes les places sont déjà prises : tâche suivante.", 0)
            skipTaken(mission.id)
            return Res.SKIP
        }
        if (panel.limite) {
            applyLimit(panel, panel.type)
            return abandon()
        }
        Bot.log("Consigne : " + Tasks.decrire(panel), 0)

        val done = HashSet<Pair<String, String>>()

        for (tour in 0 until 6) {
            waitIfPaused()
            val actions = Tasks.construireActions(panel)
            if (actions.isEmpty()) {
                Bot.log("Aucune action exploitable sur cette consigne.", 2)
                return echec()
            }
            val restantes = actions.filter { (it.href.lowercase() to it.action) !in done }
            if (restantes.isNotEmpty()) {
                for (a in restantes) {
                    waitIfPaused()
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
                        val demandees = Tasks.construireActions(panel).map { it.href.lowercase() to it.action }
                        if ((a.href.lowercase() to a.action) !in demandees) {
                            Bot.log("Consigne modifiée : '${a.action}' n'est plus demandée, sautée.", 0)
                            done.add(a.href.lowercase() to a.action)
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
                    if (resultat == "incertain") {
                        returnBrowser()
                        return Res.REVIEW
                    }
                    if (resultat == "deja") {
                        if (enCours) resultat = "ok"
                        else {
                            Mem.memoriser(a.href)
                            returnBrowser()
                            return abandon(annuler = true)
                        }
                    }
                    if (resultat != "ok") {
                        returnBrowser()
                        return echec()
                    }
                    if (box.need) {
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
                    done.add(a.href.lowercase() to a.action)
                    journal.add("${a.action} ${a.href.substringAfter("instagram.com")}")
                    noteAction()
                }
                Bot.log("[7/9] Retour dans Chrome.", 0)
                returnBrowser()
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
                val reste = Tasks.construireActions(panel).filter { (it.href.lowercase() to it.action) !in done }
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
                Bot.log("Preuve obligatoire absente : aucune vérification ne sera envoyée.", 2)
                return Res.REVIEW
            }
            status("Vérification")
            when (verify(box)) {
                "prise" -> return Res.SKIP
                "pending" -> return Res.PENDING
                "a_verifier" -> return Res.REVIEW
                "ok" -> {
                    for (a in actions) Mem.memoriser(a.href)
                    echecsEnCours = 0
                    stat { s ->
                        val t = panel.type ?: "autre"
                        val gain = Regex("r[ée]compense\\s*\\$?\\s*([0-9]+[.,][0-9]+)", RegexOption.IGNORE_CASE)
                            .find(panel.texte)?.groupValues?.get(1)?.replace(',', '.')?.toDoubleOrNull() ?: 0.0
                        s.copy(ok = s.ok + 1, earned = s.earned + gain, byType = s.byType + (t to ((s.byType[t] ?: 0) + 1)))
                    }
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
            delay(500)
        }
        if (node == null) {
            Bot.log("Champ de capture introuvable dans le panneau.", 2)
            page()?.let { Bot.log("  boutons vus : ${it.sample()}", 2) }
            autoDump()
            return false
        }
        Bot.log("Je touche le champ fichier : '${node.label.take(30)}'", 0)
        if (!svc.tap(node.cx, node.cy)) return false
        val ok = pickFile(proof, b)
        if (!ok) {
            repeat(2) {
                val s = svc.snapSmart()
                if (s != null && s.pkg != b) {
                    svc.back()
                    delay(500)
                }
            }
            ensureBrowser()
        }
        delay(400)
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
            delay(600)
            val s = svc.snapSmart() ?: continue
            val pgx = Page(s)
            val inPage = s.pkg == b && (pgx.panelInfo() != null || pgx.find(RX_VERIFIER) != null ||
                pgx.find(RX_COMMENCER) != null || pgx.find(RX_SUIVANTE) != null || pgx.find(RX_CONTINUER) != null)
            if (inPage) {
                if (Txt.norm(s.allText()).contains(nameN)) return true
                if (sawPicker) {
                    val attached = waitSnap(2500, 150) { page ->
                        page.pkg == b && Txt.norm(page.allText()).contains(nameN)
                    }
                    if (attached != null) return true
                    Bot.log("Le sélecteur est revenu, mais le nom du fichier n'est pas visible : preuve non confirmée.", 2)
                    return false
                }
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
                    delay(900)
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
                if (svc.click(byName)) tapNode(byName)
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
                    delay(900)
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

    /** Message « tâche en cours » : on cherche le bouton Continuer et on le touche. */
    private suspend fun continueIfInProgress(): Boolean {
        val pg = page() ?: return false
        if (pg.find(RX_SUIVANTE) != null || pg.find(RX_VERIFIER) != null) return false
        if (!RX_EN_COURS_MSG.containsMatchIn(Txt.norm(pg.s.allText()))) return false
        if (now() - lastContinueTapAt < 5000L) return false

        // Le bouton exact de la bannière est prioritaire; ne pas confondre
        // « Ouvrir l'autre tâche » avec « Continuer ».
        val b = pg.find(RX_CONTINUER, 24) ?: pg.find(RX_CONTINUER_LARGE, 30) ?: return false
        Bot.log("Message « tâche en cours » détecté : je reprends avec le bouton Continuer.", 1)
        lastContinueTapAt = now()
        if (!click(b)) return false
        waitSnap(4500, 100) { snap ->
            val p = Page(snap)
            !RX_CONFLIT_EN_COURS.containsMatchIn(Txt.norm(snap.allText())) ||
                p.find(RX_VERIFIER) != null ||
                (p.panelInfo()?.panel?.liens?.isNotEmpty() == true)
        }
        return true
    }

    /** Écran « Toutes les places sont prises » avec le bouton Tâche suivante. */
    private fun takenScreen(pg: Page): Boolean =
        pg.find(RX_SUIVANTE) != null && Tasks.placesVides(Txt.norm(pg.s.allText()), strict = true)

    /** La liste PR.SOCIAL peut réapparaître avant que les lignes soient lisibles par l'accessibilité. */
    private fun isMissionListScreen(pg: Page): Boolean {
        val text = Txt.norm(pg.s.allText())
        val header = text.contains("taches") && text.contains("instagram")
        val empty = rx("c'est tout pour l'instant|de nouvelles taches apparaissent|no tasks available").containsMatchIn(text)
        return pg.find(RX_SUIVANTE) == null &&
            pg.find(RX_COMMENCER) == null &&
            pg.find(RX_VERIFIER) == null &&
            pg.panelInfo() == null &&
            (pg.rows().isNotEmpty() || header || empty)
    }

    /** Clique « Tâche suivante », puis attend le retour réel à la liste ou au panneau suivant. */
    private suspend fun clickNext(): String {
        val before = page() ?: return "a_verifier"
        val beforeText = Txt.norm(before.s.allText())
        val taken = takenScreen(before)
        if (!clickSuivante()) return "a_verifier"

        fun transitioned(snap: Snap): Boolean {
            if (browserPkg != null && snap.pkg != browserPkg) return false
            val next = Page(snap)
            if (next.find(RX_SUIVANTE) != null) return false
            // Un panneau de mission ou son bouton Commencer signifie que la mission suivante est prête.
            if (next.panelInfo() != null || next.find(RX_COMMENCER) != null) return true
            // Ne pas exiger rows().isNotEmpty() : la liste web peut être visible pendant
            // que ses cartes ne sont pas encore exposées dans l'arbre d'accessibilité.
            val changed = Txt.norm(snap.allText()) != beforeText
            return changed && isMissionListScreen(next)
        }

        var nextScreen = waitSnap(7000, 120, ::transitioned)

        // Si le premier appui n'a pas fait disparaître le bouton, un second appui unique
        // est autorisé. On ne répète jamais le clic une fois la transition commencée.
        if (nextScreen == null) {
            val current = page()
            if (current != null && current.find(RX_SUIVANTE) != null) {
                Bot.log("Le bouton Tâche suivante est toujours affiché : nouvel essai unique.", 1)
                if (clickSuivante()) nextScreen = waitSnap(5000, 120, ::transitioned)
            }
        }

        if (nextScreen == null) {
            val current = page()
            if (current != null && isMissionListScreen(current)) {
                // PR.social a bien quitté l'écran précédent, même si l'OCR/accessibilité
                // n'a pas encore extrait les cartes de tâches. La boucle principale reprend.
                nextScreen = current.s
            }
        }

        if (nextScreen == null) {
            val current = page()
            Bot.log(
                "Après Tâche suivante, écran non reconnu : " +
                    (current?.sample(10) ?: "aucun contenu navigateur") +
                    ". Je ne relance pas l'action précédente.",
                2,
            )
            return "a_verifier"
        }

        if (taken) {
            Bot.log("Toutes les places sont prises : retour à la liste confirmé.", 0)
            return "prise"
        }
        Bot.log("Retour à l'écran des tâches confirmé. La validation PR.SOCIAL reste indépendante.", 1)
        return "pending"
    }

    private suspend fun skipTaken(id: String?) {
        id?.let { ignorees.add(it) }
        if (!clickSuivante()) closePanel()
    }

    private suspend fun cancelTask() {
        val pg = page() ?: return
        if (pg.find(rx("oui,?\\s*annuler")) == null) {
            val b = pg.find(rx("^\\s*annuler (la|cette) t[âa]che\\s*$"), 40) ?: return
            click(b)
            delay(500)
        }
        if (clickBtn(rx("oui,?\\s*annuler"), "Oui, annuler", 2000)) {
            delay(500)
            Bot.log("Tâche annulée.", 0)
        }
    }

    private suspend fun clickCommencer(): Boolean {
        // Attente courte de l'activation, puis un seul clic.
        val end = now() + 5000
        var actif = false
        while (now() < end) {
            waitIfPaused()
            val n = page()?.find(RX_COMMENCER, 40, enabledOnly = true)
            if (n != null && n.enabled) {
                actif = true
                break
            }
            delay(80)
        }
        if (!actif || !clickBtn(RX_COMMENCER, "Commencer", 2500)) return false
        Bot.log("[3/9] Bouton Commencer touché (un seul appui).", 1)

        // On confirme un changement d'état; surtout, on ne retape jamais Commencer à l'aveugle.
        val transition = waitSnap(2200, 100) { snap ->
            val p = Page(snap)
            p.find(RX_COMMENCER, 40, enabledOnly = true) == null ||
                RX_CONFLIT_EN_COURS.containsMatchIn(Txt.norm(snap.allText())) ||
                Tasks.placesVides(Txt.norm(snap.allText()), strict = true) ||
                (p.panelInfo()?.panel?.liens?.isNotEmpty() == true)
        }
        if (transition == null) {
            Bot.log("Aucun changement visible après Commencer : aucun deuxième clic ne sera envoyé.", 2)
            return false
        }
        return true
    }

    /** "prise" (String) dès qu'une place est perdue, sinon le panneau lu, sinon null. */
    private suspend fun waitPanelOrPlace(timeoutMs: Long): Any? {
        val end = now() + timeoutMs
        while (now() < end) {
            waitIfPaused()
            val s = svc.snapSmart()
            if (s != null && s.pkg != ig && s.pkg != own) {
                val pg = Page(s)
                val all = Txt.norm(s.allText())
                if (Tasks.placesVides(all, strict = true)) return "prise"

                // Le panneau « une autre tâche est en cours » n'est pas la mission choisie.
                // Il faut d'abord suivre Continuer sur la bannière de la tâche active.
                if (RX_CONFLIT_EN_COURS.containsMatchIn(all) &&
                    pg.find(RX_VERIFIER) == null && pg.find(RX_SUIVANTE) == null
                ) {
                    if (continueIfInProgress() || now() - lastContinueTapAt < 5000L) {
                        delay(100)
                        continue
                    }
                    // Le message de conflit n'est jamais traité comme un panneau de mission.
                    delay(100)
                    continue
                }

                val pi = pg.panelInfo()
                val texte = if (pi != null) s.sub(pi.root) else all
                if (Tasks.placesVides(texte, strict = pi == null)) return "prise"
                if (pi != null) return pi
            }
            delay(90)
        }
        return null
    }

    /** Attend le vrai lien après Commencer; n'ouvre jamais Instagram depuis un pseudo. */
    private suspend fun waitStartedPanel(timeoutMs: Long): Any? {
        val end = now() + timeoutMs
        var dernier: PanelInfo? = null
        while (now() < end) {
            waitIfPaused()
            val s = svc.snapSmart()
            if (s != null && s.pkg != ig && s.pkg != own) {
                val pg = Page(s)
                val all = Txt.norm(s.allText())
                if (Tasks.placesVides(all, strict = true)) return "prise"

                if (RX_CONFLIT_EN_COURS.containsMatchIn(all) &&
                    pg.find(RX_VERIFIER) == null && pg.find(RX_SUIVANTE) == null
                ) {
                    if (continueIfInProgress() || now() - lastContinueTapAt < 5000L) {
                        dernier = null
                        delay(100)
                        continue
                    }
                    delay(100)
                    continue
                }

                val pi = pg.panelInfo()
                if (pi != null) {
                    dernier = pi
                    val panelText = s.sub(pi.root)
                    if (Tasks.placesVides(panelText, strict = true)) return "prise"
                    if (pi.panel.limite || pi.panel.liens.isNotEmpty()) return pi
                }
            }
            delay(90)
        }
        return dernier
    }

    // ----------------------------------------------------------------- reprise / vérification

    private suspend fun resumePending(): Res? {
        for (essai in 0 until 4) {
            val pg = page() ?: return null
            if (pg.find(RX_SUIVANTE) != null) {
                val r = clickNext()
                if (r == "ok") stat { it.copy(ok = it.ok + 1) }
                return when (r) {
                    "prise" -> Res.SKIP
                    "ok" -> Res.PENDING
                    "pending" -> Res.PENDING
                    else -> Res.REVIEW
                }
            }
            if (pg.find(RX_VERIFIER) != null) {
                when (verify()) {
                    "ok" -> {
                        stat { it.copy(ok = it.ok + 1) }
                        return Res.OK
                    }
                    "prise" -> return Res.SKIP
                    "pending" -> return Res.PENDING
                    "a_verifier" -> return Res.REVIEW
                    "suite" -> continue
                    else -> return null
                }
            }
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

    private suspend fun verify(box: ProofBox? = null): String {
        // Après un envoi, le panneau peut rester affiché quelques secondes.
        // On relit l'écran, mais on ne soumet jamais une deuxième fois la même vérification.
        if (lastVerifySubmittedAt > 0L && now() - lastVerifySubmittedAt < 60_000L) {
            val pg = page()
            if (pg != null) {
                if (pg.find(RX_SUIVANTE) != null) {
                    val next = clickNext()
                    return if (next == "prise") "prise" else "pending"
                }
                if (pg.panelInfo() == null && pg.rows().isNotEmpty()) return "pending"
            }
            Bot.log("Soumission déjà envoyée : attente du changement d'écran, sans recliquer sur Vérifier.", 0)
            refreshPage()
            waitSnap(5000, 180) { snap ->
                val p = Page(snap)
                p.find(RX_SUIVANTE) != null || (p.panelInfo() == null && p.rows().isNotEmpty())
            }
            return "pending"
        }
        var clics = 0
        for (essai in 1..6) {
            val end = now() + if (essai == 1) 4500 else 2500
            var etat: String? = null
            while (now() < end && etat == null) {
                waitIfPaused()
                etat = page()?.let { stateOf(it) }
                if (etat == null) delay(150)
            }
            when (etat) {
                "suivante" -> {
                    val next = clickNext()
                    return if (next == "ok") "pending" else next
                }
                "verifier" -> {
                    if (clics >= 3) {
                        Bot.log("Vérification refusée 3 fois par pr.social.", 2)
                        return "echec"
                    }
                    if (box != null && box.need && !box.attached) {
                        val pr = box.proof ?: return "a_verifier"
                        if (!attachProof(pr)) {
                            Bot.log("Preuve obligatoire non jointe : je n'appuie pas sur Vérifier.", 2)
                            return "a_verifier"
                        }
                        box.attached = true
                        Bot.log("Capture d'écran jointe à la tâche.", 1)
                    }
                    clics++
                    Bot.log("[8/9] Je touche Vérifier une seule fois : aucune attente de validation distante.", 0)
                    if (!clickBtn(RX_VERIFIER, "Vérifier")) return "a_verifier"
                    Bot.log("Soumission envoyée. Recherche immédiate de « Tâche suivante »…", 0)
                    lastVerifySubmittedAt = now()
                    val nextState = waitSnap(12000, 150) {
                        val current = Page(it)
                        current.find(RX_SUIVANTE) != null ||
                            (current.panelInfo() == null && current.rows().isNotEmpty())
                    }
                    if (nextState != null) {
                        val nextPage = Page(nextState)
                        if (nextPage.find(RX_SUIVANTE) != null) {
                            val next = clickNext()
                            return if (next == "pending" || next == "prise") next else "pending"
                        }
                        if (nextPage.panelInfo() == null && nextPage.rows().isNotEmpty()) {
                            Bot.log("Panneau fermé, liste des missions relue : passage à la recherche suivante.", 0)
                            return "pending"
                        }
                    }
                    // Le panneau peut rester visible pendant le traitement serveur.
                    // Ne jamais appuyer une deuxième fois sur Vérifier : on rend la main
                    // à la boucle, qui relira l'écran et reprendra quand son état changera.
                    Bot.log("Vérification envoyée : PR.SOCIAL traite encore la demande. Relecture de l'écran sans nouvelle soumission.", 1)
                    return "pending"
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
            refreshPage()
            delay(600)
        }
        return "echec"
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
                Bot.log("Tâche déjà prise : on passe à la suivante.", 0)
                closePanel()
            } else if (pg.find(RX_COMMENCER) != null || pg.find(RX_VERIFIER) != null || pg.find(RX_CONTINUER) != null) {
                val enCours = (pg.find(RX_CONTINUER) != null || pg.find(RX_VERIFIER) != null) && pg.find(RX_COMMENCER) == null
                val boutonDemarrage = pi.hasButton(RX_COMMENCER) || pi.hasButton(RX_CONTINUER) || pi.hasButton(RX_VERIFIER)
                // Avant « Commencer », PR.SOCIAL peut volontairement masquer l'URL.
                // Le type + le bouton du panneau suffisent pour sélectionner la mission.
                if (pi.panel.type != null && (pi.panel.liens.isNotEmpty() || boutonDemarrage)) {
                    Bot.log("Panneau lu : " + Tasks.decrire(pi.panel) + if (pi.panel.liens.isEmpty()) " | lien attendu après Commencer" else "", 0)
                    return Mission(null, null, enCours, pi.panel)
                }
                Bot.log("Panneau non reconnu (type ou bouton absent) : " + Tasks.decrire(pi.panel), 0)
                closePanel()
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
            val enCours = rx("\\b(continuer|en cours)\\b").containsMatchIn(row.text)
            val type = Tasks.typeActif(row.text, cfg.types)
            if (type != null) markDetected(row.id)
            if (type == null) {
                ignorees.add(row.id)
                continue
            }
            if (typeBloque(type)) continue
            val pseudo = Regex("@[A-Za-z0-9._]+").find(row.text)?.value
            if (pseudo != null && !enCours && type == "follow" &&
                Mem.dejaFait("https://www.instagram.com/${pseudo.removePrefix("@")}/")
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
                svc.tap(row.node.cx, row.node.cy)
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
                Bot.log("Tâche déjà prise, sautée : ${pseudo ?: row.id.take(30)}", 0)
                ignorees.add(row.id)
                closePanel()
                continue
            }
            // PR.SOCIAL n'affiche le lien Instagram qu'après « Commencer ».
            // Ne jamais écarter une mission sur la seule absence du lien avant démarrage.
            // L'ouverture externe reste interdite tant que le lien officiel du panneau
            // n'a pas été relu et identifié après le démarrage.
            if (p.liens.isEmpty()) {
                Bot.log("Lien Instagram absent avant démarrage : je touche d'abord Commencer, puis je relirai le panneau.", 0)
            }
            if (p.placesVides) {
                skipTaken(row.id)
                continue
            }
            if (p.limite) {
                applyLimit(p, type)
                ignorees.add(row.id)
                closePanel()
                if (limiteAverifier || p.limiteGlobale || type == null) return null
                continue
            }
            val boutonDemarrage = info.hasButton(RX_COMMENCER) || info.hasButton(RX_CONTINUER) || info.hasButton(RX_VERIFIER)
            // Ne pas exiger le lien avant le démarrage : PR.SOCIAL l'affiche dans
            // le panneau actif seulement après le clic sur « Commencer ».
            if (p.type == null || (p.liens.isEmpty() && !boutonDemarrage)) {
                Bot.log("Mission ignorée : type ou commande de démarrage introuvable (" + Tasks.decrire(p) + ")", 0)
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
        delay(320)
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
        val s = svc.snapSmart() ?: return null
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
            val node = if (a.href.startsWith("tap:")) {
                val label = a.href.removePrefix("tap:")
                web.firstOrNull { it.clickable && pg.s.subNorm(it.idx) == label }
            } else {
                fun estCopie(n: N) = rx("copier|copy").containsMatchIn(n.label)
                val exacts = web.filter { n ->
                    val h = pg.igHref(n)
                    h != null && !estCopie(n) && Tasks.analyserLien(h)?.href.equals(a.href, ignoreCase = true)
                }
                val tous = web.filter { n ->
                    !estCopie(n) && (pg.igHref(n) != null || pg.s.subNorm(n.idx).let { it.contains("instagram.com") && it.length < 120 })
                }
                (exacts.ifEmpty { tous }).minByOrNull { (if (it.clickable) 0 else 1) * 1_000_000 + it.w * it.h }
            } ?: return false
            Bot.log("[4/9] Je touche le lien Instagram entouré dans pr.social.", 0)
            return svc.tap(node.cx, node.cy)
        }

        // Le lien met parfois un instant à apparaître après « Commencer » : on l'attend, sans jamais ouvrir Instagram autrement.
        var touche = false
        val finLien = now() + cfg.linkWait * 100L
        while (now() < finLien && !touche) {
            waitIfPaused()
            // Seul le lien Instagram réellement présent et visible dans le panneau PR.SOCIAL est cliquable.
            touche = tapLink()
            if (!touche) delay(120)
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
            waitIfPaused()
            val s = svc.snapSmart()
            if (s == null) {
                delay(150)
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
                        delay(600)
                        return "echec" to null
                    }
                    Bot.log("Le lien PR.SOCIAL a été touché, mais Instagram n'est pas encore détecté. Je n'ouvre rien d'autre et attends le chargement.", 2)
                    sansIg = now()
                }
                delay(150)
                continue
            }
            sansIg = 0L
            essaiIg++
            val ns = s.nodes
            val d = det
            if (d.blocked(ns)) {
                delaiBlocage = Tasks.delaiLimite(d.blockText(ns))
                return "bloque" to null
            }
            if (d.loginScreen(ns)) return "login" to null
            val pop = d.popup(ns)
            if (pop != null) {
                Bot.log("Fenêtre parasite fermée : '${pop.label}'", 0)
                click(pop)
                delay(300)
                continue
            }
            if (pseudo != null) {
                val textes = d.textOf(ns)
                if (!textes.contains(pseudo) && essaiIg < 10) {
                    delay(180)
                    continue
                }
            }
            Bot.log("[5/9] Instagram est ouvert sur la cible.", 0)
            return null to (igNodes() ?: ns)
        }
        return "echec" to null
    }

    private suspend fun igDo(a: Act, panel: Panel): String {
        val (err, ns0) = igOpen(a)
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

    private suspend fun actFollow(ns0: List<N>): String {
        var ns = ns0
        var clics = 0
        var tClic = 0L
        var scrollFait = false
        val start = now()
        val end = now() + cfg.actionMax * 100L
        while (now() < end) {
            waitIfPaused()
            val (etat, node) = det.follow(ns)
            var e = etat
            if (e == null && clics > 0 && det.messageButton(ns)) e = "suivi"
            if (e == "suivi") return if (clics > 0) "ok" else "deja"
            if (e == "suivre" && node != null && clics < 3) {
                if (clics > 0 && now() - tClic < 600) {
                    delay(150)
                    ns = igNodes() ?: ns
                    continue
                }
                clics++
                Bot.log("Appui sur 'Suivre' ($clics/3)…", 0)
                click(node)
                tClic = now()
                delay(500)
                ns = igNodes() ?: ns
                continue
            }
            val ecoule = now() - (if (tClic > 0) tClic else start)
            if (e == null && clics == 0) {
                if (!scrollFait && ecoule >= 1800) {
                    scrollFait = true
                    Bot.log("Bouton Suivre introuvable : retour en haut du profil…", 0)
                    scrollTop(ns)
                    delay(350)
                    ns = igNodes() ?: ns
                    continue
                }
                if (scrollFait && ecoule >= 3600) {
                    Bot.log("Bouton Suivre introuvable. Boutons vus : ${det.buttonsSummary(ns, 8)}", 2)
                    return "echec"
                }
            }
            delay(200)
            ns = igNodes() ?: return "echec"
        }
        val (etat, _) = det.follow(ns)
        return if (etat == "suivi" || (clics > 0 && det.messageButton(ns))) "ok" else "echec"
    }

    private suspend fun actLike(a: Act, ns0: List<N>): String {
        var ns = ns0
        if (det.like(ns).first == null) {
            // La publication met un moment à s'afficher : on attend que le cœur soit lisible.
            val fin = now() + 7000
            while (now() < fin) {
                waitIfPaused()
                delay(250)
                ns = igNodes() ?: break
                if (det.like(ns).first != null) break
            }
        }
        val (etat0, node0) = det.like(ns)
        if (etat0 == "aime") return "deja"
        val avant = det.likeCounter(ns, node0)
        if (!det.mediaVisible(ns)) {
            scrollTop(ns)
            delay(300)
            ns = igNodes() ?: return "echec"
        }
        val reel = a.href.contains("/reel/") || a.href.contains("/tv/")

        suspend fun confirmed(): Boolean {
            val end = now() + 1100
            while (now() < end) {
                waitIfPaused()
                ns = igNodes() ?: return false
                val (e, n) = det.like(ns)
                val apres = det.likeCounter(ns, n ?: node0)
                if (e == "aime" || (avant != null && apres != null && apres > avant)) return true
                delay(150)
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
        Bot.log("J'aime non confirmé : la tâche sera abandonnée.", 2)
        return "echec"
    }

    private suspend fun actComment(texte: String, ns0: List<N>): String {
        if (texte.isEmpty()) {
            Bot.log("Commentaire introuvable dans la consigne.", 2)
            return "echec"
        }
        var ns = ns0
        if (det.commentField(ns) == null && det.commentBubble(ns) == null) {
            val ready = waitSnap(7000, 150) { snap ->
                snap.pkg == ig && (det.commentField(snap.nodes) != null || det.commentBubble(snap.nodes) != null)
            } ?: return "echec"
            ns = ready.nodes
        }
        var field = det.commentField(ns)
        if (field == null) {
            val bubble = det.commentBubble(ns) ?: return "echec"
            if (!click(bubble)) return "echec"
            val opened = waitSnap(2500, 150) { snap ->
                snap.pkg == ig && det.commentField(snap.nodes) != null
            } ?: return "echec"
            ns = opened.nodes
            field = det.commentField(ns) ?: return "echec"
        }
        if (!click(field)) return "echec"
        ns = igNodes() ?: return "echec"
        field = det.commentField(ns) ?: field
        var saisi = svc.setText(field, texte)
        if (!saisi) {
            waitIfPaused()
            svc.copyToClipboard("commentaire", texte)
            saisi = field.info?.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_PASTE) == true
        }
        if (!saisi) {
            Bot.log("Saisie du commentaire impossible.", 2)
            return "echec"
        }
        val ready = waitSnap(2500, 150) { snap ->
            snap.pkg == ig && det.publishButton(snap.nodes) != null
        }
        ns = ready?.nodes ?: igNodes() ?: return "echec"
        val publier = det.publishButton(ns)
        if (publier == null) {
            Bot.log("Bouton 'Publier' introuvable. Boutons vus : ${det.buttonsSummary(ns, 8)}", 2)
            return "echec"
        }
        if (!click(publier)) return "echec"
        val attendu = Txt.norm(texte).take(15)
        val fin = now() + 5000
        while (now() < fin) {
            waitIfPaused()
            val apres = igNodes() ?: return "incertain"
            if (attendu.isNotEmpty() && Txt.norm(det.textOf(apres)).contains(attendu)) {
                Bot.log("Commentaire publié et retrouvé à l'écran.", 1)
                return "ok"
            }
            delay(150)
        }
        Bot.log("Le commentaire n'a pas pu être confirmé à l'écran.", 2)
        return "incertain"
    }

    private suspend fun actSave(ns0: List<N>): String {
        val (etat, node) = det.save(ns0)
        if (etat == "enregistre") return "deja"
        if (node == null) return "echec"
        if (!click(node)) return "echec"
        val confirmed = waitSnap(3000, 150) { snap ->
            snap.pkg == ig && det.save(snap.nodes).first == "enregistre"
        }
        if (confirmed != null) {
            Bot.log("Enregistrement confirmé par Instagram.", 1)
            return "ok"
        }
        Bot.log("Enregistrement touché, mais état non confirmé.", 2)
        return "incertain"
    }

    private suspend fun actView(duree: Int, ns0: List<N>): String {
        val d = duree.coerceIn(2, 14_400)
        var ns = ns0
        if (!det.mediaVisible(ns)) {
            scrollTop(ns)
            ns = waitSnap(2500, 150) { snap ->
                snap.pkg == ig && det.mediaVisible(snap.nodes)
            }?.nodes ?: return "incertain"
        }
        Bot.log("Visionnage demandé : $d s…", 0)
        // Le temps demandé est intégralement respecté ; le chronomètre est figé pendant Pause.
        val end = now() + d * 1000L
        while (now() < end) {
            waitIfPaused()
            ns = igNodes() ?: return "incertain"
            if (det.blocked(ns)) {
                delaiBlocage = Tasks.delaiLimite(det.blockText(ns))
                return "bloque"
            }
            if (det.loginScreen(ns)) return "login"
            if (!det.mediaVisible(ns)) return "incertain"
            delay(250)
        }
        return "ok"
    }

    private suspend fun actRepost(ns0: List<N>): String {
        val share = det.shareButton(ns0) ?: return "echec"
        if (!click(share)) return "echec"
        val menu = waitSnap(3000, 150) { snap ->
            snap.pkg == ig && snap.nodes.any {
                it.label in setOf("republier", "repost", "reposter", "reposter sur votre profil")
            }
        }
        val opt = menu?.nodes?.firstOrNull {
            it.pkg == ig && it.label in setOf("republier", "repost", "reposter", "reposter sur votre profil")
        }
        if (opt != null) {
            if (!click(opt)) return "echec"
            val confirmed = waitSnap(3500, 150) { snap ->
                snap.pkg == ig && rx("annuler la republication|remove repost|repost added|vous avez republi[ée]").containsMatchIn(det.textOf(snap.nodes))
            }
            if (confirmed != null) {
                Bot.log("Republication confirmée par Instagram.", 1)
                return "ok"
            }
            Bot.log("Option de republication touchée, mais résultat non confirmé.", 2)
            return "incertain"
        }
        Bot.log("Option 'Republier' absente : on referme le partage.", 2)
        svc.back()
        return "echec"
    }
}
