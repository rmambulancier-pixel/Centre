package fr.centre.app

import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Aucune demande perdue, demandes regroupées, alarme sans réveil. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class FreshnessTest {
    private val ctx: Context = RuntimeEnvironment.getApplication()
    private var now = 0L
    private val posted = mutableListOf<Pair<Long, () -> Unit>>()
    private val reads = mutableListOf<List<Cause>>()
    private var finish: ((String) -> Unit)? = null
    private var done = 0
    private val queue = Coalescer<String>({ 2_000 }, { now }, { ms, job -> posted += (now + ms) to job }) { causes, f -> reads += causes; finish = f }

    private fun ask(cause: Cause = Cause.SIGNAL) = queue.request(cause) { done++ }
    private fun end() { finish!!.also { finish = null }("lu") }
    private fun goTo(t: Long) { now = t; posted.filter { it.first <= t }.also { posted.removeAll(it) }.forEach { it.second() } }

    @Test fun `premiere demande immediate`() { ask(); assertEquals(1, reads.size); end(); assertEquals(1, done) }

    @Test fun `signal juste apres une lecture, servi plus tard, jamais perdu`() {
        ask(); end()
        now = 500; ask(); ask()
        assertEquals(1, reads.size)
        goTo(2_000)
        assertEquals(2, reads.size)
        end()
        assertEquals(3, done)
    }

    @Test fun `signal pendant une lecture, nouvelle lecture ensuite`() {
        ask(); now = 3_000; ask()
        assertEquals(1, reads.size)
        end()
        assertEquals(2, reads.size)
    }

    @Test fun `a la main, sans attendre, et rien ne reste bloque`() {
        ask(); end()
        now = 100; ask(); ask(Cause.MAIN)
        assertEquals(listOf(Cause.SIGNAL, Cause.MAIN), reads.last())
        end(); goTo(2_000)
        assertEquals(2, reads.size)
        now = 2_050; ask(); goTo(2_100)
        assertEquals(3, reads.size)
    }

    @Test fun `signaux inutiles en boucle, rythme ralenti`() {
        assertEquals(2_000L, Refresher.gap(4))
        assertEquals(60_000L, Refresher.gap(5))
        assertEquals(5, Refresher.useless(4, signal = true, news = false, sinceLastSignal = 2_000))
        assertEquals("nouveauté", 0, Refresher.useless(4, signal = true, news = true, sinceLastSignal = 2_000))
        assertEquals("signaux espacés", 0, Refresher.useless(4, signal = true, news = false, sinceLastSignal = 400_000))
        assertEquals("alarme", 4, Refresher.useless(4, signal = false, news = false, sinceLastSignal = 2_000))
    }

    @Test fun `alarme precise, sans reveil du telephone, puis annulee`() {
        org.robolectric.shadows.ShadowAlarmManager.setCanScheduleExactAlarms(true)
        val alarms = shadowOf(ctx.getSystemService(AlarmManager::class.java))
        Alarm.next(ctx); Alarm.next(ctx)
        val alarm = alarms.scheduledAlarms.single()
        assertEquals(AlarmManager.ELAPSED_REALTIME, alarm.type)
        assertEquals("précise", 0L, alarm.windowLengthMs)
        assertTrue("admise par l'économiseur de batterie", alarm.isAllowWhileIdle)
        Alarm.cancel(ctx)
        assertTrue(alarms.scheduledAlarms.isEmpty())
    }

    @Test fun `autorisation refusee, alarme ordinaire plutot qu'une panne`() {
        org.robolectric.shadows.ShadowAlarmManager.setCanScheduleExactAlarms(false)
        Alarm.next(ctx)
        assertEquals(1, shadowOf(ctx.getSystemService(AlarmManager::class.java)).scheduledAlarms.size)
        assertFalse(Alarm.exact(ctx))
    }

    @Test fun `signal recu par le recepteur declare`() {
        val found = ctx.packageManager.queryBroadcastReceivers(Intent(SignalReceiver.ACTION).setPackage(ctx.packageName), 0)
        assertEquals(SignalReceiver::class.java.name, found.single().activityInfo.name)
        assertTrue(found.single().activityInfo.exported)
    }

    @Test fun `journal, douze entrees au plus, la plus recente d'abord`() {
        val journal = Journal(ctx)
        (1L..20L).forEach { journal.add(Entry(it, listOf(Cause.SIGNAL, Cause.ALARME), if (it == 20L) listOf(App.ETAL) else emptyList())) }
        assertEquals(Journal.SIZE, journal.entries().size)
        assertEquals(Entry(20, listOf(Cause.SIGNAL, Cause.ALARME), listOf(App.ETAL)), journal.entries().first())
    }
}
