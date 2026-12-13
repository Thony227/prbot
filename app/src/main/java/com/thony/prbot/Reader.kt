package com.thony.prbot

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo

/** Un élément de l'écran (copie légère d'un AccessibilityNodeInfo). */
class N(
    val idx: Int,
    val parent: Int,
    val depth: Int,
    val pkg: String,
    val cls: String,
    val id: String,
    val text: String,
    val desc: String,
    val url: String,
    val clickable: Boolean,
    val selected: Boolean,
    val checked: Boolean,
    val enabled: Boolean,
    val editable: Boolean,
    val r: Rect,
    val info: AccessibilityNodeInfo?,
) {
    val t: String = Txt.norm(text)
    val d: String = Txt.norm(desc)
    val cx: Int get() = r.centerX()
    val cy: Int get() = r.centerY()
    val w: Int get() = r.width()
    val h: Int get() = r.height()
    val buttonLike: Boolean get() = clickable || cls.contains("button")
    val label: String get() = if (t.isNotEmpty()) t else d
}

/** Photo de l'écran actif : liste aplatie des éléments visibles. */
class Snap(val pkg: String, sourceNodes: List<N>) {
    /*
     * Les index externes ne sont pas toujours contigus après fusion OCR/accessibilité.
     * On reconstruit systématiquement un arbre dont idx == position dans nodes.
     * Cela empêche sub()/children()/descendants() d'accéder hors limites.
     */
    val nodes: List<N>
    private val kids: Array<MutableList<Int>>
    private val cache = HashMap<Int, String>()

    init {
        val remap = HashMap<Int, Int>(sourceNodes.size)
        sourceNodes.forEachIndexed { position, node -> remap[node.idx] = position }
        nodes = sourceNodes.mapIndexed { position, node ->
            N(
                idx = position,
                parent = remap[node.parent] ?: -1,
                depth = node.depth,
                pkg = node.pkg,
                cls = node.cls,
                id = node.id,
                text = node.text,
                desc = node.desc,
                url = node.url,
                clickable = node.clickable,
                selected = node.selected,
                checked = node.checked,
                enabled = node.enabled,
                editable = node.editable,
                r = Rect(node.r),
                info = node.info,
            )
        }
        kids = Array(nodes.size) { mutableListOf() }
        for (node in nodes) {
            if (node.parent in nodes.indices) kids[node.parent].add(node.idx)
        }
    }

    /** Texte brut de l'élément et de tous ses descendants. */
    fun sub(i: Int): String {
        cache[i]?.let { return it }
        val n = nodes[i]
        val sb = StringBuilder()
        val own = if (n.text.isNotEmpty()) n.text else n.desc
        if (own.isNotEmpty()) sb.append(own)
        for (c in kids[i]) {
            val s = sub(c)
            if (s.isNotEmpty()) {
                if (sb.isNotEmpty()) sb.append(' ')
                sb.append(s)
            }
        }
        val res = sb.toString()
        cache[i] = res
        return res
    }

    fun subNorm(i: Int): String = Txt.norm(sub(i))

    fun children(i: Int): List<Int> = kids[i]

    /** Tous les descendants (sans l'élément lui-même). */
    fun descendants(i: Int): List<N> {
        val out = ArrayList<N>()
        val stack = ArrayDeque<Int>()
        stack.addAll(kids[i].reversed())
        while (stack.isNotEmpty()) {
            val c = stack.removeLast()
            out.add(nodes[c])
            stack.addAll(kids[c].reversed())
        }
        return out
    }

    /** Lignes de texte (une par élément feuille) dans l'ordre de lecture. */
    fun lines(i: Int): List<String> {
        val res = ArrayList<String>()
        for (n in listOf(nodes[i]) + descendants(i)) {
            val own = if (n.text.isNotEmpty()) n.text else n.desc
            if (own.isNotBlank() && (kids[n.idx].isEmpty() || n.text.isNotEmpty())) res.add(own.trim())
        }
        return res.distinct()
    }

    fun isInside(i: Int, ancestor: Int): Boolean {
        var c = i
        var guard = 0
        while (c >= 0 && guard < 100) {
            if (c == ancestor) return true
            c = nodes[c].parent
            guard++
        }
        return false
    }

    fun allText(): String = nodes.joinToString(" ") { if (it.text.isNotEmpty()) it.text else it.desc }
}

object Reader {
    private const val MAX_NODES = 3000
    private const val MAX_DEPTH = 80

    fun snapshot(root: AccessibilityNodeInfo): Snap {
        val out = ArrayList<N>(300)
        walk(root, -1, 0, out)
        return Snap((root.packageName ?: "").toString(), out)
    }

    private fun walk(info: AccessibilityNodeInfo, parent: Int, depth: Int, out: ArrayList<N>) {
        if (out.size >= MAX_NODES || depth > MAX_DEPTH) return
        if (!info.isVisibleToUser) return
        val r = Rect()
        info.getBoundsInScreen(r)
        val idx = out.size
        out.add(
            N(
                idx = idx,
                parent = parent,
                depth = depth,
                pkg = (info.packageName ?: "").toString(),
                cls = (info.className ?: "").toString().lowercase(),
                id = (info.viewIdResourceName ?: "").lowercase(),
                text = (info.text ?: "").toString(),
                desc = (info.contentDescription ?: "").toString(),
                url = urlOf(info),
                clickable = info.isClickable,
                selected = info.isSelected,
                checked = info.isChecked,
                enabled = info.isEnabled,
                editable = info.isEditable,
                r = r,
                info = info,
            )
        )
        for (i in 0 until info.childCount) {
            val c = info.getChild(i) ?: continue
            walk(c, idx, depth + 1, out)
        }
    }

    /** Chrome expose parfois l'adresse d'un lien dans les "extras" du noeud. */
    private fun urlOf(info: AccessibilityNodeInfo): String {
        return try {
            val ex = info.extras ?: return ""
            if (ex.isEmpty) return ""
            for (k in ex.keySet()) {
                @Suppress("DEPRECATION")
                val v = ex.get(k)?.toString() ?: continue
                if (v.startsWith("http", ignoreCase = true) || v.contains("instagram.com")) return v
            }
            ""
        } catch (_: Throwable) {
            ""
        }
    }

    /** Texte complet d'un écran, pour le diagnostic. */
    fun dump(s: Snap): String {
        val sb = StringBuilder()
        sb.append("PACKAGE ${s.pkg} — ${s.nodes.size} éléments\n")
        for (n in s.nodes) {
            sb.append("  ".repeat(minOf(n.depth, 12)))
            sb.append(n.cls.substringAfterLast('.'))
            if (n.id.isNotEmpty()) sb.append(" #").append(n.id.substringAfterLast('/'))
            if (n.text.isNotEmpty()) sb.append(" T=\"").append(n.text.replace("\n", "\\n").take(120)).append('"')
            if (n.desc.isNotEmpty()) sb.append(" D=\"").append(n.desc.replace("\n", "\\n").take(120)).append('"')
            val fl = ArrayList<String>()
            if (n.clickable) fl.add("clic")
            if (n.selected) fl.add("sel")
            if (n.checked) fl.add("chk")
            if (n.editable) fl.add("edit")
            if (!n.enabled) fl.add("off")
            if (fl.isNotEmpty()) sb.append(" [").append(fl.joinToString(",")).append(']')
            sb.append(" @").append(n.r.left).append(',').append(n.r.top).append(',')
                .append(n.r.right).append(',').append(n.r.bottom)
            if (n.url.isNotEmpty()) sb.append(" URL=").append(n.url.take(150))
            sb.append('\n')
        }
        return sb.toString()
    }
}
