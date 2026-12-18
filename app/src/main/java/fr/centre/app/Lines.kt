package fr.centre.app

/** Une ligne du widget. [staleAt] : heure de la lecture quand la relecture a échoué depuis, sinon null. */
data class Line(
    val app: App,
    val main: String,
    val status: String,
    val tone: Tone,
    val bars: List<Bar> = emptyList(),
    val staleAt: Long? = null,
    /** Titre en gris : rien de lisible. */
    val muted: Boolean = false,
)

object Lines {
    const val UNREADABLE = "lecture indisponible"
    const val NO_BUDGET = "budget pas encore publié"

    /**
     * Lignes à afficher, dans l'ordre des applications. Centre ne calcule rien : il montre ce que chaque source publie.
     * Application absente, ou Coffre sans alerte : pas de ligne. Application illisible, Coffre compris : ligne grise.
     */
    fun of(states: List<SourceState>): List<Line> {
        val profit = states.firstOrNull { it.app == App.ETAL && it.installed }?.reading?.profit
        return App.entries.mapNotNull { app -> states.firstOrNull { it.app == app } }.mapNotNull { s -> line(s, profit) }
    }

    private fun line(s: SourceState, profit: Profit?): Line? {
        if (!s.installed) return null
        val r = s.reading
        val staleAt = if (s.stale) s.memo.successAt else null
        if (s.app == App.MONEYPILOT) {
            val main = r?.main ?: if (s.published) UNREADABLE else NO_BUDGET
            return Line(
                s.app, main,
                status = profit?.text ?: r?.status.orEmpty(),
                tone = profit?.tone ?: r?.tone ?: Tone.DIM,
                bars = r?.bars.orEmpty(), staleAt = staleAt, muted = r == null,
            )
        }
        if (r == null) return Line(s.app, UNREADABLE, "", Tone.DIM, muted = true)
        if (r.main.isEmpty()) return null
        return Line(s.app, r.main, r.status, r.tone, r.bars, staleAt)
    }
}
