package br.com.thsantz.cinemaflow

import android.content.Context
import android.os.Build
import android.util.Log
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
    private lateinit var appContext: Context

    fun initialize(context: Context) {
        synchronized(lock) {
            if (initialized) return
            appContext = context.applicationContext
            logFile = File(appContext.filesDir, FILE_NAME)
            appendLocked("SYSTEM", "Diagnostics initialized")
            appendLocked("DEVICE", "manufacturer=${Build.MANUFACTURER}; model=${Build.MODEL}; device=${Build.DEVICE}; sdk=${Build.VERSION.SDK_INT}; release=${Build.VERSION.RELEASE}; app=${appVersion(context)}")
            val previous = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { thread, error ->
                runCatching {
                    val causeChain = generateSequence(error as Throwable?) { it.cause }
                        .take(10)
                        .joinToString(" <- ") { cause ->
                            "${cause.javaClass.name}: ${cause.message ?: "(sem mensagem)"}"
                        }
                    val stackWriter = StringWriter()
                    error.printStackTrace(PrintWriter(stackWriter))
                    val runtime = Runtime.getRuntime()
                    val memory = runCatching {
                        val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
                        android.app.ActivityManager.MemoryInfo().also(manager::getMemoryInfo)
                    }.getOrNull()
                    record(
                        "FATAL_CRASH",
                        "thread=${thread.name}; threadState=${thread.state}; cause=$causeChain; " +
                            "runtimeUsedBytes=${runtime.totalMemory() - runtime.freeMemory()}; runtimeTotalBytes=${runtime.totalMemory()}; runtimeMaxBytes=${runtime.maxMemory()}; " +
                            "systemAvailMemBytes=${memory?.availMem ?: -1L}; lowMemory=${memory?.lowMemory ?: false}; " +
                            "fullStack=${stackWriter.toString().takeLast(22000)}"
                    )
                }
                previous?.uncaughtException(thread, error)
            }
            initialized = true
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


    fun recordMpvNative(prefix: String, level: Int, message: String) {
        synchronized(lock) {
            if (!initialized) return
            runCatching {
                val file = File(appContext.cacheDir, "cinemaflow-mpv.log")
                if (file.exists() && file.length() > 512 * 1024) {
                    file.writeText(file.readText().takeLast(384 * 1024))
                }
                val safe = message.replace("\u0000", "").replace(Regex("\\s+"), " ").trim()
                file.appendText("[${timestamp()}] [level=$level] [$prefix] ${safe.take(1600)}\n")
            }
            appendLocked("MPV_NATIVE_LOG", "prefix=$prefix; level=$level; message=${message.take(600)}")
        }
    }

    fun report(context: Context): String = synchronized(lock) {
        if (!initialized) initialize(context)
        val content = if (logFile.exists()) logFile.readLines() else emptyList()
        val relevant = content.asSequence()
            .filter { it.startsWith("[") }
            .filterNot { line ->
                line.contains("[PLAYBACK_HEARTBEAT]") ||
                    line.contains("[MOTION_GPU_COUNTERS]") ||
                    line.contains("[MOTION_ENGINE_LOG]") ||
                    line.contains("[MOTION_STATUS]")
            }
            .toList()
            .takeLast(100)
            .map { line ->
                val compact = line.replace(Regex("\\s+"), " ")
                val diagnosticDetail = listOf(
                    "[FATAL_CRASH]", "[PLAYER_ERROR]", "[LIBVLC_OPEN_ERROR]",
                    "[LIBVLC_ERROR]", "[MPV_DVD_ERROR]", "[MPV_DVD_INIT_ERROR]",
                    "[DVD_ISO_ALL_ENGINES_FAILED]", "[DVD_MENU]", "[DVD_TITLE]",
                    "[LIBVLC_NATIVE_LOG]", "[LIBVLC_EVENT]", "[LIBVLC_DVD_NAV]", "[MPV_NATIVE_LOG]"
                ).any(line::contains)
                compact.take(
                    when {
                        line.contains("[FATAL_CRASH]") -> 16_000
                        diagnosticDetail -> 3_200
                        else -> 300
                    }
                )
            }

        val mpvNativeLog = runCatching {
            File(context.cacheDir, "cinemaflow-mpv.log")
                .takeIf { it.isFile }
                ?.readText()
                ?.takeLast(24_000)
                .orEmpty()
        }.getOrElse { "Falha ao ler log nativo MPV: ${it.javaClass.simpleName}: ${it.message}" }
        val mpvStartupTrace = runCatching {
            File(context.cacheDir, "cinemaflow-mpv-startup.log")
                .takeIf { it.isFile }
                ?.readText()
                ?.takeLast(12_000)
                .orEmpty()
        }.getOrElse { "Falha ao ler rastreamento nativo MPV: ${it.javaClass.simpleName}: ${it.message}" }
        val nativeLog = runCatching {
            File(context.cacheDir, "cinemaflow-libvlc.log")
                .takeIf { it.isFile }
                ?.readText()
                ?.takeLast(12_000)
                .orEmpty()
        }.getOrElse { "Falha ao ler log nativo: ${it.javaClass.simpleName}: ${it.message}" }
        buildString {
            appendLine("CINEMAFLOW • DIAGNÓSTICO PROFUNDO")
            appendLine("${appVersion(context)} | ${Build.MANUFACTURER} ${Build.MODEL} | Android ${Build.VERSION.RELEASE} / API ${Build.VERSION.SDK_INT}")
            appendLine("Eventos recentes: ${relevant.size} (máx. 100; linhas compactadas)")
            appendLine("--- EVENTOS DO APLICATIVO ---")
            relevant.forEach(::appendLine)
            if (relevant.isEmpty()) appendLine("Sem eventos.")
            appendLine("--- LOG NATIVO MPV (últimos 24 KB) ---")
            appendLine(if (mpvNativeLog.isBlank()) "Sem log nativo MPV disponível." else mpvNativeLog)
            appendLine("--- RASTREAMENTO DE INICIALIZAÇÃO MPV (últimos 12 KB) ---")
            appendLine(if (mpvStartupTrace.isBlank()) "Sem rastreamento nativo MPV disponível." else mpvStartupTrace)
            appendLine("--- LOG NATIVO LIBVLC (últimos 12 KB) ---")
            appendLine(if (nativeLog.isBlank()) "Sem log nativo disponível." else nativeLog)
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
            val singleLine = details.replace("\u0000", "").replace(Regex("\\s+"), " ").trim()
            logFile.appendText("[${timestamp()}] [$event] $singleLine\n")
        }
    }

    private fun appVersion(context: Context): String =
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "desconhecida"

    private fun timestamp(): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS Z", Locale.US).format(Date())
}
