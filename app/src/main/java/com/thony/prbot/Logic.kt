package com.thony.prbot

import java.net.URI
import java.net.URLDecoder

/**
 * Logique pure (sans Android) portée depuis prsocial_bot.py :
 * typage des tâches, lecture de la consigne, construction des actions.
 */
object Txt {
    private val ws = Regex("\\s+")

    fun norm(s: String?): String =
        (s ?: "").replace('’', '\'').replace(ws, " ").trim().lowercase()
}

/** Regex insensible à la casse (équivalent de re.I). Pas de drapeau (?U) : Android (ICU) le refuse. */
fun rx(p: String): Regex = Regex(p, RegexOption.IGNORE_CASE)

data class InstaLink(val href: String, val kind: String, val pseudo: String?)

data class Act(val href: String, val action: String, val duree: Int, val pseudo: String?)

data class Panel(
    val texte: String,
    val tNorm: String,
    val type: String?,
    val preuve: Boolean,
    val commentaire: String,
    val duree: Int,
    val liens: List<InstaLink>,
    val places: Int?,
    val placesVides: Boolean,
    val limite: Boolean,
    val limiteGlobale: Boolean,
    val delaiLimite: Int,
    val continuer: Boolean,
    val verifier: Boolean,
)

object Tasks {
    val ALL_TYPES = listOf("follow", "like", "comment", "story", "vue", "save", "repost")

    val TYPE_LABELS = mapOf(
        "follow" to "Abonnements",
        "like" to "J'aime",
        "comment" to "Commentaires",
        "story" to "Stories",
        "vue" to "Vues",
        "save" to "Enregistrer",
        "repost" to "Republier",
    )

    private val SEGMENTS_PUBLICATION = setOf("p", "reel", "reels", "tv")
    private val SEGMENTS_NON_PROFIL = SEGMENTS_PUBLICATION + setOf(
        "stories", "explore", "accounts", "direct", "about", "legal", "developer", "reels",
    )

    private val RX_AUTRES_RESEAUX = rx("\\b(youtube|tiktok|snapchat|telegram|twitter|facebook|twitch|discord|threads|spotify|vk|reddit|github)\\b")
    private val RX_PSEUDO = Regex("@[a-z0-9._]+")
    private val RX_COMMENT = rx("\\b(comment|comments|commenter|commentaire|commentaires|commentez)\\b")
    private val RX_REPOST = rx("\\b(repost|reposter|republication|repartager|repostez)\\b")
    private val RX_SAVE = rx("\\b(enregistrer|sauvegarder|save|enregistrez)\\b")
    private val RX_STORY = rx("\\b(story|stories)\\b")
    private val RX_LIKE = rx("\\b(like|likes|j'aime|aimer|aimez|aime)\\b")
    private val RX_VUE = rx("\\b(vue|vues|view|views|regarder|regardez|voir|watch)\\b")
    private val RX_FOLLOW = rx("\\b(abonnement|abonnements|s'abonner|abonner|suivre|follow)\\b")

    val RX_PREUVE = rx(
        "(capture d'[ée]cran|screenshot|tangkapan layar|" +
            "joindre (une )?(photo|capture|preuve)|ajouter (une )?(photo|capture)|" +
            "envoyer (une )?(photo|capture|preuve)|preuve (photo|visuelle|de l'action))"
    )
    val RX_PREUVE_NEG = rx(
        "(aucune capture|pas de capture|aucun screenshot|" +
            "n'est pas n[ée]cessaire|pas n[ée]cessaire|not required|no screenshot)"
    )
    private val RX_PLACES = rx("(\\d+)\\s*(places?|slots?)\\b")
    private val RX_PLACES_ZERO = rx("(?<!\\d)0\\s*places?\\b")
    private val MSG_PLACES_VIDES = listOf(
        "toutes les places sont prises", "toutes les places sont deja prises",
        "toutes les places sont déjà prises", "plus de place", "aucune place",
        "quelqu'un vient de prendre la dernière place", "mission indisponible",
        "all the places are taken", "no places left",
    )
    private val RX_LIMITE = rx(
        "(limite horaire|limite par heure|heure limite|hourly limit|" +
            "vous avez atteint la limite|limite atteinte|limite de t[âa]ches|" +
            "cette cat[ée]gorie[^.]{0,40}(reviendra|disponible|ouverte)|" +
            "trop de t[âa]ches|too many tasks)"
    )
    private val RX_LIMITE_GLOBALE = rx(
        "(limite horaire|limite par heure|heure limite|hourly limit|" +
            "vous avez atteint la limite|limite atteinte|trop de t[âa]ches|too many tasks)"
    )
    val TEXTES_DEJA_PRISE = listOf(
        "déjà pris cette tâche", "deja pris cette tache",
        "vous avez déjà pris", "vous avez deja pris",
    )

    /** Vrai si le texte annonce que la place est perdue. [strict] : sans la règle "0 place" (listes). */
    fun placesVides(texte: String, strict: Boolean = false): Boolean {
        val t = Txt.norm(texte)
        if (MSG_PLACES_VIDES.any { t.contains(it) }) return true
        return !strict && RX_PLACES_ZERO.containsMatchIn(t)
    }

    fun dejaPrise(texte: String): Boolean {
        val t = Txt.norm(texte)
        return TEXTES_DEJA_PRISE.any { t.contains(it) }
    }

    fun limite(texte: String): Boolean = RX_LIMITE.containsMatchIn(texte)

    /** Type de la tâche d'après son texte, ou null si non supporté. */
    fun type(texte: String?): String? {
        if (texte.isNullOrBlank()) return null
        var t = Txt.norm(texte).take(240)
        t = RX_PSEUDO.replace(t, " ")
        if (RX_AUTRES_RESEAUX.containsMatchIn(t)) return null

        // Le titre de la mission prime sur les mots secondaires des consignes.
        // Une carte « Abonnement sur Instagram » ne doit pas être classée « comment »
        // parce qu'un autre texte visible contient le mot commentaire.
        val titre = t.substringBefore(" · ").substringBefore(" | ").take(100).trim()
        when {
            rx("^j'aime\\s+sur\\s+instagram\\b").containsMatchIn(titre) -> return "like"
            rx("^(commentaire|commenter|comment)\\s+sur\\s+instagram\\b").containsMatchIn(titre) -> return "comment"
            rx("^abonnement\\s+sur\\s+instagram\\b").containsMatchIn(titre) -> return "follow"
            rx("^(enregistrer|sauvegarder)\\s+sur\\s+instagram\\b").containsMatchIn(titre) -> return "save"
            rx("^(story|stories)\\s+sur\\s+instagram\\b").containsMatchIn(titre) -> return "story"
            rx("^(repost|republication)\\s+sur\\s+instagram\\b").containsMatchIn(titre) -> return "repost"
        }

        if (RX_COMMENT.containsMatchIn(t)) return "comment"
        if (RX_REPOST.containsMatchIn(t)) return "repost"
        if (RX_SAVE.containsMatchIn(t)) return "save"
        if (RX_STORY.containsMatchIn(t)) return "story"
        // "aimer" AVANT "voir" : "voir la publication puis aimer" reste un like.
        if (RX_LIKE.containsMatchIn(t)) return "like"
        if (RX_VUE.containsMatchIn(t)) return "vue"
        if (RX_FOLLOW.containsMatchIn(t)) return "follow"
        return null
    }

    fun typeActif(texte: String?, actifs: Set<String>): String? {
        val t = type(texte)
        return if (t != null && t in actifs) t else null
    }

    fun duree(texte: String): Int {
        val t = Txt.norm(texte)
        val h = rx("(\\d{1,2})\\s*(?:h\\b|heures?|hours?)").find(t)?.groupValues?.get(1)?.toInt() ?: 0
        var m = rx("(\\d{1,2})\\s*(?:min|minutes?)").find(t)?.groupValues?.get(1)?.toInt() ?: 0
        val s = rx("(\\d{1,3})\\s*(?:s\\b|sec(?:onde)?s?\\b|seconds?\\b)").find(t)?.groupValues?.get(1)?.toInt() ?: 0
        if (h > 0 && m == 0 && s == 0) {
            rx("\\d{1,2}\\s*h(?:eures?|hours?)?\\s*(\\d{1,2})\\b").find(t)?.let { m = it.groupValues[1].toInt() }
        }
        if (h > 0 || m > 0 || s > 0) return (h * 3600 + m * 60 + s).coerceIn(2, 14_400)
        if (rx("jusqu'[àa] la fin|en entier|enti[èe]rement|jusqu'au bout").containsMatchIn(t)) return 15
        return 5
    }

    /** Durée explicitement affichée par la plateforme (secondes), ou 0 si elle est illisible. */
    fun delaiLimite(texte: String?): Int {
        val t = Txt.norm(texte ?: "")
        if (!rx("limite|limit|restrict|restriction|restricted|blocked|bloqu|temporarily|try again|réessay|attendez|attendre|wait|disponible|available|reviendra|après|after").containsMatchIn(t)) return 0
        val h = rx("(\\d{1,2})\\s*(?:h\\b|heures?|hour)").find(t)
        val m = rx("(\\d{1,3})\\s*(?:min|minutes?)").find(t)
        if (h != null || m != null) {
            var minutes = m?.groupValues?.get(1)?.toInt() ?: 0
            if (m == null && h != null) {
                // "1 h 30" : les minutes suivent directement le "h"
                rx("\\d{1,2}\\s*h(?:eures?)?\\s*(\\d{1,2})\\b").find(t)?.let { minutes = it.groupValues[1].toInt() }
            }
            val total = (h?.groupValues?.get(1)?.toInt() ?: 0) * 3600 + minutes * 60
            return total.coerceIn(1, 4 * 3600)
        }
        val seconds = rx("(\\d{1,3})\\s*(?:s\\b|sec(?:onde)?s?\\b|seconds?\\b)").find(t)
        if (seconds != null) return seconds.groupValues[1].toInt().coerceIn(1, 4 * 3600)
        return 0
    }

    fun normaliserUrl(href: String?): String {
        var h = (href ?: "").trim()
        if (h.startsWith("//")) h = "https:$h"
        else if (h.startsWith("instagram.com") || h.startsWith("www.instagram.com")) h = "https://$h"
        try {
            val u = URI(h)
            if ((u.host ?: "").lowercase().contains("l.instagram.com")) {
                val q = u.rawQuery ?: ""
                for (part in q.split("&")) {
                    if (part.startsWith("u=")) {
                        return URLDecoder.decode(part.substring(2), "UTF-8")
                    }
                }
            }
        } catch (_: Exception) {
        }
        return h
    }

    fun analyserLien(href: String?): InstaLink? {
        val h = normaliserUrl(href)
        val uri = try {
            URI(h)
        } catch (_: Exception) {
            return null
        }
        if (!(uri.host ?: "").lowercase().contains("instagram.com")) return null
        val parts = (uri.path ?: "").split("/").filter { it.isNotEmpty() }
        if (parts.isEmpty()) return null
        val p0 = parts[0].lowercase()
        if (p0 == "stories" && parts.size >= 2) {
            return if (parts.size >= 3)
                InstaLink("https://www.instagram.com/stories/${parts[1]}/${parts[2]}/", "story", parts[1])
            else InstaLink("https://www.instagram.com/stories/${parts[1]}/", "story", parts[1])
        }
        if (parts.size >= 2 && p0 in SEGMENTS_PUBLICATION) {
            val seg = if (p0 == "reels") "reel" else p0
            return InstaLink("https://www.instagram.com/$seg/${parts[1]}/", "publication", null)
        }
        if (parts.size >= 3 && parts[1].lowercase() in SEGMENTS_PUBLICATION) {
            val s1 = parts[1].lowercase()
            val seg = if (s1 == "reels") "reel" else s1
            return InstaLink("https://www.instagram.com/${parts[0]}/$seg/${parts[2]}/", "publication", parts[0])
        }
        if (p0 in SEGMENTS_NON_PROFIL) return null
        return InstaLink("https://www.instagram.com/${parts[0]}/", "profil", parts[0])
    }

    /**
     * Construit le panneau à partir du texte lu à l'écran.
     * [liens] = adresses Instagram brutes trouvées, [commentaire] = texte à poster.
     */
    fun lirePanneau(
        texte: String,
        liens: List<String>,
        commentaire: String,
        champFichier: Boolean,
        boutons: List<String>,
    ): Panel {
        val t = Txt.norm(texte)
        var places: Int? = null
        var vides = MSG_PLACES_VIDES.any { t.contains(it) } || RX_PLACES_ZERO.containsMatchIn(t)
        RX_PLACES.find(texte)?.let {
            places = it.groupValues[1].toInt()
            if (places == 0) vides = true
        }
        val parses = ArrayList<InstaLink>()
        for (h in liens) {
            val info = analyserLien(h)
            if (info != null && info !in parses) parses.add(info)
        }
        val libelles = boutons.joinToString(" | ") { Txt.norm(it) }
        return Panel(
            texte = texte,
            tNorm = t,
            type = type(texte),
            preuve = champFichier || (RX_PREUVE.containsMatchIn(texte) && !RX_PREUVE_NEG.containsMatchIn(texte)),
            commentaire = commentaire.replace(Regex("\\s+"), " ").trim().trim('«', '»', '"', '“', '”', '\'').trim().take(300),
            duree = duree(texte),
            liens = parses,
            places = places,
            placesVides = vides,
            limite = RX_LIMITE.containsMatchIn(texte),
            limiteGlobale = RX_LIMITE_GLOBALE.containsMatchIn(texte),
            delaiLimite = delaiLimite(texte),
            continuer = rx("\\bcontinuer\\b").containsMatchIn(libelles),
            verifier = rx("\\bv[ée]rifier\\b").containsMatchIn(libelles),
        )
    }

    fun decrire(p: Panel?): String {
        if (p == null) return "panneau illisible"
        val m = ArrayList<String>()
        m.add("type=${p.type ?: "?"}")
        p.liens.firstOrNull()?.let { m.add("cible=" + it.href.substringAfter("instagram.com")) }
        m.add("preuve=" + if (p.preuve) "OUI" else "non")
        p.places?.let { m.add("places=$it") }
        if (p.commentaire.isNotEmpty()) m.add("commentaire=" + p.commentaire.take(40))
        if (p.type == "vue") m.add("duree=${p.duree}s")
        return m.joinToString(" | ")
    }

    fun estValide(p: Panel?): Boolean {
        if (p == null) return true
        if (p.placesVides) return false
        return p.type != null && p.liens.isNotEmpty()
    }

    fun construireActions(p: Panel?): List<Act> {
        if (p == null) return emptyList()
        val t = p.type
        val profils = p.liens.filter { it.kind == "profil" }
        val pubs = p.liens.filter { it.kind == "publication" }
        val stories = p.liens.filter { it.kind == "story" }
        val veutSuivre = RX_FOLLOW.containsMatchIn(p.tNorm)
        val actions = ArrayList<Act>()

        if (t == "story") {
            for (l in stories.ifEmpty { profils }) {
                actions.add(Act(l.href, "story", p.duree, l.pseudo))
            }
            return actions
        }
        val cible = pubs.firstOrNull() ?: profils.firstOrNull() ?: return emptyList()

        if (cible.kind == "profil") {
            actions.add(Act(cible.href, "follow", 0, cible.pseudo))
            if (pubs.isNotEmpty() && t in listOf("like", "comment", "save")) {
                actions.add(Act(pubs[0].href, t!!, p.duree, null))
            }
            return actions
        }
        if (t in listOf("like", "comment", "save", "repost", "vue")) {
            if (veutSuivre && profils.isNotEmpty()) {
                actions.add(Act(profils[0].href, "follow", 0, profils[0].pseudo))
            }
            actions.add(Act(cible.href, t!!, p.duree, null))
            return actions
        }
        actions.add(Act(cible.href, "follow", 0, cible.pseudo))
        return actions
    }

    // --- Libellés Instagram -------------------------------------------------
    val TEXTES_SUIVRE = setOf("suivre", "follow", "s'abonner", "suivre en retour", "follow back", "s'abonner en retour")
    val TEXTES_DEJA_SUIVI = setOf(
        "suivi", "suivi(e)", "following", "abonné", "abonnée", "abonné(e)",
        "demandé", "demandée", "demandé(e)", "requested",
    )
    val TEXTES_DEJA_ENREGISTRE = setOf(
        "supprimé des enregistrements", "retiré des enregistrements", "remove from saved", "unsave", "saved",
    )
    val TEXTES_ENREGISTRER = setOf("enregistrer", "save", "sauvegarder")
    val POPUPS_FERMER = setOf(
        "pas maintenant", "not now", "plus tard", "ne pas autoriser", "don't allow",
        "refuser", "decline", "non merci", "no thanks",
    )
    val MESSAGES_BLOCAGE = listOf(
        "action bloquée", "action blocked", "nous limitons certaines activités",
        "we restrict certain activity",
    )
    val MESSAGES_BLOCAGE_COURTS = listOf("try again later", "réessayer plus tard", "réessayez plus tard")

    private val RX_COMPTEUR_FIN = Regex("[\\s,.:;|·-]*\\d[\\d\\s., ]*(?:k|m|md|mil)?\\s*$")

    /** "aime" / "aimer" / null d'après le libellé d'un bouton cœur. */
    fun etatLike(label: String?): String? {
        if (label.isNullOrEmpty() || label.length > 40) return null
        val base = RX_COMPTEUR_FIN.replace(label, "").trim()
        if (base.isEmpty() || base.length > 30 || base.any { it.isDigit() }) return null
        if (rx("^(je n'aime plus|ne plus aimer|unlike|liked|vous aimez|you liked)\\b").containsMatchIn(base) ||
            rx("^aim[ée]e?$").containsMatchIn(base)
        ) return "aime"
        if (rx("^(j'aime|aimer|like)\\b").containsMatchIn(base)) return "aimer"
        return null
    }

    private val RX_SUIVRE_PREFIXE = rx("^(suivre|follow|s'abonner)\\b")

    fun etatFollow(label: String?, bouton: Boolean, idFollow: Boolean): String? {
        if (label.isNullOrEmpty() || label.length > 25 || label.any { it.isDigit() }) return null
        if (label in TEXTES_SUIVRE) return "suivre"
        if (label in TEXTES_DEJA_SUIVI && (bouton || idFollow)) return "suivi"
        if ((bouton || idFollow) && RX_SUIVRE_PREFIXE.containsMatchIn(label)) return "suivre"
        return null
    }

    /** Texte à poster : cherche une citation « ... » ou la ligne qui suit "Commentaire". */
    fun extraireCommentaire(lignes: List<String>): String {
        for (l in lignes) {
            val m = Regex("[«\"“](.{2,300}?)[»\"”]").find(l)
            if (m != null) return m.groupValues[1].trim()
        }
        for ((i, l) in lignes.withIndex()) {
            val n = Txt.norm(l)
            if (rx("^(commentaire|comment|texte (du|a|à) (poster|copier))\\b.{0,40}:?$").containsMatchIn(n) && i + 1 < lignes.size) {
                val suivant = lignes[i + 1].trim()
                if (suivant.isNotEmpty() && suivant.length < 400) return suivant
            }
        }
        return ""
    }
}
