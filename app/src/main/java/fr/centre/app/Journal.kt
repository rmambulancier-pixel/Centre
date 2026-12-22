package fr.centre.app

import android.content.Context

/** Pourquoi Centre relit. */
enum class Cause(val label: String, val urgent: Boolean = false) {
    SIGNAL("signal d'une application"),
    ALARME("alarme"),
    ANDROID("Android"),
    TAILLE("widget posé ou redimensionné", urgent = true),
    OUVERTURE("ouverture de Centre", urgent = true),
    MAIN("à la main", urgent = true),
}

/** Une relecture : quand, pourquoi, et quelles lignes ont changé. Aucune valeur lue n'y est notée. */
data class Entry(val at: Long, val causes: List<Cause>, val changed: List<App>, val fields: Map<App, List<String>> = emptyMap())

/**
 * Ce qui a changé à l'écran : noms des éléments, jamais leurs valeurs. Un élément publié mais non affiché ne compte pas.
 * Une ligne illisible n'est pas une nouveauté : elle est notée comme anomalie.
 */
fun differences(before: Line?, after: Line?): List<String> {
    val a = before?.takeIf { !it.muted }
    val b = after?.takeIf { !it.muted }
    if (a == null || b == null) return if (a === b) emptyList() else listOf(if (a == null) "ligne apparue" else "ligne disparue")
    return listOfNotNull(
        "titre".takeIf { a.main != b.main },
        "statut".takeIf { a.status != b.status },
        "couleur".takeIf { a.tone != b.tone },
        "barres".takeIf { a.bars != b.bars },
        "jour des données".takeIf { a.dataDay != b.dataDay },
    )
}

/** Les dernières relectures, pour mesurer la fraîcheur réelle depuis l'écran de diagnostic. */
class Journal(ctx: Context) {
    private val prefs = ctx.getSharedPreferences("relectures", Context.MODE_PRIVATE)

    fun entries(): List<Entry> = prefs.getString("journal", "").orEmpty().lines().mapNotNull(::parse)

    fun add(entry: Entry) {
        val text = (listOf(entry) + entries()).take(SIZE).joinToString("\n") { e ->
            listOf(e.at, e.causes.joinToString(",") { it.name }, e.changed.joinToString(",") { app -> app.name + e.fields[app]?.let { ":" + it.joinToString("+") }.orEmpty() }).joinToString("|")
        }
        prefs.edit().putString("journal", text).apply()
    }

    private fun parse(line: String): Entry? = runCatching {
        val (at, causes, changed) = line.split("|")
        val apps = changed.split(",").filter { it.isNotEmpty() }.map { App.valueOf(it.substringBefore(':')) to it.substringAfter(':', "") }
        Entry(
            at.toLong(), causes.split(",").map(Cause::valueOf), apps.map { it.first },
            apps.filter { it.second.isNotEmpty() }.associate { it.first to it.second.split("+") },
        )
    }.getOrNull()

    companion object { const val SIZE = 12 }
}
