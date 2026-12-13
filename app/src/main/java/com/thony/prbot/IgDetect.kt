package com.thony.prbot

/** Lecture de l'écran Instagram : portage des fonctions detecter_* de prsocial_bot.py. */
class IgDetect(private val pkg: String, private val w: Int, private val h: Int) {

    private fun ok(e: N) = e.pkg == pkg && e.cy > 0

    fun zone(ns: List<N>): IntArray {
        var z: IntArray? = null
        for (e in ns) {
            if (e.pkg != pkg) continue
            z = if (z == null) intArrayOf(e.r.left, e.r.top, e.r.right, e.r.bottom)
            else intArrayOf(minOf(z[0], e.r.left), minOf(z[1], e.r.top), maxOf(z[2], e.r.right), maxOf(z[3], e.r.bottom))
        }
        return z?.let { intArrayOf(maxOf(0, it[0]), maxOf(0, it[1]), minOf(w, it[2]), minOf(h, it[3])) }
            ?: intArrayOf(0, 0, w, h)
    }

    fun present(ns: List<N>) = ns.any { it.pkg == pkg }

    /** ("suivre" | "suivi" | null, élément) */
    fun follow(ns: List<N>): Pair<String?, N?> {
        var best: Triple<Int, Int, Pair<String, N>>? = null
        for (e in ns) {
            if (!ok(e)) continue
            val bouton = e.clickable || e.cls.contains("button")
            val id = e.id
            val idFollow = id.contains("follow") && id.contains("button") &&
                listOf("count", "text", "label", "stat").none { id.contains(it) }
            for (label in listOf(e.t, e.d)) {
                val etat = Tasks.etatFollow(label, bouton, idFollow)
                if (etat != null) {
                    val c = Triple(e.cy, e.cx, etat to e)
                    if (best == null || c.first < best.first || (c.first == best.first && c.second < best.second)) best = c
                    break
                }
            }
        }
        return best?.let { it.third.first to it.third.second } ?: (null to null)
    }

    private class LikeCand(val horsMedia: Int, val prio: Int, val y: Int, val x: Int, val etat: String, val n: N)

    /** ("aimer" | "aime" | null, élément) */
    fun like(ns: List<N>): Pair<String?, N?> {
        val zone = zone(ns)
        val cands = ArrayList<LikeCand>()
        for (e in ns) {
            if (!ok(e) || e.id.contains("notification")) continue
            val id = e.id
            val idLike = id.contains("like") &&
                listOf("count", "text", "label", "likes", "liker", "comment").none { id.contains(it) }
            var etat = Tasks.etatLike(e.t) ?: Tasks.etatLike(e.d)
            val ressembleBouton = e.clickable || e.cls.contains("button") || e.cls.contains("imageview") || idLike
            var faible = false
            if (etat != null && !ressembleBouton) {
                if (e.desc.isNotEmpty() && Tasks.etatLike(e.d) == etat &&
                    e.w in 25..(0.45 * w).toInt() && e.h in 25..(0.2 * h).toInt()
                ) faible = true else etat = null
            }
            if (etat == null && idLike) etat = if (e.selected || e.checked) "aime" else "aimer"
            if (etat == "aimer" && (e.selected || e.checked)) etat = "aime"
            if (etat == null) continue
            val hors = if (e.cy in (zone[1] - 40)..(zone[3] + 40)) 0 else 1
            val prio = if (idLike && id.contains("button")) 0 else if (faible) 2 else 1
            cands.add(LikeCand(hors, prio, e.cy, e.cx, etat, e))
        }
        val best = cands.sortedWith(
            compareBy<LikeCand>({ it.horsMedia }, { it.prio }, { it.y }, { it.x })
        ).firstOrNull() ?: return null to null
        return best.etat to best.n
    }

    fun save(ns: List<N>): Pair<String?, N?> {
        for (e in ns) {
            if (!ok(e)) continue
            for (label in listOf(e.t, e.d)) {
                if (label.isEmpty()) continue
                if (label in Tasks.TEXTES_DEJA_ENREGISTRE) return "enregistre" to e
                if (label in Tasks.TEXTES_ENREGISTRER) return "enregistrer" to e
            }
        }
        return null to null
    }

    fun messageButton(ns: List<N>): Boolean {
        for (e in ns) {
            if (!ok(e) || e.cy > h * 0.45) continue
            for (label in listOf(e.t, e.d)) {
                if (label in setOf("message", "envoyer un message", "message direct")) return true
            }
        }
        return false
    }

    fun commentField(ns: List<N>): N? {
        ns.firstOrNull { ok(it) && it.editable }?.let { return it }
        for (e in ns) {
            if (!ok(e)) continue
            for (label in listOf(e.t, e.d)) {
                if (label in setOf("ajouter un commentaire", "add a comment") ||
                    label.startsWith("ajouter un commentaire") || label.startsWith("add a comment")
                ) return e
            }
        }
        return null
    }

    fun commentBubble(ns: List<N>): N? {
        for (e in ns) {
            if (!ok(e)) continue
            if (e.label in setOf("commenter", "comment", "commentaires", "comments") ||
                (e.id.contains("comment") && e.buttonLike && !e.id.contains("count") && !e.id.contains("text"))
            ) return e
        }
        return null
    }

    fun publishButton(ns: List<N>): N? {
        for (e in ns) {
            if (!ok(e)) continue
            for (label in listOf(e.t, e.d)) {
                if (label in setOf("publier", "post", "envoyer", "send")) return e
            }
        }
        return null
    }

    fun shareButton(ns: List<N>): N? {
        for (e in ns) {
            if (!ok(e)) continue
            if (e.label in setOf("partager", "share") || (e.id.contains("share") && e.buttonLike)) return e
        }
        return null
    }

    fun mediaVisible(ns: List<N>): Boolean {
        for (e in ns) {
            if (e.pkg != pkg) continue
            if (e.w < w * 0.6 || e.h < h * 0.15 || e.h > h * 0.85) continue
            val id = e.id
            if (listOf("avatar", "profile_picture", "button", "icon").any { id.contains(it) }) continue
            if (e.cls.contains("imageview") ||
                listOf("photo", "media", "video", "zoomable", "carousel", "image").any { id.contains(it) }
            ) return true
        }
        return false
    }

    /** Centre de la zone média, pour le double-appui "j'aime". */
    fun mediaCenter(ns: List<N>, reel: Boolean, attempt: Int = 0): Pair<Int, Int> {
        val z = zone(ns)
        var cx1 = z[0]; var cy1 = z[1]; var cx2 = z[2]; var cy2 = z[3]
        var fractions = if (reel) listOf(0.45, 0.6, 0.3, 0.75) else listOf(0.4, 0.3, 0.5, 0.2)
        if (!reel) {
            var bestArea = 0
            var best: N? = null
            for (e in ns) {
                if (e.pkg != pkg) continue
                if (e.w < (z[2] - z[0]) * 0.6 || e.h < (z[3] - z[1]) * 0.15 || e.h > (z[3] - z[1]) * 0.85) continue
                val id = e.id
                if (listOf("avatar", "profile_picture", "button", "icon").any { id.contains(it) }) continue
                val media = e.cls.contains("imageview") ||
                    listOf("photo", "media", "video", "zoomable", "carousel", "image").any { id.contains(it) }
                if (media && e.w * e.h > bestArea) {
                    best = e
                    bestArea = e.w * e.h
                }
            }
            if (best != null) {
                cx1 = best.r.left; cy1 = best.r.top; cx2 = best.r.right; cy2 = best.r.bottom
                fractions = listOf(0.6, 0.8, 0.4, 0.9, 0.25)
            }
        }
        val fx = listOf(0.5, 0.3, 0.7)
        val pts = ArrayList<Pair<Int, Int>>()
        for (ry in fractions) for (rx in fx) {
            val x = (cx1 + (cx2 - cx1) * rx).coerceIn((z[0] + 20).toDouble(), (z[2] - 20).toDouble())
            val y = (cy1 + (cy2 - cy1) * ry).coerceIn((z[1] + 80).toDouble(), (z[3] - 80).toDouble())
            pts.add(x.toInt() to y.toInt())
        }
        return pts[attempt % pts.size]
    }

    private val rxNombre = Regex("^(\\d[\\d\\s., ]*)$")

    /** Compteur de J'aime situé à droite du cœur. */
    fun likeCounter(ns: List<N>, like: N?): Int? {
        if (like == null) return null
        var best: Pair<Int, Int>? = null
        for (e in ns) {
            if (e.pkg != pkg) continue
            val m = rxNombre.find(e.t.ifEmpty { e.d }) ?: continue
            if (Math.abs(e.cy - like.cy) > 60 || e.cx <= like.cx || e.cx > like.cx + 220) continue
            val digits = m.groupValues[1].filter { it.isDigit() }
            if (digits.isEmpty() || digits.length > 9) continue
            val dx = e.cx - like.cx
            if (best == null || dx < best.first) best = dx to digits.toInt()
        }
        return best?.second
    }

    fun blocked(ns: List<N>): Boolean {
        return ns.any { e ->
            listOf(e.t, e.d).any { label ->
                label.isNotEmpty() && (
                    Tasks.MESSAGES_BLOCAGE.any { label.contains(it, ignoreCase = true) } ||
                    (label.length <= 70 && Tasks.MESSAGES_BLOCAGE_COURTS.any { label.contains(it, ignoreCase = true) })
                )
            }
        }
    }

    /** Texte de la fenêtre de restriction et de ses éléments voisins, sans lire toute la légende. */
    fun blockText(ns: List<N>): String {
        val anchors = ns.filter { e ->
            listOf(e.t, e.d).any { label ->
                label.isNotEmpty() && (
                    Tasks.MESSAGES_BLOCAGE.any { label.contains(it, ignoreCase = true) } ||
                    (label.length <= 70 && Tasks.MESSAGES_BLOCAGE_COURTS.any { label.contains(it, ignoreCase = true) })
                )
            }
        }
        if (anchors.isEmpty()) return ""
        val selected = HashSet<Int>()
        for (anchor in anchors) {
            selected.add(anchor.idx)
            if (anchor.parent >= 0) {
                selected.add(anchor.parent)
                ns.filter { it.parent == anchor.parent }.forEach { selected.add(it.idx) }
            }
            ns.filter { it.parent == anchor.idx }.forEach { selected.add(it.idx) }
        }
        return ns.filter { it.idx in selected }
            .flatMap { listOf(it.t, it.d) }
            .filter { it.isNotBlank() }
            .distinct()
            .joinToString(" ")
    }

    fun loginScreen(ns: List<N>): Boolean =
        ns.any { it.pkg == pkg && (it.t in setOf("mot de passe", "password") || it.d in setOf("mot de passe", "password")) }

    fun popup(ns: List<N>): N? {
        for (e in ns) {
            if (!(e.clickable || e.cls.contains("button"))) continue
            for (label in listOf(e.t, e.d)) if (label in Tasks.POPUPS_FERMER) return e
        }
        return null
    }

    fun buttonsSummary(ns: List<N>, max: Int = 10): String {
        val seen = ArrayList<String>()
        for (e in ns) {
            val l = e.label
            if (l.isNotEmpty() && e.buttonLike && l.take(30) !in seen) seen.add(l.take(30))
        }
        return if (seen.isEmpty()) "(aucun bouton lu)" else seen.take(max).joinToString(" | ")
    }

    fun textOf(ns: List<N>): String =
        ns.filter { it.pkg == pkg }.joinToString(" ") { it.t + " " + it.d }
}
