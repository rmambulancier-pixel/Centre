package fr.centre.app

import android.content.Context

/** Pourquoi Centre relit. */
enum class Cause(val label: String, val urgent: Boolean = false) {
    SIGNAL("signal d'une application"),
    ALARME("alarme"),
    ANDROID("Android"),
    TAILLE("widget posé ou redimensionné", urgent = true),
    MAIN("à la main", urgent = true),
}

/** Une relecture : quand, pourquoi, et quelles lignes ont changé. Aucune valeur lue n'y est notée. */
data class Entry(val at: Long, val causes: List<Cause>, val changed: List<App>)

/** Les dernières relectures, pour mesurer la fraîcheur réelle depuis l'écran de diagnostic. */
class Journal(ctx: Context) {
    private val prefs = ctx.getSharedPreferences("relectures", Context.MODE_PRIVATE)

    fun entries(): List<Entry> = prefs.getString("journal", "").orEmpty().lines().mapNotNull(::parse)

    fun add(entry: Entry) {
        val text = (listOf(entry) + entries()).take(SIZE).joinToString("\n") { e ->
            listOf(e.at, e.causes.joinToString(",") { it.name }, e.changed.joinToString(",") { it.name }).joinToString("|")
        }
        prefs.edit().putString("journal", text).apply()
    }

    private fun parse(line: String): Entry? = runCatching {
        val (at, causes, changed) = line.split("|")
        Entry(at.toLong(), causes.split(",").map(Cause::valueOf), changed.split(",").filter { it.isNotEmpty() }.map(App::valueOf))
    }.getOrNull()

    companion object { const val SIZE = 12 }
}
