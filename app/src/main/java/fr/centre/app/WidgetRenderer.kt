package fr.centre.app

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Path
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.util.SizeF
import android.util.TypedValue.COMPLEX_UNIT_DIP
import android.util.TypedValue.COMPLEX_UNIT_SP
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.RemoteViews
import android.widget.TextView
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.floor

/** Présentations, de la plus ample à la plus serrée. [pad] : marge haute et basse de chaque ligne, en dp. */
enum class Look(val label: String, val names: Boolean, val title: Float, val detail: Float, val icon: Int, val pad: Int, val twoLines: Boolean) {
    AMPLE("ample", true, 16f, 13f, 48, 9, true),
    NORMAL("normale", true, 16f, 12f, 44, 7, true),
    SERREE("serrée", true, 15f, 12f, 40, 5, true),
    COMPACTE("compacte", true, 14f, 11f, 36, 3, true),
    SANS_NOMS("sans les noms", false, 14f, 11f, 34, 3, true),
    MINIMALE("minimale", false, 13f, 10f, 30, 2, false),
}

/** Choix fait pour une taille : présentation, hauteur dont le contenu a besoin et marge ajoutée par ligne, en dp. */
data class Fit(val size: SizeF, val look: Look, val needed: Float, val extra: Float)

/**
 * Mesures gardées en mémoire d'une relecture à l'autre : tant que les lignes et l'écran ne changent pas, rien n'est
 * recréé pour être mesuré. Rien n'est écrit sur le téléphone. À utiliser depuis un seul fil.
 */
class Measures {
    private var screen = ""
    internal val heads = mutableMapOf<Triple<Float, Int, Boolean>, Float>()
    internal val rows = mutableMapOf<Triple<Line, Look, Float>, RowSizes>()
    internal val fits = mutableMapOf<Triple<List<Line>, SizeF, Boolean>, Fit>()

    /** Vide tout si l'écran ou la taille du texte ont changé, ou si trop de lignes différentes se sont accumulées. */
    internal fun check(config: String) {
        if (config == screen && rows.size < LIMIT && fits.size < LIMIT) return
        screen = config
        heads.clear(); rows.clear(); fits.clear()
    }

    private companion object { const val LIMIT = 64 }
}

/** Tailles calculées pour une ligne : titre et détail en sp, largeur des barres en dp. */
internal class RowSizes(val title: Float, val detail: Float, val bars: Float)

/**
 * Dessine le widget. Pour chaque taille annoncée par le lanceur, Centre mesure vraiment la hauteur du contenu et garde la
 * présentation la plus ample qui tient entière : ni seuil fixe (LECONS.md, 6), ni ligne coupée. La place restante est
 * partagée entre les lignes, avec une limite pour éviter les grands vides.
 */
class WidgetRenderer(
    private val ctx: Context,
    /** Fin de l'en-tête : heure de lecture ou anomalies. */
    private val stamp: Stamp? = null,
    /** Après la création des vues à mesurer : les tests y posent la police du Pixel. */
    private val onInflate: (View) -> Unit = {},
    private val measures: Measures = Measures(),
    private val iconOf: (App) -> Drawable? = { icon(ctx, it) },
) {
    private val density = ctx.resources.displayMetrics.density
    private val icons = mutableMapOf<Pair<App, Int>, Bitmap?>()
    private val launches = mutableMapOf<App, Intent?>()

    fun render(lines: List<Line>, sizes: List<SizeF>): Pair<RemoteViews, List<Fit>> {
        measures.check("$density/${ctx.resources.configuration.fontScale}")
        val fits = sizes.distinct().map { measures.fits.getOrPut(Triple(lines, it, stamp?.alert == true)) { fit(lines, it) } }
        val views = fits.associate { it.size to build(lines, it.look, it.extra, it.size.width, final = true) }
        return (if (views.size == 1) views.values.single() else RemoteViews(views)) to fits
    }

    internal fun fit(lines: List<Line>, size: SizeF): Fit {
        var look = Look.entries.first()
        var needed = height(build(lines, look, 0f, size.width), size.width)
        for (next in Look.entries.drop(1)) {
            if (needed <= size.height) break
            look = next
            needed = height(build(lines, look, 0f, size.width), size.width)
        }
        val spare = (size.height - needed - SAFETY).coerceAtLeast(0f)
        // Chaque ligne a deux marges, l'en-tête compte pour une ligne.
        return Fit(size, look, needed, (spare / (2 * (lines.size + 1))).coerceAtMost(MAX_EXTRA))
    }

    /** Hauteur réelle du contenu, en dp, à cette largeur, police et taille de texte du téléphone comprises. */
    private fun height(views: RemoteViews, widthDp: Float): Float {
        return measured(views, widthDp).measuredHeight / density
    }

    private fun measured(views: RemoteViews, widthDp: Float): View {
        val v = views.apply(ctx, FrameLayout(ctx))
        onInflate(v)
        v.measure(
            View.MeasureSpec.makeMeasureSpec((widthDp * density).toInt(), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        return v
    }

    private fun textWidth(v: TextView, text: CharSequence = v.text) = v.paint.measureText(text.toString())

    /** Réduction de l'en-tête (1 au plus) pour que le titre, la plus longue date et sa fin tiennent entiers. */
    private fun headScale(widthDp: Float): Float = measures.heads.getOrPut(Triple(widthDp, stamp?.text?.length ?: 0, stamp?.alert == true)) {
        val v = measured(RemoteViews(ctx.packageName, R.layout.widget_centre).apply { head(this, 0f, 1f) }, widthDp)
        val head = v.findViewById<ViewGroup>(R.id.entete)
        val chevron = head.getChildAt(head.childCount - 1).measuredWidth
        val room = head.measuredWidth - head.paddingLeft - head.paddingRight - chevron - 8 * density
        val need = textWidth(v.findViewById(R.id.titre)) + textWidth(v.findViewById(R.id.date), LONGEST_DATE) +
            textWidth(v.findViewById(R.id.etat))
        (room / need).coerceIn(0.75f, 1f)
    }

    /** Largeur des barres, en dp, pour que leurs textes tiennent entiers. */
    private fun barsWidth(line: Line, look: Look, widthDp: Float): Float {
        if (line.bars.isEmpty()) return MIN_BARS
        val v = measured(row(line, look, 0f, true, true, RowSizes(look.title, look.detail, MIN_BARS)), widthDp)
        val widest = maxOf(textWidth(v.findViewById(R.id.barre1_texte)), textWidth(v.findViewById(R.id.barre2_texte)))
        return (widest / density + 2).coerceIn(MIN_BARS, MAX_BARS)
    }

    private fun sizes(line: Line, look: Look, widthDp: Float): RowSizes {
        val bars = barsWidth(line, look, widthDp)
        val v = measured(row(line, look, 0f, true, true, RowSizes(look.title, look.detail, bars)), widthDp)
        return RowSizes(fitting(v.findViewById(R.id.principal), look.title), fitting(v.findViewById(R.id.detail), look.detail), bars)
    }

    /** Taille d'un texte : réduite de 2 au plus si cela lui évite une seconde ligne ou une coupure, sinon laissée telle quelle. */
    private fun fitting(v: TextView, size: Float): Float {
        if (v.visibility == View.GONE || v.text.isEmpty()) return size
        val ratio = (v.measuredWidth - density) / textWidth(v)
        if (ratio >= 1f) return size
        val smaller = floor(size * ratio * 4) / 4
        return if (smaller >= size - 2) smaller else size
    }

    private fun head(rv: RemoteViews, pad: Float, scale: Float) {
        rv.setViewPadding(R.id.entete, px(18f), px(pad + 4), px(14f), px(pad))
        rv.setTextViewTextSize(R.id.titre, COMPLEX_UNIT_SP, 15 * scale)
        rv.setTextViewTextSize(R.id.date, COMPLEX_UNIT_SP, 13 * scale)
        rv.setTextViewTextSize(R.id.etat, COMPLEX_UNIT_SP, 13 * scale)
        rv.setTextViewText(R.id.etat, stamp?.let { " · ${it.text}" }.orEmpty())
        rv.setTextColor(R.id.etat, if (stamp?.alert == true) color(Tone.ORANGE) else SOFT)
    }

    /** [final] : le widget envoyé à Android. Les essais de mesure se passent d'icônes et de gestes, inutiles à la hauteur. */
    private fun build(lines: List<Line>, look: Look, extra: Float, widthDp: Float, final: Boolean = false): RemoteViews {
        val rv = RemoteViews(ctx.packageName, R.layout.widget_centre)
        head(rv, look.pad + 2 + extra, headScale(widthDp))
        if (final) rv.setOnClickPendingIntent(R.id.entete, open(Intent(ctx, DiagnosticActivity::class.java), 1))
        rv.setViewVisibility(R.id.vide, if (lines.isEmpty()) View.VISIBLE else View.GONE)
        rv.setTextViewText(R.id.vide, ctx.getString(R.string.widget_empty))
        rv.removeAllViews(R.id.lignes)
        lines.forEachIndexed { i, line ->
            val sizes = measures.rows.getOrPut(Triple(line, look, widthDp)) { sizes(line, look, widthDp) }
            rv.addView(R.id.lignes, row(line, look, extra, first = i == 0, last = i == lines.lastIndex, sizes, final))
        }
        return rv
    }

    private fun row(line: Line, look: Look, extra: Float, first: Boolean, last: Boolean, sizes: RowSizes, final: Boolean = false): RemoteViews {
        val rv = RemoteViews(ctx.packageName, R.layout.widget_ligne)
        val pad = look.pad + extra
        rv.setViewVisibility(R.id.filet, if (first) View.GONE else View.VISIBLE)
        // Un peu plus de marge en bas de la dernière ligne : les arrondis de la carte.
        rv.setViewPadding(R.id.contenu, px(16f), px(pad), px(14f), px(if (last) pad + 4 else pad))
        rv.setViewLayoutWidth(R.id.icone, look.icon.toFloat(), COMPLEX_UNIT_DIP)
        rv.setViewLayoutHeight(R.id.icone, look.icon.toFloat(), COMPLEX_UNIT_DIP)
        if (final) icons.getOrPut(line.app to look.icon) { tile(line.app, look.icon) }?.let { rv.setImageViewBitmap(R.id.icone, it) }

        rv.setViewVisibility(R.id.nom, if (look.names) View.VISIBLE else View.GONE)
        rv.setTextViewText(R.id.nom, line.app.label)
        rv.setTextColor(R.id.nom, appColor(line.app))
        rv.setTextViewTextSize(R.id.nom, COMPLEX_UNIT_SP, look.detail)
        rv.setTextViewText(R.id.principal, line.main)
        rv.setTextColor(R.id.principal, if (line.muted) GREY else WHITE)
        rv.setTextViewTextSize(R.id.principal, COMPLEX_UNIT_SP, sizes.title)
        rv.setInt(R.id.principal, "setMaxLines", if (look.twoLines) 2 else 1)

        val pill = isPill(line)
        rv.setViewVisibility(R.id.pastille, if (pill) View.VISIBLE else View.GONE)
        if (pill) {
            rv.setTextViewText(R.id.pastille, line.status)
            rv.setTextColor(R.id.pastille, color(line.tone))
            rv.setInt(R.id.pastille, "setBackgroundResource",
                if (line.tone == Tone.RED) R.drawable.widget_pastille_rouge else R.drawable.widget_pastille_orange)
        }
        val detail = detail(line, pill)
        rv.setViewVisibility(R.id.detail, if (detail.isEmpty()) View.GONE else View.VISIBLE)
        rv.setTextViewText(R.id.detail, detail)
        rv.setTextViewTextSize(R.id.detail, COMPLEX_UNIT_SP, sizes.detail)

        rv.setViewVisibility(R.id.barres, if (line.bars.isEmpty()) View.GONE else View.VISIBLE)
        rv.setViewLayoutWidth(R.id.barres, sizes.bars, COMPLEX_UNIT_DIP)
        bar(rv, line.bars.getOrNull(0), R.id.barre1_texte, R.id.barre1)
        bar(rv, line.bars.getOrNull(1), R.id.barre2_texte, R.id.barre2)
        if (final) launches.getOrPut(line.app) { ctx.packageManager.getLaunchIntentForPackage(line.app.pkg) }?.let {
            rv.setOnClickPendingIntent(R.id.ligne, open(it, 10 + line.app.ordinal))
        }
        return rv
    }

    private fun bar(rv: RemoteViews, bar: Bar?, text: Int, progress: Int) {
        rv.setViewVisibility(text, if (bar == null) View.GONE else View.VISIBLE)
        rv.setViewVisibility(progress, if (bar == null) View.GONE else View.VISIBLE)
        if (bar == null) return
        rv.setTextViewText(text, barText(bar))
        rv.setProgressBar(progress, 100, bar.percent, false)
        val tint = if (bar.tone == Tone.NORMAL) appColor(App.MESHEURES) else color(bar.tone)
        rv.setColorStateList(progress, "setProgressTintList", ColorStateList.valueOf(tint))
    }

    private fun open(intent: Intent, code: Int): PendingIntent = PendingIntent.getActivity(
        ctx, code, intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    /** Vraie icône de l'application, en carré arrondi, sur un fond à sa couleur. */
    private fun tile(app: App, dp: Int): Bitmap? {
        val size = px(dp.toFloat())
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        fun clip(inset: Float, radius: Float) = canvas.clipPath(Path().apply {
            addRoundRect(inset, inset, size - inset, size - inset, radius, radius, Path.Direction.CW)
        })
        clip(0f, size * 0.28f)
        canvas.drawColor((appColor(app) and 0xFFFFFF) or 0x40000000)
        val icon = iconOf(app) ?: return bitmap
        val border = size * 0.06f
        clip(border, size * 0.23f)
        if (icon is AdaptiveIconDrawable) {
            // Les couches débordent du cadre visible d'un quart de chaque côté (108 dp pour 72 visibles).
            val inner = size - 2 * border
            val from = (border - inner / 4).toInt()
            val to = (size - border + inner / 4).toInt()
            listOfNotNull(icon.background, icon.foreground).forEach { it.setBounds(from, from, to, to); it.draw(canvas) }
        } else {
            icon.setBounds(border.toInt(), border.toInt(), (size - border).toInt(), (size - border).toInt())
            icon.draw(canvas)
        }
        return bitmap
    }

    private fun px(dp: Float) = Math.round(dp * density)

    companion object {
        private const val SAFETY = 2f
        private const val MAX_EXTRA = 18f
        private const val MIN_BARS = 96f
        private const val MAX_BARS = 150f
        /** La date change seule à minuit : la place est prévue pour la plus longue. */
        private const val LONGEST_DATE = "mer. 30 sept."
        private const val WHITE = 0xFFFFFFFF.toInt()
        private const val GREY = 0x99FFFFFF.toInt()
        private const val SOFT = 0xBFFFFFFF.toInt()

        fun icon(ctx: Context, app: App): Drawable? = runCatching { ctx.packageManager.getApplicationIcon(app.pkg) }.getOrNull()

        fun appColor(app: App): Int = when (app) {
            App.MESHEURES -> 0xFF7FB2FF
            App.ETAL -> 0xFF7DD69B
            App.MONEYPILOT -> 0xFFB9A2FF
            App.COFFRE -> 0xFFE8C9A0
        }.toInt()

        fun color(tone: Tone): Int = when (tone) {
            Tone.GREEN -> 0xFF7DD69B
            Tone.ORANGE -> 0xFFF5B54A
            Tone.RED -> 0xFFF2647A
            Tone.DIM -> 0x99FFFFFF
            Tone.NORMAL -> 0xFFFFFFFF
        }.toInt()

        /** Alerte courte, orange ou rouge, sans barres : pastille à droite plutôt que détail. */
        fun isPill(line: Line) = line.bars.isEmpty() && (line.tone == Tone.ORANGE || line.tone == Tone.RED) && line.status.length in 1..14

        /** « 20h00 / 48h00 » devient « 20h / 48h », pour tenir sur une ligne. */
        fun barText(b: Bar) = "${b.label} ${b.value.replace(Regex("(\\d)h00"), "$1h")}".trim()

        /**
         * Détail : premier segment à la couleur du ton, la suite en gris. Avec des barres, ce sont elles qui portent la
         * couleur : colorer « Demain » ferait croire à une alerte pour demain. Des données d'un jour passé disent leur jour,
         * une ligne gardée l'heure de sa lecture.
         */
        fun detail(line: Line, pill: Boolean): CharSequence {
            val out = SpannableStringBuilder(if (pill) "" else line.status)
            if (out.isNotEmpty() && line.bars.isEmpty() && line.tone != Tone.NORMAL) {
                val cut = out.indexOf(" · ").takeIf { it > 0 } ?: out.length
                out.setSpan(ForegroundColorSpan(color(line.tone)), 0, cut, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            val age = line.dataDay?.let { "données du " + DateTimeFormatter.ofPattern("d MMM", Locale.FRANCE).format(it) }
                ?: line.staleAt?.let { "lu à " + DateTimeFormatter.ofPattern("HH'h'mm").format(Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault())) }
            if (age != null) {
                if (out.isNotEmpty()) out.append(" · ")
                out.append(age)
            }
            return out
        }
    }
}
