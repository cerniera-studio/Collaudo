package com.cerniera.collaudo

import kotlin.math.abs
import kotlin.math.hypot

/** Why a finding was set aside. [LATER] lasts only until a newer build is walked. */
enum class Reason(val word: String, val means: String) {
    MEANT("Meant", "The app is meant to be like this. Quiet until it gets worse."),
    FALSE_ALARM("False alarm", "Collaudo is wrong about it. Quiet until it gets worse."),
    LATER("Later", "True, but not now. It comes back on the next build."),
}

/** How a finding stood when it was judged, in one shape: where, how bad ([Finding.bad]) and in what words. */
data class Mark(val box: Box, val density: Float, val page: Int, val bad: Float, val detail: String)

/** A finding Mechack has judged and set aside, in the shapes it was seen in then. */
data class Judged(
    val id: Long, val pkg: String, val title: String,
    val kind: Kind, val key: String, val label: String,
    val reason: Reason, val words: String,
    /** The build it was judged on. */
    val build: Long,
    val marks: Map<Shape, Mark>,
) {
    /** "False alarm: wraps normally". */
    val says get() = reason.word + if (words.isBlank()) "" else ": $words"
}

/** Where a finding stands against the walk before. In the order a walk tells them. */
enum class Standing(val word: String) {
    NEW("New"),
    /** Set aside once, and back: it got worse, reached another shape, or was only put off. */
    BACK("Came back"),
    /** There now, with nothing to hold it against: that shape (or that far down it) wasn't walked before. */
    OPEN("Not compared"),
    STILL("Still there"),
    GONE("Gone"),
    ASIDE("Set aside");

    /** Asks to be looked at: everything but what is gone and what was set aside. */
    val asks get() = this != GONE && this != ASIDE
}

/** One finding in one shape: as it is now, as it was, or both. [why] is said only of one that came back. */
data class Spot(val shape: Shape, val now: Finding?, val was: Finding?, val why: String? = null, val judged: Judged? = null, val worse: Boolean = false)

/** One finding across the shapes where it stands the same: one bug reads as one bug, not five. */
data class Entry(val standing: Standing, val kind: Kind, val key: String, val label: String, val spots: List<Spot>) {
    val id get() = "${standing.name}|${kind.name}|$key"
    val shapes get() = spots.map { it.shape }
    fun at(s: Shape) = spots.firstOrNull { it.shape == s }
    val judged get() = spots.firstNotNullOfOrNull { it.judged }
    val worse get() = spots.any { it.worse }
    /** What it was called before, where the words changed but the view didn't. */
    val wasCalled get() = spots.firstNotNullOfOrNull { s -> s.was?.label?.takeIf { s.now != null && it != s.now.label } }
    /** The same words in every shape, or null where they differ from shape to shape. */
    val detail get() = spots.map { (it.now ?: it.was)!!.detail }.distinct().singleOrNull()
    val whys get() = spots.mapNotNull { it.why }.distinct()
}

/** A walk held against the one before. */
data class Compared(
    val run: Run,
    /** The walk it is held against, or null for the first walk of the app. */
    val then: Run?,
    val entries: List<Entry>,
    /** What couldn't be compared, each in plain words ("Half-folded: not walked last time"). */
    val left: List<String>,
) {
    fun of(s: Standing) = entries.filter { it.standing == s }
    fun count(s: Standing) = entries.count { it.standing == s }
    /** Findings that ask to be looked at, each counted once however many shapes it is in. */
    val asking get() = entries.count { it.standing.asks }
    /** How a finding stands in one shape of this walk. */
    private val standings: Map<Triple<Shape, Kind, String>, Standing> =
        entries.flatMap { e -> e.spots.mapNotNull { s -> s.now?.let { Triple(s.shape, it.kind, it.key) to e.standing } } }.toMap()
    fun standing(s: Shape, f: Finding) = standings[Triple(s, f.kind, f.key)] ?: Standing.OPEN
    /** Shapes walked to the end whose every finding was set aside, with how many: never plainly clean. */
    val cleanButAside: Map<Shape, Int> get() = run.shots
        .filter { s -> s.findings.isNotEmpty() && s.picture != null && s.lower?.interrupted != true && s.findings.all { standing(s.shape, it) == Standing.ASIDE } }
        .associate { it.shape to it.findings.size }

    /** "4 gone, 1 new, 2 still there", with what came back, couldn't be compared or was set aside. */
    val words: String get() {
        val parts = ArrayList<String>()
        fun add(n: Int, w: String) { if (n > 0) parts += "$n $w" }
        if (then == null) add(asking, "to look at") else {
            add(count(Standing.NEW), "new"); add(count(Standing.BACK), "came back"); add(count(Standing.GONE), "gone")
            add(count(Standing.STILL), "still there"); add(count(Standing.OPEN), "not compared")
        }
        if (parts.isEmpty()) parts += if (run.shots.isEmpty()) "nothing walked" else if (count(Standing.ASIDE) > 0) "nothing else to look at" else if (run.gaps) "nothing found in the widgets read" else "clean in every shape walked"
        add(count(Standing.ASIDE), "set aside")
        return parts.joinToString(", ")
    }

    /** "since build 60", or for two walks of one build, "since the walk before". */
    val since: String? get() = then?.let { if (it.version != run.version && !run.home) "since build ${it.version}" else "since the walk before" }
}

/**
 * Riscontro (20 Dec 2026): "a check of one thing against another". Each walk is held against the last
 * walk of the same app on an older build, shape by shape: new, gone, still there. A finding judged and
 * set aside stays quiet until it gets worse or turns up in another shape.
 *
 * Plain Kotlin, tested on the build machine. The care is in the matching: a view with no id is known
 * only by its class and words, so a clock, a count or a reworded button would read as one gone and one
 * new. What isn't matched by name is matched by place.
 */
object Riscontro {
    /** Two boxes sharing this much of their joint area are the same place. */
    const val SAME_PLACE = 0.6f
    /** A tap target must lose more than this, in dp, to count as worse... */
    const val WORSE_DP = 1f
    /** ...and anything else this many points of itself (a word more or less is not worse). */
    const val WORSE_SHARE = 5f
    /** A stutter must gain this many ms of lateness a second: two glides of one build differ by less than a fault does. */
    const val WORSE_STUTTER = 10f

    private val NUMBERED = Regex("#\\d+$")
    /** The key without its place among views that read alike ("Toggle:Switch#3"). */
    fun base(key: String) = key.replace(NUMBERED, "")
    private fun hasId(key: String) = ":id/" in key
    /** Known by an id or by words; a wordless view with no id is known only by where it sits. */
    private fun named(key: String) = hasId(key) || base(key).substringAfter(':', "").isNotBlank()
    private fun kindOfView(key: String) = key.substringBefore(':')

    /** The walk [run] is held against: the last one of the app on an older build, or else simply the one before. */
    fun before(run: Run, runs: List<Run>): Run? {
        val earlier = runs.filter { it.pkg == run.pkg && it.id < run.id && it.shots.isNotEmpty() }
        return earlier.filter { it.version < run.version }.maxByOrNull { it.id } ?: earlier.maxByOrNull { it.id }
    }

    /**
     * The walks to keep, from the newest [keep] in all. First, for every app: its newest walk, the one
     * before it, and the one it is held against (three walks of one build must not push out the last build's).
     */
    fun keep(runs: List<Run>, keep: Int): Set<Long> {
        val newest = runs.sortedByDescending { it.id }
        val out = LinkedHashSet<Long>()
        newest.groupBy { it.pkg }.values.forEach { own ->
            own.take(2).forEach { out += it.id }
            before(own.first(), own)?.let { out += it.id }
        }
        for (r in newest) { if (out.size >= keep) break; out += r.id }
        return out
    }

    /** How bad a finding is, in its own kind's measure; a walk kept from before this was measured has only sizes. */
    fun bad(f: Finding, density: Float): Float = if (!f.bad.isNaN()) f.bad else if (f.kind == Kind.SMALL) Rules.short(f.box, density) else Float.NaN

    private fun worse(kind: Kind, now: Float, then: Float) = !now.isNaN() && !then.isNaN() && now - then > when (kind) { Kind.SMALL -> WORSE_DP; Kind.STUTTER -> WORSE_STUTTER; else -> WORSE_SHARE }

    /** How much of their joint area two boxes share, in dp, so a change of display size doesn't move everything. */
    private fun sharing(a: Box, da: Float, b: Box, db: Float): Float {
        if (a.empty || b.empty) return 0f
        val k = da / db
        val l = maxOf(a.l.toFloat(), b.l * k); val t = maxOf(a.t.toFloat(), b.t * k)
        val r = minOf(a.r.toFloat(), b.r * k); val bt = minOf(a.b.toFloat(), b.b * k)
        if (r <= l || bt <= t) return 0f
        val both = (r - l) * (bt - t)
        return both / (a.area + b.area * k * k - both)
    }

    private fun apart(a: Box, da: Float, b: Box, db: Float): Float =
        hypot((a.l + a.r) / 2f / da - (b.l + b.r) / 2f / db, (a.t + a.b) / 2f / da - (b.t + b.b) / 2f / db)

    /**
     * How surely two findings are the same one: 0 for not at all. The same name in the same place is
     * surest; then the same name that has moved; then, for views with no id, the same place under other
     * words. A wordless view must be in the same place.
     */
    private fun likeness(kindA: Kind, keyA: String, boxA: Box, dA: Float, pageA: Int, kindB: Kind, keyB: String, boxB: Box, dB: Float, pageB: Int): Int {
        if (kindA != kindB) return 0
        // Home pages and the cards of a stack come round in no fixed order: a widget is itself on any of them
        val widget = Hang.widgetOf(keyA)
        val here = (pageA == pageB || (widget != null && widget == Hang.widgetOf(keyB))) && sharing(boxA, dA, boxB, dB) >= SAME_PLACE
        val alike = base(keyA) == base(keyB)
        return when {
            alike && here -> 4
            alike && named(keyA) && keyA == keyB -> 3
            alike && named(keyA) -> 2
            here && !hasId(keyA) && !hasId(keyB) && kindOfView(keyA) == kindOfView(keyB) -> 1
            else -> 0
        }
    }

    /** Pairs the findings of one shape in two walks, the surest first, then the nearest; each is used once. */
    private fun pairs(now: Shot, then: Shot): Map<Finding, Finding> {
        data class P(val a: Int, val b: Int, val sure: Int, val far: Float)
        val all = ArrayList<P>()
        now.findings.forEachIndexed { i, a -> then.findings.forEachIndexed { j, b ->
            val s = likeness(a.kind, a.key, a.box, now.density, a.page, b.kind, b.key, b.box, then.density, b.page)
            if (s > 0) all += P(i, j, s, apart(a.box, now.density, b.box, then.density) + 1000f * abs(a.page - b.page))
        } }
        val usedA = HashSet<Int>(); val usedB = HashSet<Int>()
        val out = java.util.IdentityHashMap<Finding, Finding>()
        all.sortedWith(compareByDescending<P> { it.sure }.thenBy { it.far }).forEach { p ->
            if (p.a !in usedA && p.b !in usedB) { usedA += p.a; usedB += p.b; out[now.findings[p.a]] = then.findings[p.b] }
        }
        return out
    }

    private class Ruling(val judged: Judged, val quiet: Boolean, val why: String?)

    /** What was judged before, laid on one shape of a walk: each judgement speaks for at most one finding in it. */
    private fun rulings(run: Run, shot: Shot, judged: List<Judged>): Map<Finding, Ruling> {
        val out = java.util.IdentityHashMap<Finding, Ruling>()
        // Those that know this shape first, so one judged here is never taken by one judged elsewhere
        for (j in judged.filter { it.pkg == run.pkg }.sortedByDescending { shot.shape in it.marks }) {
            val m = j.marks[shot.shape]
            val f = shot.findings.filter { it !in out.keys && it.kind == j.kind }.map { f ->
                f to if (m != null) likeness(f.kind, f.key, f.box, shot.density, f.page, j.kind, j.key, m.box, m.density, m.page)
                    // In a shape it wasn't judged in, only the very same name will do
                    else if (named(j.key) && f.key == j.key) 1 else 0
            }.filter { it.second > 0 }.maxWithOrNull(compareBy<Pair<Finding, Int>> { it.second }.thenBy { p -> m?.let { -apart(p.first.box, shot.density, it.box, it.density) } ?: 0f })?.first ?: continue
            val was = j.reason.word.lowercase()
            out[f] = when {
                j.reason == Reason.LATER && run.version > j.build -> Ruling(j, false, "Put off on build ${j.build}")
                m == null -> Ruling(j, false, "Set aside as $was, but not in this shape")
                worse(f.kind, bad(f, shot.density), m.bad) -> Ruling(j, false, "Worse than when set aside as $was: was ${m.detail}")
                else -> Ruling(j, true, null)
            }
        }
        return out
    }

    /** Was every list in this shape read to its end? Lower down, a finding can only be new or gone against a shape that was. */
    private fun deep(s: Shot) = s.lower != null && !s.lower.interrupted && s.lower.stopped == null

    fun compare(run: Run, runs: List<Run>, judged: List<Judged>): Compared = hold(run, before(run, runs), judged)

    fun hold(run: Run, then: Run?, judged: List<Judged>): Compared {
        val spots = ArrayList<Pair<Standing, Spot>>()
        val left = ArrayList<String>()
        for (shape in Shape.entries) {
            val now = run.shot(shape); val old = then?.shot(shape)
            if (now == null) {
                if (old != null) left += "${shape.title}: not walked this time"
                continue
            }
            val ruled = rulings(run, now, judged)
            if (then != null && old == null) left += "${shape.title}: not walked last time"
            val pair = old?.let { pairs(now, it) }.orEmpty()
            var unsureNow = 0
            // Cornice: a widget not read in one of the walks has nothing to be held against
            fun read(s: Shot) = s.hung?.filter { it.spoke }?.map { it.key }?.toSet()
            val readNow = read(now); val readThen = old?.let { read(it) }
            fun unread(f: Finding, by: Set<String>?) = Hang.widgetOf(f.key)?.let { by == null || it !in by } == true
            // Singhiozzo: a shape whose scroll wasn't timed in one of the walks has no stutter to be held against
            fun untimed(s: Shot) = s.timing?.timed != true
            var hushedNow = false; var hushedThen = false
            val strangers = LinkedHashSet<String>(); val absent = LinkedHashSet<String>()
            fun called(f: Finding) = f.label.substringBefore(": ")
            for (f in now.findings) {
                val r = ruled[f]; val was = pair[f]
                val s = when {
                    r?.quiet == true -> Standing.ASIDE
                    r != null -> Standing.BACK
                    was != null -> Standing.STILL
                    old == null -> Standing.OPEN
                    unread(f, readThen) -> { strangers += called(f); Standing.OPEN }
                    f.kind == Kind.STUTTER && untimed(old) -> { hushedNow = true; Standing.OPEN }
                    now.hung == null && f.page > 0 && !deep(old) -> { unsureNow++; Standing.OPEN }
                    else -> Standing.NEW
                }
                val worse = was != null && old != null && worse(f.kind, bad(f, now.density), bad(was, old.density))
                spots += s to Spot(shape, f, was, r?.why, r?.judged, worse)
            }
            if (unsureNow > 0) left += "${shape.title}, lower down: not read to the end last time"
            if (hushedNow) left += "${shape.title}, scrolling: not timed last time"
            if (strangers.isNotEmpty()) left += "${shape.title}: ${strangers.joinToString(", ")} not read last time"
            if (old == null) continue
            // Gone, unless it had been set aside (a false alarm that stops is no repair) or may only be unread
            val hushed = rulings(then, old, judged)
            val kept = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<Finding, Boolean>()).apply { addAll(pair.values) }
            var unsureThen = 0
            for (f in old.findings) {
                if (f in kept || hushed[f]?.quiet == true) continue
                if (unread(f, readNow)) { absent += called(f); continue }
                if (f.kind == Kind.STUTTER && untimed(now)) { hushedThen = true; continue }
                if (now.hung == null && f.page > 0 && !deep(now)) { unsureThen++; continue }
                spots += Standing.GONE to Spot(shape, null, f)
            }
            if (absent.isNotEmpty()) left += "${shape.title}: ${absent.joinToString(", ")} not read this time, so what was found there can't be called gone"
            if (hushedThen) left += "${shape.title}, scrolling: not timed this time, so its stutter can't be called gone"
            if (unsureThen > 0) left += "${shape.title}, lower down: not read to the end this time, so $unsureThen found there before can't be called gone"
        }
        val entries = spots.groupBy { (s, p) -> val f = (p.now ?: p.was)!!; Triple(s, f.kind, f.key) }.map { (k, list) ->
            Entry(k.first, k.second, k.third, (list[0].second.now ?: list[0].second.was)!!.label, list.map { it.second })
        }.sortedWith(compareBy<Entry> { it.standing.ordinal }.thenBy { !it.kind.serious }.thenByDescending { it.spots.size })
        return Compared(run, then, entries, left)
    }

    /**
     * Sets [e] aside: in every shape of this walk where the same view has the same fault, as it stands
     * now. A judgement it already had is replaced; the shapes that one knew and this walk didn't reach are kept.
     */
    fun judge(e: Entry, run: Run, reason: Reason, words: String, at: Long, judged: List<Judged>): List<Judged> {
        val old = e.judged
        val marks = LinkedHashMap<Shape, Mark>()
        old?.marks?.forEach { (s, m) -> if (run.shot(s) == null) marks[s] = m }
        run.shots.forEach { s -> s.findings.firstOrNull { it.kind == e.kind && it.key == e.key }?.let { marks[s.shape] = Mark(it.box, s.density, it.page, bad(it, s.density), it.detail) } }
        return judged.filter { it.id != old?.id } + Judged(at, run.pkg, run.title, e.kind, e.key, e.label, reason, words.trim(), run.version, marks)
    }
}
