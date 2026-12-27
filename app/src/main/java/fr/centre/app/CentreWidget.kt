package fr.centre.app

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.util.SizeF
import java.time.LocalTime
import java.time.format.DateTimeFormatter

class CentreWidget : AppWidgetProvider() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Alarm.ACTION) {
            Stats(context).alarm(Alarm.saver(context))
            refresh(context, Cause.ALARME)
        } else super.onReceive(context, intent)
    }

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = refresh(context, Cause.ANDROID)

    /** Widget redimensionné : la présentation est recalculée pour la nouvelle taille. */
    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) =
        refresh(context, Cause.TAILLE)

    override fun onDisabled(context: Context) = Alarm.cancel(context)

    private fun refresh(context: Context, cause: Cause) = Refresher.fromReceiver(context, cause, goAsync())

    companion object {
        fun ids(ctx: Context): IntArray =
            AppWidgetManager.getInstance(ctx).getAppWidgetIds(ComponentName(ctx, CentreWidget::class.java))

        /** Tailles annoncées par le lanceur, en dp ; à défaut, portrait puis paysage d'après les bornes. */
        fun sizes(options: Bundle): List<SizeF> {
            @Suppress("DEPRECATION")
            val exact = options.getParcelableArrayList<SizeF>(AppWidgetManager.OPTION_APPWIDGET_SIZES).orEmpty()
            if (exact.isNotEmpty()) return exact
            fun of(key: String) = options.getInt(key).toFloat()
            return listOf(
                SizeF(of(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH), of(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT)),
                SizeF(of(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH), of(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT)),
            ).filter { it.width > 0 && it.height > 0 }.ifEmpty { listOf(SizeF(250f, 200f)) }
        }
    }
}

/**
 * Une application source prévient que sa ligne a changé. Ouvert à toutes les applications : la seule action possible est
 * une relecture, et les demandes rapprochées sont regroupées.
 */
class SignalReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION) return
        Refresher.fromReceiver(context, Cause.SIGNAL, goAsync())
    }

    companion object { const val ACTION = "fr.centre.app.action.REFRESH" }
}

/**
 * Filet de sécurité quand aucun signal n'arrive. L'alarme ne réveille pas le téléphone : écran éteint, elle attend, puis
 * part quand il se rallume. Elle est précise : une alarme ordinaire peut partir une heure après l'heure demandée (constaté
 * en 0.3.0). Elle est admise en veille : sinon l'économiseur de batterie la bloque sans limite, jusqu'à ce que Centre soit
 * ouvert (constaté en 0.4.1). Reposée après chaque relecture, et seulement si un widget est posé.
 */
object Alarm {
    const val ACTION = "fr.centre.app.action.ALARME"
    const val DELAY_MS = 5 * 60_000L
    /** Après une relecture évitée écran éteint : le widget est remis à jour au plus une minute après le rallumage. */
    const val RETRY_MS = 60_000L

    fun next(ctx: Context, delay: Long = DELAY_MS) {
        val at = SystemClock.elapsedRealtime() + delay
        if (exact(ctx)) manager(ctx).setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME, at, intent(ctx))
        else manager(ctx).setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME, at, intent(ctx))
    }

    fun cancel(ctx: Context) = manager(ctx).cancel(intent(ctx))

    fun exact(ctx: Context) = manager(ctx).canScheduleExactAlarms()

    /** Économiseur de batterie actif. */
    fun saver(ctx: Context) = ctx.getSystemService(PowerManager::class.java).isPowerSaveMode

    private fun manager(ctx: Context) = ctx.getSystemService(AlarmManager::class.java)

    private fun intent(ctx: Context) = PendingIntent.getBroadcast(
        ctx, 100, Intent(ctx, CentreWidget::class.java).setAction(ACTION), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
}

typealias Outcome = Result<Pair<List<SourceState>, List<Fit>>>

/** Une relecture à la fois : lecture et dessin de chaque widget posé, hors du fil principal. */
object Refresher {
    /**
     * Écart minimal entre deux relectures. Après plusieurs signaux de suite sans rien de nouveau, il s'allonge : une
     * application qui préviendrait en boucle ne doit pas vider la batterie.
     */
    internal fun gap(uselessSignals: Int) = if (uselessSignals < 5) 2_000L else 60_000L

    /** Signaux de suite sans rien de nouveau à l'écran. Une pause de 5 minutes remet à zéro : ce n'était pas une boucle. */
    internal fun useless(count: Int, signal: Boolean, news: Boolean, sinceLastSignal: Long) = when {
        news || sinceLastSignal > 5 * 60_000 -> 0
        signal -> count + 1
        else -> count
    }

    /** Au-delà, un récepteur est rendu à Android avant la fin : trop longtemps ouvert, il passe pour un blocage. */
    internal const val HOLD_MS = 9_000L

    @Volatile private var uselessSignals = 0
    private var lastSignal = 0L
    private val main = Handler(Looper.getMainLooper())
    private var queue: Coalescer<Outcome>? = null
    private var thread: HandlerThread? = null
    /** Lu et écrit par le fil de travail seulement. */
    private val measures = Measures()

    /** Fil de travail avec file de messages, pour pouvoir y créer les vues mesurées. */
    private fun worker(): Handler {
        val t = thread?.takeIf { it.isAlive } ?: HandlerThread("centre").apply { start() }.also { thread = it }
        return Handler(t.looper)
    }

    /** [finish] appelé une seule fois : par la fonction rendue, ou après [HOLD_MS] si le travail tarde. */
    internal fun bounded(finish: () -> Unit, later: (Long, () -> Unit) -> Unit): () -> Unit {
        var open = true
        val once = { if (open) { open = false; finish() } }
        later(HOLD_MS, once)
        return once
    }

    /**
     * Écran éteint, personne ne voit le widget : alarme et signal ne lisent ni ne dessinent rien. Android rapporte le
     * processeur au temps éveillé et arrêtait Centre la nuit (constaté sur le Pixel en 0.5.0, limite de 2 %).
     * La pose, le redimensionnement et le démarrage du téléphone sont toujours servis.
     */
    internal fun unseen(cause: Cause, interactive: Boolean) = !interactive && (cause == Cause.ALARME || cause == Cause.SIGNAL)

    private fun interactive(ctx: Context) = ctx.getSystemService(PowerManager::class.java).isInteractive

    /** Une source qui prévient souvent ne fait pas lire les quatre plus d'une fois par tranche de 30 secondes. */
    internal const val SIGNAL_MIN_MS = 30_000L
    private var lastRead = -SIGNAL_MIN_MS
    /** Heure, en temps écoulé, de la relecture qu'un signal attend encore ; 0 s'il n'y en a pas. */
    @Volatile private var due = 0L

    internal fun signalWait(now: Long, last: Long) = (last + SIGNAL_MIN_MS - now).coerceAtLeast(0)

    /** Délai de l'alarme posée après un dessin : un signal en attente ne doit pas être repoussé à 5 minutes. */
    internal fun nextDelay(now: Long, due: Long) = if (due == 0L) Alarm.DELAY_MS else (due - now).coerceIn(1_000, Alarm.DELAY_MS)

    /** Relecture demandée par un récepteur. Une relecture retardée (signaux en boucle) ne le garde pas ouvert. */
    fun fromReceiver(context: Context, cause: Cause, pending: BroadcastReceiver.PendingResult?) {
        if (unseen(cause, interactive(context))) {
            Stats(context).skipped()
            if (CentreWidget.ids(context).isNotEmpty()) Alarm.next(context, Alarm.RETRY_MS)
            pending?.finish()
            return
        }
        val now = SystemClock.elapsedRealtime()
        val wait = if (cause == Cause.SIGNAL) signalWait(now, lastRead) else 0
        if (wait > 0 && CentreWidget.ids(context).isNotEmpty()) {
            // Le signal n'est pas perdu : l'alarme relit à la fin du délai, sans garder le récepteur ouvert.
            due = lastRead + SIGNAL_MIN_MS
            Alarm.next(context, wait)
            pending?.finish()
            return
        }
        val done = bounded({ pending?.finish() }) { ms, job -> main.postDelayed(job, ms) }
        request(context, cause) { done() }
    }

    /** À appeler du fil principal. [done] est toujours appelé, sur ce même fil. */
    fun request(context: Context, cause: Cause, done: (Outcome) -> Unit) {
        val ctx = context.applicationContext
        val q = queue ?: Coalescer<Outcome>({ gap(uselessSignals) }, SystemClock::elapsedRealtime, { ms, job -> main.postDelayed(job, ms) }) { causes, finished ->
            read(ctx, causes, finished)
        }.also { queue = it }
        q.request(cause, done)
    }

    private fun read(ctx: Context, causes: List<Cause>, finished: (Outcome) -> Unit) {
        // Cette lecture sert les signaux déjà reçus.
        lastRead = SystemClock.elapsedRealtime()
        due = 0
        worker().post {
            val cpu = Process.getElapsedCpuTime()
            // Heure du début : celle qui dit avec quel retard la demande est servie.
            val at = System.currentTimeMillis()
            val states = runCatching {
                val fetcher = PhoneFetcher(ctx)
                val sources = Sources(fetcher, PrefsStore(ctx))
                val before = Lines.of(sources.remembered()).associateBy { it.app }
                sources.readAll().also { after -> note(ctx, at, causes, before, after, fetcher) }
            }
            val outcome = states.mapCatching { it to draw(ctx, it) }
            runCatching { Stats(ctx).cost(Process.getElapsedCpuTime() - cpu) }
            main.post { finished(outcome) }
        }
    }

    /** Tient les journaux : ce qui a changé à l'écran, l'âge du widget, les anomalies. */
    private fun note(ctx: Context, at: Long, causes: List<Cause>, before: Map<App, Line>, after: List<SourceState>, fetcher: PhoneFetcher) {
        val lines = Lines.of(after).associateBy { it.app }
        val fields = App.entries.associateWith { differences(before[it], lines[it]) }.filterValues { it.isNotEmpty() }
        val signal = Cause.SIGNAL in causes
        uselessSignals = useless(uselessSignals, signal, fields.isNotEmpty(), at - lastSignal)
        if (signal) lastSignal = at
        val journal = Journal(ctx)
        Stats(ctx).read(causes, after, previous = journal.entries().firstOrNull()?.at)
        journal.add(Entry(at, causes, fields.keys.toList(), fields))
        FaultLog(ctx).record(at, after.associate { it.app to it.faults }, fetcher::version)
    }

    private fun draw(ctx: Context, states: List<SourceState>): List<Fit> {
        val ids = CentreWidget.ids(ctx)
        if (ids.isEmpty()) return emptyList()
        Alarm.next(ctx, nextDelay(SystemClock.elapsedRealtime(), due))
        val manager = AppWidgetManager.getInstance(ctx)
        val time = DateTimeFormatter.ofPattern("HH'h'mm").format(LocalTime.now())
        val renderer = WidgetRenderer(ctx, Lines.stamp(states, time), measures = measures)
        val lines = Lines.of(states)
        return ids.flatMap { id ->
            val (views, fits) = renderer.render(lines, CentreWidget.sizes(manager.getAppWidgetOptions(id)))
            manager.updateAppWidget(id, views)
            fits
        }
    }
}
