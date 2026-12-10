package il.knesset.presence

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings as AndroidSettings
import android.util.Log
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Checks GitHub Releases for a newer build and installs it in place. */
object Updater {
    private const val API = "https://api.github.com/repos/96380086a-create/knesset-presence/releases/latest"
    const val ACTION_INSTALL_STATUS = "il.knesset.presence.INSTALL_STATUS"

    data class Release(val versionCode: Int, val name: String, val apkUrl: String)

    private val main = Handler(Looper.getMainLooper())

    fun currentVersionCode(ctx: Context): Long {
        val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        if (Build.VERSION.SDK_INT >= 28) return pi.longVersionCode
        @Suppress("DEPRECATION") val v = pi.versionCode
        return v.toLong()
    }

    fun currentVersionName(ctx: Context): String =
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "?"

    private fun open(url: String): HttpURLConnection {
        var current = url
        repeat(5) {
            val c = URL(current).openConnection() as HttpURLConnection
            c.connectTimeout = 15000
            c.readTimeout = 30000
            c.instanceFollowRedirects = false
            c.setRequestProperty("User-Agent", "KnessetPresence")
            c.setRequestProperty("Accept", "application/vnd.github+json, application/octet-stream")
            val code = c.responseCode
            if (code in 300..399) {
                current = c.getHeaderField("Location") ?: throw Exception("redirect without location")
                c.disconnect()
            } else {
                if (code !in 200..299) throw Exception("HTTP $code")
                return c
            }
        }
        throw Exception("too many redirects")
    }

    /** Runs in background; calls back on the main thread. */
    fun check(onResult: (Release?, String?) -> Unit) {
        Thread {
            try {
                val c = open(API)
                val json = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
                c.disconnect()
                val tag = json.getString("tag_name")
                val code = tag.removePrefix("v").split(".").last().toInt()
                val assets = json.getJSONArray("assets")
                var apk: String? = null
                for (i in 0 until assets.length()) {
                    val a = assets.getJSONObject(i)
                    if (a.getString("name").endsWith(".apk")) apk = a.getString("browser_download_url")
                }
                val r = Release(code, tag, apk ?: throw Exception("no APK in release"))
                main.post { onResult(r, null) }
            } catch (e: Exception) {
                Log.d("Updater", "update check failed: $e")
                main.post { onResult(null, e.message ?: e.toString()) }
            }
        }.start()
    }

    fun canInstall(ctx: Context): Boolean = ctx.packageManager.canRequestPackageInstalls()

    fun openInstallPermissionSettings(ctx: Context) {
        ctx.startActivity(
            Intent(AndroidSettings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + ctx.packageName))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    /** Downloads and installs [r]. [onProgress] gets 0..100, or -1 on error with message. */
    fun downloadAndInstall(ctx: Context, r: Release, onProgress: (Int, String?) -> Unit) {
        val app = ctx.applicationContext
        Thread {
            try {
                val file = File(app.cacheDir, "update.apk")
                val c = open(r.apkUrl)
                val total = c.contentLengthLong
                c.inputStream.use { input ->
                    file.outputStream().use { out ->
                        val buf = ByteArray(64 * 1024)
                        var done = 0L
                        var last = -1
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            done += n
                            if (total > 0) {
                                val pct = (done * 100 / total).toInt()
                                if (pct != last) { last = pct; main.post { onProgress(pct, null) } }
                            }
                        }
                    }
                }
                c.disconnect()

                val installer = app.packageManager.packageInstaller
                val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
                params.setAppPackageName(app.packageName)
                if (Build.VERSION.SDK_INT >= 31) {
                    params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
                }
                val id = installer.createSession(params)
                installer.openSession(id).use { session ->
                    session.openWrite("base.apk", 0, file.length()).use { out ->
                        file.inputStream().use { it.copyTo(out) }
                        session.fsync(out)
                    }
                    val pi = PendingIntent.getBroadcast(
                        app, id,
                        Intent(app, InstallReceiver::class.java).setAction(ACTION_INSTALL_STATUS),
                        PendingIntent.FLAG_UPDATE_CURRENT or
                            (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                    )
                    session.commit(pi.intentSender)
                }
                main.post { onProgress(100, null) }
            } catch (e: Exception) {
                Log.d("Updater", "update failed: $e")
                main.post { onProgress(-1, e.message ?: e.toString()) }
            }
        }.start()
    }
}

class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -999)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm: Intent? = intent.getParcelableExtra(Intent.EXTRA_INTENT)
                confirm?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                try { if (confirm != null) ctx.startActivity(confirm) } catch (e: Exception) { Log.d("Updater", "confirm failed: $e") }
            }
            PackageInstaller.STATUS_SUCCESS -> Log.d("Updater", "update installed")
            else -> Log.d("Updater", "install status: ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}")
        }
    }
}
