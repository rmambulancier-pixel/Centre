package fr.centre.app

import android.app.Activity
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.WindowInsets
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Écran unique de Centre : contrôles, puis chaque source avec ses précisions, puis les mesures. */
class DiagnosticActivity : Activity() {
    private lateinit var cards: LinearLayout
    private lateinit var button: Button
    private lateinit var status: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val page = column().apply { setPadding(dp(16), dp(16), dp(16), dp(24)) }
        page.addView(text("Centre", 26f, WHITE, bold = true))
        status = text(SUBTITLE, 15f, GREY)
        page.addView(status)
        button = Button(this).apply {
            id = R.id.relire
            text = RELOAD
            isAllCaps = false
            setOnClickListener { reload(Cause.MAIN) }
        }
        page.addView(button, margins(top = 12))
        cards = column().apply { id = R.id.sources }
        page.addView(cards, margins())
        page.addView(text("Centre ${BuildConfig.VERSION_NAME}, certificat (SHA-256) :", 13f, GREY), margins(top = 20))
        page.addView(text(PhoneFetcher.fingerprint(this, packageName) ?: "illisible", 12f, GREY, mono = true).apply { setTextIsSelectable(true) })
        val scroll = ScrollView(this).apply { clipToPadding = false; addView(page) }
        scroll.setOnApplyWindowInsetsListener { v, insets ->
            val i = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            v.setPadding(i.left, i.top, i.right, i.bottom)
            insets
        }
        setContentView(scroll)
    }

    override fun onResume() { super.onResume(); reload(Cause.OUVERTURE) }

    private fun reload(cause: Cause) {
        button.isEnabled = false
        button.text = "Lecture en cours…"
        Refresher.request(this, cause) { result ->
            if (isDestroyed) return@request
            result.onSuccess { (states, fits) ->
                val fetcher = PhoneFetcher(applicationContext)
                show(states, App.entries.associateWith(fetcher::version), fits)
            }.onFailure { status.text = "Relecture impossible : $it" }
            button.isEnabled = true
            button.text = RELOAD
        }
    }

    internal fun show(states: List<SourceState>, versions: Map<App, String?>, fits: List<Fit>) {
        status.text = SUBTITLE
        cards.removeAllViews()
        checks(states)
        val lines = Lines.of(states).associateBy { it.app }
        states.forEach { source(it, lines[it.app], versions[it.app]) }
        widget(fits)
        readings()
        measures()
    }

    /** Verdict de la dernière relecture, puis anomalies terminées depuis moins de 7 jours. */
    private fun checks(states: List<SourceState>) = card("Contrôles") {
        val log = FaultLog(this@DiagnosticActivity)
        val (ongoing, ended) = log.entries().partition(log::ongoing)
        val present = states.count { it.installed }
        if (ongoing.isEmpty()) line("Aucune anomalie, $present source${if (present > 1) "s" else ""} vérifiée${if (present > 1) "s" else ""}", GREEN)
        else line("${ongoing.size} anomalie${if (ongoing.size > 1) "s" else ""} en ce moment", ORANGE)
        ongoing.forEach { field("${it.app.label} ${it.version}", "${it.text}, depuis ${moment(it.first)}") }
        if (ended.isNotEmpty()) line("Terminées, 7 jours gardés", GREY, top = 14)
        ended.forEach { field("${it.app.label} ${it.version}, ${span(it.first, it.last)}", "${it.text}, ${it.count} relecture${if (it.count > 1) "s" else ""}") }
    }

    private fun source(s: SourceState, line: Line?, version: String?) = card(s.app.label) {
        val (state, color) = stateOf(s)
        line(state, color)
        field("Ligne affichée", when {
            line != null -> listOf(line.main, line.status).filter { it.isNotEmpty() }.joinToString("\n") +
                line.bars.joinToString("") { "\n${it.label} ${it.value}" }
            !s.installed -> "aucune, application absente"
            else -> "aucune, rien à signaler"
        })
        if (!s.installed) return@card
        val r = s.reading
        // Le bénéfice d'Étal prend la place du statut de MoneyPilot : sans cette ligne, il serait perdu.
        if (r != null && line != null && r.status.isNotEmpty() && r.status != line.status) field("Statut non affiché sur le widget", r.status)
        s.faults.forEach { field("Anomalie", it) }
        r?.details?.forEach { pair(it.label, it.value, if (it.tone == Tone.NORMAL) WHITE else WidgetRenderer.color(it.tone)) }
        if (r != null) pair("Données vérifiées", r.dataAt?.let { moment(it) } ?: "heure non publiée")
        pair("Version installée", version ?: "inconnue")
        pair("Dernière lecture réussie", moment(s.memo.successAt) ?: "jamais")
        pair("Dernière erreur", moment(s.memo.failureAt)?.let { it + if (s.memo.successAt > s.memo.failureAt) ", résolue" else "" } ?: "aucune")
        if (s.memo.failureAt > 0 && s.memo.failure !in s.faults) line(s.memo.failure, GREY)
    }

    private fun widget(fits: List<Fit>) = card("Widget") {
        if (fits.isEmpty()) line("Non posé sur l'écran d'accueil", GREY)
        fits.forEach {
            pair("%.0f × %.0f dp".format(Locale.FRANCE, it.size.width, it.size.height), "${it.look.label}, contenu %.0f dp".format(Locale.FRANCE, it.needed) +
                if (it.needed > it.size.height) ", trop haut" else "")
        }
    }

    private fun readings() = card("Dernières relectures") {
        val exact = Alarm.exact(this@DiagnosticActivity)
        line(if (exact) "Alarme précise, toutes les 5 minutes" else "Alarme imprécise : autorisation refusée", if (exact) GREEN else ORANGE)
        line("Économiseur de batterie ${if (Alarm.saver(this@DiagnosticActivity)) "actif" else "inactif"}", GREY)
        Journal(this@DiagnosticActivity).entries().forEach { e ->
            pair("${moment(e.at, seconds = true)!!.removePrefix("aujourd'hui à ")}, ${e.causes.joinToString(" et ") { it.label }}",
                if (e.changed.isEmpty()) "rien de nouveau" else e.changed.joinToString("\n") { app ->
                    app.label + e.fields[app]?.let { " : ${it.joinToString()}" }.orEmpty()
                }, if (e.changed.isEmpty()) GREY else WHITE)
        }
    }

    private fun measures() = card("Mesures de la version ${BuildConfig.VERSION_NAME}") {
        val stats = Stats(this@DiagnosticActivity)
        moment(stats.since())?.let { line("Depuis $it, 7 jours gardés", GREY) }
        val boot = stats.boot()?.takeIf { it.observed }
        if (boot == null) field("Démarrage du téléphone", "aucun observé depuis le début des mesures")
        else field("Démarrage du téléphone, ${moment(boot.at)}", "première relecture ${moment(boot.firstRead)}, ${boot.cause.label}")
        stats.days().forEach { field(DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.FRANCE).format(it.date), summary(it)) }
    }

    private fun stateOf(s: SourceState): Pair<String, Int> = when {
        !s.installed -> "Non installée" to GREY
        !s.published -> "Installée, ne publie pas encore de ligne" to ORANGE
        s.stale -> "Relecture ratée, ligne gardée de ${clock(s.memo.successAt)}" to ORANGE
        s.reading == null -> "Lecture ratée" to RED
        s.faults.isEmpty() -> "Lue, aucune anomalie" to GREEN
        else -> "Lue, ${s.faults.size} anomalie${if (s.faults.size > 1) "s" else ""}" to ORANGE
    }

    /** Une carte et ce qu'elle contient. */
    private inner class Card(private val view: LinearLayout) {
        fun line(s: String, color: Int, top: Int = 2) = view.addView(text(s, 15f, color), margins(top = top))

        fun field(label: String, value: String) {
            view.addView(text(label, 13f, GREY), margins(top = 10))
            view.addView(text(value, 15f, WHITE).apply { setTextIsSelectable(true) })
        }

        /** Libellé à gauche, valeur à droite : une ligne par précision. */
        fun pair(label: String, value: String, color: Int = WHITE) {
            val row = LinearLayout(this@DiagnosticActivity)
            fun cell(v: TextView) = row.addView(v, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            cell(text(label, 14f, GREY))
            cell(text(value, 14f, color).apply { gravity = Gravity.END; setTextIsSelectable(true) })
            view.addView(row, margins(top = 8))
        }
    }

    private fun card(title: String, fill: Card.() -> Unit) {
        val view = column().apply {
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = GradientDrawable().apply { cornerRadius = dp(18).toFloat(); setColor(0xFF1A2129.toInt()) }
        }
        view.addView(text(title, 18f, WHITE, bold = true))
        Card(view).fill()
        cards.addView(view, margins(top = 12))
    }

    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    private fun text(s: String, size: Float, color: Int, bold: Boolean = false, mono: Boolean = false) = TextView(this).apply {
        text = s
        setTextColor(color)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
        typeface = if (mono) Typeface.MONOSPACE else if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
    }

    private fun margins(top: Int = 0) = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT,
    ).apply { topMargin = dp(top) }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    companion object {
        private const val SUBTITLE = "Contrôles, précisions et mesures"
        private const val RELOAD = "Relire maintenant"
        private const val WHITE = 0xFFFFFFFF.toInt()
        private const val GREY = 0xFFA9B4C0.toInt()
        private const val GREEN = 0xFF7DD69B.toInt()
        private const val ORANGE = 0xFFF5B54A.toInt()
        private const val RED = 0xFFF2647A.toInt()

        private fun count(map: Map<App, Int>) = map.entries.sortedBy { it.key }.joinToString { "${it.key.label} ${it.value}" }

        internal fun summary(d: Day): String = listOf(
            "Relectures : ${d.reads}, alarmes : ${d.alarms}, dont ${d.saver} en économie de batterie",
            "Ouvertures de Centre : ${d.opened}, widget de plus de 6 min : ${d.old}" + if (d.old > 0) " (pire ${d.worst} min)" else "",
            if (d.failures.isEmpty()) "Aucune lecture ratée" else "Lectures ratées : ${count(d.failures)}",
        ).joinToString("\n")

        /** « le 19 décembre de 06h16 à 11h40 », ou début et fin complets si l'anomalie a passé minuit. */
        internal fun span(from: Long, to: Long, today: LocalDate = LocalDate.now()): String {
            val same = local(from).toLocalDate() == local(to).toLocalDate()
            if (!same) return "${moment(from, today)}, terminée ${moment(to, today)}"
            return if (clock(from) == clock(to)) moment(from, today)!! else moment(from, today)!!.replace(" à ", " de ") + " à ${clock(to)}"
        }

        private fun local(ms: Long) = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault())
        private fun clock(ms: Long, seconds: Boolean = false): String = DateTimeFormatter.ofPattern(if (seconds) "HH'h'mm'min'ss" else "HH'h'mm").format(local(ms))

        /** « aujourd'hui à 18h02 », « le 17 décembre à 18h02 », null si jamais. */
        internal fun moment(ms: Long, today: LocalDate = LocalDate.now(), seconds: Boolean = false): String? {
            if (ms <= 0) return null
            val day = local(ms).toLocalDate()
            val name = if (day == today) "aujourd'hui" else "le " + DateTimeFormatter.ofPattern("d MMMM", Locale.FRANCE).format(day)
            return "$name à ${clock(ms, seconds)}"
        }
    }
}
