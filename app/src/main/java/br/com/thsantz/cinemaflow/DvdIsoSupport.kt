package br.com.thsantz.cinemaflow

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import io.github.yuroyami.archivekodec.archive.RandomAccessSource
import io.github.yuroyami.archivekodec.archive.iso.IsoReader
import io.github.yuroyami.archivekodec.codec.ByteSink
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.util.Locale

/**
 * Opens DVD-Video ISO images without mounting/root. It reads the UDF/ISO9660
 * filesystem, selects the largest title set and streams its numbered VOB parts
 * into a temporary MPEG program stream. DVD menus/VM navigation are not emulated.
 */
internal object DvdIsoSupport {
    suspend fun prepareMainTitle(context: Context, uri: Uri): Uri = withContext(Dispatchers.IO) {
        val descriptor = context.contentResolver.openFileDescriptor(uri, "r")
            ?: error("Não foi possível abrir a imagem ISO.")
        val input = FileInputStream(descriptor.fileDescriptor)
        val channel = input.channel
        val source = object : RandomAccessSource {
            override val size: Long get() = channel.size()
            @Synchronized
            override fun read(offset: Long, into: ByteArray, intoOffset: Int, length: Int): Int {
                if (offset < 0L) throw IllegalArgumentException("Offset inválido")
                if (length == 0) return 0
                return channel.read(ByteBuffer.wrap(into, intoOffset, length), offset)
            }
            override fun close() {
                runCatching { input.close() }
                runCatching { descriptor.close() }
            }
        }
        val reader = try { IsoReader(source) } catch (t: Throwable) {
            source.close()
            throw t
        }
        val output = File(context.cacheDir, "cinemaflow_dvd_${System.currentTimeMillis()}.mpg")
        try {
            val entries = reader.entries().filter { !it.isDirectory }
            val parts = entries.mapNotNull { entry ->
                val match = Regex("(?:^|/)VIDEO_TS/VTS_(\\d{2})_(\\d)\\.VOB$", RegexOption.IGNORE_CASE)
                    .find(entry.name.replace('\\\\', '/'))
                val title = match?.groupValues?.get(1)?.toIntOrNull()
                val part = match?.groupValues?.get(2)?.toIntOrNull()
                if (title != null && part != null && part in 1..9) Triple(title, part, entry) else null
            }
            val selected = parts.groupBy { it.first }.values
                .map { group -> group.sortedBy { it.second } }
                .maxByOrNull { group -> group.sumOf { it.third.size } }
                ?: error("A ISO não contém arquivos VOB de título em VIDEO_TS.")
            require(selected.first().second == 1) { "A sequência principal do DVD está incompleta." }
            FileOutputStream(output).use { stream ->
                selected.forEach { (_, part, entry) ->
                    require(part == selected.indexOfFirst { it.second == part } + 1) {
                        "A sequência VOB do DVD está incompleta."
                    }
                    reader.read(entry, ByteSink { bytes, offset, length ->
                        stream.write(bytes, offset, length)
                    })
                }
                stream.fd.sync()
            }
            require(output.length() > 1024L * 1024L) { "O título principal do DVD está vazio ou incompleto." }
            DiagnosticsLogger.record("DVD_ISO", "Main title extracted; parts=${selected.size}; bytes=${output.length()}; DVD menus/navigation are not supported")
            Uri.fromFile(output)
        } catch (t: Throwable) {
            output.delete()
            DiagnosticsLogger.record("DVD_ISO_ERROR", t.message ?: t.javaClass.simpleName)
            throw t
        } finally {
            runCatching { reader.close() }
        }
    }

    fun displayName(context: Context, uri: Uri): String? =
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }

    fun isIso(context: Context, uri: Uri): Boolean {
        val name = displayName(context, uri)?.lowercase(Locale.ROOT).orEmpty()
        val mime = context.contentResolver.getType(uri)?.lowercase(Locale.ROOT).orEmpty()
        return name.endsWith(".iso") || mime == "application/x-iso9660-image"
    }
}
