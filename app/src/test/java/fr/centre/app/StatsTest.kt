package fr.centre.app

import android.content.Context
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

/** Mesures et anomalies gardées 7 jours. Valeurs inventées. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class StatsTest {
    private val ctx: Context = RuntimeEnvironment.getApplication()
    private val paris = ZoneId.of("Europe/Paris")
    private val min = 60_000L
    private var wall = ZonedDateTime.of(2026, 1, 18, 10, 0, 0, 0, paris).toInstant().toEpochMilli()
    private var boot = wall - 60 * min
    private fun stats(version: String = "1.0") = Stats(ctx, { wall }, { wall - boot }, { paris }, version)
    private val stats = stats()
    private fun state(app: App, readable: Boolean) =
        SourceState(app, true, true, if (readable) Reading("x", "", Tone.NORMAL, emptyList()) else null, false, Memo(failure = "x"))

    @Test fun `age du widget mesure a l'ouverture de Centre, pas aux autres relectures`() {
        stats.read(listOf(Cause.ALARME), emptyList(), previous = wall - 40 * min)
        stats.read(listOf(Cause.OUVERTURE), emptyList(), previous = wall - 5 * min)
        stats.read(listOf(Cause.SIGNAL, Cause.OUVERTURE), emptyList(), previous = wall - 15 * min)
        stats.read(listOf(Cause.OUVERTURE), emptyList(), previous = null)
        val d = stats.days().single()
        assertEquals(listOf(4, 2, 1, 15), listOf(d.reads, d.opened, d.old, d.worst))
    }

    @Test fun `alarmes recues, dont celles en economie de batterie`() {
        stats.alarm(saver = false); stats.alarm(saver = true); stats.alarm(saver = true)
        assertEquals(3 to 2, stats.days().single().let { it.alarms to it.saver })
    }

    @Test fun `mise a jour, nouveau compte sans effacer le precedent`() {
        stats.read(listOf(Cause.ALARME), emptyList(), null)
        stats(version = "1.1").run { alarm(saver = false); alarm(saver = true) }
        assertEquals(setOf(Triple("1.0", 1, 0), Triple("1.1", 0, 2)), stats.days().map { Triple(it.version, it.reads, it.alarms) }.toSet())
    }

    @Test fun `mesures ecrites par la 0_5_0, relues apres mise a jour`() {
        ctx.getSharedPreferences("mesures", Context.MODE_PRIVATE).edit().putString("jours", "2026-01-18|9|8|3|2|1|14|COFFRE:1").commit()
        assertEquals(Day(LocalDate.of(2026, 1, 18), "0.5.0", 9, 8, 3, 2, 1, 14, mapOf(App.COFFRE to 1)), stats.days().single())
        stats.alarm(saver = false)
        assertEquals(listOf("1.0", "0.5.0"), stats.days().map { it.version })
    }

    @Test fun `mesures de la version precedente au mauvais format, sans panne`() {
        ctx.getSharedPreferences("mesures", Context.MODE_PRIVATE).edit().putString("jours", "2026-01-18|73|43|7|6|13|").commit()
        assertTrue(stats.days().isEmpty())
        stats.alarm(saver = false)
        assertEquals(1, stats.days().single().alarms)
    }

    @Test fun `demarrage observe seulement si les mesures existaient avant lui`() {
        stats.read(listOf(Cause.ANDROID), emptyList(), null)
        assertFalse(stats.boot()!!.observed)
        wall += 10 * min; stats.read(listOf(Cause.MAIN), emptyList(), null)
        assertFalse(stats.boot()!!.observed)
        wall += 60 * min; boot = wall - min
        stats.read(listOf(Cause.ANDROID), emptyList(), null)
        assertEquals(Boot(boot, wall, Cause.ANDROID, true), stats.boot())
    }

    @Test fun `echecs comptes par application`() {
        repeat(2) { stats.read(listOf(Cause.SIGNAL), listOf(state(App.ETAL, true), state(App.COFFRE, false)), null) }
        assertEquals(mapOf(App.COFFRE to 2), stats.days().single().failures)
    }

    @Test fun `sept jours gardes, le plus recent d'abord`() {
        repeat(10) { stats.read(listOf(Cause.ALARME), emptyList(), null); wall += 24 * 60 * min }
        assertEquals(7, stats.days().size)
        assertEquals(27, stats.days().first().date.dayOfMonth)
    }

    @Test fun `resume d'une journee, lisible`() {
        val day = Day(LocalDate.of(2026, 1, 18), "1.0", reads = 30, alarms = 20, saver = 4, opened = 5, old = 1, worst = 14, failures = mapOf(App.COFFRE to 1))
        assertEquals("Relectures : 30, alarmes : 20, dont 4 en économie de batterie\nOuvertures de Centre : 5, widget de plus de 6 min : 1 (pire 14 min)\nLectures ratées : Coffre 1",
            DiagnosticActivity.summary(day))
    }

    private val log = FaultLog(ctx)
    private fun record(vararg f: Pair<App, List<String>>, version: String = "1.0") { log.record(wall, f.toMap()) { version }; wall += 5 * min }

    @Test fun `anomalie suivie de relecture en relecture, puis terminee`() {
        val start = wall
        repeat(3) { record(App.MESHEURES to listOf("barres absentes"), App.ETAL to emptyList()) }
        assertEquals(Fault(App.MESHEURES, "1.0", "barres absentes", start, start + 10 * min, 3), log.entries().single())
        assertTrue(log.ongoing(log.entries().single()))
        record(App.MESHEURES to emptyList())
        assertFalse(log.ongoing(log.entries().single()))
    }

    @Test fun `retour de l'anomalie ou nouvelle version, nouvel episode`() {
        record(App.COFFRE to listOf("a")); record(App.COFFRE to emptyList()); record(App.COFFRE to listOf("a"))
        record(App.COFFRE to listOf("a"), version = "2.0")
        assertEquals(listOf("2.0", "1.0", "1.0"), log.entries().map { it.version })
        assertEquals(1, log.entries().count(log::ongoing))
    }

    @Test fun `anomalies gardees sept jours, trente au plus`() {
        record(App.COFFRE to listOf("ancienne"))
        wall += 8 * 24 * 60 * min
        repeat(40) { record(App.COFFRE to listOf("n$it")) }
        assertEquals(FaultLog.SIZE, log.entries().size)
        assertEquals("n39", log.entries().first().text)
    }

    @Test fun `duree d'une anomalie en clair`() {
        val zone = ZoneId.systemDefault()
        fun at(d: Int, h: Int, m: Int) = ZonedDateTime.of(2026, 1, d, h, m, 0, 0, zone).toInstant().toEpochMilli()
        val today = LocalDate.of(2026, 1, 18)
        assertEquals("aujourd'hui de 06h16 à 11h40", DiagnosticActivity.span(at(18, 6, 16), at(18, 11, 40), today))
        assertEquals("le 17 janvier à 06h16", DiagnosticActivity.span(at(17, 6, 16), at(17, 6, 16), today))
        assertEquals("le 17 janvier à 23h50, terminée aujourd'hui à 00h05", DiagnosticActivity.span(at(17, 23, 50), at(18, 0, 5), today))
    }

    @Test fun `journal relu a l'identique`() {
        val entry = Entry(1, listOf(Cause.ALARME, Cause.OUVERTURE), listOf(App.MONEYPILOT), mapOf(App.MONEYPILOT to listOf("titre", "jour des données")))
        Journal(ctx).add(entry)
        assertEquals(entry, Journal(ctx).entries().first())
    }
}
