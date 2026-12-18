package com.example.system

import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.text.format.Formatter
import androidx.core.content.FileProvider
import com.example.BuildConfig
import com.example.R
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object ApkShareHelper {

    private const val SHARE_SUBDIR = "share"
    private const val APK_FILE_NAME = "phonelink.apk"
    private const val APK_MIME_TYPE = "application/vnd.android.package-archive"

    fun getInstalledApkFile(context: Context): File? {
        val info = context.applicationInfo
        val path = info.publicSourceDir?.takeIf { it.isNotBlank() }
            ?: info.sourceDir?.takeIf { it.isNotBlank() }
            ?: return null
        val file = File(path)
        return file.takeIf { it.exists() && it.canRead() && it.length() > 0L }
    }

    fun getFormattedApkSize(context: Context): String? {
        val file = getInstalledApkFile(context) ?: return null
        return Formatter.formatShortFileSize(context, file.length())
    }

    suspend fun prepareShareableApkUri(context: Context): Result<Uri> = withContext(Dispatchers.IO) {
        runCatching {
            val sourceApk = getInstalledApkFile(context)
                ?: throw IOException("Installed APK is not accessible")
            val shareDir = File(context.cacheDir, SHARE_SUBDIR).apply {
                if (!exists()) mkdirs()
            }
            val targetApk = File(shareDir, APK_FILE_NAME)

            val needsCopy = !targetApk.exists() ||
                targetApk.length() != sourceApk.length() ||
                targetApk.lastModified() < sourceApk.lastModified()

            if (needsCopy) {
                val tempFile = File(shareDir, "$APK_FILE_NAME.tmp")
                sourceApk.inputStream().use { input ->
                    tempFile.outputStream().use { output ->
                        input.copyTo(output, bufferSize = 64 * 1024)
                    }
                }
                if (targetApk.exists()) {
                    targetApk.delete()
                }
                if (!tempFile.renameTo(targetApk)) {
                    tempFile.copyTo(targetApk, overwrite = true)
                    tempFile.delete()
                }
            }

            FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                targetApk
            )
        }
    }

    suspend fun shareAppApk(context: Context): Result<Unit> {
        val uriResult = prepareShareableApkUri(context)
        val uri = uriResult.getOrElse { return Result.failure(it) }

        return withContext(Dispatchers.Main) {
            runCatching {
                val sendIntent = Intent(Intent.ACTION_SEND).apply {
                    type = APK_MIME_TYPE
                    putExtra(Intent.EXTRA_STREAM, uri)
                    putExtra(Intent.EXTRA_SUBJECT, "PhoneLink v${BuildConfig.VERSION_NAME}")
                    clipData = ClipData.newRawUri(APK_FILE_NAME, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                val chooser = Intent.createChooser(
                    sendIntent,
                    context.getString(R.string.share_app_chooser_title)
                ).apply {
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    if (context !is Activity) {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                }
                context.startActivity(chooser)
            }
        }
    }
}
