package fr.centre.app

import android.content.Context
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.ZoneId
import java.time.ZonedDateTime

/** Mesures sur 7 jours : retard des alarmes, veille, démarrage, lectures ratées. Valeurs inventées. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class StatsTest {
    private val ctx: Context = RuntimeEnvironment.getApplication()
    private val paris = ZoneId.of("Europe/Paris")
    private var wall = ZonedDateTime.of(2026, 1, 18, 10, 0, 0, 0, paris).toInstant().toEpochMilli()
    private var elapsed = 3_600_000L
    private var uptime = 3_600_000L
    private val stats = Stats(ctx, Clock({ wall }, { elapsed }, { uptime })) { paris }
    private val min = 60_000L

    private fun pass(awake: Long, asleep: Long = 0) {
        wall += (awake + asleep) * min; elapsed += (awake + asleep) * min; uptime += awake * min
    }
    private fun alarm(awake: Long, asleep: Long = 0) { stats.armed(5 * min); pass(awake, asleep); stats.settle() }
    private fun state(app: App, doc: String? = null, failureAt: Long = 0, stale: Boolean = false) = SourceState(
        app, true, true, doc?.let { (Contract.parse(app, it) as Parsed.Ok).reading }, stale, Memo(doc, wall, failureAt, "x"),
    )

    @Test fun `alarme a l'heure, comptee sans retard`() {
        alarm(5)
        assertEquals(1, stats.days().single().alarms)
        assertEquals(0, stats.days().single().late + stats.days().single().asleep)
    }

    @Test fun `retard telephone eveille, distingue de la veille`() {
        alarm(19)
        alarm(5, asleep = 40)
        val d = stats.days().single()
        assertEquals(1, d.late)
        assertEquals(14, d.worst)
        assertEquals(1, d.asleep)
    }

    @Test fun `une alarme comptee une seule fois, et pas avant son heure`() {
        stats.armed(5 * min); pass(2); stats.settle()
        assertTrue(stats.days().isEmpty())
        pass(3); stats.settle(); stats.settle()
        assertEquals(1, stats.days().single().alarms)
    }

    @Test fun `apres un redemarrage, l'ancienne alarme est oubliee`() {
        stats.armed(5 * min)
        elapsed = 10_000; uptime = 10_000; wall += 30 * min
        stats.settle()
        assertTrue(stats.days().isEmpty())
    }

    @Test fun `demarrage observe seulement si les mesures existaient avant lui`() {
        stats.read(listOf(Cause.ANDROID), emptyList())
        assertFalse(stats.boot()!!.observed)
        pass(10); stats.read(listOf(Cause.MAIN), emptyList())
        assertFalse(stats.boot()!!.observed)
        elapsed = 60_000; uptime = 60_000; wall += 60 * min
        stats.read(listOf(Cause.ANDROID), emptyList())
        assertEquals(Boot(wall - 60_000, wall, Cause.ANDROID, true), stats.boot())
    }

    @Test fun `echecs comptes par application`() {
        stats.read(listOf(Cause.SIGNAL), listOf(state(App.ETAL, """{"version":1,"principal":"x"}"""), state(App.COFFRE)))
        val d = stats.days().single()
        assertEquals(mapOf(App.COFFRE to 1), d.failures)
        assertEquals(1, d.reads)
    }

    @Test fun `champs changes nommes sans leur valeur, et relus du journal`() {
        fun r(json: String) = (Contract.parse(App.MONEYPILOT, json) as Parsed.Ok).reading
        val a = r("""{"version":1,"principal":"x","statut":"a","genere":"1"}""")
        assertEquals(listOf("statut"), differences(a, r("""{"version":1,"principal":"x","statut":"b","genere":"2"}""")))
        assertEquals(listOf("ligne apparue"), differences(null, a))
        val entry = Entry(1, listOf(Cause.ALARME), listOf(App.MONEYPILOT), mapOf(App.MONEYPILOT to listOf("statut", "valeur de barre")))
        Journal(ctx).add(entry)
        assertEquals(entry, Journal(ctx).entries().first())
    }

    @Test fun `sept jours gardes, le plus recent d'abord`() {
        repeat(10) { stats.read(listOf(Cause.ALARME), emptyList()); pass(24 * 60) }
        assertEquals(7, stats.days().size)
        assertEquals(27, stats.days().first().date.dayOfMonth)
    }

    @Test fun `panne reelle comptee, meme notee avant la mesure`() {
        stats.read(listOf(Cause.ALARME), listOf(state(App.ETAL, """{"version":1,"principal":"x"}""", failureAt = wall - 50, stale = true)))
        assertEquals(mapOf(App.ETAL to 1), stats.days().single().failures)
    }

    @Test fun `resume d'une journee, lisible`() {
        val text = DiagnosticActivity.summary(Day(java.time.LocalDate.of(2026, 1, 18), 3, 2, 1, 0, 14, mapOf(App.COFFRE to 1)))
        assertEquals("Relectures : 3, alarmes : 2\nEn retard, téléphone éveillé : 1 (pire 14 min)\nDifférées par la veille : 0\nLectures ratées : Coffre 1", text)
    }
}
