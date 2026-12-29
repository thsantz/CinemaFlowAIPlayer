package br.com.thsantz.cinemaflow

import android.app.Activity
import android.net.Uri
import android.os.Handler
import android.os.SystemClock
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.view.SurfaceHolder
import android.view.MotionEvent
import android.view.SurfaceView
import android.widget.Toast
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import dev.jdtech.mpv.MPVLib
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.Locale
import java.io.File

/** DVD-focused libmpv backend. The pinned AAR includes libdvdnav and libdvdread. */
@Composable
internal fun MpvDvdCinemaPlayer(
    uri: Uri,
    isoMode: Boolean,
    onBack: () -> Unit,
    onTestLibVlc: () -> Unit = {},
    onError: (String) -> Unit
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val subtitleStyle = rememberSubtitleStyle()
    val main = remember { Handler(Looper.getMainLooper()) }
    val surface = remember { SurfaceView(context) }
    var descriptor by remember(uri) { mutableStateOf<ParcelFileDescriptor?>(null) }
    var stagedIsoPath by remember(uri) { mutableStateOf<String?>(null) }
    var engine by remember { mutableStateOf<MPVLib?>(null) }
    var loaded by remember(uri) { mutableStateOf(false) }
    var playing by remember(uri) { mutableStateOf(false) }
    var position by remember(uri) { mutableFloatStateOf(0f) }
    var duration by remember(uri) { mutableFloatStateOf(0f) }
    var status by remember(uri) { mutableStateOf("Preparando mpv DVD…") }
    var controls by remember { mutableStateOf(false) }
    var scrubbing by remember(uri) { mutableStateOf(false) }
    var audioMenu by remember { mutableStateOf(false) }
    var subtitleMenu by remember { mutableStateOf(false) }
    var aspectMenu by remember { mutableStateOf(false) }
    var aspectLabel by remember(uri) { mutableStateOf("TELA: ORIGINAL") }
    var dvdMenuActive by remember(uri) { mutableStateOf(false) }
    var showVideoInfo by remember(uri) { mutableStateOf(false) }
    var showDvdFiltersMenu by remember { mutableStateOf(false) }
    var upscaleAlgorithmMenu by remember { mutableStateOf(false) }
    var dvdUpscaleEnabled by remember(uri) { mutableStateOf(false) }
    var dvdUpscaleMode by remember(uri) { mutableStateOf("ewa_lanczossharp") }
    var dvdDeinterlaceEnabled by remember(uri) { mutableStateOf(false) }
    var dvdBwdifEnabled by remember(uri) { mutableStateOf(false) }
    var dvdDenoiseEnabled by remember(uri) { mutableStateOf(false) }
    var dvdDeblockEnabled by remember(uri) { mutableStateOf(false) }
    var dvdDebandEnabled by remember(uri) { mutableStateOf(false) }
    var dvdSharpenEnabled by remember(uri) { mutableStateOf(false) }
    var videoInfoText by remember(uri) { mutableStateOf("Aguardando informações do vídeo…") }
    var lastFpsDiagnosticAt by remember(uri) { mutableLongStateOf(0L) }
    var audioTracks by remember(uri) { mutableStateOf<List<MpvTrackInfo>>(emptyList()) }
    var subtitleTracks by remember(uri) { mutableStateOf<List<MpvTrackInfo>>(emptyList()) }

    fun refreshTrackLists(mpv: MPVLib) {
        val audio = mutableListOf<MpvTrackInfo>()
        val subtitles = mutableListOf<MpvTrackInfo>()
        val count = (mpv.getPropertyInt("track-list/count") ?: 0).coerceIn(0, 128)
        for (index in 0 until count) {
            val type = mpv.getPropertyString("track-list/$index/type") ?: continue
            if (type != "audio" && type != "sub") continue
            val id = mpv.getPropertyInt("track-list/$index/id") ?: continue
            val language = mpv.getPropertyString("track-list/$index/lang")
            val title = mpv.getPropertyString("track-list/$index/title")
            val codec = mpv.getPropertyString("track-list/$index/codec")
            val channelLayout = mpv.getPropertyString("track-list/$index/audio-channels")
            val channelCount = mpv.getPropertyInt("track-list/$index/demux-channel-count")
            val channels = channelLayout ?: channelCount?.let { "$it canais" }
            val selected = mpv.getPropertyBoolean("track-list/$index/selected") == true
            val label = buildString {
                append("Faixa $id")
                if (!language.isNullOrBlank()) append(" • ${language.uppercase(Locale.ROOT)}")
                if (!title.isNullOrBlank()) append(" • $title")
                if (!codec.isNullOrBlank()) append(" • ${codec.uppercase(Locale.ROOT)}")
                if (!channels.isNullOrBlank()) append(" • $channels")
            }
            val item = MpvTrackInfo(id, label, selected)
            if (type == "audio") audio += item else subtitles += item
        }
        audioTracks = audio
        subtitleTracks = subtitles
        DiagnosticsLogger.record("MPV_DVD_TRACKS", "audio=${audio.size}; subtitles=${subtitles.size}")
    }

    fun refreshVideoInfo(mpv: MPVLib) {
        fun prop(name: String) = mpv.getPropertyString(name)?.takeIf { it.isNotBlank() }
        val width = mpv.getPropertyInt("video-params/w") ?: 0
        val height = mpv.getPropertyInt("video-params/h") ?: 0
        val vfFps = mpv.getPropertyDouble("estimated-vf-fps")
        val containerFps = mpv.getPropertyDouble("container-fps")
        val fps = (vfFps ?: containerFps)?.let { String.format(Locale.ROOT, "%.3f", it) } ?: "não identificado"
        val codec = prop("video-codec") ?: "não identificado"
        val transfer = prop("video-params/transfer") ?: "não identificada"
        val primaries = prop("video-params/primaries") ?: "não identificado"
        val audioCodec = prop("audio-codec") ?: "não identificado"
        val channels = mpv.getPropertyInt("audio-params/channel-count")?.toString() ?: "?"
        val sampleRate = mpv.getPropertyInt("audio-params/samplerate")?.toString() ?: "?"
        val hdr = when {
            transfer.contains("pq", true) || transfer.contains("2084", true) -> "HDR10/PQ"
            transfer.contains("hlg", true) -> "HLG"
            else -> "SDR ou HDR não sinalizado"
        }
        videoInfoText = buildString {
            appendLine("VÍDEO")
            appendLine("Resolução: ${if (width > 0 && height > 0) "$width × $height" else "não identificada"}")
            appendLine("Codec: $codec • FPS: $fps")
            appendLine("HDR: $hdr • Transferência: $transfer")
            appendLine("Primárias: $primaries")
            appendLine()
            appendLine("ÁUDIO ATIVO")
            appendLine("Codec: $audioCodec")
            appendLine("Canais: $channels • Amostragem: $sampleRate Hz")
            appendLine()
            appendLine("PROCESSAMENTO DVD")
            appendLine("Upscale: ${if (dvdUpscaleEnabled) "${dvdUpscaleMode.uppercase(Locale.ROOT)} no renderizador GPU • até 1080p" else "Desativado • perfil ${dvdUpscaleMode.uppercase(Locale.ROOT)} selecionado"}")
            appendLine("Redução de ruído: ${if (dvdDenoiseEnabled) "HQDN3D • leve" else "Desativada"}")
            appendLine("Deband GPU: ${if (dvdDebandEnabled) "Ativado • 1 passagem • intensidade suave" else "Desativado"}")
            appendLine("Nitidez GPU: ${if (dvdSharpenEnabled) "Ativada • 0,15" else "Desativada"}")
            appendLine("Redução de blocos MPEG: indisponível nesta build (filtro FFmpeg ausente)")
            if (dvdUpscaleEnabled && width > 0 && height > 0) {
                val factor = minOf(1920f / width, 1080f / height)
                val outW = (width * factor).toInt()
                val outH = (height * factor).toInt()
                appendLine("Escala estimada: ${"%.2f".format(Locale.ROOT, factor)}× • ${outW} × ${outH}")
            }
            appendLine()
            appendLine("FAIXAS")
            appendLine("Áudio: ${audioTracks.size} • Legendas: ${subtitleTracks.size}")
        }
    }

    LaunchedEffect(subtitleStyle.value, engine) {
        engine?.let { mpv ->
            val style = subtitleStyle.value
            runCatching {
                mpv.setPropertyString("sub-font", style.fontFamily)
                mpv.setPropertyString("sub-font-size", style.fontSize.toInt().toString())
                mpv.setPropertyString("sub-scale", (style.fontSize / 26f).toString())
                mpv.setPropertyString("sub-color", style.hexColor())
                mpv.setPropertyString("sub-border-color", "#000000")
                mpv.setPropertyString("sub-border-size", "3")
                mpv.setPropertyString("sub-bold", if (style.bold) "yes" else "no")
                mpv.setPropertyString("sub-align-y", "bottom")
                mpv.setPropertyString("sub-pos", "100")
            }.onFailure {
                DiagnosticsLogger.record("MPV_SUBTITLE_STYLE_ERROR", it.message ?: it.javaClass.simpleName)
            }
            DiagnosticsLogger.record("MPV_SUBTITLE_STYLE", "font=${style.fontFamily}; size=${style.fontSize}; color=${style.hexColor()}; bold=${style.bold}")
        }
    }

    LaunchedEffect(controls, loaded) {
        if (controls && loaded) {
            delay(10_000)
            controls = false
            audioMenu = false
            subtitleMenu = false
            aspectMenu = false
        }
    }

    LaunchedEffect(uri, isoMode) {
        var opened: ParcelFileDescriptor? = null
        try {
            opened = withContext(Dispatchers.IO) { context.contentResolver.openFileDescriptor(uri, "r") }
            if (opened != null && isoMode) {
                val staged = withContext(Dispatchers.IO) {
                    val sourceSize = opened!!.statSize
                    check(sourceSize > 0L) { "Tamanho da ISO inválido." }
                    check(context.cacheDir.usableSpace >= sourceSize + 128L * 1024L * 1024L) { "Não há espaço para preparar a ISO no cache." }
                    val dir = File(context.cacheDir, "dvd-iso").apply { mkdirs() }
                    val name = "dvd-image-" + Integer.toHexString(uri.toString().hashCode()) + ".iso"
                    val target = File(dir, name)
                    if (!target.isFile || target.length() != sourceSize) {
                        target.delete()
                        val partial = File(dir, name + ".part")
                        partial.delete()
                        val duplicate = ParcelFileDescriptor.dup(opened!!.fileDescriptor)
                        android.system.Os.lseek(duplicate.fileDescriptor, 0L, android.system.OsConstants.SEEK_SET)
                        try {
                            ParcelFileDescriptor.AutoCloseInputStream(duplicate).use { input ->
                                partial.outputStream().buffered(1024 * 1024).use { output ->
                                    val buffer = ByteArray(1024 * 1024)
                                    var copied = 0L
                                    var reported = 0L
                                    while (true) {
                                        val count = input.read(buffer)
                                        if (count < 0) break
                                        output.write(buffer, 0, count)
                                        copied += count
                                        if (copied - reported >= 256L * 1024L * 1024L) {
                                            reported = copied
                                            DiagnosticsLogger.record("MPV_DVD_ISO_STAGE_PROGRESS", "copiedBytes=" + copied + "; totalBytes=" + sourceSize)
                                        }
                                    }
                                    output.flush()
                                    check(copied == sourceSize) { "Cópia ISO incompleta: " + copied + "/" + sourceSize }
                                }
                            }
                        } catch (t: Throwable) { partial.delete(); throw t }
                        check(partial.renameTo(target)) { "Falha ao finalizar cópia ISO." }
                    }
                    check(target.canRead() && target.length() == sourceSize) { "ISO temporária ilegível ou incompleta." }
                    DiagnosticsLogger.record("MPV_DVD_ISO_STAGED", "path=" + target.absolutePath + "; bytes=" + target.length() + "; extraction=false")
                    target
                }
                stagedIsoPath = staged.absolutePath
            }
            descriptor = opened
            DiagnosticsLogger.record("MPV_DVD_FD", "opened=" + (opened != null) + "; iso=" + isoMode + "; dvdDevice=" + (stagedIsoPath ?: "fd"))
        } catch (t: Throwable) {
            runCatching { opened?.close() }
            DiagnosticsLogger.record("MPV_DVD_STAGE_ERROR", t.stackTraceToString())
            onError("Falha ao preparar a ISO: " + (t.message ?: t.javaClass.simpleName))
        }
    }

    DisposableEffect(uri, descriptor, stagedIsoPath, surface, activity) {
        val fd = descriptor
        val host = activity
        if (fd == null || host == null || (isoMode && stagedIsoPath == null)) {
            onDispose { }
        } else {
            val path = if (isoMode) stagedIsoPath!! else "/proc/self/fd/" + fd.fd
            // mpv has a native fd:// protocol; use the already-open SAF descriptor for VOB
            // so the demuxer gets a seekable stream without reopening a procfs symlink.
            val directFdInput = "fd://" + fd.fd
            var fileLoaded = false
            val logObserver = object : MPVLib.LogObserver {
                override fun logMessage(prefix: String, level: Int, text: String) {
                    // Persist the native message independently of the 100-event UI history.
                    // This captures AVFilterGraph/FFmpeg errors even during noisy FPS updates.
                    if (level <= MPVLib.MpvLogLevel.MPV_LOG_LEVEL_WARN) {
                        DiagnosticsLogger.recordMpvNative(prefix, level, text)
                    }
                    if (level <= MPVLib.MpvLogLevel.MPV_LOG_LEVEL_ERROR) {
                        main.post {
                            status = "Erro MPV: ${text.take(100)}"
                            Toast.makeText(context, "MPV: ${text.take(140)}", Toast.LENGTH_LONG).show()
                        }
                    }
                }
            }
            val observer = object : MPVLib.EventObserver {
                override fun eventProperty(property: String) {
                    if (property == "disc-menu-active") {
                        main.post {
                            val active = engine?.getPropertyBoolean("disc-menu-active") == true
                            dvdMenuActive = active
                            status = if (active) "Menu do DVD ativo • toque no item para selecionar" else if (loaded) "DVD • reprodução" else status
                            DiagnosticsLogger.record("DVD_MENU_STATE", "active=$active")
                        }
                    }
                    if (property == "track-list") {
                        main.post { engine?.let { mpv ->
                            refreshTrackLists(mpv)
                            refreshVideoInfo(mpv)
                        } }
                    }
                }
                override fun eventProperty(property: String, value: Long) {}
                override fun eventProperty(property: String, value: String) {}
                override fun eventProperty(property: String, value: Double) {
                    main.post {
                        when (property) {
                            "time-pos" -> if (!scrubbing) position = value.toFloat().coerceAtLeast(0f)
                            "duration" -> duration = value.toFloat().coerceAtLeast(0f)
                            "estimated-vf-fps" -> {
                                // Throttle frequent MPV updates so FPS samples cannot evict
                                // DVD navigation and error events from the diagnostic history.
                                val now = SystemClock.elapsedRealtime()
                                if (now - lastFpsDiagnosticAt >= 2_000L) {
                                    lastFpsDiagnosticAt = now
                                    DiagnosticsLogger.record("DVD_OUTPUT_FPS", "estimatedVfFps=${String.format(Locale.ROOT, "%.3f", value)};sampleIntervalMs=2000")
                                    engine?.let { refreshVideoInfo(it) }
                                }
                            }
                        }
                    }
                }
                override fun eventProperty(property: String, value: Boolean) {
                    main.post {
                        when (property) {
                            "pause" -> playing = !value
                            "disc-menu-active" -> {
                                dvdMenuActive = value
                                status = if (value) "Menu do DVD ativo • toque no item para selecionar"
                                    else if (loaded) "DVD • reprodução" else status
                                DiagnosticsLogger.record("DVD_MENU_STATE", "active=$value")
                            }
                        }
                    }
                }
                override fun event(eventId: Int) {
                    main.post {
                        when (eventId) {
                            MPVLib.MpvEvent.MPV_EVENT_FILE_LOADED -> {
                                fileLoaded = true
                                loaded = true
                                playing = true
                                status = if (isoMode) "mpv • DVD ISO ativo" else "mpv • VOB ativo"
                                engine?.let { mpv ->
                                    refreshTrackLists(mpv)
                                    refreshVideoInfo(mpv)
                                    // All optional picture filters start disabled; the user enables them from the control bar.
                                    dvdDeinterlaceEnabled = false
                                    dvdBwdifEnabled = false
                                    dvdDenoiseEnabled = false
                                    dvdDeblockEnabled = false
                                    dvdDebandEnabled = false
                                    dvdSharpenEnabled = false
                                    dvdUpscaleEnabled = false
                                    dvdMenuActive = false
                                    applyDvdVideoFilters(mpv, false, false, false, false, false, dvdUpscaleMode)
                                    applyDvdNativePictureOptions(mpv, deband = false, sharpen = false)
                                    refreshVideoInfo(mpv)
                                    DiagnosticsLogger.record("DVD_FILTER_DEFAULTS", "yadif=false; bwdif=false; hqdn3d=false; deblock=false; deband=false; sharpen=false; upscale=false")
                                }
                                DiagnosticsLogger.record("MPV_DVD_LOADED", "iso=" + isoMode + "; directFd=true")
                            }
                            MPVLib.MpvEvent.MPV_EVENT_END_FILE -> {
                                if (!fileLoaded) {
                                    DiagnosticsLogger.record("MPV_DVD_ERROR", "END_FILE before FILE_LOADED; iso=" + isoMode + "; input=" + if (isoMode) "dvd://" else directFdInput)
                                    onError("O mpv não conseguiu abrir este DVD/VOB.")
                                } else {
                                    playing = false
                                    status = "Reprodução concluída"
                                    DiagnosticsLogger.record("MPV_DVD_END_FILE", "afterLoaded=true; iso=" + isoMode)
                                }
                            }
                        }
                    }
                }
            }

            val callback = object : SurfaceHolder.Callback {
                override fun surfaceCreated(holder: SurfaceHolder) {
                    if (engine != null) return
                    try {
                        val mpv = MPVLib.create(host) ?: error("MPVLib.create retornou null")
                        mpv.setOptionString("vo", "gpu")
                        mpv.setOptionString("disc-menu", "yes")
                        mpv.setOptionString("gpu-context", "android")
                        mpv.setOptionString("opengl-es", "yes")
                        // GPU-native MPV post-processing; keep every optional effect OFF by default.
                        mpv.setOptionString("deband", "no")
                        mpv.setOptionString("deband-iterations", "1")
                        mpv.setOptionString("deband-threshold", "32")
                        mpv.setOptionString("deband-range", "12")
                        mpv.setOptionString("deband-grain", "8")
                        mpv.setOptionString("sharpen", "0")
                        // Diagnose black DVD video: force software MPEG-2 decode and use
                        // mpv's native deinterlace switch instead of the lavfi vf chain.
                        // This avoids a failing MediaCodec-copy/lavfi path on some Android GPUs.
                        // Native deinterlacing keeps the original cadence (NTSC ~29.97 / PAL 25).
                        mpv.setOptionString("hwdec", "no")
                        mpv.setOptionString("deinterlace", "no")
                        mpv.setOptionString("ao", "audiotrack,opensles")
                        mpv.setOptionString("keep-open", "yes")
                        mpv.setOptionString("cache", "yes")
                        mpv.setOptionString("cache-secs", "20")
                        mpv.setOptionString("demuxer-max-bytes", "32MiB")
                        mpv.setOptionString("demuxer-max-back-bytes", "8MiB")
                        mpv.setOptionString("video-sync", "audio")
                        mpv.setOptionString("framedrop", "vo")
                        mpv.addLogObserver(logObserver)
                        val logRequest = mpv.requestLogMessages("warn")
                        DiagnosticsLogger.record("MPV_LOG_CAPTURE", "level=warn; result=$logRequest")
                        if (isoMode) mpv.setOptionString("dvd-device", path)
                        else mpv.setOptionString("demuxer-lavf-format", "mpeg")
                        mpv.init()
                        mpv.addObserver(observer)
                        mpv.observeProperty("time-pos", MPVLib.MpvFormat.MPV_FORMAT_DOUBLE)
                        mpv.observeProperty("duration", MPVLib.MpvFormat.MPV_FORMAT_DOUBLE)
                        mpv.observeProperty("pause", MPVLib.MpvFormat.MPV_FORMAT_FLAG)
                        mpv.observeProperty("track-list", MPVLib.MpvFormat.MPV_FORMAT_NONE)
                        mpv.observeProperty("disc-menu-active", MPVLib.MpvFormat.MPV_FORMAT_FLAG)
                        mpv.observeProperty("estimated-vf-fps", MPVLib.MpvFormat.MPV_FORMAT_DOUBLE)
                        mpv.attachSurface(holder.surface)
                        engine = mpv
                        val input = if (isoMode) "dvd://" else directFdInput
                        mpv.command(arrayOf("loadfile", input))
                        status = if (isoMode) "Abrindo título principal do DVD…" else "Abrindo VOB…"
                        DiagnosticsLogger.record("MPV_DVD_OPEN", "iso=" + isoMode + "; input=" + input + "; dvdDevice=" + (if (isoMode) path else "n/a") + "; directFd=true; hwdec=no; nativeDeinterlace=off; optionalFilters=off")
                    } catch (t: Throwable) {
                        DiagnosticsLogger.record("MPV_DVD_INIT_ERROR", t.stackTraceToString())
                        onError("Falha ao iniciar mpv: " + (t.message ?: t.javaClass.simpleName))
                    }
                }
                override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                    runCatching { engine?.setPropertyString("android-surface-size", width.toString() + "x" + height) }
                }
                override fun surfaceDestroyed(holder: SurfaceHolder) {
                    engine?.let { mpv ->
                        runCatching { mpv.command(arrayOf("stop")) }
                        runCatching { mpv.setPropertyString("vo", "null") }
                        runCatching { mpv.detachSurface() }
                        runCatching { mpv.removeObserver(observer) }
                        runCatching { mpv.removeLogObserver(logObserver) }
                        runCatching { mpv.destroy() }
                    }
                    engine = null
                }
            }
            surface.holder.addCallback(callback)
            // AndroidView can create the Surface before this DisposableEffect is installed
            // (the SAF descriptor is opened asynchronously). A late callback may not receive
            // surfaceCreated(), so start mpv explicitly when the Surface is already valid.
            if (surface.holder.surface.isValid) {
                DiagnosticsLogger.record("MPV_DVD_SURFACE_READY", "surface already valid; starting engine; iso=" + isoMode)
                callback.surfaceCreated(surface.holder)
            } else {
                DiagnosticsLogger.record("MPV_DVD_SURFACE_WAIT", "waiting for surfaceCreated; iso=" + isoMode)
            }
            onDispose {
                surface.holder.removeCallback(callback)
                engine?.let { mpv ->
                    runCatching { mpv.command(arrayOf("stop")) }
                    runCatching { mpv.setPropertyString("vo", "null") }
                    runCatching { mpv.detachSurface() }
                    runCatching { mpv.removeObserver(observer) }
                    runCatching { mpv.removeLogObserver(logObserver) }
                    runCatching { mpv.destroy() }
                }
                engine = null
                runCatching { fd.close() }
                if (descriptor === fd) descriptor = null
                if (isoMode) stagedIsoPath?.let { runCatching { File(it).delete() } }
                DiagnosticsLogger.record("MPV_DVD_RELEASE", "iso=" + isoMode)
            }
        }
    }

    DisposableEffect(activity) {
        val window = activity?.window
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        // SurfaceView is only the video surface. Do not consume every touch here:
        // it sits underneath the Compose controls and previously swallowed their taps.
        AndroidView(factory = {
            surface.apply {
                isClickable = false
                isFocusable = false
            }
        }, modifier = Modifier.fillMaxSize())
        // This Compose hit target is above the video and below the control panels,
        // so taps on buttons remain clickable while taps on the picture can select a DVD item.
        Box(
            Modifier.fillMaxSize().pointerInput(controls, loaded, dvdMenuActive, isoMode) {
                detectTapGestures { offset ->
                    controls = true
                    if (loaded && isoMode && dvdMenuActive) {
                        val x = (offset.x / size.width).coerceIn(0f, 1f)
                        val y = (offset.y / size.height).coerceIn(0f, 1f)
                        val nx = String.format(Locale.US, "%.5f", x)
                        val ny = String.format(Locale.US, "%.5f", y)
                        runCatching { engine?.command(arrayOf("discnav", "mouse-click", nx, ny)) }
                            .onSuccess { DiagnosticsLogger.record("DVD_TOUCH_NAV", "action=mouse-click;x=$nx;y=$ny") }
                            .onFailure { DiagnosticsLogger.record("DVD_TOUCH_NAV_ERROR", it.message ?: "mouse-click failed") }
                    }
                }
            }
        )
        if (!loaded) CircularProgressIndicator(
            Modifier.align(Alignment.Center).size(42.dp),
            color = Color(0xFF63E4F2), strokeWidth = 3.dp
        )
        if (controls) {
            Row(
                Modifier.align(Alignment.TopStart).fillMaxWidth()
                    .background(Color(0xD908101C)).padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text("CINEMAFLOW • DVD", color = Color(0xFF63E4F2), fontSize = 10.sp)
                    Text(status, color = Color.LightGray, fontSize = 10.sp)
                }
                Text(if (isoMode) "DVD" else "VOB", color = Color(0xFF63E4F2), fontSize = 11.sp)
            }
            Column(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                    .background(Color(0xF20A101C))
                    .padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 10.dp)
            ) {
                Column(
                    Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = onBack, modifier = Modifier.size(36.dp)) {
                            Icon(Icons.Default.ArrowBack, "Voltar", tint = Color.White)
                        }
                        IconButton(onClick = { engine?.command(arrayOf("seek", "-10", "relative")) }, enabled = loaded, modifier = Modifier.size(36.dp)) {
                            Icon(Icons.Default.Replay10, "Voltar 10 segundos", tint = Color.White)
                        }
                        IconButton(
                            onClick = { engine?.setPropertyBoolean("pause", playing) },
                            enabled = loaded,
                            modifier = Modifier.size(42.dp).background(Color(0xFF63E4F2), RoundedCornerShape(50))
                        ) {
                            Icon(if (playing) Icons.Default.Pause else Icons.Default.PlayArrow,
                                if (playing) "Pausar" else "Reproduzir", tint = Color(0xFF07121C))
                        }
                        IconButton(onClick = { engine?.command(arrayOf("seek", "10", "relative")) }, enabled = loaded, modifier = Modifier.size(36.dp)) {
                            Icon(Icons.Default.Forward10, "Avançar 10 segundos", tint = Color.White)
                        }
                        if (isoMode) {
                            TextButton(
                                onClick = {
                                    runCatching { engine?.command(arrayOf("discnav", "title-menu")) }
                                        .onSuccess { DiagnosticsLogger.record("DVD_MENU_COMMAND", "action=title-menu;sent=true") }
                                        .onFailure { DiagnosticsLogger.record("DVD_MENU_COMMAND_ERROR", it.message ?: "title-menu failed") }
                                },
                                enabled = loaded,
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)
                            ) {
                                Text("MENU DO DISCO", color = if (dvdMenuActive) Color(0xFF63E4F2) else Color.White,
                                    fontSize = 9.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = { showVideoInfo = !showVideoInfo; if (showVideoInfo) engine?.let(::refreshVideoInfo) },
                            enabled = loaded, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) {
                            Text("INFO", color = if (showVideoInfo) Color(0xFF63E4F2) else Color.White,
                                fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        }
                        IconButton(
                        onClick = {
                        val frameFile = File(context.cacheDir, "cinemaflow-frame-${System.currentTimeMillis()}.png")
                        val requested = runCatching {
                        engine?.command(arrayOf("screenshot-to-file", frameFile.absolutePath, "video"))
                        true
                        }.getOrDefault(false)
                        if (requested) {
                        main.postDelayed({
                        saveFrameFileAsync(context, frameFile) { saved ->
                        Toast.makeText(
                        context,
                        if (saved) "Frame salvo em Imagens/CinemaFlow" else "Falha ao salvar o frame",
                        Toast.LENGTH_SHORT
                        ).show()
                        DiagnosticsLogger.record("FRAME_CAPTURE", "backend=MPV; saved=$saved; iso=$isoMode")
                        frameFile.delete()
                        }
                        }, 700L)
                        } else {
                        Toast.makeText(context, "Não foi possível capturar este frame", Toast.LENGTH_SHORT).show()
                        }
                        },
                        enabled = loaded,
                        modifier = Modifier.size(36.dp)
                        ) {
                        Icon(Icons.Default.PhotoCamera, "Capturar frame", tint = Color(0xFF63E4F2))
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = { showDvdFiltersMenu = true }, enabled = loaded,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)) {
                            Icon(Icons.Default.Menu, contentDescription = null, tint = Color(0xFF63E4F2))
                            Spacer(Modifier.width(6.dp))
                            Text("FILTROS DE IMAGEM", color = Color(0xFF63E4F2), fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
                Slider(
                    value = if (scrubbing) position.coerceAtLeast(0f) else position.coerceAtLeast(0f),
                    onValueChange = { value ->
                        scrubbing = true
                        position = if (duration > 0f) value.coerceIn(0f, duration) else 0f
                    },
                    onValueChangeFinished = {
                        if (duration > 0f) engine?.command(arrayOf("seek", position.toString(), "absolute"))
                        scrubbing = false
                    },
                    valueRange = 0f..(duration.takeIf { it > 0f } ?: 1f),
                    enabled = loaded && duration > 0f,
                    modifier = Modifier.fillMaxWidth().height(28.dp),
                    colors = SliderDefaults.colors(
                        thumbColor = Color.White,
                        activeTrackColor = Color(0xFF63E4F2),
                        inactiveTrackColor = Color(0x665D718C)
                    )
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(formatDvdTime(position), color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.weight(1f))
                    Text(if (loaded) "CINEMAFLOW" else "CARREGANDO…",
                        color = Color(0xFF63E4F2), fontSize = 9.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.weight(1f))
                    Text(formatDvdTime(duration), color = Color(0xFFB7C4D6), fontSize = 12.sp)
                }
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box {
                        TextButton(onClick = {
                            engine?.let { refreshTrackLists(it); audioMenu = true }
                        }, enabled = loaded, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) {
                            Text("ÁUDIO (${audioTracks.size})", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        }
                        DropdownMenu(expanded = audioMenu, onDismissRequest = { audioMenu = false }) {
                            DropdownMenuItem(text = { Text("Sem áudio", color = Color.White) }, onClick = {
                                engine?.setPropertyString("aid", "no")
                                audioMenu = false
                                engine?.let { refreshTrackLists(it); refreshVideoInfo(it) }
                            })
                            audioTracks.forEach { track ->
                                DropdownMenuItem(
                                    text = { Text((if (track.selected) "✓ " else "") + track.label, color = Color.White) },
                                    onClick = {
                                        engine?.setPropertyInt("aid", track.id)
                                        audioMenu = false
                                        engine?.let { refreshTrackLists(it); refreshVideoInfo(it) }
                                    }
                                )
                            }
                            if (audioTracks.isEmpty()) DropdownMenuItem(
                                text = { Text("Nenhuma faixa de áudio identificada", color = Color.LightGray) },
                                onClick = { audioMenu = false }
                            )
                        }
                    }
                    SubtitleStyleButton(subtitleStyle)
                    Box {
                        TextButton(onClick = {
                            engine?.let { refreshTrackLists(it); subtitleMenu = true }
                        }, enabled = loaded, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) {
                            Text("LEGENDAS (${subtitleTracks.size})", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        }
                        DropdownMenu(expanded = subtitleMenu, onDismissRequest = { subtitleMenu = false }) {
                            DropdownMenuItem(text = { Text("Desativar legendas", color = Color.White) }, onClick = {
                                engine?.setPropertyString("sid", "no")
                                subtitleMenu = false
                                engine?.let { refreshTrackLists(it) }
                            })
                            subtitleTracks.forEach { track ->
                                DropdownMenuItem(
                                    text = { Text((if (track.selected) "✓ " else "") + track.label, color = Color.White) },
                                    onClick = {
                                        engine?.setPropertyInt("sid", track.id)
                                        subtitleMenu = false
                                        engine?.let { refreshTrackLists(it) }
                                    }
                                )
                            }
                            if (subtitleTracks.isEmpty()) DropdownMenuItem(
                                text = { Text("Nenhuma legenda encontrada", color = Color.LightGray) },
                                onClick = { subtitleMenu = false }
                            )
                        }
                    }
                    Box {
                        TextButton(onClick = { aspectMenu = true }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) {
                            Text(aspectLabel, color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                        }
                        DropdownMenu(expanded = aspectMenu, onDismissRequest = { aspectMenu = false }) {
                            listOf("ORIGINAL" to "-1", "4:3" to "4:3", "16:9" to "16:9").forEach { (label, value) ->
                                DropdownMenuItem(text = { Text(label) }, onClick = {
                                    engine?.setPropertyString("video-aspect-override", value)
                                    aspectLabel = "TELA: " + label
                                    aspectMenu = false
                                })
                            }
                        }
                    }
                    Spacer(Modifier.weight(1f))
                }
            }
        }
        if (showDvdFiltersMenu) {
            AlertDialog(
                onDismissRequest = { showDvdFiltersMenu = false },
                title = { Column {
                    Text("FILTROS DE IMAGEM • DVD", color = Color(0xFF63E4F2))
                    Text("Todos os efeitos começam desligados.", color = Color.LightGray, fontSize = 11.sp)
                } },
                text = {
                    Column(Modifier.fillMaxWidth().heightIn(max = 520.dp).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("ESCALONAMENTO / UPSCALE", color = Color(0xFF63E4F2), fontWeight = FontWeight.Bold, fontSize = 11.sp)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Escalonamento de alta qualidade", color = Color.White)
                                Text("Aplica o algoritmo escolhido ao redimensionar para a tela.", color = Color.LightGray, fontSize = 10.sp)
                            }
                            Switch(checked = dvdUpscaleEnabled, onCheckedChange = { next ->
                                engine?.let { mpv ->
                                    val result = applyDvdVideoFilters(mpv, dvdDeinterlaceEnabled, dvdBwdifEnabled, dvdDenoiseEnabled, dvdDeblockEnabled, next, dvdUpscaleMode)
                                    if (result.isSuccess) dvdUpscaleEnabled = next
                                    else Toast.makeText(context, "Não foi possível ativar o upscale", Toast.LENGTH_SHORT).show()
                                    refreshVideoInfo(mpv)
                                }
                            })
                        }
                        Box {
                            OutlinedButton(onClick = { upscaleAlgorithmMenu = true }, modifier = Modifier.fillMaxWidth()) {
                                Text("Algoritmo: " + dvdUpscaleMode.uppercase(Locale.ROOT))
                            }
                            DropdownMenu(expanded = upscaleAlgorithmMenu, onDismissRequest = { upscaleAlgorithmMenu = false }) {
                                listOf(
                                    "ewa_lanczossharp" to "EWA LanczosSharp • recomendado",
                                    "ewa_lanczos4sharpest" to "EWA Lanczos4Sharpest • máximo detalhe",
                                    "ewa_lanczossoft" to "EWA LanczosSoft • mais suave",
                                    "ewa_lanczos" to "EWA Lanczos",
                                    "ewa_hanning" to "EWA Hanning",
                                    "ewa_ginseng" to "EWA Ginseng",
                                    "jinc" to "Jinc",
                                    "lanczos" to "Lanczos",
                                    "sinc" to "Sinc",
                                    "spline64" to "Spline64",
                                    "spline36" to "Spline36",
                                    "spline16" to "Spline16",
                                    "ginseng" to "Ginseng",
                                    "catmull_rom" to "Catmull-Rom",
                                    "mitchell" to "Mitchell-Netravali",
                                    "robidouxsharp" to "RobidouxSharp",
                                    "robidoux" to "Robidoux",
                                    "bicubic" to "Bicubic",
                                    "hermite" to "Hermite",
                                    "gaussian" to "Gaussian",
                                    "triangle" to "Triangle",
                                    "box" to "Box",
                                    "nearest" to "Nearest",
                                    "oversample" to "Oversample",
                                    "bilinear" to "Bilinear"
                                ).forEach { (value, label) ->
                                    DropdownMenuItem(text = { Text(label) }, onClick = {
                                        engine?.let { mpv ->
                                            runCatching {
                                                if (dvdUpscaleEnabled) mpv.setPropertyString("scale", value)
                                            }.onSuccess {
                                                dvdUpscaleMode = value
                                                DiagnosticsLogger.record("DVD_UPSCALE_ALGORITHM", "selected=" + value + ";active=" + dvdUpscaleEnabled)
                                                refreshVideoInfo(mpv)
                                            }
                                                .onFailure { DiagnosticsLogger.record("DVD_UPSCALE_ALGORITHM_ERROR", it.message ?: value) }
                                        } ?: run { dvdUpscaleMode = value }
                                        upscaleAlgorithmMenu = false
                                    })
                                }
                            }
                        }
                        Divider()
                        Text("MELHORIA E LIMPEZA", color = Color(0xFF63E4F2), fontWeight = FontWeight.Bold, fontSize = 11.sp)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) { Text("Deband (GPU)", color = Color.White); Text("Reduz faixas de cor e banding.", color = Color.LightGray, fontSize = 10.sp) }
                            Switch(checked = dvdDebandEnabled, onCheckedChange = { next -> engine?.let { mpv ->
                                applyDvdNativePictureOptions(mpv, next, dvdSharpenEnabled).onSuccess {
                                    dvdDebandEnabled = next; DiagnosticsLogger.record("DVD_DEBAND", "enabled=" + next); refreshVideoInfo(mpv)
                                }.onFailure { DiagnosticsLogger.record("DVD_DEBAND_ERROR", it.message ?: "unknown") }
                            } })
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) { Text("Nitidez (GPU)", color = Color.White); Text("Realça contornos; excesso pode criar halos.", color = Color.LightGray, fontSize = 10.sp) }
                            Switch(checked = dvdSharpenEnabled, onCheckedChange = { next -> engine?.let { mpv ->
                                applyDvdNativePictureOptions(mpv, dvdDebandEnabled, next).onSuccess {
                                    dvdSharpenEnabled = next; DiagnosticsLogger.record("DVD_SHARPEN", "enabled=" + next); refreshVideoInfo(mpv)
                                }.onFailure { DiagnosticsLogger.record("DVD_SHARPEN_ERROR", it.message ?: "unknown") }
                            } })
                        }
                        Divider()
                        Text("REDUÇÃO DE RUÍDO E ARTEFATOS", color = Color(0xFF63E4F2), fontWeight = FontWeight.Bold, fontSize = 11.sp)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("HQDN3D • redução de ruído", color = Color.White)
                                Text("Suaviza ruído temporal/espacial; pode remover detalhes se exagerado.", color = Color.LightGray, fontSize = 10.sp)
                            }
                            Switch(checked = dvdDenoiseEnabled, onCheckedChange = { next -> engine?.let { mpv ->
                                applyDvdVideoFilters(mpv, dvdDeinterlaceEnabled, dvdBwdifEnabled, next, dvdDeblockEnabled, dvdUpscaleEnabled, dvdUpscaleMode)
                                    .onSuccess { dvdDenoiseEnabled = next; refreshVideoInfo(mpv); DiagnosticsLogger.record("DVD_HQDN3D", "enabled=" + next) }
                                    .onFailure { DiagnosticsLogger.record("DVD_HQDN3D_ERROR", it.message ?: "unknown") }
                            } })
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Deblock • blocos MPEG", color = Color.White)
                                Text("Reduz blocos de compressão; intensidade fraca para preservar textura.", color = Color.LightGray, fontSize = 10.sp)
                            }
                            Switch(checked = dvdDeblockEnabled, onCheckedChange = { next -> engine?.let { mpv ->
                                applyDvdVideoFilters(mpv, dvdDeinterlaceEnabled, dvdBwdifEnabled, dvdDenoiseEnabled, next, dvdUpscaleEnabled, dvdUpscaleMode)
                                    .onSuccess { dvdDeblockEnabled = next; refreshVideoInfo(mpv); DiagnosticsLogger.record("DVD_DEBLOCK", "enabled=" + next) }
                                    .onFailure { DiagnosticsLogger.record("DVD_DEBLOCK_ERROR", it.message ?: "unknown") }
                            } })
                        }
                        Divider()
                        Text("DESENTRELAÇAMENTO", color = Color(0xFF63E4F2), fontWeight = FontWeight.Bold, fontSize = 11.sp)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("YADIF • 2x campos", color = Color.White)
                                Text("Desentrelaça conteúdo entrelaçado; saída por campo pode dobrar o FPS.", color = Color.LightGray, fontSize = 10.sp)
                            }
                            Switch(checked = dvdDeinterlaceEnabled, onCheckedChange = { next -> engine?.let { mpv ->
                                val bwdif = if (next) false else dvdBwdifEnabled
                                applyDvdVideoFilters(mpv, next, bwdif, dvdDenoiseEnabled, dvdDeblockEnabled, dvdUpscaleEnabled, dvdUpscaleMode)
                                    .onSuccess { dvdDeinterlaceEnabled = next; dvdBwdifEnabled = bwdif; refreshVideoInfo(mpv); DiagnosticsLogger.record("DVD_YADIF", "enabled=" + next + ";bwdif=" + bwdif) }
                                    .onFailure { DiagnosticsLogger.record("DVD_YADIF_ERROR", it.message ?: "unknown") }
                            } })
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("BWDIF • 2x campos", color = Color.White)
                                Text("Alternativa mais avançada ao YADIF; saída por campo dobra o FPS.", color = Color.LightGray, fontSize = 10.sp)
                            }
                            Switch(checked = dvdBwdifEnabled, onCheckedChange = { next -> engine?.let { mpv ->
                                val yadif = if (next) false else dvdDeinterlaceEnabled
                                applyDvdVideoFilters(mpv, yadif, next, dvdDenoiseEnabled, dvdDeblockEnabled, dvdUpscaleEnabled, dvdUpscaleMode)
                                    .onSuccess { dvdBwdifEnabled = next; dvdDeinterlaceEnabled = yadif; refreshVideoInfo(mpv); DiagnosticsLogger.record("DVD_BWDIF", "enabled=" + next + ";yadif=" + yadif) }
                                    .onFailure { DiagnosticsLogger.record("DVD_BWDIF_ERROR", it.message ?: "unknown") }
                            } })
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { showDvdFiltersMenu = false }) { Text("FECHAR", color = Color(0xFF63E4F2)) } },
                containerColor = Color(0xFF101A27), titleContentColor = Color.White, textContentColor = Color.White
            )
        }
        if (showVideoInfo) {
            Column(
                Modifier.align(Alignment.TopEnd).padding(top = 58.dp, end = 14.dp)
                    .widthIn(max = 420.dp).fillMaxWidth(0.62f)
                    .heightIn(max = 420.dp)
                    .background(Color(0xE6101722), RoundedCornerShape(14.dp))
                    .verticalScroll(rememberScrollState())
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("INFORMAÇÕES DO VÍDEO", color = Color(0xFF63E4F2),
                        fontSize = 10.sp, fontWeight = FontWeight.Black)
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { showVideoInfo = false }) {
                        Text("FECHAR", color = Color.White, fontSize = 9.sp)
                    }
                }
                Text(videoInfoText, color = Color(0xFFE0E8F5), fontSize = 11.sp, lineHeight = 16.sp)
            }
        }
    }
}

private data class MpvTrackInfo(val id: Int, val label: String, val selected: Boolean)


/**
 * Replace MPV's live video-filter chain through the documented vf command.
 * vf is an object-list property; setting it as a scalar string can report
 * success without creating the requested filter list on some libmpv builds.
 */
private fun applyDvdVideoFilters(
    mpv: MPVLib,
    yadif: Boolean,
    bwdif: Boolean,
    denoise: Boolean,
    deblock: Boolean,
    upscale: Boolean,
    upscaleMode: String = "ewa_lanczossharp"
): Result<String> = runCatching {
    require(!(yadif && bwdif)) { "YADIF e BWDIF são mutuamente exclusivos" }
    val filters = buildList {
        if (denoise) add("lavfi=[hqdn3d=luma_spatial=1.5:chroma_spatial=1.5:luma_tmp=6:chroma_tmp=6]")
        if (deblock) add("lavfi=[deblock=filter=weak:block=8]")
        if (yadif) add("lavfi=[yadif=mode=send_field:parity=auto:deint=interlaced]")
        if (bwdif) add("lavfi=[bwdif=mode=send_field:parity=auto:deint=interlaced]")
    }
    // Use MPV's renderer scaler; this does not depend on FFmpeg's lavfi scale filter.
    require(upscaleMode in setOf("ewa_lanczossharp", "ewa_lanczos4sharpest", "ewa_lanczossoft", "ewa_lanczos", "ewa_hanning", "ewa_ginseng", "jinc", "lanczos", "sinc", "spline64", "spline36", "spline16", "ginseng", "catmull_rom", "mitchell", "robidouxsharp", "robidoux", "bicubic", "hermite", "gaussian", "triangle", "box", "nearest", "oversample", "bilinear")) { "Algoritmo de upscale inválido" }
    mpv.setPropertyString("scale", if (upscale) upscaleMode else "lanczos")
    val chain = filters.joinToString(",")
    // MPV's vf is an object-list property (MPV_FORMAT_NODE), not a string.
    // The wrapper's getPropertyString("vf") always requests MPV_FORMAT_STRING,
    // so reading it back as text is invalid. Use the documented vf command.
    // The native wrapper does not expose mpv_command's return code; native
    // warnings/errors are captured by MPVLib.LogObserver and stored in diagnostics.
    if (filters.isEmpty()) {
        mpv.command(arrayOf("vf", "clr", ""))
    } else {
        mpv.command(arrayOf("vf", "set", chain))
    }
    DiagnosticsLogger.record(
        "DVD_FILTER_COMMAND",
        "method=${if (filters.isEmpty()) "vf-clr" else "vf-set"}; sent=true; requested=${filters.joinToString("|").ifBlank { "none" }}; rendererScale=${if (upscale) upscaleMode else "lanczos"}; deinterlace=${if (bwdif) "bwdif-2x" else if (yadif) "yadif-2x" else "off"}; outputFps=${mpv.getPropertyDouble("estimated-vf-fps") ?: -1.0}"
    )
    chain
}


private fun applyDvdNativePictureOptions(
    mpv: MPVLib,
    deband: Boolean,
    sharpen: Boolean
): Result<Unit> = runCatching {
    // These are renderer options (vo=gpu), not FFmpeg/libavfilter entries.
    mpv.setPropertyString("deband", if (deband) "yes" else "no")
    mpv.setPropertyString("sharpen", if (sharpen) "0.15" else "0")
    DiagnosticsLogger.record(
        "DVD_GPU_PICTURE_OPTIONS",
        "deband=$deband; sharpen=$sharpen; sharpenValue=${if (sharpen) "0.15" else "0"}; renderer=vo-gpu"
    )
}

private fun formatDvdTime(seconds: Float): String {
    val total = seconds.toInt().coerceAtLeast(0)
    return String.format(Locale.ROOT, "%02d:%02d", total / 60, total % 60)
}
