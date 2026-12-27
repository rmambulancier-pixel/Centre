package fr.centre.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.util.SizeF
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** Widget aux deux tailles de Mickaël, dessiné par le vrai code. Valeurs inventées. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], qualifiers = "fr-w443dp-h986dp-390dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WidgetTest {
    private val ctx: Context = RuntimeEnvironment.getApplication()
    private val small = SizeF(402f, 338f)
    private val large = SizeF(402f, 455f)

    private var stamp: Stamp? = Stamp("lu à 20h48")
    private fun renderer() = WidgetRenderer(ctx, stamp, ::dress) { app ->
        val f = File(System.getProperty("centre.icones").orEmpty(), "${app.name}.png")
        if (f.isFile) BitmapDrawable(ctx.resources, BitmapFactory.decodeFile(f.path)) else ColorDrawable(WidgetRenderer.appColor(app))
    }

    /** Police plus large que celle du test : Google Sans si elle est fournie, sinon lettres espacées. */
    private var wide = true
    private val fonts = listOf(400, 500).associateWith { File(System.getProperty("centre.police").orEmpty(), "gs$it.ttf") }
    private fun dress(v: View) {
        if (v is ViewGroup) (0 until v.childCount).forEach { dress(v.getChildAt(it)) }
        if (v !is TextView || !wide) return
        val file = fonts.getValue(if (v.id == R.id.titre || v.id == R.id.principal) 500 else 400)
        if (file.isFile) v.typeface = Typeface.createFromFile(file) else v.letterSpacing = 0.045f
    }

    private val hours = Line(App.MESHEURES, "Travail · 8h30 → 16h30", "Demain · Repos", Tone.ORANGE,
        listOf(Bar("Sem.", "20h30 / 48h00", 43, Tone.GREEN), Bar("Quat.", "61h30 / 70h00", 88, Tone.ORANGE)))
    private val usual = listOf(
        hours,
        Line(App.ETAL, "Ventes du mois : 95,00 € net", "Aucun colis à déposer · CA 120,00 €", Tone.GREEN),
        Line(App.MONEYPILOT, "18 €/j sûr · 420 € dispo", "Bénéfice net du mois 57,5 %", Tone.GREEN),
        Line(App.COFFRE, "Délai dans 6 jours", "J-6", Tone.ORANGE),
    )
    /** Le pire : titres sur deux lignes partout, lignes gardées d'une lecture précédente. */
    private val worst = usual.map { it.copy(main = it.main + " et un titre bien trop long pour tenir sur une ligne", staleAt = 1_000_000) }
    private val broken = App.entries.map { Line(it, Lines.UNREADABLE, "", Tone.DIM, muted = true) }

    private fun view(lines: List<Line>, size: SizeF): Pair<View, Fit> {
        val (rv, fits) = renderer().render(lines, listOf(size))
        val d = ctx.resources.displayMetrics.density
        val v = rv.apply(ctx, FrameLayout(ctx))
        dress(v)
        v.findViewById<android.widget.TextClock>(R.id.date).refreshTime()
        assertTrue("date absente", v.findViewById<TextView>(R.id.date).text.isNotEmpty())
        v.measure(View.MeasureSpec.makeMeasureSpec((size.width * d).toInt(), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec((size.height * d).toInt(), View.MeasureSpec.EXACTLY))
        v.layout(0, 0, v.measuredWidth, v.measuredHeight)
        return v to fits.single()
    }

    private fun whole(v: View, count: Int) {
        val rows = v.findViewById<ViewGroup>(R.id.lignes)
        assertEquals(count, rows.childCount)
        assertTrue("haut coupé", v.findViewById<View>(R.id.entete).top >= 0)
        assertTrue("bas coupé : ${rows.bottom} > ${v.height}", rows.bottom <= v.height)
        (0 until count).forEach { assertTrue(rows.getChildAt(it).bottom <= rows.height) }
    }

    /** En-tête et textes des barres affichés en entier (constaté coupés en 0.2 sur le Pixel). */
    private fun uncut(v: View) {
        val row = v.findViewById<ViewGroup>(R.id.lignes).getChildAt(0)
        listOf(v.findViewById<TextView>(R.id.titre), v.findViewById(R.id.date), v.findViewById(R.id.etat), row.findViewById(R.id.barre1_texte), row.findViewById(R.id.barre2_texte)).forEach {
            assertTrue("coupé : ${it.text}", it.paint.measureText(it.text.toString()) <= it.width)
        }
    }

    private fun save(v: View, name: String) {
        val m = 40
        val b = Bitmap.createBitmap(v.width + 2 * m, v.height + 2 * m, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.drawPaint(Paint().apply { shader = LinearGradient(0f, 0f, b.width.toFloat(), b.height.toFloat(), 0xFF050A14.toInt(), 0xFF2B4A75.toInt(), Shader.TileMode.CLAMP) })
        c.translate(m.toFloat(), m.toFloat()); v.draw(c)
        File("build/apercus").mkdirs()
        File("build/apercus/$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun `entier aux deux tailles, avec les noms, sans grand vide`() {
        for ((size, name) in listOf(small to "5x3", large to "5x4")) {
            val (v, fit) = view(usual, size)
            println("$name $fit")
            save(v, "widget-$name"); whole(v, 4)
            assertTrue(fit.look.names)
            val title = v.findViewById<ViewGroup>(R.id.lignes).getChildAt(0).findViewById<TextView>(R.id.principal)
            assertEquals("titre de MesHeures", 1, title.lineCount)
            uncut(v)
            val d = ctx.resources.displayMetrics.density
            assertTrue("vide", v.findViewById<View>(R.id.entete).top / d <= 24)
        }
    }

    @Test fun `entier dans les cas difficiles`() {
        for ((size, name) in listOf(small to "5x3", large to "5x4")) {
            view(worst, size).let { (v, f) -> println("pire $name $f"); save(v, "widget-$name-pire"); whole(v, 4) }
            view(broken, size).let { (v, _) -> save(v, "widget-$name-illisible"); whole(v, 4) }
            view(usual.dropLast(1), size).let { (v, _) -> save(v, "widget-$name-sans-coffre"); whole(v, 3) }
        }
    }

    @Test fun `anomalie et donnees anciennes, visibles et entieres`() {
        stamp = Stamp("12 anomalies", alert = true)
        val old = usual.map { if (it.app == App.MONEYPILOT) it.copy(dataDay = java.time.LocalDate.of(2026, 1, 16)) else it }
        for ((size, name) in listOf(small to "5x3", large to "5x4")) view(old, size).let { (v, _) ->
            save(v, "widget-$name-anomalie"); whole(v, 4); uncut(v)
            assertEquals(" · 12 anomalies", v.findViewById<TextView>(R.id.etat).text.toString())
            val detail = v.findViewById<ViewGroup>(R.id.lignes).getChildAt(2).findViewById<TextView>(R.id.detail)
            assertTrue(detail.text.toString(), detail.text.endsWith(" · données du 16 janv."))
            assertEquals("coupé", 0, detail.layout.getEllipsisCount(0))
        }
    }

    /** Lignes que Coffre publie depuis sa version 2.1.0 : nature de l'échéance, nombre d'autres alertes, compte à rebours. */
    @Test fun `Coffre, titre long, pastille et titre seul`() {
        val yesterday = java.time.LocalDate.of(2026, 1, 16)
        val cases = listOf(
            Line(App.COFFRE, "Recours à déposer, 2 autres", "aujourd'hui", Tone.RED),
            Line(App.COFFRE, "Réponse à envoyer", "demain", Tone.ORANGE),
            Line(App.COFFRE, "Observations écrites à déposer, 12 autres", "retard 2 j", Tone.RED),
            Line(App.COFFRE, "Recours à déposer, 2 autres", "J-4", Tone.ORANGE, dataDay = yesterday),
            Line(App.COFFRE, "3 documents à traiter", "", Tone.ORANGE),
            Line(App.COFFRE, "3 documents à traiter", "", Tone.ORANGE, dataDay = yesterday),
        )
        cases.forEachIndexed { i, line ->
            for ((size, name) in listOf(small to "5x3", large to "5x4")) {
                val (v, fit) = view(usual.dropLast(1) + line, size)
                println("Coffre $i $name $fit")
                save(v, "coffre-$i-$name"); whole(v, 4); uncut(v)
                val row = v.findViewById<ViewGroup>(R.id.lignes).getChildAt(3)
                val title = row.findViewById<TextView>(R.id.principal)
                val pill = row.findViewById<TextView>(R.id.pastille)
                assertEquals("titre coupé", 0, title.layout.getEllipsisCount(title.lineCount - 1))
                assertEquals(line.main, if (line.status.isEmpty()) View.GONE else View.VISIBLE, pill.visibility)
                if (line.status.isNotEmpty()) assertTrue("pastille coupée", pill.paint.measureText(line.status) <= pill.width - pill.paddingLeft - pill.paddingRight)
                assertEquals(line.main, if (line.dataDay == null) View.GONE else View.VISIBLE, row.findViewById<View>(R.id.detail).visibility)
            }
        }
    }

    @Test fun `entier avec des textes agrandis de 30 pour cent`() {
        RuntimeEnvironment.setFontScale(1.3f)
        for (size in listOf(small, large)) view(usual, size).let { (v, f) -> println("130 % $f"); whole(v, 4) }
    }

    @Test fun `entier avec la police standard`() {
        wide = false
        for (size in listOf(small, large)) view(usual, size).let { (v, _) -> whole(v, 4); uncut(v) }
    }

    @Test fun `toucher une ligne ouvre son application, l'en-tete ouvre Centre`() {
        val pm = org.robolectric.Shadows.shadowOf(ctx.packageManager)
        App.entries.forEach { app ->
            val name = android.content.ComponentName(app.pkg, "${app.pkg}.Main")
            pm.addActivityIfNotPresent(name)
            pm.addIntentFilterForActivity(name, android.content.IntentFilter(android.content.Intent.ACTION_MAIN).apply { addCategory(android.content.Intent.CATEGORY_LAUNCHER) })
        }
        val (v, _) = view(usual, small)
        val started = org.robolectric.Shadows.shadowOf(ctx as android.app.Application)
        val rows = v.findViewById<ViewGroup>(R.id.lignes)
        App.entries.forEachIndexed { i, app ->
            rows.getChildAt(i).performClick()
            assertEquals(app.pkg, started.nextStartedActivity.component!!.packageName)
        }
        v.findViewById<View>(R.id.entete).performClick()
        assertEquals(DiagnosticActivity::class.java.name, started.nextStartedActivity.component!!.className)
    }

    @Test fun `aucune application, message`() {
        val (v, _) = view(emptyList(), small)
        assertEquals(View.VISIBLE, v.findViewById<View>(R.id.vide).visibility)
    }

    @Test fun `pastille, couleur et heure de lecture`() {
        assertTrue(WidgetRenderer.isPill(usual[3]))
        assertFalse(WidgetRenderer.isPill(hours))
        assertEquals("", WidgetRenderer.detail(usual[3], true).toString())
        assertTrue(WidgetRenderer.detail(usual[3].copy(staleAt = 1_000_000), true).toString().startsWith("lu à "))
        assertEquals("Sem. 20h30 / 48h", WidgetRenderer.barText(hours.bars[0]))
    }

    /** Une seule vue hors liste et Android refuse tout le widget (LECONS.md, 1). */
    @Test fun `seulement des vues permises dans un widget`() {
        val allowed = setOf("FrameLayout", "LinearLayout", "RelativeLayout", "GridLayout", "ImageView", "ProgressBar", "TextView", "TextClock")
        val files = File("src/main/res/layout").listFiles()!!.filter { it.name.startsWith("widget_") }
        assertEquals(2, files.size)
        files.forEach { f ->
            val all = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(f).getElementsByTagName("*")
            (0 until all.length).map { all.item(it).nodeName }.forEach { assertTrue("${f.name} : $it", it in allowed) }
        }
    }

    /** Android 17 refuse un widget dont les images dépassent 6 octets par pixel d'écran et par octet : on en reste très loin. */
    @Test fun `images du widget bien sous la limite d Android 17`() {
        val d = ctx.resources.displayMetrics
        val limit = 6L * d.widthPixels * d.heightPixels
        for (size in listOf(small, large)) {
            val (v, _) = view(usual, size)
            fun bytes(x: View): Long = when (x) {
                is android.widget.ImageView -> (x.drawable as? BitmapDrawable)?.bitmap?.allocationByteCount?.toLong() ?: 0L
                is ViewGroup -> (0 until x.childCount).sumOf { bytes(x.getChildAt(it)) }
                else -> 0L
            }
            val total = bytes(v)
            println("images du widget : $total octets, limite $limit")
            assertTrue("icônes absentes", total > 0)
            assertTrue("$total octets", total < limit / 4)
        }
    }


    @Test fun `widget inchange, rien n est remesure`() {
        val measures = Measures()
        var inflated = 0
        fun render(lines: List<Line>) = WidgetRenderer(ctx, stamp, { inflated++ }, measures, { ColorDrawable(0) }).render(lines, listOf(small, large))
        val first = render(usual).second
        assertTrue(inflated > 0)
        inflated = 0
        assertEquals(first, render(usual).second)
        assertEquals("vues recréées pour mesurer", 0, inflated)
        render(worst)
        assertTrue("un changement doit être mesuré", inflated > 0)
    }

}
