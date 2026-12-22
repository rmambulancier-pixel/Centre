package fr.centre.app

import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.Executors

/** Résultat brut d'une lecture chez une source. */
sealed interface Fetched {
    data class Doc(val json: String) : Fetched
    data class Failed(val reason: String) : Fetched
    /** Application présente qui ne publie encore rien. */
    data object NoProvider : Fetched
    data object NotInstalled : Fetched
}

fun interface Fetcher { fun fetch(app: App): Fetched }

/** Ce que Centre garde d'une source : sa dernière ligne lue (le jour même seulement) et l'heure et la raison du dernier échec. */
data class Memo(
    val doc: String? = null,
    val successAt: Long = 0,
    val failureAt: Long = 0,
    val failure: String = "",
)

interface MemoStore {
    fun get(app: App): Memo
    fun put(app: App, memo: Memo)
}

/**
 * État d'une source après lecture. [reading] : ligne à afficher, null si rien de lisible aujourd'hui.
 * [stale] : la dernière lecture a échoué et [reading] date de [Memo.successAt].
 */
data class SourceState(
    val app: App,
    val installed: Boolean,
    val published: Boolean,
    val reading: Reading?,
    val stale: Boolean,
    val memo: Memo,
) {
    /** Ce que Centre reproche à cette source à la dernière relecture : lecture ratée, sinon écarts au contrat. */
    val faults: List<String> get() = when {
        !installed -> emptyList()
        stale || reading == null -> listOf(memo.failure)
        else -> reading.faults
    }
}

class Sources(
    private val fetcher: Fetcher,
    private val store: MemoStore,
    private val now: () -> Long = System::currentTimeMillis,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
) {
    /** Lignes gardées d'avant la relecture, pour savoir ce qui change. */
    fun remembered(): List<SourceState> = App.entries.map { app ->
        val memo = today(store.get(app))
        val reading = memo.doc?.let { (Contract.parse(app, it, now()) as? Parsed.Ok)?.reading }
        SourceState(app, installed = reading != null, published = true, reading, stale = false, memo)
    }

    /** Au changement de jour, la ligne gardée est effacée : elle parlerait d'hier. */
    private fun today(memo: Memo) = if (memo.doc != null && !sameDay(memo.successAt, now())) memo.copy(doc = null) else memo

    /** Les quatre sources sont interrogées en même temps : une source lente ne retarde pas les autres. */
    fun readAll(): List<SourceState> {
        val pool = Executors.newFixedThreadPool(App.entries.size)
        try {
            val tasks = App.entries.map { app -> app to pool.submit<Fetched> { fetcher.fetch(app) } }
            return tasks.map { (app, task) -> record(app, task.get()) }
        } finally { pool.shutdown() }
    }

    /**
     * Range le résultat d'une lecture. Une lecture ratée garde la dernière ligne lue le même jour et note la raison.
     */
    private fun record(app: App, fetched: Fetched): SourceState {
        val at = now()
        val old = today(store.get(app))
        fun failed(reason: String, published: Boolean = true): SourceState {
            val memo = old.copy(failureAt = at, failure = reason)
            store.put(app, memo)
            val kept = memo.doc?.let { (Contract.parse(app, it, at) as? Parsed.Ok)?.reading }
            return SourceState(app, true, published, kept, kept != null, memo)
        }
        return when (fetched) {
            Fetched.NotInstalled -> {
                store.put(app, Memo())
                SourceState(app, false, false, null, false, Memo())
            }
            Fetched.NoProvider -> failed("cette version ne publie pas de ligne", published = false)
            is Fetched.Failed -> failed(fetched.reason)
            is Fetched.Doc -> when (val p = Contract.parse(app, fetched.json, at)) {
                is Parsed.Bad -> failed(p.reason)
                // Le dernier échec reste noté : il aide à comprendre une panne passagère.
                is Parsed.Ok -> old.copy(doc = Contract.forMemory(fetched.json), successAt = at).let {
                    store.put(app, it)
                    SourceState(app, true, true, p.reading, false, it)
                }
            }
        }
    }

    private fun sameDay(a: Long, b: Long): Boolean {
        val z = zone()
        return Instant.ofEpochMilli(a).atZone(z).toLocalDate() == Instant.ofEpochMilli(b).atZone(z).toLocalDate()
    }
}
