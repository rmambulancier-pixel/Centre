package fr.centre.app

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.ZoneId
import java.time.ZonedDateTime

/** Contrat, mémoire du jour et règles d'affichage. Toutes les valeurs sont inventées. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SourcesTest {
    private val paris = ZoneId.of("Europe/Paris")
    private var now = at(18, 10, 0)
    private val answers = App.entries.associateWith<App, Fetched> { Fetched.NotInstalled }.toMutableMap()
    private val memory = mutableMapOf<App, Memo>()
    private val store = object : MemoStore {
        override fun get(app: App) = memory[app] ?: Memo()
        override fun put(app: App, memo: Memo) { memory[app] = memo }
    }
    private val sources = Sources({ answers.getValue(it) }, store, { now }, { paris })

    private fun at(day: Int, h: Int, m: Int) = ZonedDateTime.of(2026, 1, day, h, m, 0, 0, paris).toInstant().toEpochMilli()
    private fun doc(main: String, status: String = "", tone: String = "normal", more: String = "") =
        Fetched.Doc("""{"version":1,"principal":"$main","statut":"$status","ton":"$tone"$more}""")
    private fun lines() = Lines.of(sources.readAll())

    @Test fun `ordre fixe`() {
        App.entries.forEach { answers[it] = doc("x") }
        assertEquals(listOf("MesHeures", "Étal", "MoneyPilot", "Coffre"), lines().map { it.app.label })
    }

    @Test fun `application absente, pas de ligne et memoire videe`() {
        answers[App.ETAL] = doc("x"); lines()
        answers[App.ETAL] = Fetched.NotInstalled
        assertTrue(lines().isEmpty())
        assertEquals(Memo(), memory[App.ETAL])
    }

    @Test fun `illisible sans lecture du jour, ligne grise sans chiffre, Coffre compris`() {
        listOf(App.MESHEURES, App.ETAL, App.MONEYPILOT, App.COFFRE).forEach { answers[it] = Fetched.Failed("refus") }
        val l = lines()
        assertEquals(4, l.size)
        l.forEach { assertEquals(Lines.UNREADABLE, it.main); assertTrue(it.muted); assertTrue(it.bars.isEmpty()) }
    }

    @Test fun `Coffre sans alerte, ligne masquee`() {
        answers[App.COFFRE] = doc("")
        assertTrue(lines().isEmpty())
    }

    @Test fun `lecture ratee, ligne du meme jour gardee avec son heure`() {
        answers[App.COFFRE] = doc("Délai dans 4 jours", "J-4", "orange")
        val first = now
        lines()
        now = at(18, 10, 1)
        answers[App.COFFRE] = Fetched.Failed("aucune réponse")
        val l = lines().single()
        assertEquals("Délai dans 4 jours", l.main)
        assertEquals(first, l.staleAt)
        assertEquals(now, memory[App.COFFRE]!!.failureAt)
        assertEquals("aucune réponse", memory[App.COFFRE]!!.failure)
    }

    @Test fun `Coffre calme puis en panne, la page reste calme`() {
        answers[App.COFFRE] = doc(""); lines()
        answers[App.COFFRE] = Fetched.Failed("x")
        assertTrue(lines().isEmpty())
    }

    @Test fun `changement de jour, la ligne d'hier est effacee`() {
        now = at(18, 23, 59)
        answers[App.MESHEURES] = doc("Travail"); lines()
        now = at(19, 0, 1)
        answers[App.MESHEURES] = Fetched.Failed("x")
        assertEquals(Lines.UNREADABLE, lines().single().main)
        assertNull(memory[App.MESHEURES]!!.doc)
    }

    @Test fun `lecture reussie, plus de mention d'age, dernier echec conserve`() {
        answers[App.ETAL] = Fetched.Failed("x"); lines()
        answers[App.ETAL] = doc("ok")
        assertNull(lines().single().staleAt)
        assertEquals("x", memory[App.ETAL]!!.failure)
    }

    @Test fun `documents refuses avec leur raison`() {
        fun why(json: String, app: App = App.ETAL) = (Contract.parse(app, json) as Parsed.Bad).reason
        assertEquals("document illisible", why("pas du json"))
        assertTrue(why("""{"version":2,"principal":"x"}""").contains("2"))
        assertEquals("ligne publiée vide", why("""{"version":1,"principal":null}"""))
    }

    @Test fun `barres, deux au plus, bornees, aucune devinee`() {
        val bars = ""","barres":[{"libelle":"Sem.","valeur":"a"},{"libelle":"B","valeur":"b","pourcent":140,"ton":"rouge"},
            {"libelle":"C","valeur":"c","pourcent":5},{"libelle":"D","valeur":"d","pourcent":6}]"""
        answers[App.MESHEURES] = doc("Travail", more = bars)
        assertEquals(listOf("barre Sem. : pourcentage absent ou invalide"), sources.readAll().first().faults)
        assertEquals(listOf(Bar("B", "b", 100, Tone.RED), Bar("C", "c", 5, Tone.NORMAL)), lines().single().bars)
    }

    @Test fun `MoneyPilot, benefice publie par Etal, sinon son propre statut`() {
        answers[App.MONEYPILOT] = doc("18 €/j sûr · 420 € dispo", "jusqu'au 31")
        assertEquals("jusqu'au 31", lines().single().status)
        answers[App.ETAL] = doc("Ventes", more = ""","benefice":{"texte":"Bénéfice net du mois 57,5 %","ton":"orange"}""")
        val mp = lines().last()
        assertEquals("18 €/j sûr · 420 € dispo", mp.main)
        assertEquals("Bénéfice net du mois 57,5 %", mp.status)
        assertEquals(Tone.ORANGE, mp.tone)
    }

    @Test fun `MoneyPilot sans fournisseur, budget pas encore publie`() {
        answers[App.MONEYPILOT] = Fetched.NoProvider
        assertEquals(Lines.NO_BUDGET, lines().single().main)
        answers[App.MONEYPILOT] = Fetched.Failed("accès refusé")
        assertEquals(Lines.UNREADABLE, lines().single().main)
    }

    private val week = ""","barres":[{"libelle":"Sem.","valeur":"12h00 / 48h00","pourcent":25},{"libelle":"Quat.","valeur":"≈35h30 / 70h00","pourcent":51}]"""
    private fun faults(app: App, d: Fetched): List<String> { answers[app] = d; return sources.readAll().first { it.app == app }.faults }

    @Test fun `source conforme, aucune anomalie, heure de lecture dans l'en-tete`() {
        assertEquals(emptyList<String>(), faults(App.MESHEURES, doc("Repos", more = week)))
        assertEquals(Stamp("lu à 10h00"), Lines.stamp(sources.readAll(), "10h00"))
    }

    @Test fun `barres de MesHeures absentes ou incoherentes, signalees`() {
        assertEquals(listOf("barres absentes"), faults(App.MESHEURES, doc("En service depuis 6h00")))
        assertEquals(listOf("une barre sur 2 absente"), faults(App.MESHEURES, doc("x", more = ""","barres":[{"libelle":"Sem.","valeur":"a","pourcent":3}]""")))
        assertEquals(listOf("barre Quat. : remplissage différent de sa valeur"), faults(App.MESHEURES, doc("x", more = week.replace("51", "60"))))
        assertEquals(emptyList<String>(), faults(App.ETAL, doc("Ventes")))
    }

    @Test fun `depassement, barre pleine sans anomalie`() {
        assertEquals(emptyList<String>(), faults(App.MESHEURES, doc("x", more = week.replace("≈35h30", "84h00").replace("51", "120"))))
    }

    @Test fun `lecture ratee, anomalie avec sa raison, en-tete orange`() {
        assertEquals(listOf("refus"), faults(App.COFFRE, Fetched.Failed("refus")))
        assertEquals(Stamp("1 anomalie", alert = true), Lines.stamp(sources.readAll(), "10h00"))
        faults(App.ETAL, Fetched.NoProvider)
        assertEquals("2 anomalies", Lines.stamp(sources.readAll(), "10h00")!!.text)
        App.entries.forEach { answers[it] = Fetched.NotInstalled }
        assertNull(Lines.stamp(sources.readAll(), "10h00"))
    }

    @Test fun `part lue dans la valeur, seulement si elle a la bonne forme`() {
        assertEquals(50.0, Contract.share("24h00 / 48h")!!, 0.01)
        assertEquals(25.0, Contract.share("10,5 € / 42 €")!!, 0.01)
        listOf("31h15", "a / b", "3 / 0", "1 / 2 / 3", "").forEach { assertNull(it, Contract.share(it)) }
    }

    @Test fun `donnees d'un jour passe dites sur la ligne, donnees du jour non`() {
        fun day(d: String): java.time.LocalDate? { answers[App.MONEYPILOT] = doc("10 €/j", more = ""","donneesDu":"$d""""); return Lines.of(sources.readAll(), now, paris).single().dataDay }
        assertEquals(java.time.LocalDate.of(2026, 1, 17), day("2026-01-17T23:59:00+01:00"))
        assertNull(day("2026-01-18T00:01:00+01:00"))
        assertNull("minuit à Paris, pas ailleurs", day("2026-01-17T23:30:00Z"))
    }

    @Test fun `date des donnees illisible ou future, ignoree et signalee`() {
        assertEquals(listOf("date des données illisible"), faults(App.ETAL, doc("x", more = ""","donneesDu":"hier"""")))
        assertEquals(listOf("date des données dans le futur"), faults(App.ETAL, doc("x", more = ""","donneesDu":"2026-01-18T12:00:00+01:00"""")))
        assertNull(sources.readAll().first { it.app == App.ETAL }.reading!!.dataAt)
    }

    @Test fun `details affiches, jamais enregistres`() {
        answers[App.MONEYPILOT] = doc("10 €/j", more = ""","details":[{"libelle":"Horizon","valeur":"31 janvier"},{"libelle":"Vide"}]""")
        val s = sources.readAll().first { it.app == App.MONEYPILOT }
        assertEquals(listOf(Detail("Horizon", "31 janvier", Tone.NORMAL)), s.reading!!.details)
        assertEquals(listOf("détail sans libellé ou sans valeur"), s.faults)
        assertFalse(memory[App.MONEYPILOT]!!.doc!!.contains("Horizon"))
        assertTrue(sources.remembered().first { it.app == App.MONEYPILOT }.reading!!.details.isEmpty())
    }

    @Test fun `changement a l'ecran seulement, un statut masque ne compte pas`() {
        answers[App.ETAL] = doc("Ventes", more = ""","benefice":{"texte":"Bénéfice 40 %","ton":"vert"}""")
        answers[App.MONEYPILOT] = doc("10 €/j", "il y a 2 min")
        sources.readAll()
        answers[App.MONEYPILOT] = doc("10 €/j", "il y a 7 min")
        fun diff(): List<String> {
            val before = Lines.of(sources.remembered(), now, paris).last()
            return differences(before, Lines.of(sources.readAll(), now, paris).last())
        }
        assertEquals(emptyList<String>(), diff())
        answers[App.MONEYPILOT] = doc("11 €/j", "il y a 9 min")
        assertEquals(listOf("titre"), diff())
    }

    @Test fun `ligne illisible, ni nouveaute ni disparition a repetition`() {
        val grey = Line(App.COFFRE, Lines.UNREADABLE, "", Tone.DIM, muted = true)
        assertEquals(emptyList<String>(), differences(null, grey))
        assertEquals(emptyList<String>(), differences(grey, grey))
        assertEquals(listOf("ligne apparue"), differences(grey, grey.copy(main = "Délai", muted = false)))
    }

    @Test fun `date des donnees avec decalage, en UTC ou avec le nom du fuseau`() {
        val at = ZonedDateTime.of(2026, 1, 18, 9, 5, 0, 0, paris).toInstant().toEpochMilli()
        listOf("2026-01-18T09:05:00+01:00", "2026-01-18T08:05:00.000Z", "2026-01-18T09:05+01:00", "2026-01-18T09:05:00+01:00[Europe/Paris]").forEach {
            assertEquals(it, emptyList<String>(), faults(App.COFFRE, doc("Recours à déposer", "J-4", more = ""","donneesDu":"$it"""")))
            assertEquals(it, at, sources.readAll().first { s -> s.app == App.COFFRE }.reading!!.dataAt)
        }
    }

    @Test fun `Coffre, details de meme libelle gardes tous les deux, date absente sans anomalie`() {
        val d = """{"libelle":"Sous 7 jours","valeur":"2 échéances","ton":"orange"},{"libelle":"Audience","valeur":"20 janvier"},{"libelle":"Audience","valeur":"27 janvier"}"""
        assertEquals(emptyList<String>(), faults(App.COFFRE, doc("Audience, 1 autre", "J-2", more = ""","details":[$d]""")))
        val r = sources.readAll().first { it.app == App.COFFRE }.reading!!
        assertEquals(listOf("2 échéances", "20 janvier", "27 janvier"), r.details.map { it.value })
        assertNull(r.dataAt)
    }

    @Test fun `Coffre, donnees de la veille dites de minuit a la premiere analyse, puis plus rien`() {
        fun read(time: ZonedDateTime, data: String): Pair<Line, List<String>> {
            now = time.toInstant().toEpochMilli()
            answers[App.COFFRE] = doc("Recours à déposer", "J-4", "orange", ""","donneesDu":"$data"""")
            val before = Lines.of(sources.remembered(), now, paris).firstOrNull()
            val after = Lines.of(sources.readAll(), now, paris).single()
            return after to differences(before, after)
        }
        val midnight = ZonedDateTime.of(2026, 1, 18, 0, 0, 0, 0, paris)
        assertNull(read(midnight.minusMinutes(5), "2026-01-17T23:10:00+01:00").first.dataDay)
        val (line, _) = read(midnight.plusMinutes(3), "2026-01-17T23:10:00+01:00")
        assertEquals(java.time.LocalDate.of(2026, 1, 17), line.dataDay)
        // Signal de Coffre après sa première analyse du jour : seule la date change, et la mention disparaît.
        val (next, changed) = read(midnight.plusMinutes(65), "2026-01-18T01:04:00+01:00")
        assertNull(next.dataDay)
        assertEquals(listOf("jour des données"), changed)
        // Analyse arrêtée dans la journée : rien le jour même, mention dès le lendemain, et elle reste.
        assertNull(read(midnight.plusHours(20), "2026-01-18T09:00:00+01:00").first.dataDay)
        listOf(25L, 32L, 60L).forEach { assertEquals(java.time.LocalDate.of(2026, 1, 18), read(midnight.plusHours(it), "2026-01-18T09:00:00+01:00").first.dataDay) }
    }
}
