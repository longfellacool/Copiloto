package com.christian.copiloto

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.util.Log
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/**
 * Over-the-air updates from GitHub Releases.
 *
 * On app start it quietly checks the latest Release of UPDATE_REPO. If it's
 * newer, it downloads the APK in the background and tells the screen an update
 * is ready. Installing only starts when you tap "Install update", and Android
 * always asks you to confirm, so nothing changes while you're driving.
 */
object Updater {
    /** Your GitHub repo, "username/Copiloto". The repo must be public. */
    const val UPDATE_REPO = "longfellacool/copiloto"

    private const val TAG = "Updater"
    private var readyApk: File? = null

    fun checkInBackground(context: Context, onUpdateReady: (String) -> Unit) {
        if (UPDATE_REPO.startsWith("YOUR_")) return
        val app = context.applicationContext
        thread(name = "update-check") {
            try {
                val release = JSONObject(httpGet("https://api.github.com/repos/$UPDATE_REPO/releases/latest"))
                val latest = release.getString("tag_name").removePrefix("v").toIntOrNull() ?: return@thread
                if (latest <= currentVersionCode(app)) return@thread

                val assets = release.getJSONArray("assets")
                val apkUrl = (0 until assets.length())
                    .map { assets.getJSONObject(it) }
                    .firstOrNull { it.getString("name").endsWith(".apk") }
                    ?.getString("browser_download_url") ?: return@thread

                val file = File(app.cacheDir, "update-$latest.apk")
                if (!file.exists()) download(apkUrl, file)
                readyApk = file
                onUpdateReady(release.optString("name", "version $latest"))
            } catch (e: Exception) {
                Log.w(TAG, "Update check failed: ${e.message}") // no internet etc. Try next time.
            }
        }
    }

    /** Hands the downloaded APK to Android; the system then asks you to confirm. */
    fun install(context: Context) {
        val apk = readyApk ?: return
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        val sessionId = installer.createSession(params)
        installer.openSession(sessionId).use { session ->
            session.openWrite("copiloto.apk", 0, apk.length()).use { out ->
                apk.inputStream().use { it.copyTo(out) }
                session.fsync(out)
            }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            val callback = PendingIntent.getBroadcast(
                context, sessionId, Intent(context, InstallResultReceiver::class.java), flags)
            session.commit(callback.intentSender)
        }
    }

    private fun currentVersionCode(context: Context): Long {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        return if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
    }

    private fun httpGet(url: String): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.setRequestProperty("Accept", "application/vnd.github+json")
        conn.connectTimeout = 10_000; conn.readTimeout = 10_000
        return conn.inputStream.bufferedReader().use { it.readText() }
    }

    private fun download(url: String, dest: File) {
        val tmp = File(dest.path + ".part")
        val conn = URL(url).openConnection() as HttpURLConnection // follows GitHub's redirect
        conn.connectTimeout = 15_000; conn.readTimeout = 60_000
        conn.inputStream.use { input -> tmp.outputStream().use { input.copyTo(it) } }
        tmp.renameTo(dest)
    }
}

/** Receives the installer's answer; shows Android's "Update this app?" screen. */
class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -999)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            PackageInstaller.STATUS_SUCCESS -> Log.i("Updater", "Updated")
            else -> Log.w("Updater", "Install failed: " +
                intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE))
        }
    }
}
