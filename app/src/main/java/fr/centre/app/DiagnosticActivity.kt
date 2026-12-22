package fr.centre.app

import android.app.Activity
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.util.TypedValue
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

/** Écran unique de Centre : état de chaque source, dernière lecture, dernière erreur et sa raison. */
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
            setOnClickListener { reload() }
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

    override fun onResume() { super.onResume(); reload() }

    private fun reload() {
        button.isEnabled = false
        button.text = "Lecture en cours…"
        Refresher.request(this, Cause.MAIN) { result ->
            if (isDestroyed) return@request
            result.onSuccess { (states, fits) ->
                val fetcher = PhoneFetcher(applicationContext)
                show(states, App.entries.associateWith(fetcher::version), fits, Journal(this).entries())
            }.onFailure { status.text = "Relecture impossible : $it" }
            button.isEnabled = true
            button.text = RELOAD
        }
    }

    internal fun show(states: List<SourceState>, versions: Map<App, String?>, fits: List<Fit>, journal: List<Entry>) {
        status.text = SUBTITLE
        val lines = Lines.of(states).associateBy { it.app }
        cards.removeAllViews()
        states.forEach { s ->
            val card = card()
            val (state, color) = stateOf(s)
            card.addView(text(s.app.label, 18f, WHITE, bold = true))
            card.addView(text(state, 15f, color), margins(top = 2))
            val line = lines[s.app]
            field(card, "Ligne affichée", when {
                line != null -> listOf(line.main, line.status).filter { it.isNotEmpty() }.joinToString("\n") +
                    line.bars.joinToString("") { "\n${it.label} ${it.value}" }
                !s.installed -> "aucune, application absente"
                else -> "aucune, rien à signaler"
            })
            if (s.installed) {
                s.reading?.rejected?.takeIf { it.isNotEmpty() }?.let { field(card, "Barres écartées", it.joinToString("\n")) }
                field(card, "Version installée", versions[s.app] ?: "inconnue")
                field(card, "Dernière lecture réussie", moment(s.memo.successAt) ?: "jamais")
                if (s.memo.doc != null) field(card, "Ligne calculée par la source",
                    Contract.published(s.memo.doc)?.let { moment(it, seconds = true) } ?: "heure non indiquée")
                field(card, "Dernière erreur", moment(s.memo.failureAt)?.let { "$it\n${s.memo.failure}" } ?: "aucune")
            }
            cards.addView(card, margins(top = 12))
        }
        val card = card()
        card.addView(text("Widget", 18f, WHITE, bold = true))
        if (fits.isEmpty()) card.addView(text("Non posé sur l'écran d'accueil", 15f, GREY), margins(top = 2))
        fits.forEach {
            field(card, "Taille annoncée", "%.0f × %.0f dp".format(Locale.FRANCE, it.size.width, it.size.height))
            field(card, "Présentation", "${it.look.label}, contenu %.0f dp".format(Locale.FRANCE, it.needed) +
                if (it.needed > it.size.height) ", trop haut pour cette taille" else "")
        }
        cards.addView(card, margins(top = 12))

        val log = card()
        log.addView(text("Dernières relectures", 18f, WHITE, bold = true))
        log.addView(text(if (Alarm.exact(this)) "Alarme précise, toutes les 5 minutes" else "Alarme imprécise : autorisation refusée",
            15f, if (Alarm.exact(this)) GREEN else ORANGE), margins(top = 2))
        journal.forEach { e ->
            field(log, "${moment(e.at, seconds = true)}, ${e.causes.joinToString(" et ") { it.label }}",
                if (e.changed.isEmpty()) "rien de nouveau" else "nouveau : " + e.changed.joinToString { it.label })
        }
        cards.addView(log, margins(top = 12))
        measures()
    }

    private fun measures() {
        val stats = Stats(this)
        val card = card()
        card.addView(text("Mesures sur 7 jours", 18f, WHITE, bold = true))
        stats.boot()?.let {
            field(card, "Démarrage du téléphone, ${moment(it.at)}", "première relecture ${moment(it.firstRead)}, ${it.cause.label}")
        }
        stats.days().forEach { field(card, DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.FRANCE).format(it.date), summary(it)) }
        cards.addView(card, margins(top = 12))
    }

    private fun stateOf(s: SourceState): Pair<String, Int> = when {
        !s.installed -> "Non installée" to GREY
        s.memo.successAt > 0 && !s.stale && s.reading != null -> "Installée, lecture autorisée" to GREEN
        !s.published -> "Installée, ne publie pas encore de ligne" to ORANGE
        s.stale -> "Relecture ratée, ligne gardée de ${clock(s.memo.successAt)}" to ORANGE
        else -> "Lecture ratée" to RED
    }

    private fun field(card: LinearLayout, label: String, value: String, mono: Boolean = false) {
        card.addView(text(label, 13f, GREY), margins(top = 10))
        card.addView(text(value, if (mono) 12f else 15f, WHITE, mono = mono).apply { setTextIsSelectable(true) })
    }

    private fun card() = column().apply {
        setPadding(dp(16), dp(14), dp(16), dp(14))
        background = GradientDrawable().apply { cornerRadius = dp(18).toFloat(); setColor(0xFF1A2129.toInt()) }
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
        private const val SUBTITLE = "État des quatre sources"
        private const val RELOAD = "Relire maintenant"
        private const val WHITE = 0xFFFFFFFF.toInt()
        private const val GREY = 0xFFA9B4C0.toInt()
        private const val GREEN = 0xFF7DD69B.toInt()
        private const val ORANGE = 0xFFF5B54A.toInt()
        private const val RED = 0xFFF2647A.toInt()

        private fun count(map: Map<App, Int>) = map.entries.sortedBy { it.key }.joinToString { "${it.key.label} ${it.value}" }

        internal fun summary(d: Day): String = listOfNotNull(
            "Relectures : ${d.reads}, alarmes : ${d.alarms}",
            "En retard, téléphone éveillé : ${d.late}" + if (d.late > 0) " (pire ${d.worst} min)" else "",
            "Différées par la veille : ${d.asleep}",
            if (d.failures.isEmpty()) "Aucune lecture ratée" else "Lectures ratées : ${count(d.failures)}",
            if (d.old.isEmpty()) null else "Ligne d'un jour passé : ${count(d.old)}",
        ).joinToString("\n")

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
