package fr.centre.app

import android.content.ContentProvider
import android.app.ApplicationExitInfo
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
@Config(sdk = [37], qualifiers = "fr-w443dp-h986dp-390dpi")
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

    @Test fun `ecran de Centre, rendu en image`() = screen("ecran-clair")

    @Test @Config(qualifiers = "fr-w443dp-h986dp-night-390dpi")
    fun `ecran de Centre en theme sombre`() = screen("ecran-sombre")

    private fun screen(name: String) {
        val activity = Robolectric.buildActivity(DiagnosticActivity::class.java).setup().get()
        val t = System.currentTimeMillis()
        fun ok(app: App, r: Reading, stale: Boolean = false) =
            SourceState(app, true, true, r, stale, Memo("", t - 600_000, if (stale) t else 0, if (stale) "aucune réponse en 2 essais de 4 secondes" else ""))
        val states = listOf(
            ok(App.MESHEURES, Reading("Repos", "Reprise lundi · 8h00", Tone.NORMAL, listOf(Bar("Sem.", "20h00 / 48h00", 42, Tone.GREEN)), dataAt = t - 900_000,
                details = listOf(Detail("Quatorzaine", "5 au 18 janvier", Tone.NORMAL), Detail("Heures travaillées", "20h00", Tone.NORMAL), Detail("Congés comptés à part", "14h00", Tone.ORANGE)),
                faults = listOf("une barre sur 2 absente"))),
            ok(App.ETAL, Reading("Ventes du mois : 95,00 € net", "Aucun colis à déposer", Tone.GREEN, emptyList(), Profit("Bénéfice net du mois 57,5 %", Tone.GREEN))),
            ok(App.MONEYPILOT, Reading("18 €/j sûr · 420 € dispo", "Relevé il y a 12 min", Tone.NORMAL, emptyList())),
            ok(App.COFFRE, Reading("Délai dans 4 jours", "J-4", Tone.ORANGE, emptyList()), stale = true),
        )
        val log = FaultLog(ctx)
        log.record(t - 86_400_000, mapOf(App.MESHEURES to listOf("barres absentes"))) { "0.9-test" }
        log.record(t - 300_000, emptyMap()) { null }
        log.record(t, states.associate { it.app to it.faults }) { "1.0-test" }
        Journal(ctx).add(Entry(t - 300_000, listOf(Cause.ALARME), emptyList()))
        Journal(ctx).add(Entry(t, listOf(Cause.SIGNAL), listOf(App.COFFRE), mapOf(App.COFFRE to listOf("titre"))))
        activity.show(states, App.entries.associateWith { "1.0-test" }, listOf(Fit(android.util.SizeF(402f, 338f), Look.SERREE, 320f, 1f)))
        val all = texts(activity.window.decorView)
        listOf("2 anomalies en ce moment", "Terminées, 7 jours gardés", "MesHeures 0.9-test", "Relecture ratée", "Lue, aucune anomalie", "Congés comptés à part",
            "Relevé il y a 12 min", "heure non publiée", "Économiseur de batterie inactif").forEach { w -> assertTrue("$w absent de $all", all.any { w in it }) }
        val report = activity.report!!
        listOf("Rapport de Centre", "Coffre 1.0-test : relecture ratée", "MesHeures", "barre sur 2 absente", "titre")
            .forEach { w -> assertTrue("$w absent de $report", w in report) }
        // Le rapport se colle dans une discussion : aucune valeur ni texte publié par une source.
        listOf("Repos", "Reprise lundi", "20h00", "95,00", "57,5", "420", "Délai", "J-4", "Quatorzaine", "14h00")
            .forEach { w -> assertFalse("$w dans le rapport", w in report) }
        val v = activity.findViewById<View>(R.id.sources).parent as View
        v.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED)
        v.layout(0, 0, v.measuredWidth, v.measuredHeight)
        val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        Canvas(b).apply { drawColor(activity.getColor(R.color.page)); v.draw(this) }
        File("build/apercus").mkdirs()
        File("build/apercus/$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun `un arret pour consommation excessive s affiche avec sa mesure`() {
        val am = ctx.getSystemService(android.app.ActivityManager::class.java)
        shadowOf(am).addApplicationExitInfo(org.robolectric.shadows.ShadowActivityManager.ApplicationExitInfoBuilder.newBuilder()
            .setProcessName(ctx.packageName).setReason(ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE)
            .setDescription("excessive cpu 6600 during 300105").setImportance(400).setTimestamp(System.currentTimeMillis() - 60_000).build())
        val activity = Robolectric.buildActivity(DiagnosticActivity::class.java).setup().get()
        activity.show(emptyList(), emptyMap(), emptyList())
        val all = texts(activity.window.decorView)
        assertTrue("$all", all.any { "Arrêts sur 7 jours (1)" in it })
        assertTrue("$all", all.any { "excessive cpu 6600 during 300105" in it })
        assertTrue(activity.report!!, "excessive cpu 6600" in activity.report!!)
    }

    @Test fun `ecran eteint, ni alarme ni signal ne lisent, le compte est tenu`() {
        shadowOf(ctx.getSystemService(android.os.PowerManager::class.java)).turnScreenOn(false)
        Refresher.fromReceiver(ctx, Cause.SIGNAL, null)
        Refresher.fromReceiver(ctx, Cause.ALARME, null)
        assertTrue(Journal(ctx).entries().isEmpty())
        val day = Stats(ctx).days().single()
        assertEquals(2, day.skipped)
        assertEquals(0, day.reads)
        Stats(ctx).cost(450)
        assertEquals(450L, Stats(ctx).days().single().cpuMs)
        assertEquals(2, Stats(ctx).days().single().skipped)
    }

    @Test fun `seuls alarme et signal attendent l ecran`() {
        Cause.entries.forEach { assertEquals(it == Cause.ALARME || it == Cause.SIGNAL, Refresher.unseen(it, false)); assertFalse(Refresher.unseen(it, true)) }
    }

    private fun etal(estime: String) = (Contract.parse(App.ETAL,
        """{"version":1,"principal":"Ventes","benefice":{"texte":"Bénéfice 57 %","ton":"vert"$estime}}""") as Parsed.Ok).reading.profit!!

    @Test fun `charges estimees, annoncees et sans couleur de reussite`() {
        assertEquals("est. Bénéfice 57 %", etal(",\"estime\":true").shownText)
        assertEquals(Tone.NORMAL, etal(",\"estime\":true").shownTone)
        for (sure in listOf(etal(""), etal(",\"estime\":false"), etal(",\"estime\":\"oui\""))) {
            assertEquals("Bénéfice 57 %", sure.shownText); assertEquals(Tone.GREEN, sure.shownTone)
        }
        assertNull(etal("").estimated)
        assertEquals("Est. 57 %", Profit("Est. 57 %", Tone.GREEN, true).shownText)
        val states = listOf(
            SourceState(App.ETAL, true, true, Reading("Ventes", "", Tone.NORMAL, emptyList(), etal(",\"estime\":true")), false, Memo()),
            SourceState(App.MONEYPILOT, true, true, Reading("Budget", "statut", Tone.NORMAL, emptyList()), false, Memo()),
        )
        val row = Lines.of(states).single { it.app == App.MONEYPILOT }
        assertEquals("est. Bénéfice 57 %", row.status)
        assertEquals(Tone.NORMAL, row.tone)
    }

    @Test fun `signaux rapproches, une lecture par tranche de 30 secondes sans rien perdre`() {
        assertEquals(0, Refresher.signalWait(100_000, 70_000))
        assertEquals(20_000, Refresher.signalWait(100_000, 90_000))
        assertEquals(Alarm.DELAY_MS, Refresher.nextDelay(100_000, 0))
        assertEquals(20_000, Refresher.nextDelay(100_000, 120_000))
        assertEquals(1_000, Refresher.nextDelay(100_000, 90_000))
    }

    @Test fun `arrets anormaux seuls retenus`() {
        assertEquals("trop de mémoire, arrêté par Android", Exits.label(ApplicationExitInfo.REASON_OTHER, "MemoryLimiter:AnonSwap"))
        assertEquals("trop de mémoire, arrêté par Android", Exits.label(ApplicationExitInfo.REASON_MEMORY_LIMITER, null))
        assertEquals("bloqué, arrêté par Android", Exits.label(ApplicationExitInfo.REASON_ANR, null))
        assertEquals("plantage", Exits.label(ApplicationExitInfo.REASON_CRASH, null))
        assertNull(Exits.label(ApplicationExitInfo.REASON_USER_REQUESTED, null))
        assertNull(Exits.label(ApplicationExitInfo.REASON_LOW_MEMORY, "autre"))
        assertEquals("excessive cpu 6600 during 300105, mémoire 80 Mo, importance 400", Exits.proof("excessive cpu 6600 during 300105", 81_920, 400))
        assertEquals("importance 400", Exits.proof(null, 0, 400))
    }

    @Test fun `un recepteur est libere une seule fois, au plus tard au delai`() {
        var finished = 0
        var late: (() -> Unit)? = null
        val done = Refresher.bounded({ finished++ }) { ms, job -> assertEquals(Refresher.HOLD_MS, ms); late = job }
        late!!(); done(); late!!()
        assertEquals(1, finished)
    }

    private fun texts(v: View): List<String> = when (v) {
        is TextView -> listOf(v.text.toString())
        is ViewGroup -> (0 until v.childCount).flatMap { texts(v.getChildAt(it)) }
        else -> emptyList()
    }
}
