package dev.vibribbonee.camdump

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.content.pm.PackageInstaller
import android.util.Log
import androidx.core.content.IntentCompat
import androidx.core.content.edit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** @param sha256 what GitHub says the file should be, in lower case hex */
data class Release(val version: String, val notes: String, val url: String, val size: Long, val sha256: String)

/** @param newer a release newer than this app. @param progress of the download, 0 to 1; null when there is none */
data class UpdateStatus(val newer: Release? = null, val checking: Boolean = false, val progress: Float? = null, val message: String? = null)

/**
 * Gets new versions from this project's releases on GitHub. Nothing about the user is sent. Android itself refuses an
 * update that is not signed with the same key as the installed app.
 */
class Updater private constructor(private val context: Context) {
    private val prefs = context.getSharedPreferences("updates", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _status = MutableStateFlow(UpdateStatus())
    val status: StateFlow<UpdateStatus> = _status
    private val _automatic = MutableStateFlow(prefs.getBoolean("automatic", true))
    /** Look for a new version when the app is opened. */
    val automatic: StateFlow<Boolean> = _automatic
    val installed: String = context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()

    fun setAutomatic(on: Boolean) { prefs.edit { putBoolean("automatic", on) }; _automatic.value = on }

    /** Called whenever the app is opened; looks at most twice a day, until there is something new. */
    fun opened() {
        val age = System.currentTimeMillis() - prefs.getLong("checked", 0)
        if (_automatic.value && _status.value.newer == null && age !in 0..HALF_DAY) check(quiet = true)
    }

    /** @param quiet do not bother the user when GitHub cannot be reached */
    fun check(quiet: Boolean = false) {
        if (busy()) return
        _status.update { it.copy(checking = true, message = null) }
        scope.launch {
            val result = runCatching { latest() }
            // Not after finding one, or it would be forgotten until the next look once the app restarts.
            result.onSuccess { r -> if (r == null || !isNewer(r.version, installed)) prefs.edit { putLong("checked", System.currentTimeMillis()) } }
                .onFailure { Log.w(TAG, "Could not look for a new version: $it") }
            val release = result.getOrNull()
            _status.value = UpdateStatus(
                newer = release?.takeIf { isNewer(it.version, installed) },
                message = when {
                    result.isFailure -> "Couldn't reach GitHub. Try again later.".takeIf { !quiet }
                    release == null || !isNewer(release.version, installed) -> "You have the newest version.".takeIf { !quiet }
                    else -> null
                },
            )
        }
    }

    /** Downloads the new version and hands it to Android, which may ask the user to confirm. */
    fun install() {
        val release = _status.value.newer ?: return
        if (busy()) return
        _status.update { it.copy(progress = 0f, message = null) }
        scope.launch {
            val problem = try { commit(fetch(release)); null } catch (e: Exception) {
                Log.w(TAG, "Update failed", e)
                if (e is WrongFile) "The download wasn't right, so it wasn't installed." else "The download failed. Try again."
            }
            _status.update { it.copy(progress = null, message = problem) }
        }
    }

    private fun busy() = _status.value.run { checking || progress != null }

    private fun latest(): Release? {
        val c = open(LATEST)
        try {
            if (c.responseCode != 200) throw IOException("HTTP ${c.responseCode}")
            return parse(c.inputStream.use { String(it.readBytes(), Charsets.UTF_8) })
        } finally { c.disconnect() }
    }

    /** The checked file. */
    internal fun fetch(release: Release): File {
        val file = File(context.cacheDir, "update.apk")
        val digest = MessageDigest.getInstance("SHA-256")
        val c = open(release.url)
        try {
            if (c.responseCode != 200) throw IOException("HTTP ${c.responseCode}")
            var done = 0L
            c.inputStream.use { from -> file.outputStream().use { to ->
                val buf = ByteArray(65536)
                while (true) {
                    val n = from.read(buf)
                    if (n < 0) break
                    done += n
                    if (done > release.size) throw WrongFile("longer than announced")
                    to.write(buf, 0, n); digest.update(buf, 0, n)
                    _status.update { s -> if (s.progress == null) s else s.copy(progress = done.toFloat() / release.size) }
                }
            } }
        } finally { c.disconnect() }
        if (digest.digest().joinToString("") { "%02x".format(it) } != release.sha256) { file.delete(); throw WrongFile("another checksum") }
        if (context.packageManager.getPackageArchiveInfo(file.path, 0)?.packageName != context.packageName) { file.delete(); throw WrongFile("another app") }
        return file
    }

    private fun commit(file: File) {
        val installer = context.packageManager.packageInstaller
        val id = installer.createSession(PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED) // Android asks anyway the first time
        })
        installer.openSession(id).use { session ->
            session.openWrite("app", 0, file.length()).use { out -> file.inputStream().use { it.copyTo(out) }; session.fsync(out) }
            session.commit(answer(id))
        }
        file.delete()
    }

    // Mutable, as Android adds the outcome to it. It can only reach our own receiver.
    private fun answer(id: Int): IntentSender = PendingIntent.getBroadcast(
        context, id, Intent(context, UpdateReceiver::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
    ).intentSender

    internal fun outcome(intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        Log.i(TAG, "Installing: $status ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()}")
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
                ?.let { context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            PackageInstaller.STATUS_SUCCESS, PackageInstaller.STATUS_FAILURE_ABORTED -> {}
            PackageInstaller.STATUS_FAILURE_CONFLICT, PackageInstaller.STATUS_FAILURE_INCOMPATIBLE ->
                _status.update { it.copy(message = "Android refused this update. It may be signed with another key: uninstall CamDump, then install the new version.") }
            PackageInstaller.STATUS_FAILURE_STORAGE -> _status.update { it.copy(message = "There isn't enough free space on your phone for the update.") }
            else -> _status.update { it.copy(message = "Android couldn't install the update.") }
        }
    }

    private fun open(url: String) = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 10_000; readTimeout = 20_000
        setRequestProperty("User-Agent", "CamDump")
    }

    private class WrongFile(why: String) : IOException(why)

    companion object {
        private const val TAG = "Updater"
        private const val REPO = "vibribbonee/gbcam-android"
        private const val LATEST = "https://api.github.com/repos/$REPO/releases/latest"
        const val WEBSITE = "https://github.com/$REPO"
        private const val HALF_DAY = 12 * 3600_000L

        private fun numbers(version: String) = version.trim().removePrefix("v").substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }

        fun isNewer(a: String, than: String): Boolean {
            val x = numbers(a); val y = numbers(than)
            return (0 until maxOf(x.size, y.size)).map { x.getOrElse(it) { 0 }.compareTo(y.getOrElse(it) { 0 }) }.firstOrNull { it != 0 }?.let { it > 0 } ?: false
        }

        /** Null when the release has no app that can be checked. */
        fun parse(json: String): Release? {
            val r = JSONObject(json)
            val files = r.optJSONArray("assets") ?: return null
            val apk = (0 until files.length()).map { files.getJSONObject(it) }.firstOrNull { it.optString("name").endsWith(".apk") } ?: return null
            val url = apk.optString("browser_download_url"); val sum = apk.optString("digest")
            if (!url.startsWith("$WEBSITE/releases/download/") || !sum.startsWith("sha256:")) return null
            return Release(r.optString("tag_name").removePrefix("v"), plain(r.optString("body")), url, apk.optLong("size"), sum.removePrefix("sha256:").lowercase())
        }

        /** Release notes without their Markdown signs. */
        fun plain(notes: String) = notes.replace("\r", "").replace("**", "").replace("`", "")
            .replace(Regex("(?m)^#+ *"), "").replace(Regex("(?m)^[-*] "), "• ").trim()

        @Volatile private var instance: Updater? = null
        fun get(context: Context) = instance ?: synchronized(this) { instance ?: Updater(context.applicationContext).also { instance = it } }
    }
}

class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = Updater.get(context).outcome(intent)
}
