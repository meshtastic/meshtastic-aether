package org.meshtastic.aether.update

import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import org.meshtastic.aether.AndroidAppContext
import org.meshtastic.aether.log.Log
import java.io.File
import java.io.IOException

private const val TAG = "update"

/** Installers of record that keep the app up to date themselves; an install from one of them never updates in-app. */
internal val STORE_INSTALLERS = setOf("com.android.vending", "org.fdroid.fdroid", "com.amazon.venezia")

private val lock = Any()
private var shared: Updater? = null

internal actual fun createUpdater(): Updater? {
    val url = releaseOverride() ?: releaseUrl(BuildInfo.CHANNEL)
    val app = AndroidAppContext.context?.applicationContext
    if (url == null || app == null || installerOf(app) in STORE_INSTALLERS) return null
    return synchronized(lock) { shared ?: AndroidUpdater(app, url).also { shared = it } }
}

private fun installerOf(context: Context): String? = try {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        context.packageManager.getInstallSourceInfo(context.packageName).installingPackageName
    } else {
        @Suppress("DEPRECATION")
        context.packageManager.getInstallerPackageName(context.packageName)
    }
} catch (_: PackageManager.NameNotFoundException) {
    null
}

/**
 * Checks the downloaded package's name, signing key and version code against this app, then commits it through a
 * [PackageInstaller] session. The system asks the person to confirm, and the first time to let Aether install apps;
 * on Android 12 and later an update to an app that installed itself may skip the confirmation.
 */
private class AndroidUpdater(private val app: Context, release: String) :
    HttpUpdater(release, BuildInfo.CODE, assetsBesideRelease = releaseOverride() != null) {
    override fun modeFor(
        latest: PublishedBuild
    ): InstallMode = if (assetFor(latest) != null) InstallMode.INSTALL else InstallMode.OPEN_PAGE

    override fun assetFor(latest: PublishedBuild): Asset? = latest.assets["android"]

    override fun downloadTarget(asset: Asset): File = File(app.cacheDir, "update.apk")

    /**
     * The package manager and installer document IOException, SecurityException and IllegalArgumentException; the
     * installer also throws IllegalStateException, undocumented, when it rejects the APK at commit.
     */
    override suspend fun installFile(file: File, latest: PublishedBuild): InstallState? = try {
        verifyAndCommit(file)
    } catch (e: IOException) {
        installFailed(e)
    } catch (e: SecurityException) {
        installFailed(e)
    } catch (e: IllegalArgumentException) {
        installFailed(e)
    } catch (e: IllegalStateException) {
        installFailed(e)
    } finally {
        file.delete()
    }

    /** A failure to show, or null once the installer has the package. */
    private fun verifyAndCommit(file: File): InstallState? {
        val packageManager = app.packageManager
        val archive = packageManager.archiveInfo(file.path)
        val installed = packageManager.installedInfo(app.packageName)
        val failure = packageVerdict(
            packageName = archive?.packageName,
            appPackage = app.packageName,
            versionCode = archive?.longCode() ?: 0,
            installedVersionCode = installed?.longCode() ?: 0,
            sameKey = archive?.let { sameSigners(it, installed) },
        )
        if (failure != null) {
            Log.w(TAG, "update not installed: $failure")
            return InstallState.Failed(failure)
        }
        // Before the commit, since the receiver can hear back before it returns.
        installState.value = InstallState.Installing
        commit(file)
        return null
    }

    override fun browse(url: String) {
        try {
            app.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: ActivityNotFoundException) {
            // A TV may have no browser.
            Log.w(TAG, "could not open $url: ${e.message}")
        }
    }

    private fun commit(file: File) {
        val installer = app.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(app.packageName)
            setSize(file.length())
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                setRequireUserAction(
                    PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED
                )
            }
        }
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            var committed = false
            try {
                session.writeApk(file)
                session.commit(statusSender())
                committed = true
            } finally {
                if (!committed) session.abandon()
            }
        }
    }

    /** The installer fills the intent's extras, so the pending intent is mutable; it names the receiver outright. */
    private fun statusSender(): IntentSender {
        val intent = Intent(app, UpdateStatusReceiver::class.java)
        val mutable = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
        return PendingIntent.getBroadcast(app, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or mutable).intentSender
    }

    fun onStatus(state: InstallState) {
        installState.value = state
    }
}

private fun installFailed(e: Exception): InstallState {
    Log.w(TAG, "install failed: ${e.message}")
    return InstallState.Failed(InstallFailure.INSTALLER, e.message)
}

private fun PackageInstaller.Session.writeApk(file: File) {
    openWrite("base.apk", 0, file.length()).use { out ->
        file.inputStream().use { it.copyTo(out) }
        fsync(out)
    }
}

/**
 * Hears the installer's verdict. Declared in the app manifest, not exported, so only the system's pending intent
 * reaches it; it works even when the process restarted since the commit, and then only the confirmation matters.
 */
class UpdateStatusReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val updater = synchronized(lock) { shared } as? AndroidUpdater
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            // The system's confirmation, and the one-time "install unknown apps" grant before it when needed.
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_INTENT)
                }
                updater?.onStatus(confirmationState(context, confirm))
            }
            // Installing this app ends its process first, so success is seldom heard.
            PackageInstaller.STATUS_SUCCESS, PackageInstaller.STATUS_FAILURE_ABORTED -> updater?.onStatus(
                InstallState.Idle
            )
            else -> {
                val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
                Log.w(TAG, "install failed with status $status: $message")
                updater?.onStatus(InstallState.Failed(InstallFailure.INSTALLER, message))
            }
        }
    }
}

/** Opens the system's install confirmation; backing out of it may send no status at all, so Install must work again. */
private fun confirmationState(context: Context, confirm: Intent?): InstallState {
    if (confirm == null) return confirmationFailed("no confirmation intent")
    return try {
        context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        InstallState.Idle
    } catch (e: ActivityNotFoundException) {
        confirmationFailed(e.message)
    } catch (e: SecurityException) {
        confirmationFailed(e.message)
    }
}

private fun confirmationFailed(message: String?): InstallState {
    Log.w(TAG, "confirmation did not open: $message")
    return InstallState.Failed(InstallFailure.INSTALLER, message)
}
