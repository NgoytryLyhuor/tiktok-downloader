package com.tikvault.app.data

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.OutputStream

object PublicStorageHelper {
    const val ROOT_FOLDER = "TikVault"
    const val SUBFOLDER_BACKUPS = "Backups"
    const val SUBFOLDER_EXPORTS = "Exports"
    const val SUBFOLDER_LINKS = "Links"

    fun displayPath(subfolder: String, filename: String): String =
        "Download/$ROOT_FOLDER/$subfolder/$filename"

    fun saveToDownloadsFolder(
        context: Context,
        subfolder: String,
        filename: String,
        mimeType: String,
        writer: (OutputStream) -> Unit
    ): Result<String> = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, filename)
                put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/$ROOT_FOLDER/$subfolder")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: error("Could not create file in Download/$ROOT_FOLDER/$subfolder")
            try {
                resolver.openOutputStream(uri)?.use { out ->
                    writer(out)
                } ?: error("Could not open output stream")
                val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
                resolver.update(uri, done, null, null)
            } catch (t: Throwable) {
                runCatching { resolver.delete(uri, null, null) }
                throw t
            }
            displayPath(subfolder, filename)
        } else {
            @Suppress("DEPRECATION")
            val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            val dir = File(File(downloads, ROOT_FOLDER), subfolder).apply { mkdirs() }
            val dest = File(dir, filename)
            dest.outputStream().use { out -> writer(out) }
            displayPath(subfolder, filename)
        }
    }
}
