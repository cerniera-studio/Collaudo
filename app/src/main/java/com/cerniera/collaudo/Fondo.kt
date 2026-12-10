package com.cerniera.collaudo

/**
 * Fino in fondo ("all the way to the end", 10 Dec 2026). At rest a shape shows only its first
 * screenful, so rows lower down were never checked (the first walks missed Fold Taskbar's switches on
 * the turned cover this way). Now, once the shape at rest is taken, every list in it is scrolled to
 * its end a screenful at a time, each screenful read and checked, and the list put back at the top.
 *
 * The row cut by the list's leading edge after each scroll is brought fully into view first, so no
 * row falls between two screenfuls half shown in both. A fault already found in this shape isn't
 * counted again lower down. This part is plain Kotlin, tested on the build machine; the scrolling
 * itself is in [Probe].
 */
object Fondo {
    /** At most this many lists in one shape... */
    const val MAX_LISTS = 6
    /** ...and this many screenfuls of one list (a feed never ends). */
    const val MAX_SCREENS = 24
    /** A view at the leading edge covering more of the list than this is its content, not a row. */
    const val ROW_SHARE = 0.6f

    /** A list in view at rest: by key, where it sits, and whether it scrolls sideways. */
    data class Scroller(val key: String, val box: Box, val sideways: Boolean)

    /** A view touching the edge of the list it scrolls in, so perhaps only partly in view. */
    data class Edge(val key: String, val box: Box, val list: String)

    private fun seen(f: Finding) = "${f.kind.name}|${f.key}"

    /** Remembers what was found at rest, so it isn't counted again lower down. */
    fun remember(found: List<Finding>, seen: MutableSet<String>) { found.forEach { seen += seen(it) } }

    /** The faults on this screenful not yet found in the shape, numbered with the screenful. */
    fun fresh(found: List<Finding>, seen: MutableSet<String>, page: Int): List<Finding> =
        found.filter { seen.add(seen(it)) }.map { it.copy(page = page) }

    /** The order lists are read in: those that scroll down first, the largest first; sideways strips after. */
    fun order(lists: List<Scroller>): List<Scroller> =
        lists.filter { !it.box.empty }.sortedWith(compareBy<Scroller> { it.sideways }.thenByDescending { it.box.area }).take(MAX_LISTS)

    /**
     * The views inside a list and where they sit. The same twice running means the list didn't move:
     * its end (with places as well as keys, so a list of rows that read alike still counts as moving).
     */
    fun inView(nodes: List<Node>, list: Box): Set<String> = nodes.filter { !it.box.empty && list.contains(it.box, 2) }.map { "${it.key}@${it.box.l},${it.box.t}" }.toSet()

    /**
     * The row cut by the list's leading edge (the top, or the start of a sideways strip), to be brought
     * fully into view: the largest view touching that edge that isn't the list's own content (which
     * touches both edges or fills most of it).
     */
    fun lead(edges: List<Edge>, list: Scroller): Edge? {
        val b = list.box
        return edges.filter { e ->
            e.list == list.key && !e.box.empty && e.box.area < b.area * ROW_SHARE &&
                if (list.sideways) e.box.l <= b.l + 2 && e.box.r < b.r - 2 else e.box.t <= b.t + 2 && e.box.b < b.b - 2
        }.maxByOrNull { it.box.area }
    }

    /** A row brought fully into view: it and everything inside it are checked in full, edge or not. */
    fun whole(nodes: List<Node>, key: String): List<Node> {
        val ids = HashSet<Int>()
        // Nodes are listed parents first, so one pass finds every view inside the row
        return nodes.map { n ->
            if (n.key == key || n.parent in ids) { ids += n.id; if (n.atScrollEdge) n.copy(atScrollEdge = false) else n } else n
        }
    }
}
