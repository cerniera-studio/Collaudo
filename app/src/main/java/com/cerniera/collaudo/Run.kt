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
)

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
) {
    val faults get() = shots.sumOf { it.findings.size }
    fun shot(s: Shape) = shots.firstOrNull { it.shape == s }
    /** Shapes walked with nothing found. */
    val clean get() = shots.filter { it.findings.isEmpty() && it.picture != null }.map { it.shape }
}

/** Walks kept on the phone, newest first: one folder each, run.json and a picture per shape. */
object Runs {
    private const val KEEP = 24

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
        all(c).drop(KEEP).forEach { File(root(c), it.id.toString()).deleteRecursively() }
    }

    fun forget(c: Context) { root(c).deleteRecursively() }

    // ---- JSON ---------------------------------------------------------------------------------

    private fun box(b: Box) = JSONArray().put(b.l).put(b.t).put(b.r).put(b.b)
    private fun box(a: JSONArray) = Box(a.getInt(0), a.getInt(1), a.getInt(2), a.getInt(3))

    fun write(r: Run): JSONObject = JSONObject()
        .put("id", r.id).put("package", r.pkg).put("title", r.title).put("version", r.version).put("versionName", r.versionName ?: "")
        .put("missed", JSONObject().apply { r.missed.forEach { (s, why) -> put(s.key, why) } })
        .put("shots", JSONArray().apply {
            r.shots.forEach { s ->
                put(JSONObject().put("shape", s.shape.key).put("picture", s.picture ?: "").put("w", s.screenW).put("h", s.screenH)
                    .put("density", s.density.toDouble()).put("note", s.note ?: "")
                    .put("findings", JSONArray().apply {
                        s.findings.forEach { f -> put(JSONObject().put("kind", f.kind.name).put("key", f.key).put("label", f.label).put("box", box(f.box)).put("detail", f.detail)) }
                    })
                    .put("places", JSONObject().apply { s.places.forEach { (k, b) -> put(k, box(b)) } }))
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
                        Finding(Kind.of(f.getString("kind")), f.getString("key"), f.getString("label"), box(f.getJSONArray("box")), f.getString("detail"))
                    }
                }
                val places = s.optJSONObject("places")?.let { p -> p.keys().asSequence().associateWith { box(p.getJSONArray(it)) } }.orEmpty()
                Shot(shape, s.optString("picture").ifBlank { null }, s.getInt("w"), s.getInt("h"), s.getDouble("density").toFloat(), fs, places, s.optString("note").ifBlank { null })
            }
        }
        val missed = o.optJSONObject("missed")?.let { m -> m.keys().asSequence().mapNotNull { k -> Shape.byKey(k)?.let { it to m.getString(k) } }.toMap() }.orEmpty()
        return Run(o.getLong("id"), o.getString("package"), o.getString("title"), o.getLong("version"), o.optString("versionName").ifBlank { null }, shots, missed)
    }
}
