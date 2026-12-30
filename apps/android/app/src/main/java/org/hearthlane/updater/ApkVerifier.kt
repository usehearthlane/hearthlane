package org.hearthlane.updater

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import org.hearthlane.BuildConfig
import java.io.File

internal data class ApkMetadata(
    val packageName: String?,
    val versionCode: Long,
    val signerSha256: Set<String>,
)

internal data class VerifiedApk(
    val packageName: String,
    val versionCode: Long,
)

internal fun interface ApkMetadataReader {
    fun read(apkFile: File): ApkMetadata?
}

internal class AndroidApkMetadataReader(
    private val context: Context,
) : ApkMetadataReader {
    override fun read(apkFile: File): ApkMetadata? {
        val info = context.packageManager.getPackageArchiveInfo(
            apkFile.absolutePath,
            signingFlags(),
        ) ?: return null
        return ApkMetadata(
            packageName = info.packageName,
            versionCode = versionCodeOf(info),
            signerSha256 = signerDigests(info),
        )
    }
}

/**
 * Verifies a downloaded APK before it may be handed to PackageInstaller:
 * package `org.hearthlane`, strictly greater versionCode than the installed
 * PROD app, and the same signing identity as the installed PROD app.
 */
internal class ApkVerifier(
    private val expectedPackage: String,
    private val installedVersionCode: Long,
    private val installedSigners: () -> Set<String>,
    private val metadataReader: ApkMetadataReader,
) {
    fun verify(apkFile: File): VerifiedApk {
        val metadata = metadataReader.read(apkFile)
            ?: throw UpdateException("The downloaded update is not a readable APK.")
        if (metadata.packageName != expectedPackage) {
            throw UpdateException("The downloaded update is not the Hearthlane PROD app.")
        }
        if (metadata.versionCode <= installedVersionCode) {
            throw UpdateException("The downloaded update is not newer than the installed version.")
        }
        val installed = installedSigners()
        if (installed.isEmpty() ||
            metadata.signerSha256.isEmpty() ||
            metadata.signerSha256 != installed
        ) {
            throw UpdateException("The downloaded update is not signed by the installed app identity.")
        }
        return VerifiedApk(
            packageName = metadata.packageName,
            versionCode = metadata.versionCode,
        )
    }

    companion object {
        fun forProd(
            context: Context,
            expectedPackage: String = BuildConfig.APPLICATION_ID,
            installedVersionCode: Long = BuildConfig.VERSION_CODE.toLong(),
        ): ApkVerifier = ApkVerifier(
            expectedPackage = expectedPackage,
            installedVersionCode = installedVersionCode,
            installedSigners = {
                installedSignerDigests(context, expectedPackage)
            },
            metadataReader = AndroidApkMetadataReader(context),
        )
    }
}

internal fun installedSignerDigests(context: Context, packageName: String): Set<String> {
    val manager = context.packageManager
    @Suppress("DEPRECATION")
    val info = manager.getPackageInfo(packageName, signingFlags())
    return signerDigests(info)
}

private fun signingFlags(): Int =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        PackageManager.GET_SIGNING_CERTIFICATES
    } else {
        @Suppress("DEPRECATION")
        PackageManager.GET_SIGNATURES
    }

@Suppress("DEPRECATION", "NewApi")
private fun versionCodeOf(info: PackageInfo): Long =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        info.longVersionCode
    } else {
        info.versionCode.toLong()
    }

@Suppress("DEPRECATION", "NewApi")
private fun signerDigests(info: PackageInfo): Set<String> {
    val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        info.signingInfo?.apkContentsSigners
    } else {
        info.signatures
    }
    return signatures.orEmpty().map { UpdateCrypto.sha256Hex(it.toByteArray()) }.toSet()
}
