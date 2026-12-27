package br.com.thsantz.cinemaflow

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

@UnstableApi
object HdrSdrExport {
    fun start(context: Context, input: Uri, output: Uri, onStatus: (String) -> Unit,
        onFinished: (Boolean, String) -> Unit): Transformer {
        val app = context.applicationContext
        val outputFile = File(app.cacheDir, "cinemaflow_sdr_" + System.currentTimeMillis() + ".mp4")
        val main = Handler(Looper.getMainLooper())
        val completed = AtomicBoolean(false)
        fun finish(success: Boolean, message: String) {
            if (!completed.compareAndSet(false, true)) return
            main.post {
                if (success) {
                    Thread {
                        val copied = runCatching {
                            val sink = app.contentResolver.openOutputStream(output, "w")
                                ?: error("Não foi possível abrir o destino escolhido.")
                            sink.use { stream -> outputFile.inputStream().use { source -> source.copyTo(stream) } }
                        }
                        outputFile.delete()
                        main.post {
                            onFinished(copied.isSuccess, if (copied.isSuccess) message else
                                "Falha ao salvar: " + copied.exceptionOrNull()?.message)
                        }
                    }.start()
                } else {
                    outputFile.delete()
                    onFinished(false, message)
                }
            }
        }
        val edited = EditedMediaItem.Builder(MediaItem.fromUri(input)).build()
        val sequence = EditedMediaItemSequence.withAudioAndVideoFrom(listOf(edited))
        val composition = Composition.Builder(sequence)
            .setHdrMode(Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL)
            .build()
        val transformer = Transformer.Builder(app)
            .setVideoMimeType(MimeTypes.VIDEO_H264)
            .setAudioMimeType(MimeTypes.AUDIO_AAC)
            .addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                    finish(true, "MP4 SDR criado. Tamanho: " + exportResult.fileSizeBytes + " bytes.")
                }
                override fun onError(composition: Composition, exportResult: ExportResult,
                    exportException: ExportException) {
                    DiagnosticsLogger.record("HDR_SDR_EXPORT_ERROR",
                        "code=" + exportException.errorCodeName + "; message=" + exportException.message)
                    finish(false, "Falha HDR→SDR: " + exportException.errorCodeName + " — " + exportException.message)
                }
            }).build()
        onStatus("Preparando tone mapping OpenGL HDR/Dolby Vision → SDR…")
        DiagnosticsLogger.record("HDR_SDR_EXPORT_START", "input=" + input + "; output=" + output +
            "; mode=OPENGL_TONE_MAP; audio=AAC")
        return try {
            transformer.start(composition, outputFile.absolutePath)
            transformer
        } catch (error: Throwable) {
            outputFile.delete()
            DiagnosticsLogger.record("HDR_SDR_EXPORT_START_ERROR", error.stackTraceToString())
            onFinished(false, "Não foi possível iniciar: " + error.message)
            transformer
        }
    }
}
