package com.cerniera.collaudo

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** The five shapes the mandate asks for, in the order the walk asks for them. */
enum class Shape(val key: String, val title: String, val ask: String) {
    COVER_UP("cover-upright", "Cover, upright", "Close the phone and hold it upright"),
    COVER_TURNED("cover-turned", "Cover, turned", "Turn the closed phone on its side"),
    MAIN_UP("main-upright", "Main screen, upright", "Open the phone flat"),
    MAIN_TURNED("main-turned", "Main screen, turned", "Turn the open phone on its side"),
    HALF("half-folded", "Half-folded", "Half-fold it, like a book or a laptop");

    /** In a list of shapes: "cover upright", with no comma of its own. */
    val plain get() = title.replace(", ", " ").lowercase()

    companion object {
        /** Half-folded is the hinge between these angles with the main screen on (the Kit's open and closed lines are 150° and 20°). */
        const val HALF_FROM = 35f
        const val HALF_TO = 145f

        fun of(unfolded: Boolean, turned: Boolean, angle: Float): Shape = when {
            unfolded && !angle.isNaN() && angle in HALF_FROM..HALF_TO -> HALF
            unfolded -> if (turned) MAIN_TURNED else MAIN_UP
            else -> if (turned) COVER_TURNED else COVER_UP
        }

        fun byKey(k: String) = entries.firstOrNull { it.key == k }
    }
}

/** One frame of a walk: the picture, the window it was taken in, and what was found. */
data class Shot(
    val shape: Shape,
    /** The picture's file name in the run's folder, or null when Android gave none (a secure window). */
    val picture: String?,
    /** The screen in px, the picture's own size may be smaller. */
    val screenW: Int, val screenH: Int,
    val density: Float,
    val findings: List<Finding>,
    /** Where each view sat, by key, so a fault can be found again in the other shapes (Membrane). */
    val places: Map<String, Box>,
    val note: String? = null,
    /** Fino in fondo: the screenfuls lower down that held something new, each with its picture. */
    val pages: List<Page> = emptyList(),
    /** How far down the lists were read in this shape, or null when they weren't (an older walk, or switched off). */
    val lower: Lower? = null,
    /** Cornice: the widgets met in this shape, on the page of each picture; null in a walk of an app. */
    val hung: List<Hung>? = null,
    /** Singhiozzo: how the shape moved, or null when it wasn't asked (an older walk, or switched off). */
    val timing: Timing? = null,
) {
    fun picture(page: Int) = if (page == 0) picture else pages.firstOrNull { it.n == page }?.picture
    fun places(page: Int) = if (page == 0) places else pages.firstOrNull { it.n == page }?.places.orEmpty()
    fun findings(page: Int) = findings.filter { it.page == page }
}

/** One screenful lower down a list, kept because something new was found on it. */
data class Page(val n: Int, val picture: String?, val places: Map<String, Box>, val list: String)

/**
 * Fino in fondo (10 Dec 2026): every list in the shape scrolled to its end, a screenful at a time.
 * [screens] counts every screenful read, the one at rest included; [stopped] says why reading ended
 * early, and [interrupted] that the shape wasn't read to the end (the phone was turned, the app left).
 */
data class Lower(val screens: Int, val lists: Int, val stopped: String? = null, val interrupted: Boolean = false)

/** A walk of one app through the shapes. */
data class Run(
    val id: Long,
    val pkg: String,
    val title: String,
    val version: Long,
    val versionName: String?,
    val shots: List<Shot>,
    /** Shapes that could not be walked, with why ("this phone reports no hinge"). */
    val missed: Map<Shape, String>,
    /** Collaudo's own build, 0 in walks from before it was kept: a check that changed can make or clear findings itself. */
    val by: Long = 0L,
    /** Cornice: the widget apps on the phone and their builds. [version] is then their sum, which only grows. */
    val builds: Map<String, Long> = emptyMap(),
) {
    val home get() = pkg == Hang.PKG
    /** The shapes this walk was after: half-folded, the home screens are the main screen's again. */
    val shapes get() = shapesOf(pkg)
    /** Some of the widgets weren't read, so finding nothing isn't the same as clean. */
    val gaps get() = home && shots.any { s -> s.note != null || s.hung?.any { it.spoke } != true }

    val faults get() = shots.sumOf { it.findings.size }
    fun shot(s: Shape) = shots.firstOrNull { it.shape == s }
    /** Shapes walked with nothing found, read to the end of every list where that was asked. */
    val clean get() = shots.filter { it.findings.isEmpty() && it.picture != null && it.lower?.interrupted != true && it.hung?.all { h -> h.spoke } != false }.map { it.shape }

    companion object {
        fun shapesOf(pkg: String) = if (pkg == Hang.PKG) Shape.entries.filter { it != Shape.HALF } else Shape.entries.toList()
    }
}

/**
 * Walks kept on the phone, newest first: one folder each, run.json and a picture per shape. The newest
 * [KEEP], but never fewer than each app needs to be held against its last build (Riscontro).
 */
object Runs {
    const val KEEP = 24

    fun root(c: Context) = File(c.filesDir, "runs").apply { mkdirs() }
    fun dir(c: Context, id: Long) = File(root(c), id.toString()).apply { mkdirs() }

    fun all(c: Context): List<Run> = (root(c).listFiles() ?: emptyArray())
        .mapNotNull { d -> d.name.toLongOrNull()?.let { runCatching { read(File(d, "run.json").readText()) }.getOrNull() } }
        .sortedByDescending { it.id }

    fun get(c: Context, id: Long): Run? = runCatching { read(File(dir(c, id), "run.json").readText()) }.getOrNull()

    fun save(c: Context, run: Run) {
        File(dir(c, run.id), "run.json").writeText(write(run).toString())
        // For the emulator test, and anything else that wants the newest walk without listing
        runCatching { File(root(c), "latest.json").writeText(write(run).toString()) }
        val runs = all(c); val keep = Riscontro.keep(runs, KEEP)
        runs.filter { it.id !in keep }.forEach { File(root(c), it.id.toString()).deleteRecursively() }
    }

    fun forget(c: Context) { root(c).deleteRecursively() }

    // ---- JSON ---------------------------------------------------------------------------------

    private fun box(b: Box) = JSONArray().put(b.l).put(b.t).put(b.r).put(b.b)
    private fun box(a: JSONArray) = Box(a.getInt(0), a.getInt(1), a.getInt(2), a.getInt(3))

    private fun places(m: Map<String, Box>) = JSONObject().apply { m.forEach { (k, b) -> put(k, box(b)) } }
    private fun places(p: JSONObject?) = p?.let { o -> o.keys().asSequence().associateWith { box(o.getJSONArray(it)) } }.orEmpty()

    private fun timing(t: Timing) = JSONObject().put("why", t.why ?: "").put("turn", t.turn ?: -1).put("glides", JSONArray().apply {
        t.glides.forEach { g -> put(JSONObject().put("box", box(g.box)).put("sideways", g.sideways).put("frames", g.frames).put("late", g.late)
            .put("worst", g.worst.toDouble()).put("hitch", g.hitch.toDouble()).put("hz", g.hz).put("deep", g.deep)) }
    })
    private fun timing(o: JSONObject) = Timing(o.getJSONArray("glides").let { a -> (0 until a.length()).map { i -> a.getJSONObject(i).let { g ->
        Glide(box(g.getJSONArray("box")), g.optBoolean("sideways"), g.getInt("frames"), g.getInt("late"), g.getDouble("worst").toFloat(), g.getDouble("hitch").toFloat(), g.optInt("hz"), g.optInt("deep", 1))
    } } }, o.optInt("turn", -1).takeIf { it >= 0 }, o.optString("why").ifBlank { null })

    fun write(r: Run): JSONObject = JSONObject()
        .put("id", r.id).put("package", r.pkg).put("title", r.title).put("version", r.version).put("versionName", r.versionName ?: "").put("by", r.by)
        .put("builds", JSONObject().apply { r.builds.forEach { (k, v) -> put(k, v) } })
        .put("missed", JSONObject().apply { r.missed.forEach { (s, why) -> put(s.key, why) } })
        .put("shots", JSONArray().apply {
            r.shots.forEach { s ->
                put(JSONObject().put("shape", s.shape.key).put("picture", s.picture ?: "").put("w", s.screenW).put("h", s.screenH)
                    .put("density", s.density.toDouble()).put("note", s.note ?: "")
                    .put("findings", JSONArray().apply {
                        s.findings.forEach { f -> put(JSONObject().put("kind", f.kind.name).put("key", f.key).put("label", f.label).put("box", box(f.box)).put("detail", f.detail).put("page", f.page)
                            .apply { if (!f.bad.isNaN()) put("bad", f.bad.toDouble()) }) }
                    })
                    .put("places", places(s.places))
                    .put("pages", JSONArray().apply {
                        s.pages.forEach { p -> put(JSONObject().put("n", p.n).put("picture", p.picture ?: "").put("list", p.list).put("places", places(p.places))) }
                    })
                    .apply { s.lower?.let { l -> put("lower", JSONObject().put("screens", l.screens).put("lists", l.lists).put("stopped", l.stopped ?: "").put("interrupted", l.interrupted)) } }
                    .apply { s.hung?.let { l -> put("hung", JSONArray().apply { l.forEach { h -> put(JSONObject().put("key", h.key).put("title", h.title).put("box", box(h.box)).put("page", h.page).put("why", h.why ?: "")) } }) } }
                    .apply { s.timing?.let { t -> put("timing", timing(t)) } })
            }
        })

    fun read(text: String): Run {
        val o = JSONObject(text)
        val shots = o.getJSONArray("shots").let { a ->
            (0 until a.length()).mapNotNull { i ->
                val s = a.getJSONObject(i)
                val shape = Shape.byKey(s.getString("shape")) ?: return@mapNotNull null
                val fs = s.getJSONArray("findings").let { fa ->
                    (0 until fa.length()).map { j ->
                        val f = fa.getJSONObject(j)
                        Finding(Kind.of(f.getString("kind")), f.getString("key"), f.getString("label"), box(f.getJSONArray("box")), f.getString("detail"), f.optInt("page", 0), f.optDouble("bad", Double.NaN).toFloat())
                    }
                }
                val pages = s.optJSONArray("pages")?.let { pa ->
                    (0 until pa.length()).map { j -> pa.getJSONObject(j).let { p -> Page(p.getInt("n"), p.optString("picture").ifBlank { null }, places(p.optJSONObject("places")), p.optString("list")) } }
                }.orEmpty()
                val lower = s.optJSONObject("lower")?.let { l -> Lower(l.getInt("screens"), l.getInt("lists"), l.optString("stopped").ifBlank { null }, l.optBoolean("interrupted")) }
                Shot(shape, s.optString("picture").ifBlank { null }, s.getInt("w"), s.getInt("h"), s.getDouble("density").toFloat(), fs,
                    places(s.optJSONObject("places")), s.optString("note").ifBlank { null }, pages, lower,
                    s.optJSONArray("hung")?.let { h -> (0 until h.length()).map { j -> h.getJSONObject(j).let { Hung(it.getString("key"), it.getString("title"), box(it.getJSONArray("box")), it.optInt("page"), it.optString("why").ifBlank { null }) } } },
                    s.optJSONObject("timing")?.let { timing(it) })
            }
        }
        val missed = o.optJSONObject("missed")?.let { m -> m.keys().asSequence().mapNotNull { k -> Shape.byKey(k)?.let { it to m.getString(k) } }.toMap() }.orEmpty()
        return Run(o.getLong("id"), o.getString("package"), o.getString("title"), o.getLong("version"), o.optString("versionName").ifBlank { null }, shots, missed, o.optLong("by", 0L),
            o.optJSONObject("builds")?.let { b -> b.keys().asSequence().associateWith { b.getLong(it) } }.orEmpty())
    }
}

/** What has been judged and set aside, for every app, in files/judged.json. Kept when the walks are forgotten. */
object Judgements {
    private fun file(c: Context) = File(c.filesDir, "judged.json")

    fun all(c: Context): List<Judged> = runCatching { read(file(c).readText()) }.getOrDefault(emptyList())
    fun save(c: Context, list: List<Judged>) = file(c).writeText(write(list).toString())

    fun write(list: List<Judged>): JSONArray = JSONArray().apply {
        list.forEach { j ->
            put(JSONObject().put("id", j.id).put("package", j.pkg).put("title", j.title).put("kind", j.kind.name).put("key", j.key).put("label", j.label)
                .put("reason", j.reason.name).put("words", j.words).put("build", j.build)
                .put("marks", JSONObject().apply {
                    j.marks.forEach { (s, m) ->
                        put(s.key, JSONObject().put("box", JSONArray().put(m.box.l).put(m.box.t).put(m.box.r).put(m.box.b)).put("density", m.density.toDouble())
                            .put("page", m.page).put("detail", m.detail).apply { if (!m.bad.isNaN()) put("bad", m.bad.toDouble()) })
                    }
                }))
        }
    }

    fun read(text: String): List<Judged> = JSONArray(text).let { a ->
        (0 until a.length()).mapNotNull { i ->
            val o = a.getJSONObject(i)
            val reason = Reason.entries.firstOrNull { it.name == o.getString("reason") } ?: return@mapNotNull null
            val marks = o.getJSONObject("marks").let { m ->
                m.keys().asSequence().mapNotNull { k ->
                    val s = Shape.byKey(k) ?: return@mapNotNull null
                    val v = m.getJSONObject(k); val b = v.getJSONArray("box")
                    s to Mark(Box(b.getInt(0), b.getInt(1), b.getInt(2), b.getInt(3)), v.getDouble("density").toFloat(), v.optInt("page"), v.optDouble("bad", Double.NaN).toFloat(), v.optString("detail"))
                }.toMap()
            }
            Judged(o.getLong("id"), o.getString("package"), o.optString("title"), Kind.of(o.getString("kind")), o.getString("key"), o.optString("label"),
                reason, o.optString("words"), o.optLong("build"), marks)
        }
    }
}
