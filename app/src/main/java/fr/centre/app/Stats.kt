package fr.centre.app

import android.content.Context
import android.os.SystemClock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs

/** Compteurs d'une journée. Aucune valeur lue, aucun texte publié : des nombres seulement. */
data class Day(
    val date: LocalDate,
    /** Version de Centre mesurée : une mise à jour ouvre un nouveau compte, sans effacer le précédent. */
    val version: String,
    val reads: Int = 0,
    val alarms: Int = 0,
    /** Alarmes reçues pendant que l'économiseur de batterie était actif. */
    val saver: Int = 0,
    val opened: Int = 0,
    /** Ouvertures de Centre où le widget datait de plus de [Stats.OLD_MS]. */
    val old: Int = 0,
    /** Âge du widget à l'ouverture, au pire, en minutes. */
    val worst: Int = 0,
    val failures: Map<App, Int> = emptyMap(),
    /** Alarmes et signaux laissés sans lecture, écran éteint. */
    val skipped: Int = 0,
    /** Temps processeur des relectures, en millisecondes. */
    val cpuMs: Long = 0,
)

/** Première relecture depuis le démarrage du téléphone : sans ouvrir Centre, elle ne doit pas venir de l'ouverture. */
data class Boot(val at: Long, val firstRead: Long, val cause: Cause, val observed: Boolean)

/**
 * Mesures sur [DAYS] jours, par jour et par version de Centre.
 *
 * Le retard d'une alarme ne dit rien d'utile : écran éteint, Android la retient exprès jusqu'au rallumage. Ce qui compte
 * est l'âge du widget quand Mickaël le regarde, donc à l'ouverture de Centre.
 */
class Stats(
    ctx: Context,
    private val now: () -> Long = System::currentTimeMillis,
    private val sinceBoot: () -> Long = SystemClock::elapsedRealtime,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
    private val version: String = BuildConfig.VERSION_NAME,
) {
    private val prefs = ctx.getSharedPreferences("mesures", Context.MODE_PRIVATE)

    fun days(): List<Day> = synchronized(LOCK) { prefs.getString("jours", "").orEmpty().lines().mapNotNull(::parse) }

    fun alarm(saver: Boolean) = today { it.copy(alarms = it.alarms + 1, saver = it.saver + if (saver) 1 else 0) }

    fun skipped() = today { it.copy(skipped = it.skipped + 1) }

    fun cost(ms: Long) = today { it.copy(cpuMs = it.cpuMs + ms.coerceAtLeast(0)) }

    /** [previous] : heure de la relecture précédente, celle dont le widget montrait le résultat. */
    fun read(causes: List<Cause>, states: List<SourceState>, previous: Long?) {
        boot(causes.first())
        val age = if (Cause.OUVERTURE in causes && previous != null) (now() - previous).coerceAtLeast(0) else null
        today { d ->
            val failed = states.filter { it.installed && (it.stale || it.reading == null) }.map { it.app }
            d.copy(
                reads = d.reads + 1,
                opened = d.opened + if (age != null) 1 else 0,
                old = d.old + if (age != null && age > OLD_MS) 1 else 0,
                worst = maxOf(d.worst, ((age ?: 0) / 60_000).toInt()),
                failures = failed.fold(d.failures) { map, app -> map + (app to (map[app] ?: 0) + 1) },
            )
        }
    }

    private fun today(change: (Day) -> Day) = synchronized(LOCK) {
        val date = Instant.ofEpochMilli(now()).atZone(zone()).toLocalDate()
        val all = days()
        val (current, others) = all.partition { it.date == date && it.version == version }
        val day = change(current.firstOrNull() ?: Day(date, version))
        val kept = (listOf(day) + others).sortedByDescending { it.date }.filter { it.date > date.minusDays(DAYS) }
        prefs.edit().putString("jours", kept.joinToString("\n", transform = ::write)).apply()
    }

    private fun boot(cause: Cause) = synchronized(LOCK) {
        val at = now() - sinceBoot()
        val known = boot()
        // L'heure du démarrage est déduite : une petite correction d'horloge ne fait pas un nouveau démarrage.
        if (known != null && abs(known.at - at) < 2 * 60_000) return@synchronized
        // Sans démarrage déjà noté, les mesures viennent de commencer : ce démarrage-là n'a pas été observé.
        prefs.edit().putString("demarrage", "$at|${now()}|${cause.name}|${known != null}").apply()
    }

    fun boot(): Boot? = runCatching {
        val p = prefs.getString("demarrage", "")!!.split("|")
        Boot(p[0].toLong(), p[1].toLong(), Cause.valueOf(p[2]), p.getOrNull(3) == "true")
    }.getOrNull()

    private fun write(d: Day) = listOf(
        d.date, d.reads, d.alarms, d.saver, d.opened, d.old, d.worst, d.failures.entries.joinToString(",") { "${it.key.name}:${it.value}" }, d.version, d.skipped, d.cpuMs,
    ).joinToString("|")

    private fun parse(line: String): Day? = runCatching {
        val p = line.split("|")
        val n = p.subList(1, 7).map(String::toInt)
        val failures = p[7].split(",").filter { it.isNotEmpty() }.associate { App.valueOf(it.substringBefore(':')) to it.substringAfter(':').toInt() }
        // La 0.5.0 n'écrivait pas sa version.
        Day(LocalDate.parse(p[0]), p.getOrNull(8) ?: "0.5.0", n[0], n[1], n[2], n[3], n[4], n[5], failures,
            p.getOrNull(9)?.toInt() ?: 0, p.getOrNull(10)?.toLong() ?: 0)
    }.getOrNull()

    companion object {
        const val DAYS = 7L
        /** Une alarme toutes les 5 minutes, plus le temps de lire. */
        const val OLD_MS = 6 * 60_000L
        private val LOCK = Any()
    }
}
