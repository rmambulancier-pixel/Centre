package fr.centre.app

import android.content.Context
import android.os.Build
import android.os.Process
import android.os.SystemClock
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Rapport à coller dans une discussion : états, versions, anomalies et mesures. Aucun titre, aucun montant, aucune
 * précision publiée par les sources, aucun message d'erreur écrit par elles.
 */
object Report {
    fun build(ctx: Context, states: List<SourceState>, versions: Map<App, String?>, fits: List<Fit>, exits: List<Exits.Exit>): String = buildString {
        appendLine("Rapport de Centre ${BuildConfig.VERSION_NAME}, Android ${android()}")
        appendLine("Alarme précise : ${if (Alarm.exact(ctx)) "oui" else "non"}, économiseur de batterie : ${if (Alarm.saver(ctx)) "actif" else "inactif"}")
        appendLine(if (fits.isEmpty()) "Widget non posé" else "Widget : " + fits.joinToString { "%.0f × %.0f dp, %s".format(Locale.FRANCE, it.size.width, it.size.height, it.look.label) })

        appendLine()
        states.forEach { s ->
            val state = when {
                !s.installed -> "non installée"
                !s.published -> "ne publie pas de ligne"
                s.stale -> "relecture ratée, ligne gardée"
                s.reading == null -> "lecture ratée"
                else -> "lue"
            }
            append("${s.app.label} ${versions[s.app].orEmpty()} : $state")
            if (s.faults.isNotEmpty()) append(", ").append(s.faults.joinToString(", ", transform = ::own))
            if (s.installed) append(", dernière réussite ${DiagnosticActivity.moment(s.memo.successAt) ?: "jamais"}")
            appendLine()
        }

        appendLine()
        val installed = Exits.installedAt(ctx)
        appendLine("Arrêts depuis la version installée ${DiagnosticActivity.moment(installed) ?: "à une date inconnue"} : ${exits.count { it.at > installed }}")
        states.firstOrNull { it.app == App.ETAL }?.reading?.profit?.let {
            appendLine("Charges d'Étal : " + when (it.estimated) { true -> "estimées"; false -> "complètes"; null -> "non précisé par Étal" })
        }
        if (exits.isEmpty()) appendLine("Aucun arrêt anormal de Centre")
        exits.forEach { appendLine("Arrêt de Centre ${DiagnosticActivity.moment(it.at)} : ${it.label} [${it.proof}]") }
        appendLine("Processeur utilisé par ce processus : ${Process.getElapsedCpuTime() / 1000} s en ${(SystemClock.uptimeMillis() - Process.getStartUptimeMillis()) / 1000} s d'éveil")
        val faults = FaultLog(ctx).entries()
        if (faults.isEmpty()) appendLine("Aucune anomalie notée sur 7 jours")
        faults.forEach { appendLine("Anomalie ${it.app.label} ${it.version}, ${DiagnosticActivity.span(it.first, it.last)} : ${own(it.text)}, ${it.count} fois") }

        appendLine()
        Journal(ctx).entries().forEach { e ->
            val changed = e.changed.joinToString { app -> app.label + e.fields[app]?.let { " (${it.joinToString()})" }.orEmpty() }
            appendLine("${DiagnosticActivity.moment(e.at, seconds = true)}, ${e.causes.joinToString(" et ") { it.label }} : ${changed.ifEmpty { "rien de nouveau" }}")
        }

        appendLine()
        Stats(ctx).days().forEach {
            appendLine(DateTimeFormatter.ofPattern("d MMMM", Locale.FRANCE).format(it.date) + ", Centre ${it.version}. " + DiagnosticActivity.summary(it).replace("\n", ". "))
        }
    }.trimEnd()

    /** Une barre signalée garde son texte ; le détail d'une exception, écrit par la source, est retiré. */
    private fun own(fault: String) = if (fault.startsWith("barre ")) fault else fault.substringBefore(" : ")

    private fun android(): String = if (Build.VERSION.SDK_INT >= 36) {
        "API ${Build.getMajorSdkVersion(Build.VERSION.SDK_INT_FULL)}.${Build.getMinorSdkVersion(Build.VERSION.SDK_INT_FULL)}"
    } else "API ${Build.VERSION.SDK_INT}"
}
