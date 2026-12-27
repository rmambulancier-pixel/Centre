package fr.centre.app

import org.json.JSONArray
import org.json.JSONObject
import java.time.ZonedDateTime
import kotlin.math.abs

/**
 * Les quatre sources, dans l'ordre d'affichage. [cert] : SHA-256 du certificat de signature.
 * [bars] : nombre de barres que la source publie toujours ; en dessous, Centre signale une anomalie.
 */
enum class App(val label: String, val pkg: String, val cert: String, val bars: Int = 0) {
    MESHEURES("MesHeures", "com.mesheures.app", "8DA22D7BACBE5D2E71380E22A04E01EB8CF5488A890AAD66E6C400D8E4AA7AEA", bars = 2),
    ETAL("Étal", "fr.vintedassistant.mobile", "2D2CCBDE97AEA0B61FBAB26C09CAFAA6878E9581A0FD1F90FA58382C625517D2"),
    MONEYPILOT("MoneyPilot", "app.moneypilot", "C83F229DDEF599144FF4DB1AE285BA8E0115216FDC8463EDDB970EB021AD0CC0"),
    COFFRE("Coffre", "fr.coffre.app", "2C43DE4BA441EBEF96C6F1A0510B83CB6B49C9B6E06A696D179991DB99402A9F");

    val authority get() = "$pkg.resume"
}

enum class Tone { NORMAL, GREEN, ORANGE, RED, DIM }

data class Bar(val label: String, val value: String, val percent: Int, val tone: Tone)

/** [estimated] : true si Étal dit une charge manquante ou non confirmée, false s'il les dit complètes, null s'il ne dit rien. */
data class Profit(val text: String, val tone: Tone, val estimated: Boolean? = null) {
    /** Une estimation n'a ni couleur de réussite ni d'échec, et s'annonce comme telle. */
    val shownText get() = if (estimated == true && !text.contains("est.", ignoreCase = true)) "est. $text" else text
    val shownTone get() = if (estimated == true) Tone.NORMAL else tone
}

/** Précision publiée par une source pour l'écran de Centre, jamais sur le widget. */
data class Detail(val label: String, val value: String, val tone: Tone)

/** Ligne publiée par une source (contrat version 1). */
data class Reading(
    val main: String,
    val status: String,
    val tone: Tone,
    val bars: List<Bar>,
    /** Bénéfice net du mois, publié par Étal seulement, affiché sur la ligne MoneyPilot. */
    val profit: Profit? = null,
    /** Dernière fois que la source a vérifié ses données à leur origine, null si elle ne le dit pas. */
    val dataAt: Long? = null,
    val details: List<Detail> = emptyList(),
    /** Ce qui ne respecte pas le contrat, en clair et sans valeur lue. */
    val faults: List<String> = emptyList(),
)

sealed interface Parsed {
    data class Ok(val reading: Reading) : Parsed
    data class Bad(val reason: String) : Parsed
}

object Contract {
    const val MAX_DETAILS = 10

    fun tone(s: String?): Tone = when (s) {
        "vert" -> Tone.GREEN
        "orange" -> Tone.ORANGE
        "rouge" -> Tone.RED
        "gris" -> Tone.DIM
        else -> Tone.NORMAL
    }

    /** Lit un document. Coffre seul peut publier un principal vide (« rien à signaler »). */
    fun parse(app: App, json: String, now: Long = System.currentTimeMillis()): Parsed {
        val o = try { JSONObject(json) } catch (e: Exception) { return Parsed.Bad("document illisible") }
        val version = o.optInt("version", 0)
        if (version != 1) return Parsed.Bad("version du document non prise en charge ($version)")
        val main = text(o, "principal")
        if (main.isEmpty() && app != App.COFFRE) return Parsed.Bad("ligne publiée vide")
        val faults = mutableListOf<String>()
        val bars = objects(o.optJSONArray("barres")).mapNotNull { bar(it, faults) }.take(2)
        if (bars.size < app.bars) faults += if (bars.isEmpty()) "barres absentes" else "une barre sur ${app.bars} absente"
        val profit = if (app != App.ETAL) null else o.optJSONObject("benefice")?.let { b ->
            text(b, "texte").takeIf { it.isNotEmpty() }?.let { Profit(it, tone(b.optString("ton")), b.opt("estime") as? Boolean) }
        }
        return Parsed.Ok(Reading(main, text(o, "statut"), tone(o.optString("ton")), bars, profit, dataAt(o, now, faults), details(o, faults), faults))
    }

    /** Sans pourcentage valable, pas de barre : rien n'est deviné. Un remplissage qui contredit la valeur écrite est signalé. */
    private fun bar(b: JSONObject, faults: MutableList<String>): Bar? {
        val label = text(b, "libelle")
        val name = "barre " + label.ifEmpty { "sans nom" }
        val value = text(b, "valeur")
        val percent = b.optInt("pourcent", -1).coerceAtMost(100)
        if (percent < 0) {
            faults += "$name : pourcentage absent ou invalide"
            return null
        }
        share(value)?.let { if (abs(it.coerceAtMost(100.0) - percent) > 2) faults += "$name : remplissage différent de sa valeur" }
        return Bar(label, value, percent, tone(b.optString("ton")))
    }

    private fun dataAt(o: JSONObject, now: Long, faults: MutableList<String>): Long? {
        val s = text(o, "donneesDu").ifEmpty { return null }
        val at = runCatching { ZonedDateTime.parse(s).toInstant().toEpochMilli() }.getOrNull()
        if (at == null) faults += "date des données illisible"
        else if (at > now + 5 * 60_000) faults += "date des données dans le futur"
        else return at
        return null
    }

    private fun details(o: JSONObject, faults: MutableList<String>): List<Detail> {
        val all = objects(o.optJSONArray("details")).map { Detail(text(it, "libelle"), text(it, "valeur"), tone(it.optString("ton"))) }
        val (good, bad) = all.partition { it.label.isNotEmpty() && it.value.isNotEmpty() }
        if (bad.isNotEmpty()) faults += "détail sans libellé ou sans valeur"
        if (good.size > MAX_DETAILS) faults += "plus de $MAX_DETAILS détails, les suivants ne sont pas affichés"
        return good.take(MAX_DETAILS)
    }

    /** Document à garder pour la journée : sans les détails, qui ne sont jamais enregistrés. */
    fun forMemory(json: String): String = JSONObject(json).apply { remove("details") }.toString()

    /** Part que représente « 31h15 / 48h00 » ou « 12 / 40 », en pour cent ; null si la valeur n'a pas cette forme. */
    internal fun share(value: String): Double? {
        val parts = value.split("/").map(::number)
        if (parts.size != 2) return null
        val a = parts[0] ?: return null
        val b = parts[1]?.takeIf { it > 0 } ?: return null
        return 100 * a / b
    }

    private fun number(s: String): Double? {
        val t = s.filterNot { it.isWhitespace() || it == '≈' || it == '€' }
        Regex("(\\d+)h(\\d{2})?").matchEntire(t)?.let { m ->
            return m.groupValues[1].toDouble() + (m.groupValues[2].toDoubleOrNull() ?: 0.0) / 60
        }
        return t.replace(',', '.').toDoubleOrNull()
    }

    private fun objects(a: JSONArray?): List<JSONObject> = (0 until (a?.length() ?: 0)).mapNotNull { a!!.optJSONObject(it) }

    private fun text(o: JSONObject, key: String) = if (o.isNull(key)) "" else o.optString(key).trim()
}
