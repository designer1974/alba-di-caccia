package com.designer1974.albadicaccia

import android.app.Activity
import android.app.AlertDialog
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.ProgressBar
import android.widget.Toast
import org.json.JSONArray
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

private const val REPO = "designer1974/alba-di-caccia"
private const val APK = "AlbaDiCaccia.apk"
private const val PREFS = "aggiornamento"

private class Release(val build: Int, val url: String, val size: Long)

/** Cerca, scarica e installa la nuova versione da GitHub, come in Devoo Radio. */
class Updater(private val activity: Activity) {
    private val ui = Handler(Looper.getMainLooper())
    private val prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private var dialog: AlertDialog? = null
    @Volatile private var busy = false
    @Volatile private var closed = false

    @Suppress("DEPRECATION")
    val current: Int =
        activity.packageManager.getPackageInfo(activity.packageName, 0).versionCode

    fun close() {
        closed = true
        ui.removeCallbacksAndMessages(null)
        dialog?.dismiss()
    }

    private fun onUi(block: () -> Unit) = ui.post { if (!closed && !activity.isFinishing) block() }

    private fun open(url: String): HttpURLConnection {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15000
        c.readTimeout = 30000
        c.setRequestProperty("User-Agent", "AlbaDiCaccia")
        if (c.responseCode != 200) throw IllegalStateException("HTTP ${c.responseCode}")
        return c
    }

    /** All'avvio è silenziosa; con [manual] risponde sempre. */
    fun check(manual: Boolean) {
        if (busy) return
        busy = true
        if (manual) toast("Cerco aggiornamenti…")
        thread {
            try {
                val text = open("https://api.github.com/repos/$REPO/releases?per_page=10")
                    .inputStream.bufferedReader().use { it.readText() }
                val r = newest(JSONArray(text))
                onUi {
                    if (r == null) {
                        if (manual) toast("Hai già l'ultima versione")
                    } else if (manual || prefs.getInt("saltata", 0) != r.build) {
                        offer(r, null)
                    }
                }
            } catch (e: Exception) {
                Log.w("Alba", "aggiornamento", e)
                if (manual) onUi { toast("Senza internet, riprova") }
            } finally {
                busy = false
            }
        }
    }

    private fun newest(list: JSONArray): Release? {
        var best: Release? = null
        for (i in 0 until list.length()) {
            val r = list.getJSONObject(i)
            val n = r.optString("tag_name").removePrefix("build-").toIntOrNull() ?: continue
            if (r.optBoolean("draft") || n <= (best?.build ?: current)) continue
            val assets = r.getJSONArray("assets")
            for (k in 0 until assets.length()) {
                val a = assets.getJSONObject(k)
                if (a.optString("name") == APK) {
                    best = Release(n, a.getString("browser_download_url"), a.getLong("size"))
                }
            }
        }
        return best
    }

    private fun toast(s: String) = Toast.makeText(activity, s, Toast.LENGTH_SHORT).show()

    private fun offer(r: Release, problem: String?) {
        dialog?.dismiss()
        val mb = r.size / 1048576
        dialog = AlertDialog.Builder(activity)
            .setTitle("Nuova versione")
            .setMessage(problem ?: "Alba di caccia ${r.build}, $mb MB. Coppe e progressi restano.")
            .setCancelable(false)
            .setPositiveButton(if (problem == null) "Aggiorna ora" else "Riprova") { _, _ -> download(r) }
            .setNegativeButton("Più tardi") { _, _ -> prefs.edit().putInt("saltata", r.build).apply() }
            .show()
    }

    private fun download(r: Release) {
        val bar = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal)
        val pad = (24 * activity.resources.displayMetrics.density).toInt()
        bar.setPadding(pad, pad / 2, pad, pad)
        dialog = AlertDialog.Builder(activity).setTitle("Scarico…").setView(bar)
            .setCancelable(false).show()
        thread {
            try {
                val file = File(activity.cacheDir, "alba-${r.build}.apk")
                if (file.length() != r.size) {
                    var got = 0L
                    open(r.url).inputStream.use { input ->
                        file.outputStream().use { out ->
                            val buf = ByteArray(64 * 1024)
                            while (!closed) {
                                val n = input.read(buf)
                                if (n < 0) break
                                out.write(buf, 0, n)
                                got += n
                                val p = (got * 100 / r.size).toInt()
                                if (p != bar.progress) onUi { bar.progress = p }
                            }
                        }
                    }
                    check(got == r.size) { "file incompleto" }
                }
                install(file)
                onUi {
                    dialog?.setTitle("Tocca Installa nella finestra di Android")
                    watch(r)
                }
            } catch (e: Exception) {
                Log.w("Alba", "download", e)
                onUi { offer(r, "Download non riuscito. Controlla internet e riprova.") }
            }
        }
    }

    private fun check(ok: Boolean, message: () -> String) {
        if (!ok) throw IllegalStateException(message())
    }

    private fun install(file: File) {
        prefs.edit().putInt("esito", -100).commit()
        val installer = activity.packageManager.packageInstaller
        val id = installer.createSession(
            PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        )
        installer.openSession(id).use { s ->
            file.inputStream().use { input ->
                s.openWrite("update.apk", 0, file.length()).use { out ->
                    input.copyTo(out, 256 * 1024)
                    s.fsync(out)
                }
            }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            s.commit(
                PendingIntent.getBroadcast(
                    activity, id, Intent(activity, InstallReceiver::class.java), flags
                ).intentSender
            )
        }
    }

    /** Se Android non installa, lo dice e fa riprovare senza riscaricare. */
    private fun watch(r: Release) {
        val s = prefs.getInt("esito", -100)
        if (s == -100 || s == -1 || s == 0) {
            ui.postDelayed({ if (!closed) watch(r) }, 1000)
            return
        }
        offer(r, when (s) {
            3 -> "Installazione annullata. Tocca Riprova e poi Installa."
            2 -> "Il telefono ha bloccato l'installazione. Controlla i permessi."
            4, 5, 7 -> "Questa versione non può sostituire quella installata."
            6 -> "Spazio insufficiente sul telefono."
            else -> "Installazione non riuscita. Riprova."
        })
    }
}

/** Risposta di Android: apre la conferma e ricorda l'esito. */
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -999)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt("esito", status).apply()
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            @Suppress("DEPRECATION")
            val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
            confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try {
                context.startActivity(confirm)
            } catch (e: Exception) {
                Log.e("Alba", "conferma installazione", e)
            }
        }
    }
}
