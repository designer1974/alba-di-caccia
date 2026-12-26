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
import android.os.SystemClock
import android.util.Log
import android.widget.ProgressBar
import android.widget.Toast
import org.json.JSONArray
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.concurrent.thread

private const val REPO = "designer1974/alba-di-caccia"
private const val APK = "AlbaDiCaccia.apk"
private const val PREFS = "aggiornamento"

/** Francese, inglese, arabo, spagnolo. */
private val TESTI = mapOf(
    "Cerco aggiornamenti…" to listOf("Recherche de mises à jour…", "Checking for updates…", "جارٍ البحث عن تحديثات…", "Buscando actualizaciones…"),
    "Hai già l'ultima versione" to listOf("Tu as déjà la dernière version", "You have the latest version", "لديك أحدث إصدار", "Ya tienes la última versión"),
    "Senza internet, riprova" to listOf("Pas d'internet, réessaie", "No internet, try again", "لا يوجد إنترنت، حاول مجددًا", "Sin internet, inténtalo de nuevo"),
    "Nuova versione" to listOf("Nouvelle version", "New version", "إصدار جديد", "Nueva versión"),
    "Coppe e progressi restano." to listOf("Coupes et progrès conservés.", "Cups and progress are kept.", "تبقى الكؤوس والتقدم محفوظة.", "Se conservan copas y progreso."),
    "Aggiorna ora" to listOf("Mettre à jour", "Update now", "حدّث الآن", "Actualizar ahora"),
    "Riprova" to listOf("Réessayer", "Try again", "أعد المحاولة", "Reintentar"),
    "Più tardi" to listOf("Plus tard", "Later", "لاحقًا", "Más tarde"),
    "Scarico…" to listOf("Téléchargement…", "Downloading…", "جارٍ التنزيل…", "Descargando…"),
    "Tocca Installa nella finestra di Android" to listOf("Touche Installer dans la fenêtre Android", "Tap Install in the Android window", "اضغط «تثبيت» في نافذة أندرويد", "Toca Instalar en la ventana de Android"),
    "Download non riuscito. Controlla internet e riprova." to listOf("Échec du téléchargement. Vérifie internet et réessaie.", "Download failed. Check internet and try again.", "فشل التنزيل. تحقق من الإنترنت وحاول مجددًا.", "Descarga fallida. Revisa internet y reintenta."),
    "Installazione annullata. Tocca Riprova e poi Installa." to listOf("Installation annulée. Touche Réessayer puis Installer.", "Installation cancelled. Tap Try again, then Install.", "أُلغي التثبيت. اضغط «أعد المحاولة» ثم «تثبيت».", "Instalación cancelada. Toca Reintentar y luego Instalar."),
    "Il telefono ha bloccato l'installazione. Controlla i permessi." to listOf("Le téléphone a bloqué l'installation. Vérifie les autorisations.", "The phone blocked the installation. Check permissions.", "منع الهاتف التثبيت. تحقق من الأذونات.", "El teléfono bloqueó la instalación. Revisa los permisos."),
    "Questa versione non può sostituire quella installata." to listOf("Cette version ne peut pas remplacer celle installée.", "This version cannot replace the installed one.", "لا يمكن لهذا الإصدار استبدال المثبت.", "Esta versión no puede sustituir a la instalada."),
    "Spazio insufficiente sul telefono." to listOf("Espace insuffisant sur le téléphone.", "Not enough space on the phone.", "لا توجد مساحة كافية على الهاتف.", "Espacio insuficiente en el teléfono."),
    "Installazione non riuscita. Riprova." to listOf("Échec de l'installation. Réessaie.", "Installation failed. Try again.", "فشل التثبيت. حاول مجددًا.", "Instalación fallida. Reintenta."),
)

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

    /** Lingua scelta nel gioco, oppure quella del telefono. */
    var lang: String
        get() = prefs.getString("lingua", null) ?: Locale.getDefault().language
        set(v) = prefs.edit().putString("lingua", v).apply()

    private fun t(k: String): String = when (lang) {
        "it" -> k
        "fr" -> TESTI[k]?.get(0)
        "ar" -> TESTI[k]?.get(2)
        "es" -> TESTI[k]?.get(3)
        else -> TESTI[k]?.get(1)
    } ?: k

    private var last = 0L

    /** Al ritorno nell'app ricontrolla, al massimo ogni mezz'ora. */
    fun onResume() {
        val now = SystemClock.elapsedRealtime()
        if (dialog?.isShowing == true || last != 0L && now - last < 30 * 60_000L) return
        last = now
        check(manual = false)
    }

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
        if (manual) toast(t("Cerco aggiornamenti…"))
        thread {
            try {
                val text = open("https://api.github.com/repos/$REPO/releases?per_page=10")
                    .inputStream.bufferedReader().use { it.readText() }
                val r = newest(JSONArray(text))
                onUi {
                    if (r == null) {
                        if (manual) toast(t("Hai già l'ultima versione"))
                    } else if (manual || prefs.getInt("saltata", 0) != r.build) {
                        offer(r, null)
                    }
                }
            } catch (e: Exception) {
                Log.w("Alba", "aggiornamento", e)
                if (manual) onUi { toast(t("Senza internet, riprova")) }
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
            .setTitle(t("Nuova versione"))
            .setMessage(problem ?: "Alba di caccia ${r.build}, $mb MB. ${t("Coppe e progressi restano.")}")
            .setCancelable(false)
            .setPositiveButton(if (problem == null) t("Aggiorna ora") else t("Riprova")) { _, _ -> download(r) }
            .setNegativeButton(t("Più tardi")) { _, _ -> prefs.edit().putInt("saltata", r.build).apply() }
            .show()
    }

    private fun download(r: Release) {
        val bar = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal)
        val pad = (24 * activity.resources.displayMetrics.density).toInt()
        bar.setPadding(pad, pad / 2, pad, pad)
        dialog = AlertDialog.Builder(activity).setTitle(t("Scarico…")).setView(bar)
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
                    dialog?.setTitle(t("Tocca Installa nella finestra di Android"))
                    watch(r)
                }
            } catch (e: Exception) {
                Log.w("Alba", "download", e)
                onUi { offer(r, t("Download non riuscito. Controlla internet e riprova.")) }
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
            3 -> t("Installazione annullata. Tocca Riprova e poi Installa.")
            2 -> t("Il telefono ha bloccato l'installazione. Controlla i permessi.")
            4, 5, 7 -> t("Questa versione non può sostituire quella installata.")
            6 -> t("Spazio insufficiente sul telefono.")
            else -> t("Installazione non riuscita. Riprova.")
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
