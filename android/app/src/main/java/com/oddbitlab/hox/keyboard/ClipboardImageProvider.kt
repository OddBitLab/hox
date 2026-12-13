package com.oddbitlab.hox.keyboard

import androidx.core.content.FileProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File
import java.io.FileNotFoundException

/** Read-only FileProvider URIs for copied images in noBackupFilesDir/clipboard-images. AndroidX FileProvider 1.16 has
 * roots for files/, cache/ and external storage but none for noBackupFilesDir, so this subclass serves that one folder
 * itself while keeping FileProvider's contract: not exported, URI permission grants only, validated names, read-only open. */
internal class ClipboardImageProvider : FileProvider() {
    companion object {
        fun authority(context: Context) = context.packageName + ".clipboard"
        fun uri(context: Context, file: File) = Uri.Builder().scheme("content").authority(authority(context))
            .appendPath(file.name).build()
    }

    override fun onCreate() = true

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw FileNotFoundException("Clipboard images are read-only")
        val context = context ?: throw FileNotFoundException("No context")
        val segments = uri.pathSegments
        if (segments.size != 1 || !ClipboardImages.validName(segments[0])) throw FileNotFoundException("Bad clipboard image")
        val folder = ClipboardImages.dir(context).canonicalFile
        val file = File(folder, segments[0]).canonicalFile
        if (!file.startsWith(folder) || !file.isFile) throw FileNotFoundException("Clipboard image not found")
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun getType(uri: Uri): String? = when (uri.lastPathSegment?.substringAfterLast('.', "")) {
        "png" -> "image/png"
        "jpg" -> "image/jpeg"
        "webp" -> "image/webp"
        "gif" -> "image/gif"
        "heic" -> "image/heic"
        "heif" -> "image/heif"
        "avif" -> "image/avif"
        "bmp" -> "image/bmp"
        else -> null
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?,
                       sortOrder: String?): Cursor {
        val columns = projection?.toList() ?: listOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        val cursor = MatrixCursor(columns.toTypedArray(), 1)
        val context = context ?: return cursor
        val name = uri.pathSegments.singleOrNull()?.takeIf(ClipboardImages::validName) ?: return cursor
        val file = File(ClipboardImages.dir(context), name).takeIf { it.isFile } ?: return cursor
        cursor.addRow(columns.map { when (it) {
            OpenableColumns.DISPLAY_NAME -> file.name
            OpenableColumns.SIZE -> file.length()
            else -> null
        } })
        return cursor
    }

    override fun insert(uri: Uri, values: ContentValues?) = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
}
