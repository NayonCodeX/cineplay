package com.nayoncodex.cineplay

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File
import java.io.FileNotFoundException

/**
 * Serves the downloaded update APK to the Android installer.
 * (No AndroidX dependency, so this is a minimal FileProvider equivalent.)
 * Only .apk files inside cacheDir/updates are served — nothing else.
 */
class ApkProvider : ContentProvider() {

    private fun resolve(uri: Uri): File? {
        val ctx = context ?: return null
        val name = uri.lastPathSegment ?: return null
        if (!name.endsWith(".apk") || name.contains("/") || name.contains("..")) return null
        val dir = File(ctx.cacheDir, "updates")
        val file = File(dir, name)
        return try {
            if (file.canonicalPath.startsWith(dir.canonicalPath) && file.isFile) file else null
        } catch (e: Exception) {
            null
        }
    }

    override fun onCreate(): Boolean = true

    override fun getType(uri: Uri): String = "application/vnd.android.package-archive"

    override fun query(
        uri: Uri, projection: Array<out String>?, selection: String?,
        selectionArgs: Array<out String>?, sortOrder: String?
    ): Cursor? {
        val file = resolve(uri) ?: return null
        val cursor = MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE))
        cursor.addRow(arrayOf<Any>(file.name, file.length()))
        return cursor
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val file = resolve(uri) ?: throw FileNotFoundException("update file not found")
        if (mode != "r") throw FileNotFoundException("read only")
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(
        uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?
    ): Int = 0

    companion object {
        fun uriFor(packageName: String, file: File): Uri =
            Uri.parse("content://$packageName.apkprovider/${file.name}")
    }
}
