package br.com.thsantz.cinemaflow

import android.app.Activity
import android.net.Uri
import android.os.Handler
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
    var dvdNavigationVisible by remember(uri) { mutableStateOf(false) }
    var dvdMenuActive by remember(uri) { mutableStateOf(false) }
    var showVideoInfo by remember(uri) { mutableStateOf(false) }
    var dvdUpscaleEnabled by remember(uri) { mutableStateOf(false) }
    var dvdDeinterlaceEnabled by remember(uri) { mutableStateOf(false) }
    var dvdBwdifEnabled by remember(uri) { mutableStateOf(false) }
    var dvdDenoiseEnabled by remember(uri) { mutableStateOf(false) }
    var dvdDeblockEnabled by remember(uri) { mutableStateOf(false) }
    var videoInfoText by remember(uri) { mutableStateOf("Aguardando informações do vídeo…") }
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
        val fps = prop("container-fps") ?: prop("estimated-vf-fps") ?: "não identificado"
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
            appendLine("Desentrelaçamento: ${if (dvdDeinterlaceEnabled) "YADIF • send_frame (cadência original)" else "Desativado"}")
            appendLine("BWDIF com duplicação: ${if (dvdBwdifEnabled) "Ativo • send_field" else "Desativado"}")
            appendLine("Upscale: ${if (dvdUpscaleEnabled) "1920 × 1080 • Lanczos" else "Desativado"}")
            appendLine("Redução de ruído: ${if (dvdDenoiseEnabled) "HQDN3D • leve" else "Desativada"}")
            appendLine("Redução de blocos: ${if (dvdDeblockEnabled) "FFmpeg deblock • weak • bloco 8" else "Desativada"}")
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
            val observer = object : MPVLib.EventObserver {
                override fun eventProperty(property: String) {
                    if (property == "disc-menu-active") {
                        main.post {
                            val active = engine?.getPropertyBoolean("disc-menu-active") == true
                            dvdMenuActive = active
                            status = if (active) "Menu do DVD ativo • use os controles de navegação" else if (loaded) "DVD • reprodução" else status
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
                        }
                    }
                }
                override fun eventProperty(property: String, value: Boolean) {
                    main.post { if (property == "pause") playing = !value }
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
                                    dvdUpscaleEnabled = false
                                    refreshVideoInfo(mpv)
                                    DiagnosticsLogger.record("DVD_FILTER_DEFAULTS", "yadif=false; bwdif=false; hqdn3d=false; deblock=false; upscale=false")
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
                        mpv.setOptionString("gpu-context", "android")
                        mpv.setOptionString("opengl-es", "yes")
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
                        if (isoMode) mpv.setOptionString("dvd-device", path)
                        else mpv.setOptionString("demuxer-lavf-format", "mpeg")
                        mpv.init()
                        mpv.addObserver(observer)
                        mpv.observeProperty("time-pos", MPVLib.MpvFormat.MPV_FORMAT_DOUBLE)
                        mpv.observeProperty("duration", MPVLib.MpvFormat.MPV_FORMAT_DOUBLE)
                        mpv.observeProperty("pause", MPVLib.MpvFormat.MPV_FORMAT_FLAG)
                        mpv.observeProperty("track-list", MPVLib.MpvFormat.MPV_FORMAT_NONE)
                        mpv.observeProperty("disc-menu-active", MPVLib.MpvFormat.MPV_FORMAT_FLAG)
                        mpv.attachSurface(holder.surface)
                        engine = mpv
                        val input = if (isoMode) "dvd://" else directFdInput
                        mpv.command(arrayOf("loadfile", input))
                        status = if (isoMode) "Abrindo título principal do DVD…" else "Abrindo VOB…"
                        DiagnosticsLogger.record("MPV_DVD_OPEN", "iso=" + isoMode + "; input=" + input + "; dvdDevice=" + (if (isoMode) path else "n/a") + "; directFd=true; hwdec=no; deinterlace=YADIF-send_frame")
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
        AndroidView(factory = {
            surface.apply {
                isClickable = true
                setOnTouchListener { view, event ->
                    if (controls && isoMode && loaded && dvdNavigationVisible) {
                        // mpv discnav mouse coordinates are normalized to 0..1.
                        val px = (event.x / view.width.toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)
                        val py = (event.y / view.height.toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)
                        when (event.actionMasked) {
                            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE ->
                                engine?.command(arrayOf("discnav", "mouse-move", px.toString(), py.toString()))
                            MotionEvent.ACTION_UP ->
                                engine?.command(arrayOf("discnav", "mouse-click", px.toString(), py.toString()))
                        }
                        true
                    } else {
                        if (event.actionMasked == MotionEvent.ACTION_UP) controls = true
                        true
                    }
                }
            }
        }, modifier = Modifier.fillMaxSize())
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
                if (isoMode) {
                    Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                runCatching { engine?.command(arrayOf("discnav", "title-menu")) }
                                    .onFailure { DiagnosticsLogger.record("DVD_MENU_ERROR", it.message ?: "title-menu failed") }
                                main.postDelayed({ engine?.let { mpv ->
                                    val active = mpv.getPropertyBoolean("disc-menu-active") == true
                                    dvdMenuActive = active
                                    DiagnosticsLogger.record("DVD_MENU_VERIFY", "action=title-menu; active=$active")
                                    if (!active) Toast.makeText(context, "O disco não confirmou a abertura do menu principal.", Toast.LENGTH_SHORT).show()
                                } }, 700L)
                                dvdNavigationVisible = true
                                status = "Solicitando menu principal do disco…"
                                DiagnosticsLogger.record("DVD_MENU_REQUEST", "action=discnav-title-menu; loaded=$loaded")
                            },
                            enabled = loaded,
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF123746), contentColor = Color(0xFF63E4F2))
                        ) {
                            Icon(Icons.Default.Menu, null)
                            Spacer(Modifier.width(6.dp))
                            Text("MENU PRINCIPAL", fontWeight = FontWeight.Bold, fontSize = 11.sp)
                        }
                        OutlinedButton(
                            onClick = {
                                runCatching { engine?.command(arrayOf("discnav", "menu")) }
                                    .onFailure { DiagnosticsLogger.record("DVD_MENU_ERROR", it.message ?: "menu failed") }
                                main.postDelayed({ engine?.let { mpv ->
                                    val active = mpv.getPropertyBoolean("disc-menu-active") == true
                                    dvdMenuActive = active
                                    DiagnosticsLogger.record("DVD_MENU_VERIFY", "action=menu; active=$active")
                                    if (!active) Toast.makeText(context, "O disco não confirmou a abertura do menu do título.", Toast.LENGTH_SHORT).show()
                                } }, 700L)
                                dvdNavigationVisible = true
                                status = "Solicitando menu do título…"
                                DiagnosticsLogger.record("DVD_MENU_REQUEST", "action=discnav-menu; loaded=$loaded")
                            },
                            enabled = loaded,
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White)
                        ) { Text("MENU DO TÍTULO", fontWeight = FontWeight.Bold, fontSize = 11.sp) }
                    }
                }
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Default.ArrowBack, "Voltar", tint = Color.White)
                    }
                    IconButton(onClick = { engine?.command(arrayOf("seek", "-10", "relative")) }, enabled = loaded) {
                        Icon(Icons.Default.Replay10, "Voltar 10 segundos", tint = Color.White)
                    }
                    IconButton(
                        onClick = { engine?.setPropertyBoolean("pause", playing) },
                        enabled = loaded,
                        modifier = Modifier.size(46.dp).background(Color(0xFF63E4F2), RoundedCornerShape(50))
                    ) {
                        Icon(if (playing) Icons.Default.Pause else Icons.Default.PlayArrow,
                            if (playing) "Pausar" else "Reproduzir", tint = Color(0xFF07121C))
                    }
                    IconButton(onClick = { engine?.command(arrayOf("seek", "10", "relative")) }, enabled = loaded) {
                        Icon(Icons.Default.Forward10, "Avançar 10 segundos", tint = Color.White)
                    }
                    TextButton(onClick = { showVideoInfo = !showVideoInfo; if (showVideoInfo) engine?.let(::refreshVideoInfo) },
                        enabled = loaded, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) {
                        Text("INFO VÍDEO", color = if (showVideoInfo) Color(0xFF63E4F2) else Color.White,
                            fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    }
                    TextButton(
                        onClick = {
                            val mpv = engine
                            if (mpv != null) {
                                val next = !dvdDeinterlaceEnabled
                                val result = runCatching {
                                    if (next) mpv.command(arrayOf("vf", "add", "@dvd_yadif:lavfi=[yadif=mode=send_frame:parity=auto:deint=interlaced]"))
                                    else mpv.command(arrayOf("vf", "remove", "@dvd_yadif"))
                                }
                                if (result.isSuccess) {
                                    dvdDeinterlaceEnabled = next
                                    refreshVideoInfo(mpv)
                                    DiagnosticsLogger.record("DVD_DEINTERLACE", "enabled=$next; filter=yadif; mode=send_frame; cadence=original")
                                } else {
                                    Toast.makeText(context, "Não foi possível alterar o desentrelaçamento", Toast.LENGTH_SHORT).show()
                                    DiagnosticsLogger.record("DVD_DEINTERLACE_ERROR", result.exceptionOrNull()?.message ?: "filter command failed")
                                }
                            }
                        },
                        enabled = loaded,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                    ) {
                        Text(if (dvdDeinterlaceEnabled) "YADIF: ON" else "YADIF: OFF",
                            color = if (dvdDeinterlaceEnabled) Color(0xFF63E4F2) else Color.White,
                            fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    }
                    TextButton(
                        onClick = {
                            val mpv = engine
                            if (mpv != null) {
                                val next = !dvdBwdifEnabled
                                val result = runCatching {
                                    if (next) {
                                        runCatching { mpv.command(arrayOf("vf", "remove", "@dvd_yadif")) }
                                        mpv.command(arrayOf("vf", "add", "@dvd_bwdif:lavfi=[bwdif=mode=send_field:parity=auto:deint=interlaced]"))
                                    } else mpv.command(arrayOf("vf", "remove", "@dvd_bwdif"))
                                }
                                if (result.isSuccess) {
                                    dvdBwdifEnabled = next
                                    if (next) dvdDeinterlaceEnabled = false
                                    refreshVideoInfo(mpv)
                                    DiagnosticsLogger.record("DVD_DEINTERLACE", "enabled=$next; filter=bwdif; mode=send_field; cadence=doubled")
                                } else {
                                    Toast.makeText(context, "Não foi possível aplicar BWDIF", Toast.LENGTH_SHORT).show()
                                    DiagnosticsLogger.record("DVD_BWDIF_ERROR", result.exceptionOrNull()?.message ?: "filter command failed")
                                }
                            }
                        },
                        enabled = loaded,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                    ) {
                        Text(if (dvdBwdifEnabled) "BWDIF 2X: ON" else "BWDIF 2X: OFF",
                            color = if (dvdBwdifEnabled) Color(0xFF63E4F2) else Color.White,
                            fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    }
                    TextButton(
                        onClick = {
                            val mpv = engine
                            if (mpv != null) {
                                val next = !dvdDenoiseEnabled
                                val result = runCatching {
                                    if (next) mpv.command(arrayOf("vf", "add", "@dvd_denoise:lavfi=[hqdn3d=1.5:1.5:6:6]"))
                                    else mpv.command(arrayOf("vf", "remove", "@dvd_denoise"))
                                }
                                if (result.isSuccess) {
                                    dvdDenoiseEnabled = next
                                    refreshVideoInfo(mpv)
                                    DiagnosticsLogger.record("DVD_DENOISE", "enabled=$next; filter=hqdn3d; lumaSpatial=1.5; chromaSpatial=1.5; temporal=6")
                                } else {
                                    Toast.makeText(context, "Não foi possível aplicar a redução de ruído", Toast.LENGTH_SHORT).show()
                                    DiagnosticsLogger.record("DVD_DENOISE_ERROR", result.exceptionOrNull()?.message ?: "filter command failed")
                                }
                            }
                        },
                        enabled = loaded,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                    ) {
                        Text(if (dvdDenoiseEnabled) "DENOISE: ON" else "DENOISE",
                            color = if (dvdDenoiseEnabled) Color(0xFF63E4F2) else Color.White,
                            fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    }
                    TextButton(
                        onClick = {
                            val mpv = engine
                            if (mpv != null) {
                                val next = !dvdDeblockEnabled
                                val result = runCatching {
                                    if (next) mpv.command(arrayOf("vf", "add", "@dvd_deblock:lavfi=[deblock=filter=weak:block=8]"))
                                    else mpv.command(arrayOf("vf", "remove", "@dvd_deblock"))
                                }
                                if (result.isSuccess) {
                                    dvdDeblockEnabled = next
                                    refreshVideoInfo(mpv)
                                    DiagnosticsLogger.record("DVD_DEBLOCK", "enabled=$next; filter=deblock; mode=weak; block=8")
                                } else {
                                    Toast.makeText(context, "Não foi possível aplicar a redução de blocos", Toast.LENGTH_SHORT).show()
                                    DiagnosticsLogger.record("DVD_DEBLOCK_ERROR", result.exceptionOrNull()?.message ?: "filter command failed")
                                }
                            }
                        },
                        enabled = loaded,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                    ) {
                        Text(if (dvdDeblockEnabled) "DEBLOCK: ON" else "DEBLOCK",
                            color = if (dvdDeblockEnabled) Color(0xFF63E4F2) else Color.White,
                            fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    }
                    TextButton(
                        onClick = {
                            val mpv = engine
                            if (mpv != null) {
                                val next = !dvdUpscaleEnabled
                                val result = runCatching {
                                    if (next) mpv.command(arrayOf("vf", "add", "@dvd_upscale:lavfi=[scale=1920:1080:force_original_aspect_ratio=decrease:flags=lanczos]"))
                                    else mpv.command(arrayOf("vf", "remove", "@dvd_upscale"))
                                }
                                if (result.isSuccess) {
                                    dvdUpscaleEnabled = next
                                    refreshVideoInfo(mpv)
                                    val vfCount = mpv.getPropertyInt("vf/count") ?: -1
                                    val firstFilter = mpv.getPropertyString("vf/0/name") ?: "não informado"
                                    val firstLabel = mpv.getPropertyString("vf/0/label") ?: "sem rótulo"
                                    val firstParams = mpv.getPropertyString("vf/0/params") ?: "sem parâmetros"
                                    DiagnosticsLogger.record("DVD_UPSCALE", "requested=$next; target=1920x1080; algorithm=lanczos; vfCount=$vfCount; firstName=$firstFilter; firstLabel=$firstLabel; firstParams=$firstParams")
                                } else {
                                    Toast.makeText(context, "Não foi possível aplicar o upscale", Toast.LENGTH_SHORT).show()
                                    DiagnosticsLogger.record("DVD_UPSCALE_ERROR", result.exceptionOrNull()?.message ?: "filter command failed")
                                }
                            }
                        },
                        enabled = loaded,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                    ) {
                        Text(
                            if (dvdUpscaleEnabled) "UPSCALE 1080P • LANCZOS: ON" else "UPSCALE 1080P: OFF",
                            color = if (dvdUpscaleEnabled) Color(0xFF63E4F2) else Color.White,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold
                        )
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
                if (isoMode && dvdNavigationVisible) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = { engine?.command(arrayOf("discnav", "up")) }, enabled = loaded) {
                            Icon(Icons.Default.KeyboardArrowUp, "DVD para cima", tint = Color.White)
                        }
                        IconButton(onClick = { engine?.command(arrayOf("discnav", "left")) }, enabled = loaded) {
                            Icon(Icons.Default.KeyboardArrowLeft, "DVD para esquerda", tint = Color.White)
                        }
                        IconButton(onClick = { engine?.command(arrayOf("discnav", "select")) }, enabled = loaded) {
                            Icon(Icons.Default.Check, "Confirmar opção do DVD", tint = Color(0xFF63E4F2))
                        }
                        IconButton(onClick = { engine?.command(arrayOf("discnav", "right")) }, enabled = loaded) {
                            Icon(Icons.Default.KeyboardArrowRight, "DVD para direita", tint = Color.White)
                        }
                        IconButton(onClick = { engine?.command(arrayOf("discnav", "down")) }, enabled = loaded) {
                            Icon(Icons.Default.KeyboardArrowDown, "DVD para baixo", tint = Color.White)
                        }
                        TextButton(onClick = { engine?.command(arrayOf("discnav", "prev")) }, enabled = loaded) {
                            Text("VOLTAR", color = Color.White, fontSize = 9.sp)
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
                    TextButton(
                        onClick = onTestLibVlc,
                        enabled = loaded,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                    ) {
                        Text("TESTAR LIBVLC", color = Color(0xFF63E4F2), fontSize = 9.sp, fontWeight = FontWeight.Bold)
                    }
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

private fun formatDvdTime(seconds: Float): String {
    val total = seconds.toInt().coerceAtLeast(0)
    return String.format(Locale.ROOT, "%02d:%02d", total / 60, total % 60)
}
