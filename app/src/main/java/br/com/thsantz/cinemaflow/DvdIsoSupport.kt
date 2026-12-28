package br.com.thsantz.cinemaflow

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.util.Locale

/** Detects DVD-Video ISO documents; playback is delegated to LibVLC's DVD navigator. */
internal object DvdIsoSupport {
    fun displayName(context: Context, uri: Uri): String? =
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }

    fun isIso(context: Context, uri: Uri): Boolean {
        val name = displayName(context, uri)?.lowercase(Locale.ROOT).orEmpty()
        val mime = context.contentResolver.getType(uri)?.lowercase(Locale.ROOT).orEmpty()
        return name.endsWith(".iso") || mime == "application/x-iso9660-image" || mime == "application/x-cd-image"
    }

    fun isMpegProgramStream(context: Context, uri: Uri, displayName: String, mime: String): Boolean {
        val name = displayName.lowercase(Locale.ROOT)
        if (name.endsWith(".vob") || name.endsWith(".mpg") || name.endsWith(".mpeg")) return true
        if (mime == "video/mp2p" || mime == "video/mpeg" || mime == "application/vnd.dvd") return true
        return runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val head = ByteArray(4)
                var read = 0
                while (read < head.size) {
                    val n = input.read(head, read, head.size - read)
                    if (n < 0) break
                    read += n
                }
                read == 4 && head[0] == 0.toByte() && head[1] == 0.toByte() &&
                    head[2] == 1.toByte() && (head[3] == 0xBA.toByte() || head[3] == 0xBB.toByte())
            } ?: false
        }.getOrDefault(false)
    }
}
