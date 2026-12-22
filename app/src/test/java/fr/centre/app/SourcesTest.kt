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
        val rejected = (Contract.parse(App.MESHEURES, (answers.getValue(App.MESHEURES) as Fetched.Doc).json) as Parsed.Ok).reading.rejected
        assertEquals(listOf("Sem. : pourcentage absent ou invalide"), rejected)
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
}
