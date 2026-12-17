package com.example.sync

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import java.io.File
import java.security.MessageDigest

enum class InstallChannel {
    GOOGLE_PLAY,
    SIDELOAD_APK,
    OTHER_STORE
}

enum class PlayIntegrityEvalState {
    SIDELOAD_ALLOWED,
    PLAY_STORE_PRESENT,
    PLAY_INTEGRITY_AVAILABLE,
    UNAVAILABLE_FALLBACK
}

data class AppIntegrityReport(
    val installChannel: InstallChannel,
    val installerPackage: String?,
    val signingCertSha256: String?,
    val isDebuggable: Boolean,
    val hasHookFrameworkSignals: Boolean,
    val playIntegrityState: PlayIntegrityEvalState,
    val isSideloadAllowed: Boolean = true,
    val isClockRewindDetected: Boolean = false,
    val isLicenseTampered: Boolean = false
)

/**
 * Evaluates app binary integrity, signing certificate digest, install source, and
 * soft Google Play Integrity availability without ever blocking sideloaded APKs.
 */
object AppIntegrityHelper {
    private const val PLAY_STORE_PACKAGE = "com.android.vending"

    fun evaluate(
        context: Context,
        isClockRewindDetected: Boolean = false,
        isLicenseTampered: Boolean = false
    ): AppIntegrityReport {
        val appContext = context.applicationContext
        val installer = resolveInstallerPackage(appContext)
        val channel = when {
            installer.equals(PLAY_STORE_PACKAGE, ignoreCase = true) -> InstallChannel.GOOGLE_PLAY
            installer.isNullOrBlank() ||
                installer.contains("packageinstaller", ignoreCase = true) ||
                installer == "com.android.shell" -> InstallChannel.SIDELOAD_APK
            else -> InstallChannel.OTHER_STORE
        }
        val certSha = resolveSigningCertSha256(appContext)
        val debuggable = (appContext.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        val hooks = detectHookArtifacts()
        val playState = evaluatePlayIntegrityAvailability(appContext, channel)

        return AppIntegrityReport(
            installChannel = channel,
            installerPackage = installer,
            signingCertSha256 = certSha,
            isDebuggable = debuggable,
            hasHookFrameworkSignals = hooks,
            playIntegrityState = playState,
            isSideloadAllowed = true,
            isClockRewindDetected = isClockRewindDetected,
            isLicenseTampered = isLicenseTampered
        )
    }

    @Suppress("DEPRECATION")
    private fun resolveInstallerPackage(context: Context): String? {
        return try {
            val pm = context.packageManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                pm.getInstallSourceInfo(context.packageName).installingPackageName
            } else {
                pm.getInstallerPackageName(context.packageName)
            }
        } catch (_: Exception) {
            null
        }
    }

    @Suppress("DEPRECATION")
    private fun resolveSigningCertSha256(context: Context): String? {
        return try {
            val pm = context.packageManager
            val certBytes = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val info = pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
                info.signingInfo?.apkContentsSigners?.firstOrNull()?.toByteArray()
            } else {
                val info = pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES)
                info.signatures?.firstOrNull()?.toByteArray()
            } ?: return null
            MessageDigest.getInstance("SHA-256")
                .digest(certBytes)
                .joinToString(":") { "%02X".format(it) }
        } catch (_: Exception) {
            null
        }
    }

    private fun detectHookArtifacts(): Boolean {
        return try {
            val suspiciousPaths = listOf(
                "/data/local/tmp/frida-server",
                "/data/local/tmp/re.frida.server",
                "/system/framework/XposedBridge.jar"
            )
            suspiciousPaths.any { File(it).exists() }
        } catch (_: Exception) {
            false
        }
    }

    private fun evaluatePlayIntegrityAvailability(
        context: Context,
        channel: InstallChannel
    ): PlayIntegrityEvalState {
        // Sideloaded APKs and direct APK installs are explicitly supported and never gated.
        if (channel == InstallChannel.SIDELOAD_APK) {
            return PlayIntegrityEvalState.SIDELOAD_ALLOWED
        }
        return try {
            context.packageManager.getPackageInfo(PLAY_STORE_PACKAGE, 0)
            val integrityClassPresent = try {
                Class.forName("com.google.android.play.core.integrity.IntegrityManagerFactory")
                true
            } catch (_: ClassNotFoundException) {
                false
            }
            if (integrityClassPresent) {
                PlayIntegrityEvalState.PLAY_INTEGRITY_AVAILABLE
            } else {
                PlayIntegrityEvalState.PLAY_STORE_PRESENT
            }
        } catch (_: Exception) {
            PlayIntegrityEvalState.UNAVAILABLE_FALLBACK
        }
    }
}
