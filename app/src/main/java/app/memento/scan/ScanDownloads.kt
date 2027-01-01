package app.memento.scan

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import java.io.File
import java.io.IOException

/** Saves a scan in the phone's public Download folder, outside the notes folder. Blocking: call from Dispatchers.IO. */
object ScanDownloads {
    /** Returns a URI another app can open. A name already taken gets a number ("... (1).pdf"), nothing is overwritten. */
    fun save(context: Context, name: String, pdf: ByteArray): Uri =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) saveToMediaStore(context, name, pdf)
        else saveToFile(context, name, pdf)

    /** Needs no permission, whatever the storage chosen for the notes. */
    @androidx.annotation.RequiresApi(Build.VERSION_CODES.Q)
    private fun saveToMediaStore(context: Context, name: String, pdf: ByteArray): Uri {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, "application/pdf")
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            put(MediaStore.MediaColumns.IS_PENDING, 1) // hidden from other apps until fully written
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("dossier Téléchargements inaccessible")
        try {
            (resolver.openOutputStream(uri) ?: throw IOException("dossier Téléchargements inaccessible")).use { it.write(pdf) }
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            throw e
        }
        return uri
    }

    /** Before Android 10: a plain file, with the storage permission the default notes folder already needs. */
    private fun saveToFile(context: Context, name: String, pdf: ByteArray): Uri {
        @Suppress("DEPRECATION")
        val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        dir.mkdirs()
        val stem = name.removeSuffix(".pdf")
        val file = generateSequence(0) { it + 1 }
            .map { File(dir, if (it == 0) name else "$stem ($it).pdf") }
            .first { !it.exists() }
        file.writeBytes(pdf)
        MediaScannerConnection.scanFile(context, arrayOf(file.path), arrayOf("application/pdf"), null)
        return FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    }
}
