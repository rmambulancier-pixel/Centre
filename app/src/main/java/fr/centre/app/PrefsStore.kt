package fr.centre.app

import android.content.Context

/** Mémoire de Centre, privée et exclue des sauvegardes : par source, la ligne du jour et le dernier échec. */
class PrefsStore(ctx: Context) : MemoStore {
    private val prefs = ctx.getSharedPreferences("lectures", Context.MODE_PRIVATE)

    override fun get(app: App) = Memo(
        doc = prefs.getString("${app.name}.ligne", null),
        successAt = prefs.getLong("${app.name}.lueLe", 0),
        failureAt = prefs.getLong("${app.name}.echecLe", 0),
        failure = prefs.getString("${app.name}.echec", "").orEmpty(),
    )

    override fun put(app: App, memo: Memo) {
        prefs.edit()
            .putString("${app.name}.ligne", memo.doc)
            .putLong("${app.name}.lueLe", memo.successAt)
            .putLong("${app.name}.echecLe", memo.failureAt)
            .putString("${app.name}.echec", memo.failure)
            .apply()
    }
}
