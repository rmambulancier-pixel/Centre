package fr.centre.app

/**
 * Regroupe les demandes de relecture. Une demande reçue pendant une lecture, ou trop tôt après la précédente, n'est jamais
 * perdue : elle est servie par une nouvelle lecture juste après. Étal, lui, jetait un signal reçu dans les 5 secondes.
 * À appeler toujours depuis le même fil. [work] lit, puis appelle son second paramètre avec le résultat.
 */
class Coalescer<T>(
    private val gapMs: () -> Long,
    private val clock: () -> Long,
    private val post: (Long, () -> Unit) -> Unit,
    private val work: (List<Cause>, (T) -> Unit) -> Unit,
) {
    private class Request<T>(val cause: Cause, val done: (T) -> Unit)

    private val waiting = mutableListOf<Request<T>>()
    private var running = false
    private var scheduled = false
    private var lastStart = Long.MIN_VALUE / 2

    fun request(cause: Cause, done: (T) -> Unit = {}) {
        waiting += Request(cause, done)
        next()
    }

    private fun next() {
        if (running || waiting.isEmpty()) return
        // Une demande faite à la main, ou un changement de taille, n'attend pas.
        val delay = if (waiting.any { it.cause.urgent }) 0 else (lastStart + gapMs() - clock()).coerceAtLeast(0)
        if (delay == 0L) return start()
        if (scheduled) return
        scheduled = true
        post(delay) { scheduled = false; next() }
    }

    private fun start() {
        val batch = waiting.toList()
        waiting.clear()
        running = true
        lastStart = clock()
        work(batch.map { it.cause }.distinct()) { result ->
            running = false
            batch.forEach { it.done(result) }
            next()
        }
    }
}
