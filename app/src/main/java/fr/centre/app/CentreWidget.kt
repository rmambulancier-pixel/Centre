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
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.SizeF
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.Executors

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

    private fun refresh(context: Context, cause: Cause) {
        val pending = goAsync()
        Refresher.request(context, cause) { pending?.finish() }
    }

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
        val pending = goAsync()
        Refresher.request(context, Cause.SIGNAL) { pending?.finish() }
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

    fun next(ctx: Context) {
        val at = SystemClock.elapsedRealtime() + DELAY_MS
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

/** Une relecture à la fois : lecture hors du fil principal, puis dessin de chaque widget posé. */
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

    @Volatile private var uselessSignals = 0
    private var lastSignal = 0L
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private var queue: Coalescer<Outcome>? = null

    /** À appeler du fil principal. [done] est toujours appelé, sur ce même fil. */
    fun request(context: Context, cause: Cause, done: (Outcome) -> Unit) {
        val ctx = context.applicationContext
        val q = queue ?: Coalescer<Outcome>({ gap(uselessSignals) }, SystemClock::elapsedRealtime, { ms, job -> main.postDelayed(job, ms) }) { causes, finished ->
            read(ctx, causes, finished)
        }.also { queue = it }
        q.request(cause, done)
    }

    private fun read(ctx: Context, causes: List<Cause>, finished: (Outcome) -> Unit) {
        worker.execute {
            // Heure du début : celle qui dit avec quel retard la demande est servie.
            val at = System.currentTimeMillis()
            val states = runCatching {
                val fetcher = PhoneFetcher(ctx)
                val sources = Sources(fetcher, PrefsStore(ctx))
                val before = Lines.of(sources.remembered()).associateBy { it.app }
                sources.readAll().also { after -> note(ctx, at, causes, before, after, fetcher) }
            }
            main.post { finished(states.mapCatching { it to draw(ctx, it) }) }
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
        Alarm.next(ctx)
        val manager = AppWidgetManager.getInstance(ctx)
        val time = DateTimeFormatter.ofPattern("HH'h'mm").format(LocalTime.now())
        val renderer = WidgetRenderer(ctx, Lines.stamp(states, time))
        val lines = Lines.of(states)
        return ids.flatMap { id ->
            val (views, fits) = renderer.render(lines, CentreWidget.sizes(manager.getAppWidgetOptions(id)))
            manager.updateAppWidget(id, views)
            fits
        }
    }
}
