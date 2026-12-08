package org.meshtastic.aether.update

import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.SigningInfo
import android.os.Build
import java.security.MessageDigest

@Suppress("DEPRECATION")
internal fun PackageInfo.longCode(): Long =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) longVersionCode else versionCode.toLong()

/**
 * Whether the package may replace this install: its signers, with the past keys a rotated key vouches for, cover
 * the installed app's current signers. Null when either side's signers cannot be read.
 */
@Suppress("DEPRECATION")
internal fun sameSigners(archive: PackageInfo, installed: PackageInfo?): Boolean? {
    val legacy = Build.VERSION.SDK_INT < Build.VERSION_CODES.P
    val theirs = if (legacy) digests(archive.signatures) else signersWithHistory(archive.signingInfo)
    val ours = if (legacy) {
        digests(installed?.signatures)
    } else {
        digests(installed?.signingInfo?.apkContentsSigners)
    }
    if (theirs == null || ours == null) return null
    return if (legacy) theirs == ours else theirs.containsAll(ours)
}

/** The current signers' digests plus, unless there are several signers, the past keys a rotated key vouches for. */
private fun signersWithHistory(info: SigningInfo?): Set<String>? {
    val current = digests(info?.apkContentsSigners)
    val history = if (info == null || info.hasMultipleSigners()) {
        emptySet()
    } else {
        digests(info.signingCertificateHistory).orEmpty()
    }
    return current?.plus(history)
}

internal fun digests(signatures: Array<android.content.pm.Signature>?): Set<String>? =
    signatures?.takeIf { it.isNotEmpty() }?.map { sig ->
        MessageDigest.getInstance("SHA-256").digest(sig.toByteArray()).joinToString("") { "%02x".format(it) }
    }?.toSet()

internal fun PackageManager.archiveInfo(path: String): PackageInfo? {
    val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        PackageManager.GET_SIGNING_CERTIFICATES
    } else {
        @Suppress("DEPRECATION")
        PackageManager.GET_SIGNATURES
    }
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        getPackageArchiveInfo(path, PackageManager.PackageInfoFlags.of(flags.toLong()))
    } else {
        @Suppress("DEPRECATION")
        getPackageArchiveInfo(path, flags)
    }
}

internal fun PackageManager.installedInfo(packageName: String): PackageInfo? {
    val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        PackageManager.GET_SIGNING_CERTIFICATES
    } else {
        @Suppress("DEPRECATION")
        PackageManager.GET_SIGNATURES
    }
    return try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(flags.toLong()))
        } else {
            @Suppress("DEPRECATION")
            getPackageInfo(packageName, flags)
        }
    } catch (_: PackageManager.NameNotFoundException) {
        null
    }
}
