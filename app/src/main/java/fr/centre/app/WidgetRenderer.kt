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
import android.widget.FrameLayout
import android.widget.RemoteViews
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Présentations, de la plus ample à la plus serrée. [pad] : marge haute et basse de chaque ligne, en dp. */
enum class Look(val label: String, val names: Boolean, val title: Float, val detail: Float, val icon: Int, val pad: Int, val twoLines: Boolean) {
    AMPLE("ample", true, 17f, 13f, 48, 9, true),
    NORMAL("normale", true, 16f, 12f, 44, 7, true),
    SERREE("serrée", true, 15f, 12f, 40, 5, true),
    COMPACTE("compacte", true, 14f, 11f, 36, 3, true),
    SANS_NOMS("sans les noms", false, 14f, 11f, 34, 3, true),
    MINIMALE("minimale", false, 13f, 10f, 30, 2, false),
}

/** Choix fait pour une taille : présentation, hauteur dont le contenu a besoin et marge ajoutée par ligne, en dp. */
data class Fit(val size: SizeF, val look: Look, val needed: Float, val extra: Float)

/**
 * Dessine le widget. Pour chaque taille annoncée par le lanceur, Centre mesure vraiment la hauteur du contenu et garde la
 * présentation la plus ample qui tient entière : ni seuil fixe (LECONS.md, 6), ni ligne coupée. La place restante est
 * partagée entre les lignes, avec une limite pour éviter les grands vides.
 */
class WidgetRenderer(private val ctx: Context, private val iconOf: (App) -> Drawable? = { icon(ctx, it) }) {
    private val density = ctx.resources.displayMetrics.density
    private val icons = mutableMapOf<Pair<App, Int>, Bitmap?>()

    fun render(lines: List<Line>, sizes: List<SizeF>): Pair<RemoteViews, List<Fit>> {
        val fits = sizes.distinct().map { fit(lines, it) }
        val views = fits.associate { it.size to build(lines, it.look, it.extra) }
        return (if (views.size == 1) views.values.single() else RemoteViews(views)) to fits
    }

    internal fun fit(lines: List<Line>, size: SizeF): Fit {
        val tried = Look.entries.map { it to height(build(lines, it, 0f), size.width) }
        val (look, needed) = tried.firstOrNull { it.second <= size.height } ?: tried.last()
        val spare = (size.height - needed - SAFETY).coerceAtLeast(0f)
        // Chaque ligne a deux marges, l'en-tête compte pour une ligne.
        return Fit(size, look, needed, (spare / (2 * (lines.size + 1))).coerceAtMost(MAX_EXTRA))
    }

    /** Hauteur réelle du contenu, en dp, à cette largeur, police et taille de texte du téléphone comprises. */
    private fun height(views: RemoteViews, widthDp: Float): Float {
        val v = views.apply(ctx, FrameLayout(ctx))
        v.measure(
            View.MeasureSpec.makeMeasureSpec((widthDp * density).toInt(), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        return v.measuredHeight / density
    }

    private fun build(lines: List<Line>, look: Look, extra: Float): RemoteViews {
        val rv = RemoteViews(ctx.packageName, R.layout.widget_centre)
        val head = look.pad + 2 + extra
        rv.setViewPadding(R.id.entete, px(18f), px(head + 4), px(14f), px(head))
        rv.setTextViewText(R.id.nombre, if (lines.isEmpty()) "" else " · ${lines.size} appli${if (lines.size > 1) "s" else ""}")
        rv.setOnClickPendingIntent(R.id.entete, open(Intent(ctx, DiagnosticActivity::class.java), 1))
        rv.setViewVisibility(R.id.vide, if (lines.isEmpty()) View.VISIBLE else View.GONE)
        rv.setTextViewText(R.id.vide, ctx.getString(R.string.widget_empty))
        rv.removeAllViews(R.id.lignes)
        lines.forEachIndexed { i, line -> rv.addView(R.id.lignes, row(line, look, extra, first = i == 0, last = i == lines.lastIndex)) }
        return rv
    }

    private fun row(line: Line, look: Look, extra: Float, first: Boolean, last: Boolean): RemoteViews {
        val rv = RemoteViews(ctx.packageName, R.layout.widget_ligne)
        val pad = look.pad + extra
        rv.setViewVisibility(R.id.filet, if (first) View.GONE else View.VISIBLE)
        // Un peu plus de marge en bas de la dernière ligne : les arrondis de la carte.
        rv.setViewPadding(R.id.contenu, px(16f), px(pad), px(14f), px(if (last) pad + 4 else pad))
        rv.setViewLayoutWidth(R.id.icone, look.icon.toFloat(), COMPLEX_UNIT_DIP)
        rv.setViewLayoutHeight(R.id.icone, look.icon.toFloat(), COMPLEX_UNIT_DIP)
        icons.getOrPut(line.app to look.icon) { tile(line.app, look.icon) }?.let { rv.setImageViewBitmap(R.id.icone, it) }

        rv.setViewVisibility(R.id.nom, if (look.names) View.VISIBLE else View.GONE)
        rv.setTextViewText(R.id.nom, line.app.label)
        rv.setTextColor(R.id.nom, appColor(line.app))
        rv.setTextViewTextSize(R.id.nom, COMPLEX_UNIT_SP, look.detail)
        rv.setTextViewText(R.id.principal, line.main)
        rv.setTextColor(R.id.principal, if (line.muted) GREY else WHITE)
        rv.setTextViewTextSize(R.id.principal, COMPLEX_UNIT_SP, look.title)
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
        rv.setTextViewTextSize(R.id.detail, COMPLEX_UNIT_SP, look.detail)

        rv.setViewVisibility(R.id.barres, if (line.bars.isEmpty()) View.GONE else View.VISIBLE)
        bar(rv, line.bars.getOrNull(0), R.id.barre1_texte, R.id.barre1)
        bar(rv, line.bars.getOrNull(1), R.id.barre2_texte, R.id.barre2)
        ctx.packageManager.getLaunchIntentForPackage(line.app.pkg)?.let {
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
        private const val WHITE = 0xFFFFFFFF.toInt()
        private const val GREY = 0x99FFFFFF.toInt()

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
         * couleur : colorer « Demain » ferait croire à une alerte pour demain. Une ligne gardée dit l'heure de sa lecture.
         */
        fun detail(line: Line, pill: Boolean): CharSequence {
            val out = SpannableStringBuilder(if (pill) "" else line.status)
            if (out.isNotEmpty() && line.bars.isEmpty() && line.tone != Tone.NORMAL) {
                val cut = out.indexOf(" · ").takeIf { it > 0 } ?: out.length
                out.setSpan(ForegroundColorSpan(color(line.tone)), 0, cut, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            line.staleAt?.let {
                if (out.isNotEmpty()) out.append(" · ")
                out.append("lu à " + DateTimeFormatter.ofPattern("HH'h'mm").format(Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault())))
            }
            return out
        }
    }
}
