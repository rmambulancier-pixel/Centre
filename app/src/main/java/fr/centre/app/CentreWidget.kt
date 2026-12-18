package fr.centre.app

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.SizeF
import java.util.concurrent.Executors

class CentreWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = refresh(context)

    /** Widget redimensionné : la présentation est recalculée pour la nouvelle taille. */
    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) = refresh(context)

    private fun refresh(context: Context) {
        val pending = goAsync()
        Refresher.run(context) { pending?.finish() }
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

/** Une relecture à la fois : lecture hors du fil principal, puis dessin de chaque widget posé. */
object Refresher {
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    /** [done] est toujours appelé, sur le fil principal, avec l'état des sources et le choix fait par taille. */
    fun run(context: Context, done: (Result<Pair<List<SourceState>, List<Fit>>>) -> Unit) {
        val ctx = context.applicationContext
        worker.execute {
            val states = runCatching { Sources(PhoneFetcher(ctx), PrefsStore(ctx)).readAll() }
            main.post { done(states.mapCatching { it to draw(ctx, it) }) }
        }
    }

    private fun draw(ctx: Context, states: List<SourceState>): List<Fit> {
        val manager = AppWidgetManager.getInstance(ctx)
        val renderer = WidgetRenderer(ctx)
        val lines = Lines.of(states)
        return CentreWidget.ids(ctx).flatMap { id ->
            val (views, fits) = renderer.render(lines, CentreWidget.sizes(manager.getAppWidgetOptions(id)))
            manager.updateAppWidget(id, views)
            fits
        }
    }
}
