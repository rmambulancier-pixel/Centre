package fr.centre.app

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context

/**
 * Arrêts anormaux de Centre, tels qu'Android les a notés : un widget figé peut venir de là, et rien d'autre ne le dit.
 * Les arrêts ordinaires (mise à jour, fermeture, manque de mémoire du téléphone) ne sont pas montrés.
 */
object Exits {
    /** [proof] : la mesure qu'Android a notée en arrêtant Centre (description du système, mémoire, état du processus). */
    data class Exit(val at: Long, val label: String, val proof: String = "")

    private const val DAYS = 7L

    /** Heure d'installation de la version en place : ce qui précède vient d'une autre version. */
    fun installedAt(ctx: Context): Long = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).lastUpdateTime }.getOrDefault(0)

    fun recent(ctx: Context, now: Long = System.currentTimeMillis()): List<Exit> = runCatching {
        ctx.getSystemService(ActivityManager::class.java)
            .getHistoricalProcessExitReasons(null, 0, 20)
            .filter { it.timestamp > now - DAYS * 24 * 3_600_000 }
            .mapNotNull { info -> label(info.reason, info.description)?.let { Exit(info.timestamp, it, proof(info.description, info.rss, info.importance)) } }
    }.getOrDefault(emptyList())

    /** La description vient d'Android, pas des applications lues : elle peut figurer au rapport. */
    internal fun proof(description: String?, rssKb: Long, importance: Int): String = listOfNotNull(
        description?.takeIf { it.isNotBlank() },
        rssKb.takeIf { it > 0 }?.let { "mémoire ${it / 1024} Mo" },
        "importance $importance",
    ).joinToString(", ")

    internal fun label(reason: Int, description: String?): String? = when {
        // Sur Android 17.0 et 17.1, la limite de mémoire est dite dans la description ; depuis 17.2, dans la raison.
        reason == ApplicationExitInfo.REASON_MEMORY_LIMITER || description?.contains("MemoryLimiter") == true ->
            "trop de mémoire, arrêté par Android"
        reason == ApplicationExitInfo.REASON_ANR -> "bloqué, arrêté par Android"
        reason == ApplicationExitInfo.REASON_CRASH || reason == ApplicationExitInfo.REASON_CRASH_NATIVE -> "plantage"
        reason == ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "démarrage raté"
        reason == ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "consommation excessive, arrêté par Android"
        else -> null
    }
}
