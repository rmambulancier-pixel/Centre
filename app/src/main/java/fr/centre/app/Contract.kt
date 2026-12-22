package fr.centre.app

import org.json.JSONObject
import java.time.OffsetDateTime

/** Les quatre sources, dans l'ordre d'affichage. [cert] : SHA-256 du certificat de signature. */
enum class App(val label: String, val pkg: String, val cert: String) {
    MESHEURES("MesHeures", "com.mesheures.app", "8DA22D7BACBE5D2E71380E22A04E01EB8CF5488A890AAD66E6C400D8E4AA7AEA"),
    ETAL("Étal", "fr.vintedassistant.mobile", "2D2CCBDE97AEA0B61FBAB26C09CAFAA6878E9581A0FD1F90FA58382C625517D2"),
    MONEYPILOT("MoneyPilot", "app.moneypilot", "C83F229DDEF599144FF4DB1AE285BA8E0115216FDC8463EDDB970EB021AD0CC0"),
    COFFRE("Coffre", "fr.coffre.app", "2C43DE4BA441EBEF96C6F1A0510B83CB6B49C9B6E06A696D179991DB99402A9F");

    val authority get() = "$pkg.resume"
}

enum class Tone { NORMAL, GREEN, ORANGE, RED, DIM }

data class Bar(val label: String, val value: String, val percent: Int, val tone: Tone)

data class Profit(val text: String, val tone: Tone)

/** Ligne publiée par une source (contrat version 1). */
data class Reading(
    val main: String,
    val status: String,
    val tone: Tone,
    val bars: List<Bar>,
    /** Bénéfice net du mois, publié par Étal seulement, affiché sur la ligne MoneyPilot. */
    val profit: Profit?,
    /** Barres publiées mais non affichées, avec la raison, pour le diagnostic. */
    val rejected: List<String> = emptyList(),
)

sealed interface Parsed {
    data class Ok(val reading: Reading) : Parsed
    data class Bad(val reason: String) : Parsed
}

object Contract {
    fun tone(s: String?): Tone = when (s) {
        "vert" -> Tone.GREEN
        "orange" -> Tone.ORANGE
        "rouge" -> Tone.RED
        "gris" -> Tone.DIM
        else -> Tone.NORMAL
    }

    /** Lit un document. Coffre seul peut publier un principal vide (« rien à signaler »). */
    fun parse(app: App, json: String): Parsed {
        val o = try { JSONObject(json) } catch (e: Exception) { return Parsed.Bad("document illisible") }
        val version = o.optInt("version", 0)
        if (version != 1) return Parsed.Bad("version du document non prise en charge ($version)")
        val main = text(o, "principal")
        if (main.isEmpty() && app != App.COFFRE) return Parsed.Bad("ligne publiée vide")
        val array = o.optJSONArray("barres")
        val rejected = mutableListOf<String>()
        val bars = (0 until (array?.length() ?: 0)).mapNotNull { i ->
            array!!.optJSONObject(i)?.let { b ->
                val p = b.optInt("pourcent", -1)
                // Sans pourcentage valable, pas de barre : rien n'est deviné.
                if (p < 0) {
                    rejected += "${text(b, "libelle").ifEmpty { "sans nom" }} : pourcentage absent ou invalide"
                    null
                } else Bar(text(b, "libelle"), text(b, "valeur"), p.coerceAtMost(100), tone(b.optString("ton")))
            }
        }.take(2)
        val profit = if (app != App.ETAL) null else o.optJSONObject("benefice")?.let { b ->
            text(b, "texte").takeIf { it.isNotEmpty() }?.let { Profit(it, tone(b.optString("ton"))) }
        }
        return Parsed.Ok(Reading(main, text(o, "statut"), tone(o.optString("ton")), bars, profit, rejected))
    }

    /**
     * Heure à laquelle la source dit avoir calculé sa ligne (« genere »), null si absente ou illisible. Gardée hors de
     * [Reading] : elle peut changer à chaque lecture sans que la ligne change.
     */
    fun published(json: String): Long? = runCatching {
        OffsetDateTime.parse(JSONObject(json).getString("genere")).toInstant().toEpochMilli()
    }.getOrNull()

    private fun text(o: JSONObject, key: String) = if (o.isNull(key)) "" else o.optString(key).trim()
}
