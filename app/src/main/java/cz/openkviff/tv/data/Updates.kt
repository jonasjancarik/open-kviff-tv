package cz.openkviff.tv.data

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.core.content.FileProvider
import cz.openkviff.tv.BuildConfig
import cz.openkviff.tv.api.Http
import cz.openkviff.tv.api.TAG
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/**
 * New versions come from the project's GitHub releases. The app looks at most once a day,
 * well after the home screen is up, and downloads only when the viewer agrees.
 */
class Updates(private val context: Context) {
    private val prefs = context.getSharedPreferences("updates", Context.MODE_PRIVATE)

    class Release(val version: String, val apkUrl: String, val sha256: String?, val notes: String)

    /** The release found by the last check, if it is newer than this app. */
    var available: Release? = null
        private set

    val currentVersion: String get() = BuildConfig.VERSION_NAME

    /** Asks GitHub for the latest release, unless that was done in the last day (or [force]). */
    suspend fun check(force: Boolean = false): Release? {
        val now = System.currentTimeMillis()
        if (!force && now - prefs.getLong("checkedAt", 0) < DAY) {
            // Within the day, the last answer stands (it survives the app being closed).
            available = stored()?.takeIf { isNewer(it.version, currentVersion) }
            return available
        }
        val resp = runCatching {
            Http.request(LATEST, headers = mapOf("Accept" to "application/vnd.github+json"))
        }.getOrNull() ?: return available
        if (!resp.ok) { Log.w(TAG, "Update check: ${resp.code}"); return available }
        prefs.edit().putLong("checkedAt", now).apply()
        val j = resp.json()
        val version = j.optString("tag_name").removePrefix("v")
        val assets = j.optJSONArray("assets")
        val apk = assets?.let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
            ?.firstOrNull { it.optString("name").endsWith(".apk") }
        if (apk == null || !isNewer(version, currentVersion)) {
            available = null
            prefs.edit().remove("release").apply()
            return null
        }
        val r = Release(
            version = version,
            apkUrl = apk.optString("browser_download_url"),
            sha256 = apk.optString("digest").removePrefix("sha256:").takeIf { it.length == 64 },
            notes = j.optString("body").trim(),
        )
        prefs.edit().putString("release", JSONObject()
            .put("version", r.version).put("apkUrl", r.apkUrl).put("sha256", r.sha256 ?: "").put("notes", r.notes)
            .toString()).apply()
        Log.i(TAG, "Update available: $version")
        available = r
        return r
    }

    private fun stored(): Release? = runCatching {
        val j = JSONObject(prefs.getString("release", null) ?: return null)
        Release(j.getString("version"), j.getString("apkUrl"), j.optString("sha256").ifBlank { null }, j.optString("notes"))
    }.getOrNull()

    /** Whether to offer this release on the home screen; "Teď ne" stops it until the next one. */
    fun shouldOffer(r: Release) = prefs.getString("declined", null) != r.version

    fun decline(r: Release) = prefs.edit().putString("declined", r.version).apply()

    /** Downloads the APK into the app's cache and checks it against the release's checksum. */
    suspend fun download(r: Release, onProgress: (Int) -> Unit): File = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val file = File(dir, "open-kviff-${r.version}.apk")
        val digest = MessageDigest.getInstance("SHA-256")
        Http.client.newCall(Request.Builder().url(r.apkUrl).build()).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code}")
            val body = resp.body ?: error("empty")
            val total = body.contentLength()
            var done = 0L
            var shown = -1
            body.byteStream().use { input ->
                file.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        digest.update(buf, 0, n)
                        done += n
                        val pct = if (total > 0) (done * 100 / total).toInt() else -1
                        if (pct != shown) { shown = pct; withContext(Dispatchers.Main) { onProgress(pct) } }
                    }
                }
            }
        }
        val hex = digest.digest().joinToString("") { "%02x".format(it) }
        if (r.sha256 != null && !hex.equals(r.sha256, ignoreCase = true)) {
            file.delete()
            error("checksum")
        }
        file
    }

    /** False when Android still needs the viewer to allow this app to install updates. */
    fun canInstall(): Boolean =
        Build.VERSION.SDK_INT < 26 || context.packageManager.canRequestPackageInstalls()

    /** Opens the system screen where the viewer allows installs from this app. */
    fun openInstallPermission(activity: Activity) {
        val i = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
        runCatching { activity.startActivity(i) }
            .onFailure { activity.startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS)) }
    }

    /** Hands the APK to Android's installer, which asks the viewer to confirm. */
    fun install(activity: Activity, apk: File) {
        val uri = FileProvider.getUriForFile(activity, "${context.packageName}.files", apk)
        @Suppress("DEPRECATION")
        val i = Intent(Intent.ACTION_INSTALL_PACKAGE)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        activity.startActivity(i)
    }

    companion object {
        private const val LATEST = "https://api.github.com/repos/jonasjancarik/open-kviff-tv/releases/latest"
        private const val DAY = 24 * 60 * 60 * 1000L

        /** Compares dotted version numbers such as 0.2.0 and 0.10.1. */
        fun isNewer(v: String, than: String): Boolean {
            val a = v.split('.').map { it.toIntOrNull() ?: 0 }
            val b = than.split('.').map { it.toIntOrNull() ?: 0 }
            for (i in 0 until maxOf(a.size, b.size)) {
                val x = a.getOrElse(i) { 0 }
                val y = b.getOrElse(i) { 0 }
                if (x != y) return x > y
            }
            return false
        }
    }
}
