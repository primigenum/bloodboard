package primigenum.blood.keyboard

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException

// Minimal read-only provider for the files written in cacheDir/share for the
// share sheet. Not exported and grantUriPermissions only; FileProvider is
// AndroidX and forbidden in this app. Only the two known export names directly
// inside cacheDir/share are served, so no other app data can be read.
class ShareExportProvider : ContentProvider() {

    override fun onCreate(): Boolean = true

    override fun getType(uri: Uri): String? {
        val file = resolveShareFile(uri) ?: return null
        return if (file.isFile) ShareExport.MIME_TYPE else null
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? {
        val file = resolveShareFile(uri) ?: return null
        if (!file.isFile) return null
        val columns = projection?.takeIf { it.isNotEmpty() }
            ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        if (columns.any {
                it != OpenableColumns.DISPLAY_NAME && it != OpenableColumns.SIZE
            }
        ) {
            return null
        }
        val cursor = MatrixCursor(columns)
        val row = Array<Any?>(columns.size) { null }
        for ((index, column) in columns.withIndex()) {
            row[index] = when (column) {
                OpenableColumns.DISPLAY_NAME -> file.name
                OpenableColumns.SIZE -> file.length()
                else -> null
            }
        }
        cursor.addRow(row)
        return cursor
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor? {
        if (mode != "r") throw SecurityException("read-only provider")
        val file = resolveShareFile(uri) ?: throw FileNotFoundException(uri.toString())
        if (!file.isFile) throw FileNotFoundException(uri.toString())
        return try {
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        } catch (e: IOException) {
            throw FileNotFoundException(e.message)
        }
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? =
        throw UnsupportedOperationException("read-only provider")

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int =
        throw UnsupportedOperationException("read-only provider")

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = throw UnsupportedOperationException("read-only provider")

    private fun resolveShareFile(uri: Uri): File? {
        val context = context ?: return null
        if (uri.authority != ShareExport.AUTHORITY) return null
        val segments = uri.pathSegments
        if (segments.size != 1) return null
        return ShareExport.resolveInShareDir(ShareExport.shareDir(context.cacheDir), segments[0])
    }
}
