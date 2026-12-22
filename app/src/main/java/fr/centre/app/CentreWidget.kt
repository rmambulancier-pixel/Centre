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
import android.os.SystemClock
import android.util.SizeF
import java.util.concurrent.Executors

class CentreWidget : AppWidgetProvider() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Alarm.ACTION) {
            Stats(context).settle()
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
 * part quand il se rallume. Elle est précise : une alarme ordinaire peut partir jusqu'à une heure après l'heure demandée,
 * même écran allumé (constaté en 0.3.0). Elle est reposée après chaque relecture, et seulement si un widget est posé.
 */
object Alarm {
    const val ACTION = "fr.centre.app.action.ALARME"
    const val DELAY_MS = 5 * 60_000L

    fun next(ctx: Context) {
        val stats = Stats(ctx)
        stats.settle()
        val at = SystemClock.elapsedRealtime() + DELAY_MS
        stats.armed(DELAY_MS)
        if (exact(ctx)) manager(ctx).setExact(AlarmManager.ELAPSED_REALTIME, at, intent(ctx))
        else manager(ctx).set(AlarmManager.ELAPSED_REALTIME, at, intent(ctx))
    }

    fun cancel(ctx: Context) {
        Stats(ctx).forget()
        manager(ctx).cancel(intent(ctx))
    }

    fun exact(ctx: Context) = manager(ctx).canScheduleExactAlarms()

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

    @Volatile private var uselessSignals = 0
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
            val store = PrefsStore(ctx)
            val states = runCatching {
                val before = App.entries.associateWith { store.get(it).doc?.let { d -> line(it, d) } }
                Sources(PhoneFetcher(ctx), store).readAll().also { after ->
                    val changed = after.filter { s -> s.memo.doc?.let { line(s.app, it) } != before[s.app] }.map { it.app }
                    if (changed.isNotEmpty()) uselessSignals = 0 else if (Cause.SIGNAL in causes) uselessSignals++
                    val fields = after.filter { it.app in changed }.associate { s ->
                        s.app to differences(before[s.app], s.memo.doc?.let { line(s.app, it) })
                    }
                    Journal(ctx).add(Entry(at, causes, changed, fields))
                    Stats(ctx).read(causes, after)
                }
            }
            main.post { finished(states.mapCatching { it to draw(ctx, it) }) }
        }
    }

    /** Contenu affichable, sans l'heure de publication : elle change à chaque lecture. */
    private fun line(app: App, doc: String): Reading? = (Contract.parse(app, doc) as? Parsed.Ok)?.reading

    private fun draw(ctx: Context, states: List<SourceState>): List<Fit> {
        val ids = CentreWidget.ids(ctx)
        if (ids.isEmpty()) return emptyList()
        Alarm.next(ctx)
        val manager = AppWidgetManager.getInstance(ctx)
        val renderer = WidgetRenderer(ctx)
        val lines = Lines.of(states)
        return ids.flatMap { id ->
            val (views, fits) = renderer.render(lines, CentreWidget.sizes(manager.getAppWidgetOptions(id)))
            manager.updateAppWidget(id, views)
            fits
        }
    }
}
