package fr.centre.app

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.view.View
import android.widget.TextView
import android.view.ViewGroup
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowContentResolver
import java.io.File

/** Lecture par le vrai code Android, avec de fausses sources, et rendu de l'écran. Valeurs inventées. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "fr-w443dp-h986dp-390dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PhoneTest {
    private val ctx: Context = RuntimeEnvironment.getApplication()

    private val signature = android.content.pm.Signature(byteArrayOf(1, 2, 3))

    private class Fake(val answer: () -> Cursor?) : ContentProvider() {
        override fun onCreate() = true
        override fun query(u: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?): Cursor? {
            assertEquals("/ligne", u.path); return answer()
        }
        override fun getType(u: Uri) = null
        override fun insert(u: Uri, v: ContentValues?) = null
        override fun delete(u: Uri, s: String?, a: Array<String>?) = 0
        override fun update(u: Uri, v: ContentValues?, s: String?, a: Array<String>?) = 0
    }

    private fun install(app: App, owner: String = app.pkg, answer: (() -> Cursor?)?) {
        val pm = shadowOf(ctx.packageManager)
        pm.installPackage(PackageInfo().apply {
            packageName = app.pkg; versionName = "1.0-test"
            signingInfo = android.content.pm.SigningInfo().also { shadowOf(it).setSignatures(arrayOf(signature)) }
        })
        if (answer == null) return
        if (owner != app.pkg) pm.installPackage(PackageInfo().apply { packageName = owner })
        val info = ProviderInfo().apply { authority = app.authority; packageName = owner; name = "$owner.P" }
        pm.addOrUpdateProvider(info)
        ShadowContentResolver.registerProviderInternal(app.authority, Fake(answer))
    }

    private fun row(json: String?, column: String = "json") = MatrixCursor(arrayOf(column)).apply { addRow(arrayOf(json)) }
    private fun fetch(app: App, cert: String? = null, timeout: Long = 2_000) =
        PhoneFetcher(ctx, timeout) { cert ?: PhoneFetcher.fingerprint(ctx, it.pkg)!! }.fetch(app)
    private fun why(f: Fetched) = (f as Fetched.Failed).reason

    @Test fun `absente, sans fournisseur, lue`() {
        assertEquals(Fetched.NotInstalled, fetch(App.ETAL))
        install(App.ETAL, answer = null)
        assertEquals(Fetched.NoProvider, fetch(App.ETAL))
        install(App.ETAL) { row("{}") }
        assertEquals(Fetched.Doc("{}"), fetch(App.ETAL))
    }

    @Test fun `autre paquet ou mauvaise signature, jamais interroge`() {
        install(App.ETAL, owner = "pirate.app") { fail("ne doit pas être lu"); null }
        assertTrue(why(fetch(App.ETAL)).contains("pirate.app"))
        install(App.COFFRE) { fail("ne doit pas être lu"); null }
        assertEquals("signature inattendue", why(fetch(App.COFFRE, cert = App.COFFRE.cert)))
    }

    @Test fun `bonne signature, lue`() {
        install(App.COFFRE) { row("{}") }
        val cert = java.security.MessageDigest.getInstance("SHA-256").digest(signature.toByteArray()).joinToString("") { "%02X".format(it) }
        assertEquals(cert, PhoneFetcher.fingerprint(ctx, App.COFFRE.pkg))
        assertEquals(Fetched.Doc("{}"), fetch(App.COFFRE, cert))
    }

    @Test fun `chaque echec a sa raison`() {
        fun on(answer: () -> Cursor?): String { install(App.MESHEURES, answer = answer); return why(fetch(App.MESHEURES, timeout = 1_000)) }
        assertEquals("aucune réponse", on { null })
        assertEquals("réponse vide", on { MatrixCursor(arrayOf("json")) })
        assertEquals("colonne json absente", on { row("x", "autre") })
        assertTrue(on { throw SecurityException("lecteur refusé") }.startsWith("accès refusé"))
        assertTrue(on { throw IllegalStateException("coffre verrouillé") }.contains("coffre verrouillé"))
        assertEquals("aucune réponse en 2 essais de 1 secondes", on { Thread.sleep(5_000); null })
    }

    @Test fun `premiere reponse trop lente, second essai lu`() {
        val calls = java.util.concurrent.atomic.AtomicInteger()
        install(App.COFFRE) { if (calls.incrementAndGet() == 1) Thread.sleep(5_000); row("{}") }
        assertEquals(Fetched.Doc("{}"), fetch(App.COFFRE, timeout = 1_000))
        assertEquals(2, calls.get())
    }

    @Test fun `refus, pas de second essai`() {
        val calls = java.util.concurrent.atomic.AtomicInteger()
        install(App.COFFRE) { calls.incrementAndGet(); throw SecurityException("non") }
        fetch(App.COFFRE)
        assertEquals(1, calls.get())
    }

    @Test fun `certificats connus bien formes`() {
        App.entries.map { it.cert }.forEach { assertTrue(it.matches(Regex("[0-9A-F]{64}"))) }
    }

    @Test fun `ecran de diagnostic, rendu en image`() {
        install(App.MESHEURES) { row("""{"version":1,"principal":"Travail · 8h00 → 16h00","statut":"Demain · Repos","ton":"normal",
            "barres":[{"libelle":"Sem.","valeur":"20h00 / 48h00","pourcent":42,"ton":"vert"}]}""") }
        val activity = Robolectric.buildActivity(DiagnosticActivity::class.java).setup().get()
        val t = System.currentTimeMillis()
        fun ok(app: App, main: String, status: String, stale: Boolean = false) =
            SourceState(app, true, true, Reading(main, status, Tone.NORMAL, emptyList(), null), stale, Memo("", t - 600_000, if (stale) t else 0, if (stale) "aucune réponse en 8 secondes" else ""))
        activity.show(listOf(
            ok(App.MESHEURES, "Travail · 8h00 → 16h00", "Demain · Repos"),
            SourceState(App.ETAL, true, false, null, false, Memo(failureAt = t, failure = "cette version ne publie pas de ligne")),
            SourceState(App.MONEYPILOT, true, true, null, false, Memo(failureAt = t, failure = "accès refusé par l'application")),
            ok(App.COFFRE, "Délai dans 4 jours", "J-4", stale = true),
        ), App.entries.associateWith { "1.0-test" }, listOf(Fit(android.util.SizeF(402f, 338f), Look.SERREE, 320f, 1f)),
            listOf(Entry(t, listOf(Cause.SIGNAL), listOf(App.COFFRE)), Entry(t - 300_000, listOf(Cause.ALARME), emptyList())))
        val all = texts(activity.window.decorView)
        listOf("Relecture ratée", "accès refusé", "ne publie pas encore", "lecture autorisée").forEach { w -> assertTrue(w, all.any { w in it }) }
        val v = activity.findViewById<View>(R.id.sources).parent as View
        v.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED)
        v.layout(0, 0, v.measuredWidth, v.measuredHeight)
        val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        Canvas(b).apply { drawColor(0xFF0F1419.toInt()); v.draw(this) }
        File("build/apercus").mkdirs()
        File("build/apercus/diagnostic.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun texts(v: View): List<String> = when (v) {
        is TextView -> listOf(v.text.toString())
        is ViewGroup -> (0 until v.childCount).flatMap { texts(v.getChildAt(it)) }
        else -> emptyList()
    }
}
