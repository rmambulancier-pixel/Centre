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
data class Entry(val at: Long, val causes: List<Cause>, val changed: List<App>, val fields: Map<App, List<String>> = emptyMap())

/** Noms des éléments d'une ligne qui diffèrent. Jamais leurs valeurs. */
fun differences(before: Reading?, after: Reading?): List<String> {
    if (before == null || after == null) return listOf(if (before == null) "ligne apparue" else "ligne disparue")
    return listOfNotNull(
        "titre".takeIf { before.main != after.main },
        "statut".takeIf { before.status != after.status },
        "couleur".takeIf { before.tone != after.tone },
        "libellé de barre".takeIf { before.bars.map { it.label } != after.bars.map { it.label } },
        "valeur de barre".takeIf { before.bars.map { it.value } != after.bars.map { it.value } },
        "remplissage de barre".takeIf { before.bars.map { it.percent } != after.bars.map { it.percent } },
        "couleur de barre".takeIf { before.bars.map { it.tone } != after.bars.map { it.tone } },
        "bénéfice".takeIf { before.profit != after.profit },
        "barres écartées".takeIf { before.rejected != after.rejected },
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
