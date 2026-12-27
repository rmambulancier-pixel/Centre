package fr.centre.app

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Une ligne du widget. */
data class Line(
    val app: App,
    val main: String,
    val status: String,
    val tone: Tone,
    val bars: List<Bar> = emptyList(),
    /** Heure de la lecture quand la relecture a échoué depuis, sinon null. */
    val staleAt: Long? = null,
    /** Jour des données de la source quand il est passé, sinon null. */
    val dataDay: LocalDate? = null,
    /** Titre en gris : rien de lisible. */
    val muted: Boolean = false,
)

/** Fin de l'en-tête du widget : heure de la dernière lecture, ou nombre d'anomalies. */
data class Stamp(val text: String, val alert: Boolean = false)

object Lines {
    const val UNREADABLE = "lecture indisponible"
    const val NO_BUDGET = "budget pas encore publié"

    /**
     * Lignes à afficher, dans l'ordre des applications. Centre ne calcule rien : il montre ce que chaque source publie.
     * Application absente, ou Coffre sans alerte : pas de ligne. Application illisible, Coffre compris : ligne grise.
     */
    fun of(states: List<SourceState>, now: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()): List<Line> {
        val profit = states.firstOrNull { it.app == App.ETAL && it.installed }?.reading?.profit
        fun day(ms: Long) = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
        return App.entries.mapNotNull { app -> states.firstOrNull { it.app == app } }.mapNotNull { s ->
            line(s, profit)?.copy(dataDay = s.reading?.dataAt?.let(::day)?.takeIf { it < day(now) })
        }
    }

    /** L'heure de lecture dit de quand datent les lignes ; une anomalie prend sa place, le détail est dans Centre. */
    fun stamp(states: List<SourceState>, time: String): Stamp? {
        if (states.none { it.installed }) return null
        val n = states.sumOf { it.faults.size }
        return if (n == 0) Stamp("lu à $time") else Stamp("$n anomalie${if (n > 1) "s" else ""}", alert = true)
    }

    private fun line(s: SourceState, profit: Profit?): Line? {
        if (!s.installed) return null
        val r = s.reading
        val staleAt = if (s.stale) s.memo.successAt else null
        if (s.app == App.MONEYPILOT) {
            val main = r?.main ?: if (s.published) UNREADABLE else NO_BUDGET
            return Line(
                s.app, main,
                status = profit?.shownText ?: r?.status.orEmpty(),
                tone = profit?.shownTone ?: r?.tone ?: Tone.DIM,
                bars = r?.bars.orEmpty(), staleAt = staleAt, muted = r == null,
            )
        }
        if (r == null) return Line(s.app, UNREADABLE, "", Tone.DIM, muted = true)
        if (r.main.isEmpty()) return null
        return Line(s.app, r.main, r.status, r.tone, r.bars, staleAt)
    }
}
