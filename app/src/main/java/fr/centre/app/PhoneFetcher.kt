package fr.centre.app

import android.content.Context
import android.content.pm.PackageManager
import android.content.pm.PackageManager.PackageInfoFlags
import android.net.Uri
import android.os.Build
import android.os.CancellationSignal
import java.security.MessageDigest
import java.util.concurrent.ExecutionException
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * Lecture sur le téléphone : content://<paquet>.resume/ligne, une ligne, colonne « json ».
 * Avant de lire, le fournisseur doit appartenir au paquet attendu et l'application doit être signée
 * par le certificat attendu.
 */
class PhoneFetcher(
    private val ctx: Context,
    private val timeoutMs: Long = 4_000,
    private val certOf: (App) -> String = App::cert,
) : Fetcher {
    /** Aucune panne imprévue ne doit faire tomber Centre : elle devient une raison affichée. */
    override fun fetch(app: App): Fetched = try { read(app) } catch (e: Exception) { Fetched.Failed(describe(e)) }

    private fun read(app: App): Fetched {
        if (version(app) == null) return Fetched.NotInstalled
        val owner = owner(app) ?: return Fetched.NoProvider
        if (owner != app.pkg) return Fetched.Failed("fournisseur tenu par un autre paquet ($owner)")
        if (fingerprint(ctx, app.pkg) != certOf(app)) return Fetched.Failed("signature inattendue")
        // La requête part dans un fil à part : une source bloquée ne doit pas bloquer les trois autres.
        // Une application fermée peut être longue à démarrer : le premier essai la réveille, le second la lit.
        return attempt(app) ?: attempt(app) ?: Fetched.Failed("aucune réponse en 2 essais de ${timeoutMs / 1000} secondes")
    }

    /** Un essai, null si l'application n'a pas répondu à temps. */
    private fun attempt(app: App): Fetched? {
        val cancel = CancellationSignal()
        val task = try {
            pool.submit<Fetched> { query(app, cancel) }
        } catch (e: RejectedExecutionException) {
            return Fetched.Failed("lectures précédentes toujours bloquées")
        }
        return try {
            task.get(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (e: TimeoutException) {
            // Prévient la source d'abandonner : interrompre le fil ne suffit pas pour une requête entre applications.
            cancel.cancel()
            task.cancel(true)
            null
        } catch (e: ExecutionException) {
            Fetched.Failed(describe(e.cause ?: e))
        }
    }

    private fun query(app: App, cancel: CancellationSignal): Fetched {
        val cursor = ctx.contentResolver.query(Uri.parse("content://${app.authority}/ligne"), null, null, null, null, cancel)
            ?: return Fetched.Failed("aucune réponse")
        return cursor.use { c ->
            val column = c.getColumnIndex("json")
            when {
                !c.moveToFirst() -> Fetched.Failed("réponse vide")
                column < 0 -> Fetched.Failed("colonne json absente")
                else -> c.getString(column)?.let { Fetched.Doc(it) } ?: Fetched.Failed("réponse vide")
            }
        }
    }

    private fun describe(e: Throwable): String {
        val detail = e.message?.take(120)?.let { " : $it" }.orEmpty()
        return if (e is SecurityException) "accès refusé par l'application$detail" else e.javaClass.simpleName + detail
    }

    /** Version installée, null si l'application est absente. */
    fun version(app: App): String? = try {
        val pm = ctx.packageManager
        @Suppress("DEPRECATION")
        val info = if (Build.VERSION.SDK_INT >= 33) pm.getPackageInfo(app.pkg, PackageInfoFlags.of(0)) else pm.getPackageInfo(app.pkg, 0)
        info.versionName ?: "?"
    } catch (e: PackageManager.NameNotFoundException) { null }

    @Suppress("DEPRECATION")
    private fun owner(app: App): String? = ctx.packageManager.resolveContentProvider(app.authority, 0)?.packageName

    companion object {
        /** Plafonné : une source qui ne répond jamais ne doit pas empiler des fils toutes les 5 minutes. */
        private const val MAX_THREADS = 16
        private val pool = ThreadPoolExecutor(0, MAX_THREADS, 60, TimeUnit.SECONDS, SynchronousQueue()) { r ->
            Thread(r, "centre-lecture").apply { isDaemon = true }
        }

        /** Empreinte SHA-256 du certificat actuel d'un paquet (donnée publique), null si illisible. */
        fun fingerprint(ctx: Context, pkg: String): String? = runCatching {
            val pm = ctx.packageManager
            val flags = PackageManager.GET_SIGNING_CERTIFICATES
            @Suppress("DEPRECATION")
            val info = if (Build.VERSION.SDK_INT >= 33) pm.getPackageInfo(pkg, PackageInfoFlags.of(flags.toLong())) else pm.getPackageInfo(pkg, flags)
            val cert = info.signingInfo!!.apkContentsSigners.single().toByteArray()
            MessageDigest.getInstance("SHA-256").digest(cert).joinToString("") { "%02X".format(it) }
        }.getOrNull()
    }
}
