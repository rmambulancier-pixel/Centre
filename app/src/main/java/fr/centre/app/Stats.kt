package fr.centre.app

import android.content.Context
import android.os.SystemClock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Les trois horloges du téléphone : l'heure affichée, le temps depuis le démarrage, et ce temps sans la veille. */
data class Clock(
    val wall: () -> Long = System::currentTimeMillis,
    val elapsed: () -> Long = SystemClock::elapsedRealtime,
    val uptime: () -> Long = SystemClock::uptimeMillis,
)

/** Compteurs d'une journée. Aucune valeur lue, aucun texte publié : des nombres seulement. */
data class Day(
    val date: LocalDate,
    val reads: Int = 0,
    val alarms: Int = 0,
    /** Alarmes en retard de plus de 10 minutes alors que le téléphone était éveillé. */
    val late: Int = 0,
    /** Alarmes en retard de plus de 10 minutes que la veille du téléphone explique. */
    val asleep: Int = 0,
    /** Pire retard téléphone éveillé, en minutes. */
    val worst: Int = 0,
    val failures: Map<App, Int> = emptyMap(),
    /** Lectures d'une ligne publiée un jour passé. */
    val old: Map<App, Int> = emptyMap(),
)

/** Première relecture depuis le démarrage du téléphone : sans ouvrir Centre, elle ne doit pas être « à la main ». */
data class Boot(val at: Long, val firstRead: Long, val cause: Cause)

/** Mesures sur [DAYS] jours, pour juger la fraîcheur sur la durée et non sur la dernière heure. */
class Stats(ctx: Context, private val clock: Clock = Clock(), private val zone: () -> ZoneId = ZoneId::systemDefault) {
    private val prefs = ctx.getSharedPreferences("mesures", Context.MODE_PRIVATE)

    private fun date(ms: Long) = Instant.ofEpochMilli(ms).atZone(zone()).toLocalDate()

    fun days(): List<Day> = synchronized(LOCK) {
        prefs.getString("jours", "").orEmpty().lines().mapNotNull(::parse)
    }

    private fun today(change: (Day) -> Day) {
        val date = date(clock.wall())
        val all = days()
        val day = change(all.firstOrNull { it.date == date } ?: Day(date))
        val kept = (listOf(day) + all.filter { it.date != date }).sortedByDescending { it.date }
            .filter { it.date > date.minusDays(DAYS) }
        prefs.edit().putString("jours", kept.joinToString("\n", transform = ::write)).apply()
    }

    fun read(causes: List<Cause>, states: List<SourceState>) = synchronized(LOCK) {
        val now = clock.wall()
        val bootAt = now - clock.elapsed()
        // L'heure du démarrage est déduite : une petite correction d'horloge ne fait pas un nouveau démarrage.
        if (boot()?.let { kotlin.math.abs(it.at - bootAt) < 2 * 60_000 } != true) {
            prefs.edit().putString("demarrage", "$bootAt|$now|${causes.first().name}").apply()
        }
        today { d ->
            var failures = d.failures
            var old = d.old
            states.filter { it.installed }.forEach { s ->
                // Ligne gardée ou rien à lire : cette relecture-ci a échoué.
                if (s.stale || s.reading == null) failures = failures.plusOne(s.app)
                val published = s.memo.doc?.let(Contract::published)
                if (!s.stale && s.reading != null && published != null && date(published) < date(now)) old = old.plusOne(s.app)
            }
            d.copy(reads = d.reads + 1, failures = failures, old = old)
        }
    }

    fun boot(): Boot? = runCatching {
        val (at, first, cause) = prefs.getString("demarrage", "")!!.split("|")
        Boot(at.toLong(), first.toLong(), Cause.valueOf(cause))
    }.getOrNull()

    /** Une alarme vient d'être posée pour dans [delayMs]. */
    fun armed(delayMs: Long) = synchronized(LOCK) {
        prefs.edit().putLong("poseeA", clock.elapsed()).putLong("poseeAUptime", clock.uptime()).putLong("delai", delayMs).apply()
    }

    /**
     * Compte l'alarme en attente si son heure est passée : quand elle arrive, ou juste avant d'être remplacée par la suivante
     * (une alarme très en retard ne doit pas disparaître des mesures). Le temps passé en veille est la différence entre les
     * deux horloges ; ce qui reste du retard s'est écoulé téléphone éveillé.
     */
    fun settle() = synchronized(LOCK) {
        val armedAt = prefs.getLong("poseeA", -1)
        if (armedAt < 0) return@synchronized
        val elapsed = clock.elapsed() - armedAt
        // Négatif : le téléphone a redémarré, l'alarme n'existe plus.
        if (elapsed < 0) return@synchronized forget()
        val delay = prefs.getLong("delai", 0)
        if (elapsed < delay) return@synchronized
        val late = elapsed - delay
        val slept = (elapsed - (clock.uptime() - prefs.getLong("poseeAUptime", 0))).coerceAtLeast(0)
        val awakeLate = (late - slept).coerceAtLeast(0)
        today { d ->
            d.copy(
                alarms = d.alarms + 1,
                late = d.late + if (awakeLate > LATE_MS) 1 else 0,
                asleep = d.asleep + if (awakeLate <= LATE_MS && late > LATE_MS) 1 else 0,
                worst = maxOf(d.worst, (awakeLate / 60_000).toInt()),
            )
        }
        forget()
    }

    fun forget() = prefs.edit().remove("poseeA").remove("poseeAUptime").remove("delai").apply()

    private fun Map<App, Int>.plusOne(app: App) = this + (app to (this[app] ?: 0) + 1)

    private fun write(d: Day) = listOf(d.date, d.reads, d.alarms, d.late, d.asleep, d.worst, write(d.failures), write(d.old)).joinToString("|")

    private fun write(map: Map<App, Int>) = map.entries.joinToString(",") { "${it.key.name}:${it.value}" }

    private fun counts(text: String) = text.split(",").filter { it.isNotEmpty() }.associate {
        val (app, n) = it.split(":")
        App.valueOf(app) to n.toInt()
    }

    private fun parse(line: String): Day? = runCatching {
        val p = line.split("|")
        Day(LocalDate.parse(p[0]), p[1].toInt(), p[2].toInt(), p[3].toInt(), p[4].toInt(), p[5].toInt(), counts(p[6]), counts(p[7]))
    }.getOrNull()

    companion object {
        const val DAYS = 7L
        const val LATE_MS = 10 * 60_000L
        private val LOCK = Any()
    }
}
