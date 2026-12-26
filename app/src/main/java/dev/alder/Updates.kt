package dev.alder

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.widget.Toast
import org.json.JSONObject

/**
 * Updates from this build's own repository, not from Alder's releases: a small file there names the newest version, the
 * address of its APK, and the APK's SHA-256. The joined file must match the SHA-256, and Android only installs it over
 * this app when it has the same signing key. The viewer always chooses to install.
 */
object Updates {
    private const val LATEST = "https://raw.githubusercontent.com/shah26842/couchlight/download/latest.json"
    private const val CHECK_INTERVAL = 4 * 3600_000L // 4 hours instead of once a day

    class Release(val version: String, val apk: String, val sha256: String)

    fun mine(c: Context): String = c.packageManager.getPackageInfo(c.packageName, 0).versionName.orEmpty()

    /** The newest release, or null if the check failed. Blocks: run it off the main thread. */
    fun latest(c: Context): Release? = runCatching {
        // A plain web page for "nothing published yet" fails to parse and counts as a failed check.
        val json = JSONObject(Http.get(LATEST, timeoutMs = 10_000, strict = true))
        val release = Release(json.getString("version"), json.getString("apk"), json.getString("sha256").lowercase())
        release.also {
            val editor = prefs(c).edit().putLong("checked", System.currentTimeMillis())
            if (newerVersion(it.version, mine(c))) {
                editor.putString("available_version", it.version).putString("available_apk", it.apk)
                    .putString("available_sha256", it.sha256)
            } else {
                editor.remove("available_version").remove("available_apk").remove("available_sha256")
            }
            editor.apply()
        }
    }.onFailure { android.util.Log.w("Alder", "update check failed: $it") }.getOrNull()

    /** 4 hours since the last check: Home checks in the background; Settings checks whenever opened. */
    fun due(c: Context) = System.currentTimeMillis() - prefs(c).getLong("checked", 0) > CHECK_INTERVAL

    /** The cached available newer release, or null if up-to-date or none found yet. Synchronous. */
    fun available(c: Context): Release? {
        val ver = prefs(c).getString("available_version", null) ?: return null
        val apk = prefs(c).getString("available_apk", null) ?: return null
        val sha256 = prefs(c).getString("available_sha256", null) ?: return null
        return if (newerVersion(ver, mine(c))) Release(ver, apk, sha256) else null
    }

    /** True when a newer release is waiting to be installed. Synchronous. */
    fun hasUpdate(c: Context): Boolean = available(c) != null

    /** Home offers each new version once; Settings always shows it. */
    fun offerOnce(c: Context, version: String): Boolean {
        if (prefs(c).getString("offered", null) == version) return false
        prefs(c).edit().putString("offered", version).apply()
        return true
    }

    fun canInstall(c: Context): Boolean =
        if (Build.VERSION.SDK_INT >= 26) c.packageManager.canRequestPackageInstalls()
        else try {
            @Suppress("DEPRECATION")
            android.provider.Settings.Secure.getInt(c.contentResolver, android.provider.Settings.Secure.INSTALL_NON_MARKET_APPS) == 1
        } catch (_: Exception) { true }

    /**
     * Opens Android's page for letting Alder install apps. False when this TV has no such page (some Fire TV models
     * keep it under Developer options instead): starting it there crashed Alder.
     */
    fun askToInstall(c: Context): Boolean = try {
        if (Build.VERSION.SDK_INT >= 26) {
            c.startActivity(Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                android.net.Uri.parse("package:${c.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } else {
            c.startActivity(Intent(android.provider.Settings.ACTION_SECURITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }

        true
    } catch (e: RuntimeException) { // ActivityNotFoundException, or a SecurityException from a locked-down settings app
        android.util.Log.w("Alder", "no install permission page: $e")
        false
    }

    /** Downloads [release] into an install session and hands it to Android. Blocks: run it off the main thread. */
    fun install(c: Context, release: Release) {
        val installer = c.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(c.packageName)
        // Android 12+ can skip the confirm box when Alder installed itself last time; otherwise Android asks.
        if (Build.VERSION.SDK_INT >= 31) params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            try {
                // Timeouts: a stalled download used to wait forever with no word. A short file (a dropped connection)
                // is refused here, before Android's installer calls it a package it can't parse.
                // Only the exact file named on our page; Android's same-key check is the second guard.
                if (!release.apk.startsWith("https://")) throw java.io.IOException("not a safe address")
                val digest = java.security.MessageDigest.getInstance("SHA-256")
                session.openWrite("update.apk", 0, -1).use { out ->
                    Http.stream(release.apk).use { it.copyTo(java.security.DigestOutputStream(out, digest)) }
                    session.fsync(out)
                }
                val sha256 = digest.digest().joinToString("") { "%02x".format(it) }
                if (sha256 != release.sha256) throw java.io.IOException("not the file named on our page")
            } catch (e: Exception) {
                session.abandon()
                throw e
            }
            val done = PendingIntent.getBroadcast(c, 0, Intent(c, Status::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
            session.commit(done.intentSender)
        }
    }

    /** The install session reports here: show Android's confirm box, or say why it failed. */
    class Status : BroadcastReceiver() {
        override fun onReceive(c: Context, intent: Intent) {
            when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
                PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)?.let { c.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                }
                PackageInstaller.STATUS_SUCCESS, PackageInstaller.STATUS_FAILURE_ABORTED -> {}
                else -> {
                    android.util.Log.w("Alder", "update install failed: $status ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}")
                    Toast.makeText(c, "Couldn't install the update", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun prefs(c: Context) = c.getSharedPreferences("updates", Context.MODE_PRIVATE)
}

/** True when version [a] is newer than [b] ("1.10" > "1.9"; missing parts count as 0). */
internal fun newerVersion(a: String, b: String): Boolean {
    val x = a.split('.').map { it.toIntOrNull() ?: 0 }
    val y = b.split('.').map { it.toIntOrNull() ?: 0 }
    for (i in 0 until maxOf(x.size, y.size)) {
        val d = x.getOrElse(i) { 0 } - y.getOrElse(i) { 0 }
        if (d != 0) return d > 0
    }
    return false
}
