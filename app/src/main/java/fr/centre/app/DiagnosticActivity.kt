package fr.centre.app

import android.app.Activity
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Écran unique de Centre : le verdict, les quatre sources, puis le détail technique replié. Les deux actions sont en bas,
 * sous le pouce. Suit le thème clair ou sombre du téléphone.
 */
class DiagnosticActivity : Activity() {
    private lateinit var cards: LinearLayout
    private lateinit var button: Button
    private lateinit var share: Button
    private lateinit var status: TextView
    private lateinit var progress: ProgressBar

    /** Parties dépliées, gardées d'une relecture et d'une rotation à l'autre. */
    private val unfolded = mutableSetOf<String>()

    /** Rapport de la dernière relecture affichée. */
    internal var report: String? = null
        private set

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        savedInstanceState?.getStringArrayList(OPEN)?.let(unfolded::addAll)

        val page = column().apply { setPadding(dp(16), dp(12), dp(16), dp(16)) }
        page.addView(text("Centre", 28f, color(R.color.texte), bold = true).apply { isAccessibilityHeading = true })
        status = text(SUBTITLE, 15f, color(R.color.texte_doux))
        page.addView(status)
        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
            visibility = View.INVISIBLE
        }
        page.addView(progress, margins(top = 4))
        cards = column().apply { id = R.id.sources }
        page.addView(cards, margins())

        // Sur un grand écran, la page garde une largeur de lecture confortable.
        val width = if (resources.configuration.screenWidthDp > MAX_WIDTH_DP) dp(MAX_WIDTH_DP) else FrameLayout.LayoutParams.MATCH_PARENT
        val centered = FrameLayout(this)
        centered.addView(page, FrameLayout.LayoutParams(width, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL))

        share = Button(this, null, 0, android.R.style.Widget_Material_Button_Borderless_Colored).apply {
            text = "Partager le rapport"
            isAllCaps = false
            isEnabled = false
            setOnClickListener { shareReport() }
        }
        button = Button(this).apply {
            id = R.id.relire
            text = RELOAD
            isAllCaps = false
            setOnClickListener { reload(Cause.MAIN) }
        }
        val actions = LinearLayout(this).apply { setPadding(dp(12), dp(4), dp(12), dp(8)) }
        actions.addView(share, LinearLayout.LayoutParams(0, dp(52), 1f))
        actions.addView(button, LinearLayout.LayoutParams(0, dp(52), 1f))

        val root = column()
        root.addView(ScrollView(this).apply { addView(centered) }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(actions)
        root.setOnApplyWindowInsetsListener { v, insets ->
            val i = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            v.setPadding(i.left, i.top, i.right, i.bottom)
            insets
        }
        setContentView(root)
    }

    override fun onResume() { super.onResume(); reload(Cause.OUVERTURE) }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putStringArrayList(OPEN, ArrayList(unfolded))
    }

    private fun reload(cause: Cause) {
        button.isEnabled = false
        button.text = "Lecture en cours…"
        progress.visibility = View.VISIBLE
        Refresher.request(this, cause) { result ->
            if (isDestroyed) return@request
            result.onSuccess { (states, fits) ->
                val fetcher = PhoneFetcher(applicationContext)
                show(states, App.entries.associateWith(fetcher::version), fits)
            }.onFailure { status.text = "Relecture impossible : $it" }
            button.isEnabled = true
            button.text = RELOAD
            progress.visibility = View.INVISIBLE
        }
    }

    internal fun show(states: List<SourceState>, versions: Map<App, String?>, fits: List<Fit>) {
        status.text = "Relu à ${DateTimeFormatter.ofPattern("HH'h'mm").format(LocalTime.now())}"
        val exits = Exits.recent(this)
        report = Report.build(this, states, versions, fits, exits)
        share.isEnabled = true
        cards.removeAllViews()
        checks(states, exits)
        val lines = Lines.of(states).associateBy { it.app }
        states.forEach { source(it, lines[it.app], versions[it.app]) }
        widget(fits)
        readings()
        measures()
        about()
    }

    private fun shareReport() {
        val text = report ?: return
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
        startActivity(Intent.createChooser(send, "Partager le rapport de Centre"))
    }

    /** Verdict de la dernière relecture, arrêts anormaux de Centre, puis anomalies terminées depuis moins de 7 jours. */
    private fun checks(states: List<SourceState>, exits: List<Exits.Exit>) = card("Contrôles") {
        val log = FaultLog(this@DiagnosticActivity)
        val (ongoing, ended) = log.entries().partition(log::ongoing)
        val present = states.count { it.installed }
        if (ongoing.isEmpty()) line("$present source${s(present)} lue${s(present)} sans anomalie", color(R.color.vert), size = 17f)
        else line("${ongoing.size} anomalie${s(ongoing.size)} en ce moment", color(R.color.orange), size = 17f)
        ongoing.forEach { field("${it.app.label} ${it.version}", "${it.text}, depuis ${moment(it.first)}") }
        if (exits.isNotEmpty()) {
            // Ce qui compte : un arrêt de la version installée. Les plus anciens restent visibles, sans alarmer.
            val installed = Exits.installedAt(this@DiagnosticActivity)
            val recent = exits.count { it.at > installed }
            val last = exits.maxBy { it.at }
            if (recent > 0) line("Centre arrêté $recent fois depuis cette version", color(R.color.rouge), size = 17f)
            else line("Aucun arrêt de Centre depuis cette version, installée ${moment(installed)}", color(R.color.texte), top = 8)
            field("Dernier arrêt ${moment(last.at)}", last.label, color(if (recent > 0) R.color.rouge else R.color.texte_doux))
            fold("arrets", "Arrêts sur 7 jours (${exits.size})") {
                exits.forEach { field("${moment(it.at)}, ${it.label}", it.proof) }
            }
        }
        if (ended.isNotEmpty()) fold("terminees", "Terminées, 7 jours gardés (${ended.size})") {
            ended.forEach { field("${it.app.label} ${it.version}, ${span(it.first, it.last)}", "${it.text}, ${it.count} relecture${s(it.count)}") }
        }
    }

    private fun source(s: SourceState, line: Line?, version: String?) = card(s.app.label, dot = WidgetRenderer.appColor(s.app)) {
        val (state, tone) = stateOf(s)
        line(state, tone)
        if (line != null) {
            line(line.main, color(R.color.texte), top = 8, size = 17f, bold = true)
            if (line.status.isNotEmpty()) line(line.status, color(R.color.texte_doux))
            line.bars.forEach { pair(it.label, it.value, tone(it.tone)) }
        } else field("Ligne affichée", if (!s.installed) "aucune, application absente" else "aucune, rien à signaler")
        if (!s.installed) return@card
        val r = s.reading
        // Le bénéfice d'Étal prend la place du statut de MoneyPilot : sans cette ligne, il serait perdu.
        if (r != null && line != null && r.status.isNotEmpty() && r.status != line.status) field("Statut non affiché sur le widget", r.status)
        r?.profit?.let { profit ->
            field("Bénéfice publié, affiché sur la ligne MoneyPilot", profit.shownText)
            when (profit.estimated) {
                true -> line("Estimation : Étal signale une charge manquante ou non confirmée", color(R.color.orange))
                null -> line("Étal ne dit pas si ses charges sont complètes", color(R.color.texte_doux))
                false -> Unit
            }
        }
        s.faults.forEach { field("Anomalie", it, color(R.color.orange)) }
        r?.details?.forEach { pair(it.label, it.value, tone(it.tone)) }
        pair("Lue par Centre", moment(s.memo.successAt) ?: "jamais")
        if (r != null) pair("Données vérifiées", r.dataAt?.let { moment(it) } ?: "heure non publiée")
        fold("source.${s.app.name}", "Détails techniques") {
            pair("Version installée", version ?: "inconnue")
            pair("Dernière erreur", moment(s.memo.failureAt)?.let { it + if (s.memo.successAt > s.memo.failureAt) ", résolue" else "" } ?: "aucune")
            if (s.memo.failureAt > 0 && s.memo.failure !in s.faults) line(s.memo.failure, color(R.color.texte_doux))
        }
        packageManager.getLaunchIntentForPackage(s.app.pkg)?.let { launch -> action("Ouvrir ${s.app.label}") { startActivity(launch) } }
    }

    private fun widget(fits: List<Fit>) = card("Widget") {
        if (fits.isEmpty()) line("Non posé sur l'écran d'accueil", color(R.color.texte_doux))
        fits.forEach {
            pair("%.0f × %.0f dp".format(Locale.FRANCE, it.size.width, it.size.height), "${it.look.label}, contenu %.0f dp".format(Locale.FRANCE, it.needed) +
                if (it.needed > it.size.height) ", trop haut" else "")
        }
        val exact = Alarm.exact(this@DiagnosticActivity)
        line(if (exact) "Alarme précise, toutes les 5 minutes" else "Alarme imprécise : autorisation refusée", color(if (exact) R.color.vert else R.color.orange), top = 8)
        line("Économiseur de batterie ${if (Alarm.saver(this@DiagnosticActivity)) "actif" else "inactif"}", color(R.color.texte_doux))
    }

    private fun readings() = card("Historique") {
        fold("relectures", "Dernières relectures") {
            Journal(this@DiagnosticActivity).entries().forEach { e ->
                pair("${moment(e.at, seconds = true)!!.removePrefix("aujourd'hui à ")}, ${e.causes.joinToString(" et ") { it.label }}",
                    if (e.changed.isEmpty()) "rien de nouveau" else e.changed.joinToString("\n") { app ->
                        app.label + e.fields[app]?.let { " : ${it.joinToString()}" }.orEmpty()
                    }, color(if (e.changed.isEmpty()) R.color.texte_doux else R.color.texte))
            }
        }
    }

    private fun measures() = card("Mesures, 7 jours gardés") {
        val stats = Stats(this@DiagnosticActivity)
        val boot = stats.boot()?.takeIf { it.observed }
        if (boot == null) field("Démarrage du téléphone", "aucun observé depuis le début des mesures")
        else field("Démarrage du téléphone, ${moment(boot.at)}", "première relecture ${moment(boot.firstRead)}, ${boot.cause.label}")
        stats.days().forEach { field(DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.FRANCE).format(it.date) + ", Centre ${it.version}", summary(it)) }
    }

    private fun about() = card("À propos") {
        line("Centre ${BuildConfig.VERSION_NAME}", color(R.color.texte_doux))
        fold("certificat", "Certificat de signature (SHA-256)") {
            line(PhoneFetcher.fingerprint(this@DiagnosticActivity, packageName) ?: "illisible", color(R.color.texte_doux), size = 12f, mono = true)
        }
    }

    private fun stateOf(s: SourceState): Pair<String, Int> = when {
        !s.installed -> "Non installée" to color(R.color.texte_doux)
        !s.published -> "Installée, ne publie pas encore de ligne" to color(R.color.orange)
        s.stale -> "Relecture ratée, ligne gardée de ${clock(s.memo.successAt)}" to color(R.color.orange)
        s.reading == null -> "Lecture ratée" to color(R.color.rouge)
        s.faults.isEmpty() -> "Lue, aucune anomalie" to color(R.color.vert)
        else -> "Lue, ${s.faults.size} anomalie${s(s.faults.size)}" to color(R.color.orange)
    }

    /** Une carte, ou une partie repliable d'une carte, et ce qu'elle contient. */
    private inner class Card(private val view: LinearLayout) {
        fun line(s: String, color: Int, top: Int = 2, size: Float = 15f, bold: Boolean = false, mono: Boolean = false) =
            view.addView(text(s, size, color, bold, mono).apply { if (mono) setTextIsSelectable(true) }, margins(top = top))

        fun field(label: String, value: String, color: Int = color(R.color.texte)) {
            view.addView(text(label, 13f, color(R.color.texte_doux)), margins(top = 10))
            view.addView(text(value, 15f, color).apply { setTextIsSelectable(true) })
        }

        /** Libellé à gauche, valeur à droite : une ligne par précision. */
        fun pair(label: String, value: String, color: Int = color(R.color.texte)) {
            val row = LinearLayout(this@DiagnosticActivity)
            fun cell(v: TextView) = row.addView(v, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            cell(text(label, 14f, color(R.color.texte_doux)))
            cell(text(value, 14f, color).apply { gravity = Gravity.END; setTextIsSelectable(true) })
            view.addView(row, margins(top = 8))
        }

        /** Texte touchable, haut d'au moins 48 dp. */
        fun action(label: String, onClick: (TextView) -> Unit): TextView {
            val v = text(label, 15f, color(R.color.accent)).apply {
                minHeight = dp(48)
                gravity = Gravity.CENTER_VERTICAL
                setOnClickListener { onClick(this) }
            }
            view.addView(v, margins(top = 4))
            return v
        }

        /** Partie repliée : construite tout de suite, montrée au toucher. */
        fun fold(key: String, title: String, fill: Card.() -> Unit) {
            val content = column()
            Card(content).fill()
            fun label() = (if (key in unfolded) "▾ " else "▸ ") + title
            fun apply() { content.visibility = if (key in unfolded) View.VISIBLE else View.GONE }
            action(label()) { header ->
                if (!unfolded.remove(key)) unfolded.add(key)
                header.text = label()
                apply()
            }
            apply()
            view.addView(content, margins())
        }
    }

    private fun card(title: String, dot: Int? = null, fill: Card.() -> Unit) {
        val view = column().apply {
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = GradientDrawable().apply { cornerRadius = dp(20).toFloat(); setColor(color(R.color.carte)) }
        }
        val head = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        if (dot != null) head.addView(
            View(this).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(dot) } },
            LinearLayout.LayoutParams(dp(10), dp(10)).apply { marginEnd = dp(8) },
        )
        head.addView(text(title, 18f, color(R.color.texte), bold = true).apply { isAccessibilityHeading = true })
        view.addView(head)
        Card(view).fill()
        cards.addView(view, margins(top = 12))
    }

    private fun tone(tone: Tone): Int = color(
        when (tone) {
            Tone.GREEN -> R.color.vert
            Tone.ORANGE -> R.color.orange
            Tone.RED -> R.color.rouge
            Tone.DIM -> R.color.texte_doux
            Tone.NORMAL -> R.color.texte
        },
    )

    private fun color(id: Int) = getColor(id)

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
        private const val OPEN = "ouverts"
        private const val MAX_WIDTH_DP = 600

        private fun s(n: Int) = if (n > 1) "s" else ""

        private fun count(map: Map<App, Int>) = map.entries.sortedBy { it.key }.joinToString { "${it.key.label} ${it.value}" }

        internal fun summary(d: Day): String = listOf(
            "Relectures : ${d.reads}, alarmes : ${d.alarms}, dont ${d.saver} en économie de batterie",
            "Ouvertures de Centre : ${d.opened}, widget de plus de 6 min : ${d.old}" + if (d.old > 0) " (pire ${d.worst} min)" else "",
            if (d.failures.isEmpty()) "Aucune lecture ratée" else "Lectures ratées : ${count(d.failures)}",
            if (d.cpuMs == 0L && d.skipped == 0) null
            else "Processeur : ${d.cpuMs / 1000} s, soit ${d.cpuMs / d.reads.coerceAtLeast(1)} ms par relecture ; évitées écran éteint : ${d.skipped}",
        ).filterNotNull().joinToString("\n")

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
