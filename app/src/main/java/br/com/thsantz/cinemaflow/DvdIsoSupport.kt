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

/** Reads DVD-Video ISOs from SAF providers and streams the largest VOB title set. */
internal object DvdIsoSupport {
    suspend fun prepareMainTitle(context: Context, uri: Uri): Uri = withContext(Dispatchers.IO) {
        val stamp = System.currentTimeMillis()
        val stagedIso = File(context.cacheDir, "cinemaflow_iso_src_$stamp.iso")
        val output = File(context.cacheDir, "cinemaflow_dvd_$stamp.mpg")
        try {
            val input = context.contentResolver.openInputStream(uri)
                ?: error("O Android não conseguiu abrir a imagem ISO.")
            var copied = 0L
            input.use { source ->
                FileOutputStream(stagedIso).use { sink ->
                    val buffer = ByteArray(256 * 1024)
                    while (true) {
                        val count = source.read(buffer)
                        if (count < 0) break
                        if (count == 0) continue
                        sink.write(buffer, 0, count)
                        copied += count
                    }
                    sink.fd.sync()
                }
            }
            require(copied >= 34L * 1024L) { "A imagem ISO está vazia ou incompleta." }
            DiagnosticsLogger.record("DVD_ISO_COPY", "stagedBytes=$copied; seekableCache=true")

            val fileInput = FileInputStream(stagedIso)
            val channel = fileInput.channel
            val source = object : RandomAccessSource {
                override val size: Long get() = channel.size()
                override fun read(offset: Long, into: ByteArray, intoOffset: Int, length: Int): Int {
                    if (offset < 0L) throw IllegalArgumentException("Offset inválido")
                    if (length == 0) return 0
                    return channel.read(ByteBuffer.wrap(into, intoOffset, length), offset)
                }
                override fun close() { runCatching { fileInput.close() } }
            }
            val reader = try { IsoReader(source) } catch (t: Throwable) {
                source.close()
                throw t
            }
            try {
                val entries = reader.entries().filter { !it.isDirectory }
                val parts = entries.mapNotNull { entry ->
                    val match = Regex("(?:^|/)VIDEO_TS/VTS_(\\d{2})_(\\d)\\.VOB(?:;\\d+)?$", RegexOption.IGNORE_CASE)
                        .find(entry.name.replace('\\', '/'))
                    val title = match?.groupValues?.get(1)?.toIntOrNull()
                    val part = match?.groupValues?.get(2)?.toIntOrNull()
                    if (title != null && title > 0 && part != null && part in 1..9) Triple(title, part, entry) else null
                }
                val selected = parts.groupBy { it.first }.values
                    .map { group -> group.sortedBy { it.second } }
                    .maxByOrNull { group -> group.sumOf { it.third.size } }
                    ?: error("Não encontrei VTS_nn_1.VOB em VIDEO_TS. Esta ISO pode não ser DVD-Video.")
                val partNumbers = selected.map { it.second }
                require(partNumbers.firstOrNull() == 1 && partNumbers == (1..partNumbers.size).toList()) {
                    "A sequência VOB do título está incompleta: $partNumbers"
                }
                FileOutputStream(output).use { sink ->
                    selected.forEach { (_, _, entry) ->
                        reader.read(entry, ByteSink { bytes, offset, length ->
                            sink.write(bytes, offset, length)
                        })
                    }
                    sink.fd.sync()
                }
                require(output.length() > 1024L * 1024L) { "O título principal extraído está vazio ou incompleto." }
                DiagnosticsLogger.record(
                    "DVD_ISO",
                    "ok=true; isoBytes=$copied; parts=${selected.size}; outputBytes=${output.length()}; titleFiles=${selected.joinToString(",") { it.third.name }}"
                )
                Uri.fromFile(output)
            } finally {
                runCatching { reader.close() }
            }
        } catch (t: Throwable) {
            output.delete()
            DiagnosticsLogger.record("DVD_ISO_ERROR", "${t.javaClass.simpleName}: ${t.message ?: "sem detalhes"}")
            throw t
        } finally {
            stagedIso.delete()
        }
    }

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
