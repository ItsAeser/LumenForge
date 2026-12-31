package com.lumenforge.elk.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import android.provider.Settings
import androidx.core.content.FileProvider
import java.io.File
import java.util.zip.ZipInputStream

object InAppUpdateInstaller {
    private const val UPDATE_DIR = "updates"
    private const val OUTPUT_APK_NAME = "lumenforge-update.apk"

    fun canInstallPackages(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else {
            true
        }
    }

    fun openInstallPermissionSettings(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }
    }

    fun prepareAndInstall(context: Context, uri: Uri): Result<String> = runCatching {
        if (!canInstallPackages(context)) {
            openInstallPermissionSettings(context)
            error("Please allow 'Install unknown apps' for LumenForge, then tap Install Update again.")
        }

        val updatesDir = File(context.cacheDir, UPDATE_DIR).apply {
            if (exists()) deleteRecursively()
            mkdirs()
        }
        val targetApk = File(updatesDir, OUTPUT_APK_NAME)
        val displayName = queryDisplayName(context, uri).orEmpty().lowercase()
        val mimeType = context.contentResolver.getType(uri).orEmpty().lowercase()
        val isZip = displayName.endsWith(".zip") || mimeType.contains("zip")

        if (isZip) {
            var foundApkName: String? = null
            context.contentResolver.openInputStream(uri)?.use { raw ->
                ZipInputStream(raw.buffered()).use { zis ->
                    var entry = zis.nextEntry
                    while (entry != null) {
                        val name = entry.name
                        if (!entry.isDirectory && !name.contains("..") && name.endsWith(".apk", ignoreCase = true)) {
                            targetApk.outputStream().use { out -> zis.copyTo(out) }
                            foundApkName = name.substringAfterLast('/')
                            break
                        }
                        zis.closeEntry()
                        entry = zis.nextEntry
                    }
                }
            } ?: error("Could not open selected ZIP file.")

            if (foundApkName == null || !targetApk.exists() || targetApk.length() == 0L) {
                error("No .apk file found inside this ZIP.")
            }
            launchInstaller(context, targetApk)
            "Opening installer for $foundApkName (${targetApk.length() / 1024} KB)"
        } else {
            context.contentResolver.openInputStream(uri)?.use { input ->
                targetApk.outputStream().use { output -> input.copyTo(output) }
            } ?: error("Could not open selected APK file.")

            if (!targetApk.exists() || targetApk.length() < 1024L) {
                error("Selected file does not look like a valid APK.")
            }
            launchInstaller(context, targetApk)
            "Opening installer (${targetApk.length() / 1024} KB)"
        }
    }

    private fun launchInstaller(context: Context, apkFile: File) {
        val contentUri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile
        )
        val installIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(contentUri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(installIntent)
    }

    private fun queryDisplayName(context: Context, uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()
}
