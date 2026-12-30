package br.com.thsantz.cinemaflow

import android.net.Uri
import android.media.MediaMetadataRetriever
import android.os.Handler
import android.widget.Toast
import android.os.Looper
import android.os.ParcelFileDescriptor
import java.io.FileInputStream
import java.io.File
import java.nio.ByteBuffer
import android.system.Os
import android.system.OsConstants
import java.util.concurrent.atomic.AtomicReference
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.util.VLCVideoLayout

/** Fallback backend for files that Media3 cannot decode, plus direct DVD ISO/VOB playback. */
@Composable
internal fun LibVlcCinemaPlayer(uri: Uri, isoMode: Boolean = false, onBack: () -> Unit, onError: (String) -> Unit) {
    val context = LocalContext.current
    val activity = context as? ComponentActivity
    val subtitleStyle = rememberSubtitleStyle()
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    var videoLayout by remember { mutableStateOf<VLCVideoLayout?>(null) }
    var controlsVisible by remember { mutableStateOf(false) }
    var playing by remember { mutableStateOf(false) }
    var buffering by remember { mutableStateOf(true) }
    var positionMs by remember(uri) { mutableLongStateOf(0L) }
    var durationMs by remember(uri) { mutableLongStateOf(0L) }
    var metadataDurationMs by remember(uri) { mutableLongStateOf(0L) }
    var seekValue by remember(uri) { mutableFloatStateOf(0f) }
    var scrubbing by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("Iniciando mecanismo alternativo…") }
    var audioTracks by remember(uri) { mutableStateOf<List<MediaPlayer.TrackDescription>>(emptyList()) }
    var subtitleTracks by remember(uri) { mutableStateOf<List<MediaPlayer.TrackDescription>>(emptyList()) }
    var audioMenu by remember { mutableStateOf(false) }
    var subtitleMenu by remember { mutableStateOf(false) }
    var aspectMenu by remember { mutableStateOf(false) }
    var selectedAspect by remember(uri) { mutableStateOf("Original") }
    var dvdMenuTitleIndex by remember(uri) { mutableIntStateOf(-1) }

    LaunchedEffect(controlsVisible) {
        if (controlsVisible) {
            delay(10_000)
            controlsVisible = false
            audioMenu = false
            subtitleMenu = false
            aspectMenu = false
        }
    }

    val libVlcLogFile = remember(context) { File(context.cacheDir, "cinemaflow-libvlc.log").also { it.delete() } }
    val libVlc = remember(context, uri) {
        // Keep native VLC diagnostics in the app-private cache so DVD navigator,
        // libdvdread and filesystem errors can be inspected from the in-app report.
        LibVLC(context, arrayListOf(
            "--no-video-title-show",
            "--file-caching=1500",
            "--network-caching=1000",
            "--avcodec-hw=any",
            "--verbose=2",
            "--file-logging",
            "--logfile=${libVlcLogFile.absolutePath}",
            "--log-verbose=2"
        ))
    }
    val mediaPlayer = remember(libVlc) { MediaPlayer(libVlc) }
    fun navigateDvd(action: Int, label: String) {
        runCatching { mediaPlayer.navigate(action) }
            .onSuccess {
                DiagnosticsLogger.record(
                    "LIBVLC_DVD_NAV",
                    "action=$label; title=${runCatching { mediaPlayer.title }.getOrDefault(-1)}; chapter=${runCatching { mediaPlayer.chapter }.getOrDefault(-1)}"
                )
            }
            .onFailure {
                DiagnosticsLogger.record("LIBVLC_DVD_NAV_ERROR", "action=$label; error=${it.message}")
                Toast.makeText(context, "Falha no comando de navegação DVD: $label", Toast.LENGTH_SHORT).show()
            }
    }
    var openStarted by remember(mediaPlayer, uri) { mutableStateOf(false) }
    val isoDescriptor = remember(uri) { AtomicReference<ParcelFileDescriptor?>(null) }
    val stagedIsoFile = remember(uri) { AtomicReference<File?>(null) }

    DisposableEffect(uri) {
        onDispose { runCatching { isoDescriptor.getAndSet(null)?.close() } }
    }

    LaunchedEffect(uri, isoMode) {
        if (!isoMode) {
            val probe = withContext(Dispatchers.IO) { probeMpegProgramStream(context, uri) }
            // PTS probe provides the MPEG-PS duration; avoid a second metadata pass
            // through MediaMetadataRetriever, which delays opening large VOB files.
            val selectedDuration = probe.durationMs
            if (selectedDuration > 0L) {
                metadataDurationMs = selectedDuration
                durationMs = selectedDuration
                DiagnosticsLogger.record(
                    "VOB_DURATION",
                    "source=${if (probe.durationMs > 0L) "MPEG-PS-PTS" else "MediaMetadataRetriever-content-uri"}; durationMs=$selectedDuration; fileSize=${probe.fileSize}; firstPts=${probe.firstPts}; lastPts=${probe.lastPts}"
                )
            } else {
                DiagnosticsLogger.record(
                    "VOB_DURATION",
                    "source=unavailable; fileSize=${probe.fileSize}; firstPts=${probe.firstPts}; lastPts=${probe.lastPts}; fallback=LibVLC"
                )
            }
        } else {
            val isoProbe = withContext(Dispatchers.IO) { probeIsoImage(context, uri) }
            DiagnosticsLogger.record("DVD_ISO_PROBE", isoProbe)
        }
    }

    DisposableEffect(activity) {
        val window = activity?.window
        val wasKeepingOn = window?.attributes?.flags?.and(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) != 0
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { if (wasKeepingOn != true) window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }

    DisposableEffect(mediaPlayer) {
        val listener = MediaPlayer.EventListener { event ->
            mainHandler.post {
                val eventName = when (event.type) {
                    MediaPlayer.Event.Opening -> "Opening"
                    MediaPlayer.Event.Buffering -> "Buffering"
                    MediaPlayer.Event.Playing -> "Playing"
                    MediaPlayer.Event.Paused -> "Paused"
                    MediaPlayer.Event.Stopped -> "Stopped"
                    MediaPlayer.Event.EndReached -> "EndReached"
                    MediaPlayer.Event.EncounteredError -> "EncounteredError"
                    MediaPlayer.Event.TimeChanged -> "TimeChanged"
                    MediaPlayer.Event.PositionChanged -> "PositionChanged"
                    MediaPlayer.Event.LengthChanged -> "LengthChanged"
                    MediaPlayer.Event.Vout -> "Vout"
                    else -> "Event${event.type}"
                }
                if (event.type != MediaPlayer.Event.TimeChanged && event.type != MediaPlayer.Event.PositionChanged &&
                    event.type != MediaPlayer.Event.Buffering) {
                    DiagnosticsLogger.record(
                        "LIBVLC_EVENT",
                        "event=$eventName; code=${event.type}; isPlaying=${runCatching { mediaPlayer.isPlaying }.getOrDefault(false)}; timeMs=${runCatching { mediaPlayer.getTime() }.getOrDefault(-1L)}; lengthMs=${runCatching { mediaPlayer.getLength() }.getOrDefault(-1L)}; title=${runCatching { mediaPlayer.title }.getOrDefault(-1)}; chapter=${runCatching { mediaPlayer.chapter }.getOrDefault(-1)}; thread=${Thread.currentThread().name}"
                    )
                }
                when (event.type) {
                    MediaPlayer.Event.Opening -> {
                        buffering = true
                        status = "Abrindo mídia…"
                    }
                    MediaPlayer.Event.Buffering -> {
                        // LibVLC also emits Buffering progress notifications while playing.
                        // Do not cover a running VOB with an endless loading spinner.
                        if (!playing) {
                            buffering = true
                            status = "Carregando mídia…"
                        } else {
                            buffering = false
                        }
                    }
                    MediaPlayer.Event.Playing -> {
                        buffering = false
                        playing = true
                        status = "LibVLC ativo • decodificação alternativa"
                        audioTracks = runCatching { mediaPlayer.getAudioTracks()?.toList() ?: emptyList() }.getOrDefault(emptyList())
                        subtitleTracks = runCatching { mediaPlayer.getSpuTracks()?.toList() ?: emptyList() }.getOrDefault(emptyList())
                        if (isoMode) {
                            val titleProbeStart = android.os.SystemClock.elapsedRealtime()
                            DiagnosticsLogger.record("DVD_TITLE_PROBE", "phase=before_get_titles; thread=${Thread.currentThread().name}")
                            val titles = runCatching { mediaPlayer.getTitles()?.toList() ?: emptyList() }
                                .onFailure { DiagnosticsLogger.record("DVD_TITLE_PROBE_ERROR", "phase=getTitles; type=${it.javaClass.name}; message=${it.message}") }
                                .getOrDefault(emptyList())
                            dvdMenuTitleIndex = titles.indexOfFirst { it.isMenu() }
                            DiagnosticsLogger.record(
                                "LIBVLC_DVD_TITLES",
                                "count=${titles.size}; menuTitleIndex=$dvdMenuTitleIndex; elapsedMs=${android.os.SystemClock.elapsedRealtime() - titleProbeStart}; titles=${titles.mapIndexed { index, title -> "$index:${title.name}:durationMs=${title.duration}:menu=${title.isMenu()}:interactive=${title.isInteractive()}" }}"
                            )
                        }
                        DiagnosticsLogger.record("LIBVLC_TRACKS", "audio=${audioTracks.size}; subtitles=${subtitleTracks.size}")
                        DiagnosticsLogger.record("LIBVLC_STATE", "playing; uri=$uri")
                    }
                    MediaPlayer.Event.Paused -> {
                        buffering = false
                        playing = false
                        status = "Pausado"
                    }
                    MediaPlayer.Event.Stopped, MediaPlayer.Event.EndReached -> {
                        buffering = false
                        playing = false
                        status = if (event.type == MediaPlayer.Event.EndReached) "Reprodução concluída" else "Parado"
                    }
                    MediaPlayer.Event.EncounteredError -> {
                        buffering = false
                        status = "Falha no mecanismo LibVLC"
                        DiagnosticsLogger.record("LIBVLC_ERROR", "uri=$uri; event=EncounteredError; isoMode=$isoMode; eventType=" + event.type + "; eventDetails=Java event object has no native error text")
                        // VLC dispatches the player event before all native log lines are
                        // necessarily flushed. Read the private log slightly later.
                        Thread {
                            try {
                                Thread.sleep(350)
                                val nativeLog = libVlcLogFile.takeIf { it.exists() }?.readText()?.takeLast(1500).orEmpty()
                                DiagnosticsLogger.record(
                                    "LIBVLC_NATIVE_LOG",
                                    if (nativeLog.isBlank()) "logFile=${libVlcLogFile.name}; emptyOrUnavailable=true"
                                    else "logFile=${libVlcLogFile.name}; tail=$nativeLog"
                                )
                            } catch (t: Throwable) {
                                DiagnosticsLogger.record("LIBVLC_NATIVE_LOG_ERROR", "${t.javaClass.simpleName}:${t.message}")
                            }
                        }.start()
                        onError(if (isoMode) "O LibVLC não conseguiu montar este DVD ISO. A leitura direta ainda falhou; o diagnóstico foi registrado." else "O mecanismo alternativo também não conseguiu abrir este arquivo. Consulte o relatório de diagnóstico.")
                    }
                }
            }
        }
        mediaPlayer.setEventListener(listener)
        DiagnosticsLogger.record("LIBVLC_CREATED", "uri=$uri; backend=LibVLC; fallbackOrDvd=true; hardwareDecode=automatic")
        onDispose {
            DiagnosticsLogger.record("LIBVLC_RELEASE", "positionMs=${runCatching { mediaPlayer.getTime() }.getOrDefault(0L)}")
            runCatching { mediaPlayer.setEventListener(null) }
            runCatching { mediaPlayer.stop() }
            runCatching { mediaPlayer.detachViews() }
            runCatching { mediaPlayer.release() }
            runCatching { libVlc.release() }
            stagedIsoFile.getAndSet(null)?.let { staged -> runCatching { staged.delete() } }
        }
    }

    LaunchedEffect(mediaPlayer, videoLayout, uri, isoMode) {
        val layout = videoLayout ?: return@LaunchedEffect
        if (openStarted) return@LaunchedEffect
        openStarted = true
        var descriptor: ParcelFileDescriptor? = null
        try {
            // Attach exactly once for this MediaPlayer/layout pair. Calling attachViews()
            // twice makes AWindow.setView() throw "Can't set view when already attached".
            if (!mediaPlayer.getVLCVout().areViewsAttached()) {
                mediaPlayer.attachViews(layout, null, true, false)
                DiagnosticsLogger.record("LIBVLC_SURFACE", "attached=true; uri=$uri")
            }

            descriptor = context.contentResolver.openFileDescriptor(uri, "r")
                ?: error("O provedor não disponibilizou acesso ao arquivo.")
            Os.lseek(descriptor.fileDescriptor, 0L, OsConstants.SEEK_SET)
            isoDescriptor.set(descriptor)
            val fdPath = "/proc/self/fd/${descriptor.fd}"
            val fdProbe = if (isoMode) runCatching {
                val original = Os.fstat(descriptor.fileDescriptor)
                val target = Os.readlink(fdPath)
                val checkFd = Os.open(fdPath, OsConstants.O_RDONLY, 0)
                val reopened = try { Os.fstat(checkFd) } finally { Os.close(checkFd) }
                "procFdReadable=true; target=$target; sameDevice=${original.st_dev == reopened.st_dev}; sameInode=${original.st_ino == reopened.st_ino}; size=${original.st_size}"
            } else null
            val fdAccess = fdProbe?.fold(
                onSuccess = { it },
                onFailure = { "procFdReadable=false; error=${it.javaClass.simpleName}:${it.message}" }
            ) ?: "not-applicable"
            DiagnosticsLogger.record(
                if (isoMode) "DVD_ISO_DIRECT" else "LIBVLC_FD_INPUT",
                "seekable=true; extraction=false; fd=${descriptor.fd}; isoMode=$isoMode; $fdAccess"
            )

            // Android's SAF/FUSE descriptors can be readable while reopening
            // /proc/self/fd/N is denied (EACCES). libdvdread requires a pathname,
            // so stage the *unchanged ISO image* in app cache only in that case.
            // This is not ISO extraction: the DVD image remains byte-for-byte intact.
            var dvdDevicePath = fdPath
            if (isoMode && fdProbe?.isFailure == true) {
                val sourceSize = Os.fstat(descriptor.fileDescriptor).st_size
                val requiredSpace = sourceSize + 128L * 1024L * 1024L
                check(context.cacheDir.usableSpace >= requiredSpace) {
                    "O Android bloqueou o acesso direto ao ISO e não há espaço livre suficiente para criar uma cópia temporária de ${sourceSize / (1024L * 1024L)} MB."
                }
                status = "Preparando imagem ISO para o leitor de DVD…"
                buffering = true
                val imageDir = File(context.cacheDir, "dvd-iso").apply { mkdirs() }
                val imageName = "dvd-image-${Integer.toHexString(uri.toString().hashCode())}.iso"
                val staged = File(imageDir, imageName)
                if (!staged.isFile || staged.length() != sourceSize) {
                    staged.delete()
                    val partial = File(imageDir, "$imageName.part")
                    partial.delete()
                    val duplicate = ParcelFileDescriptor.dup(descriptor.fileDescriptor)
                    Os.lseek(duplicate.fileDescriptor, 0L, OsConstants.SEEK_SET)
                    try {
                        val startedAt = android.os.SystemClock.elapsedRealtime()
                        ParcelFileDescriptor.AutoCloseInputStream(duplicate).use { input ->
                            partial.outputStream().buffered(4 * 1024 * 1024).use { output ->
                                // Larger sequential reads reduce per-call overhead on multi-GB SAF/FUSE images.
                                val buffer = ByteArray(8 * 1024 * 1024)
                                var copied = 0L
                                var lastReported = 0L
                                while (true) {
                                    val count = input.read(buffer)
                                    if (count < 0) break
                                    output.write(buffer, 0, count)
                                    copied += count
                                    if (copied - lastReported >= 512L * 1024L * 1024L) {
                                        lastReported = copied
                                        val elapsedMs = (android.os.SystemClock.elapsedRealtime() - startedAt).coerceAtLeast(1L)
                                        val rateMiBps = copied.toDouble() / (1024.0 * 1024.0) * 1000.0 / elapsedMs
                                        DiagnosticsLogger.record("DVD_ISO_STAGE_PROGRESS",
                                            "copiedBytes=$copied; totalBytes=$sourceSize; percent=${(copied * 100L / sourceSize.coerceAtLeast(1L))}; averageMiBps=${"%.1f".format(java.util.Locale.ROOT, rateMiBps)}")
                                    }
                                }
                                output.flush()
                                check(copied == sourceSize) { "Cópia temporária incompleta: $copied/$sourceSize bytes." }
                                val elapsedMs = (android.os.SystemClock.elapsedRealtime() - startedAt).coerceAtLeast(1L)
                                DiagnosticsLogger.record("DVD_ISO_STAGE_COMPLETE",
                                    "bytes=$copied; elapsedMs=$elapsedMs; averageMiBps=${"%.1f".format(java.util.Locale.ROOT, copied.toDouble() / (1024.0 * 1024.0) * 1000.0 / elapsedMs)}")
                            }
                        }
                    } catch (t: Throwable) {
                        partial.delete()
                        throw t
                    }
                    check(partial.renameTo(staged)) { "Não foi possível finalizar a imagem ISO temporária." }
                }
                stagedIsoFile.set(staged)
                dvdDevicePath = staged.absolutePath
                DiagnosticsLogger.record("DVD_ISO_STAGED_COPY",
                    "reason=SAF_PROC_FD_EACCES; sourceBytes=$sourceSize; stagedBytes=${staged.length()}; extraction=false; path=app-cache")
            }

            val media = if (isoMode) {
                // dvdnav needs a filesystem path. Prefer the SAF FD path; when
                // Android denies reopening it, use the byte-identical cached ISO.
                Media(libVlc, "dvd://").apply {
                    addOption(":dvd-device=$dvdDevicePath")
                    addOption(":dvdnav-caching=1500")
                    addOption(":file-caching=1500")
                    // Do not pass :no-dvdnav-menu: it explicitly suppresses
                    // the DVD navigation menus (chapters/extras/root menu).
                }
            } else {
                Media(libVlc, fdPath).apply {
                    // SAF descriptors have no .VOB filename for automatic demux detection.
                    addOption(":demux=ps")
                    addOption(":avcodec-hw=any")
                    addOption(":file-caching=500")
                }
            }
            val style = subtitleStyle.value
            media.addOption(":freetype-rel-fontsize=${(style.fontSize / 1.6f).toInt().coerceIn(10, 26)}")
            media.addOption(":freetype-color=${style.vlcColor()}")
            media.addOption(":freetype-font=${style.fontFamily}")
            media.addOption(":freetype-outline-color=0")
            media.addOption(":freetype-outline-thickness=4")
            media.addOption(":freetype-outline-opacity=255")
            media.addOption(":freetype-background-opacity=0")
            if (style.bold) media.addOption(":freetype-bold")
            DiagnosticsLogger.record("LIBVLC_SUBTITLE_STYLE", "font=${style.fontFamily}; size=${style.fontSize}; color=${style.hexColor()}; bold=${style.bold}; appliesAtMediaOpen=true")
            try {
                mediaPlayer.setMedia(media)
            } finally {
                media.release()
            }
            mediaPlayer.play()
            DiagnosticsLogger.record(
                "LIBVLC_OPEN",
                "uri=$uri; isoMode=$isoMode; directRead=true; videoLayoutAttached=true; input=${if (isoMode) "dvd-fd-path" else "mpeg-ps-fd"}; durationMetadataMs=$metadataDurationMs"
            )
        } catch (t: Throwable) {
            DiagnosticsLogger.record("LIBVLC_OPEN_ERROR", "uri=$uri; ${t.stackTraceToString()}")
            onError("Falha ao iniciar LibVLC: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    LaunchedEffect(mediaPlayer) {
        while (true) {
            runCatching {
                val vlcLength = mediaPlayer.getLength().coerceAtLeast(0L)
                val length = metadataDurationMs.takeIf { it > 0L } ?: vlcLength
                val time = mediaPlayer.getTime().coerceAtLeast(0L)
                durationMs = length
                if (!scrubbing) {
                    positionMs = time
                    seekValue = if (length > 0L) (time.toFloat() / length).coerceIn(0f, 1f) else 0f
                }
                playing = mediaPlayer.isPlaying
            }
            delay(400)
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            factory = { viewContext -> VLCVideoLayout(viewContext).also { videoLayout = it } },
            modifier = Modifier.fillMaxSize(),
            onRelease = { view ->
                if (videoLayout === view) videoLayout = null
            }
        )
        // Dedicated transparent hit target sits above the video but below every control.
        // This prevents the full-screen tap detector from consuming button clicks.
        Box(
            Modifier.fillMaxSize().pointerInput(isoMode, controlsVisible) {
                detectTapGestures {
                    if (isoMode && controlsVisible) navigateDvd(MediaPlayer.Navigate.Activate, "TOUCH_ACTIVATE")
                    else controlsVisible = true
                }
            }
        )
        if (buffering) {
            CircularProgressIndicator(Modifier.align(Alignment.Center).size(40.dp),
                color = Color(0xFF63E4F2), strokeWidth = 3.dp)
        }
        if (controlsVisible) {
            Row(Modifier.align(Alignment.TopStart).fillMaxWidth()
                .background(Color(0xD908101C)).padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) {
                    Icon(Icons.Default.ArrowBack, "Voltar", tint = Color.White)
                }
                Column(Modifier.weight(1f)) {
                    Text("CINEMAFLOW • COMPATIBILIDADE", color = Color(0xFF63E4F2), fontSize = 10.sp)
                    Text(status, color = Color(0xFFB7C4D6), fontSize = 9.sp)
                }
                Box {
                    TextButton(onClick = { audioMenu = true }, contentPadding = PaddingValues(horizontal = 5.dp)) {
                        Text("ÁUDIO", color = Color.White, fontSize = 9.sp)
                    }
                    DropdownMenu(expanded = audioMenu, onDismissRequest = { audioMenu = false }) {
                        if (audioTracks.isEmpty()) {
                            DropdownMenuItem(text = { Text("Faixas não identificadas") }, onClick = { audioMenu = false })
                        } else audioTracks.forEach { track ->
                            DropdownMenuItem(
                                text = { Text(track.name ?: "Faixa ${track.id}") },
                                onClick = { mediaPlayer.setAudioTrack(track.id); audioMenu = false }
                            )
                        }
                    }
                }
                SubtitleStyleButton(subtitleStyle)
                Box {
                    TextButton(onClick = { subtitleMenu = true }, contentPadding = PaddingValues(horizontal = 5.dp)) {
                        Text("LEGENDAS", color = Color.White, fontSize = 9.sp)
                    }
                    DropdownMenu(expanded = subtitleMenu, onDismissRequest = { subtitleMenu = false }) {
                        DropdownMenuItem(text = { Text("Desativar legendas") },
                            onClick = { mediaPlayer.setSpuTrack(-1); subtitleMenu = false })
                        subtitleTracks.filter { it.id != -1 }.forEach { track ->
                            DropdownMenuItem(
                                text = { Text(track.name ?: "Legenda ${track.id}") },
                                onClick = { mediaPlayer.setSpuTrack(track.id); subtitleMenu = false }
                            )
                        }
                    }
                }
                Box {
                    TextButton(onClick = { aspectMenu = true }, contentPadding = PaddingValues(horizontal = 5.dp)) {
                        Text("TELA: ${selectedAspect.uppercase(java.util.Locale.ROOT)}",
                            color = Color.White, fontSize = 9.sp)
                    }
                    DropdownMenu(expanded = aspectMenu, onDismissRequest = { aspectMenu = false }) {
                        listOf("Original", "16:9", "4:3", "2.35:1").forEach { ratio ->
                            DropdownMenuItem(
                                text = { Text(ratio) },
                                onClick = {
                                    mediaPlayer.setAspectRatio(if (ratio == "Original") null else ratio)
                                    selectedAspect = ratio
                                    aspectMenu = false
                                    DiagnosticsLogger.record("LIBVLC_ASPECT_RATIO", "ratio=$ratio")
                                }
                            )
                        }
                    }
                }
            }
            Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .background(Color(0xE608101C)).padding(horizontal = 18.dp, vertical = 12.dp)) {
                Slider(value = seekValue,
                    onValueChange = { scrubbing = true; seekValue = it },
                    onValueChangeFinished = {
                        if (durationMs > 0L) {
                            val target = (seekValue * durationMs).toLong()
                            mediaPlayer.setTime(target)
                            positionMs = target
                        }
                        scrubbing = false
                    },
                    modifier = Modifier.fillMaxWidth().height(26.dp),
                    colors = SliderDefaults.colors(thumbColor = Color.White,
                        activeTrackColor = Color(0xFF63E4F2), inactiveTrackColor = Color(0x665D718C)))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(formatLibVlcPlaybackTime(if (scrubbing) (seekValue * durationMs).toLong() else positionMs),
                        color = Color.White, fontSize = 11.sp)
                    Spacer(Modifier.weight(1f))
                    IconButton(onClick = { mediaPlayer.setTime((mediaPlayer.getTime() - 10_000L).coerceAtLeast(0L)) }) {
                        Icon(Icons.Default.Replay10, "Voltar 10 segundos", tint = Color.White)
                    }
                    IconButton(onClick = { if (mediaPlayer.isPlaying) mediaPlayer.pause() else mediaPlayer.play() },
                        modifier = Modifier.background(Color(0xFF63E4F2), RoundedCornerShape(50))) {
                        Icon(if (playing) Icons.Default.Pause else Icons.Default.PlayArrow,
                            if (playing) "Pausar" else "Reproduzir", tint = Color(0xFF07121C))
                    }
                    IconButton(onClick = {
                        mediaPlayer.setTime((mediaPlayer.getTime() + 10_000L).coerceAtMost(durationMs))
                    }) { Icon(Icons.Default.Forward10, "Avançar 10 segundos", tint = Color.White) }
                    IconButton(
                        onClick = {
                            captureVideoViewFrame(context, videoLayout) { saved ->
                                Toast.makeText(
                                    context,
                                    if (saved) "Frame salvo em Imagens/CinemaFlow" else "Falha ao capturar o frame do LibVLC",
                                    Toast.LENGTH_SHORT
                                ).show()
                                DiagnosticsLogger.record("FRAME_CAPTURE", "backend=LibVLC; saved=$saved; iso=$isoMode")
                            }
                        },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(Icons.Default.PhotoCamera, "Capturar frame", tint = Color(0xFF63E4F2))
                    }
                    Spacer(Modifier.weight(1f))
                    Text(formatLibVlcPlaybackTime(durationMs), color = Color(0xFFB7C4D6), fontSize = 11.sp)
                }
                if (isoMode) {
                    Row(
                        Modifier.fillMaxWidth().padding(top = 4.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(onClick = {
                            val startedAt = android.os.SystemClock.elapsedRealtime()
                            DiagnosticsLogger.record(
                                "DVD_MENU_REQUEST",
                                "phase=button_pressed; backend=LibVLC; iso=$isoMode; cachedMenuTitleIndex=$dvdMenuTitleIndex; thread=${Thread.currentThread().name}; isPlaying=${runCatching { mediaPlayer.isPlaying }.getOrDefault(false)}; timeMs=${runCatching { mediaPlayer.getTime() }.getOrDefault(-1L)}"
                            )
                            val menuIndex = dvdMenuTitleIndex.takeIf { it >= 0 } ?: 0
                            if (runCatching { mediaPlayer.getTitles()?.isEmpty() != false }.getOrDefault(true)) {
                                DiagnosticsLogger.record("DVD_MENU_ABORT", "reason=no_cached_menu_title; noNativeCall=true")
                                Toast.makeText(context, "O LibVLC não identificou um título de menu neste DVD.", Toast.LENGTH_SHORT).show()
                            } else {
                                // Keep this operation deliberately minimal: the old code called
                                // setTitle(), then getChapters(), then setChapter() in quick succession.
                                // Some DVD navigation stacks crash in that second native transition.
                                DiagnosticsLogger.record("DVD_MENU_REQUEST", "phase=before_set_title; titleIndex=$menuIndex; elapsedMs=0")
                                try {
                                    mediaPlayer.setTitle(menuIndex)
                                    DiagnosticsLogger.record(
                                        "DVD_MENU_REQUEST",
                                        "phase=set_title_returned; titleIndex=$menuIndex; elapsedMs=${android.os.SystemClock.elapsedRealtime() - startedAt}; currentTitle=${runCatching { mediaPlayer.title }.getOrDefault(-1)}; currentChapter=${runCatching { mediaPlayer.chapter }.getOrDefault(-1)}"
                                    )
                                    status = "Solicitação de menu enviada • aguardando DVD"
                                    mainHandler.postDelayed({
                                        DiagnosticsLogger.record(
                                            "DVD_MENU_REQUEST",
                                            "phase=post_transition_probe; titleIndex=$menuIndex; elapsedMs=${android.os.SystemClock.elapsedRealtime() - startedAt}; isPlaying=${runCatching { mediaPlayer.isPlaying }.getOrDefault(false)}; timeMs=${runCatching { mediaPlayer.getTime() }.getOrDefault(-1L)}; currentTitle=${runCatching { mediaPlayer.title }.getOrDefault(-1)}; currentChapter=${runCatching { mediaPlayer.chapter }.getOrDefault(-1)}"
                                        )
                                        status = "Menu DVD • LibVLC"
                                    }, 900L)
                                } catch (t: Throwable) {
                                    DiagnosticsLogger.record(
                                        "DVD_MENU_EXCEPTION",
                                        "phase=set_title; type=${t.javaClass.name}; message=${t.message}; stack=${t.stackTrace.take(10).joinToString(" <- ")}"
                                    )
                                    Toast.makeText(context, "Falha ao solicitar o menu do DVD. Diagnóstico registrado.", Toast.LENGTH_LONG).show()
                                }
                            }
                        }) { Text("MENU DO DISCO", color = Color(0xFF63E4F2), fontSize = 10.sp) }
                    }
                }
            }
        }
    }
}



private data class MpegPsProbe(
    val durationMs: Long = 0L,
    val fileSize: Long = 0L,
    val firstPts: Long? = null,
    val lastPts: Long? = null
)

private fun probeMpegProgramStream(context: android.content.Context, uri: Uri): MpegPsProbe {
    return try {
        context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
            val size = Os.fstat(pfd.fileDescriptor).st_size
            if (size < 16L) return@use MpegPsProbe(fileSize = size)
            val stream = FileInputStream(pfd.fileDescriptor)
            val channel = stream.channel
            fun readWindow(offset: Long, count: Int): ByteArray {
                channel.position(offset.coerceAtLeast(0L))
                val buffer = ByteBuffer.allocate(count)
                while (buffer.hasRemaining() && channel.read(buffer) > 0) Unit
                return buffer.array().copyOf(buffer.position())
            }
            fun ptsValues(data: ByteArray): List<Long> {
                val values = ArrayList<Long>()
                var i = 0
                while (i + 14 < data.size) {
                    if (data[i] == 0.toByte() && data[i + 1] == 0.toByte() &&
                        data[i + 2] == 1.toByte()) {
                        val streamId = data[i + 3].toInt() and 0xFF
                        val pesStream = streamId in 0xC0..0xEF || streamId == 0xBD
                        if (pesStream && (data[i + 6].toInt() and 0xC0) == 0x80 &&
                            (data[i + 7].toInt() and 0x80) != 0 &&
                            (data[i + 9].toInt() and 1) == 1 &&
                            (data[i + 11].toInt() and 1) == 1 &&
                            (data[i + 13].toInt() and 1) == 1) {
                            val b0 = data[i + 9].toLong() and 0xFF
                            val b1 = data[i + 10].toLong() and 0xFF
                            val b2 = data[i + 11].toLong() and 0xFF
                            val b3 = data[i + 12].toLong() and 0xFF
                            val b4 = data[i + 13].toLong() and 0xFF
                            val pts = ((b0 and 0x0E) shl 29) or (b1 shl 22) or
                                ((b2 and 0xFE) shl 14) or (b3 shl 7) or ((b4 and 0xFE) shr 1)
                            values.add(pts)
                            i += 14
                            continue
                        }
                    }
                    i++
                }
                return values
            }
            // Scan smaller windows at each end to reduce VOB startup overhead.
            val windowSize = 512 * 1024
            val first = ptsValues(readWindow(0L, minOf(windowSize.toLong(), size).toInt()))
            val lastOffset = (size - windowSize).coerceAtLeast(0L)
            val last = ptsValues(readWindow(lastOffset, minOf(windowSize.toLong(), size).toInt()))
            val firstPts = first.minOrNull()
            val lastPts = last.maxOrNull()
            val durationTicks = if (firstPts != null && lastPts != null) {
                if (lastPts >= firstPts) lastPts - firstPts else (1L shl 33) - firstPts + lastPts
            } else 0L
            val duration = (durationTicks / 90L).takeIf { it in 1L..86_400_000L } ?: 0L
            MpegPsProbe(duration, size, firstPts, lastPts)
        } ?: MpegPsProbe()
    } catch (_: Throwable) {
        MpegPsProbe()
    }
}

private fun probeIsoImage(context: android.content.Context, uri: Uri): String {
    return try {
        context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
            val size = Os.fstat(pfd.fileDescriptor).st_size
            val stream = FileInputStream(pfd.fileDescriptor)
            val channel = stream.channel
            channel.position(32769L)
            fun readAt(offset: Long, count: Int): ByteArray {
                channel.position(offset.coerceAtLeast(0L))
                val buffer = ByteBuffer.allocate(count)
                while (buffer.hasRemaining() && channel.read(buffer) > 0) Unit
                return buffer.array().copyOf(buffer.position())
            }
            fun u16(data: ByteArray, offset: Int): Int =
                if (offset + 1 < data.size) (data[offset].toInt() and 0xFF) or
                    ((data[offset + 1].toInt() and 0xFF) shl 8) else 0
            fun u32(data: ByteArray, offset: Int): Long =
                if (offset + 3 < data.size) (data[offset].toLong() and 0xFF) or
                    ((data[offset + 1].toLong() and 0xFF) shl 8) or
                    ((data[offset + 2].toLong() and 0xFF) shl 16) or
                    ((data[offset + 3].toLong() and 0xFF) shl 24) else 0L

            val pvdBytes = readAt(16L * 2048L, 2048)
            val pvd = if (pvdBytes.size >= 6) String(pvdBytes, 1, 5, Charsets.US_ASCII) else ""
            val anchor = readAt(256L * 2048L, 16)
            val udfAnchor = u16(anchor, 0) == 2
            val vrs = readAt(16L * 2048L, 32 * 2048)
            val vrsText = String(vrs, Charsets.ISO_8859_1)
            val udfRecognized = vrsText.contains("NSR02") || vrsText.contains("NSR03")
            var videoTs = false
            if (pvdBytes.size >= 190) {
                val rootRecordOffset = 156
                val rootExtent = u32(pvdBytes, rootRecordOffset + 2)
                val rootLength = u32(pvdBytes, rootRecordOffset + 10).coerceIn(0L, 2L * 1024L * 1024L)
                if (rootExtent > 0 && rootLength > 0) {
                    val root = readAt(rootExtent * 2048L, rootLength.toInt())
                    var cursor = 0
                    while (cursor < root.size) {
                        val recordLength = root[cursor].toInt() and 0xFF
                        if (recordLength == 0) {
                            cursor = ((cursor / 2048) + 1) * 2048
                            continue
                        }
                        if (recordLength < 34 || cursor + recordLength > root.size) break
                        val nameLength = root[cursor + 32].toInt() and 0xFF
                        if (nameLength > 0 && cursor + 33 + nameLength <= root.size) {
                            val entryName = String(root, cursor + 33, nameLength, Charsets.US_ASCII)
                                .substringBefore(';').trimEnd('.').uppercase(java.util.Locale.ROOT)
                            if (entryName == "VIDEO_TS") videoTs = true
                        }
                        cursor += recordLength
                    }
                }
            }
            "fileSize=$size; iso9660Pvd=${pvd == "CD001"}; pvdSignature=$pvd; udfAnchor=$udfAnchor; udfRecognized=$udfRecognized; videoTsDirectory=$videoTs; seekable=true"
        } ?: "descriptor=unavailable"
    } catch (t: Throwable) {
        "probeError=${t.javaClass.simpleName}:${t.message}"
    }
}

private fun formatLibVlcPlaybackTime(milliseconds: Long): String {
    val totalSeconds = milliseconds.coerceAtLeast(0L) / 1000L
    val seconds = totalSeconds % 60
    val minutes = (totalSeconds / 60) % 60
    val hours = totalSeconds / 3600
    return if (hours > 0) String.format(java.util.Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
    else String.format(java.util.Locale.US, "%02d:%02d", minutes, seconds)
}
