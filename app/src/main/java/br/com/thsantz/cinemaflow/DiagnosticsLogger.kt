package br.com.thsantz.cinemaflow

import android.content.Context
import android.os.Build
import android.util.Log
import io.github.ivorisnoob.smoothmotion.core.SmoothMotionLog
import io.github.ivorisnoob.smoothmotion.core.SmoothMotionLogger
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Persistent, privacy-conscious diagnostics.
 * Writes each event immediately so useful history survives process death.
 */
object DiagnosticsLogger {
    private const val FILE_NAME = "cinemaflow-diagnostics.log"
    private const val MAX_BYTES = 1024 * 1024
    private const val KEEP_BYTES = 768 * 1024
    private val lock = Any()
    @Volatile private var initialized = false
    private lateinit var logFile: File

    fun initialize(context: Context) {
        synchronized(lock) {
            if (initialized) return
            logFile = File(context.applicationContext.filesDir, FILE_NAME)
            appendLocked("SYSTEM", "Diagnostics initialized")
            appendLocked("DEVICE", "manufacturer=${Build.MANUFACTURER}; model=${Build.MODEL}; device=${Build.DEVICE}; sdk=${Build.VERSION.SDK_INT}; release=${Build.VERSION.RELEASE}; app=${appVersion(context)}")
            val previous = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { thread, error ->
                runCatching {
                    val trace = StringWriter().also { writer ->
                        error.printStackTrace(PrintWriter(writer))
                    }.toString()
                    record("FATAL_CRASH", "thread=${thread.name}\n$trace")
                }
                previous?.uncaughtException(thread, error)
            }
            initialized = true
            // Capture the interpolation engine's own GL/decoder/governor logs in the
            // persistent report as well as logcat; this exposes why frames are not synthesized.
            SmoothMotionLog.logger = SmoothMotionLogger { priority, tag, message, error ->
                val logText = if (error == null) message else message + "\\n" + Log.getStackTraceString(error)
                Log.println(priority, tag, logText)
                record("MOTION_ENGINE_LOG", "priority=$priority; tag=$tag; $logText")
            }
            AudioOutputDiagnostics.record(context.applicationContext)
            AudioCodecCompatibility.record()
        }
    }

    fun record(event: String, details: String) {
        synchronized(lock) {
            if (!initialized) return
            appendLocked(event, details)
        }
    }

    fun report(context: Context): String = synchronized(lock) {
        if (!initialized) initialize(context)
        val content = if (logFile.exists()) logFile.readText() else ""
        buildString {
            appendLine("CINEMAFLOW AI PLAYER — RELATÓRIO DE DIAGNÓSTICO")
            appendLine("Gerado: ${timestamp()}")
            appendLine("Versão: ${appVersion(context)}")
            appendLine("Dispositivo: ${Build.MANUFACTURER} ${Build.MODEL}")
            appendLine("Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            appendLine("O relatório pode conter caminhos locais de arquivos e detalhes técnicos. Revise antes de compartilhar.")
            appendLine("=".repeat(64))
            append(content)
            if (content.isBlank()) appendLine("Nenhum evento registrado.")
        }
    }

    fun clear() {
        synchronized(lock) {
            if (initialized) {
                logFile.writeText("")
                appendLocked("SYSTEM", "User cleared diagnostic history")
            }
        }
    }

    private fun appendLocked(event: String, details: String) {
        if (!::logFile.isInitialized) return
        runCatching {
            if (logFile.exists() && logFile.length() > MAX_BYTES) {
                val old = logFile.readText()
                val tail = old.takeLast(KEEP_BYTES)
                logFile.writeText("[LOG ROTATED — older events removed]\n$tail")
            }
            logFile.appendText("[${timestamp()}] [$event] ${details.replace("\u0000", "")}\n")
        }
    }

    private fun appVersion(context: Context): String =
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "desconhecida"

    private fun timestamp(): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS Z", Locale.US).format(Date())
}
