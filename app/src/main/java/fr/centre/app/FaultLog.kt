package fr.centre.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Une anomalie chez une source : dans quelle version, de quand à quand, pendant combien de relectures. Aucune valeur lue. */
data class Fault(val app: App, val version: String, val text: String, val first: Long, val last: Long, val count: Int)

/**
 * Centre surveille ses sources à chaque relecture et garde la trace des anomalies [DAYS] jours : un défaut du matin reste
 * visible le soir, avec la version de l'application en cause.
 */
class FaultLog(ctx: Context) {
    private val prefs = ctx.getSharedPreferences("anomalies", Context.MODE_PRIVATE)

    /** De la plus récente à la plus ancienne. */
    fun entries(): List<Fault> = runCatching {
        val a = JSONArray(prefs.getString("liste", "[]"))
        (0 until a.length()).mapNotNull { i ->
            runCatching {
                a.getJSONObject(i).run {
                    Fault(App.valueOf(getString("app")), getString("version"), getString("texte"), getLong("de"), getLong("a"), getInt("n"))
                }
            }.getOrNull()
        }
    }.getOrDefault(emptyList())

    /** Encore présente à la dernière relecture. */
    fun ongoing(f: Fault) = f.last == prefs.getLong("relecture", 0)

    /** À appeler à chaque relecture, même sans anomalie : c'est ce qui termine celles d'avant. */
    fun record(at: Long, faults: Map<App, List<String>>, version: (App) -> String?) {
        val all = entries().toMutableList()
        faults.forEach { (app, texts) ->
            if (texts.isEmpty()) return@forEach
            val v = version(app) ?: "?"
            texts.distinct().forEach { text ->
                val i = all.indexOfFirst { it.app == app && it.version == v && it.text == text && ongoing(it) }
                if (i >= 0) all[i] = all[i].copy(last = at, count = all[i].count + 1) else all += Fault(app, v, text, at, at, 1)
            }
        }
        val kept = all.filter { it.last > at - DAYS * 24 * 3_600_000 }.sortedByDescending { it.last }.take(SIZE)
        val json = JSONArray(kept.map { f ->
            JSONObject().put("app", f.app.name).put("version", f.version).put("texte", f.text).put("de", f.first).put("a", f.last).put("n", f.count)
        })
        prefs.edit().putString("liste", json.toString()).putLong("relecture", at).apply()
    }

    companion object {
        const val DAYS = 7L
        const val SIZE = 30
    }
}
