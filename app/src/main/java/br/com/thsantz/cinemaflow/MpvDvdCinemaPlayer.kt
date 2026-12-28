package br.com.thsantz.cinemaflow

import android.app.Activity
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.view.SurfaceHolder
import android.view.MotionEvent
import android.view.SurfaceView
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Menu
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

    LaunchedEffect(controls, playing, loaded) {
        if (controls && playing && loaded) {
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
                override fun eventProperty(property: String) {}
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
                        mpv.setOptionString("hwdec", "mediacodec-copy")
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
                        mpv.attachSurface(holder.surface)
                        engine = mpv
                        val input = if (isoMode) "dvd://" else directFdInput
                        mpv.command(arrayOf("loadfile", input))
                        status = if (isoMode) "Abrindo título principal do DVD…" else "Abrindo VOB…"
                        DiagnosticsLogger.record("MPV_DVD_OPEN", "iso=" + isoMode + "; input=" + input + "; dvdDevice=" + (if (isoMode) path else "n/a") + "; directFd=true")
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
                        val nx = (event.x / view.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                        val ny = (event.y / view.height.coerceAtLeast(1)).coerceIn(0f, 1f)
                        when (event.actionMasked) {
                            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE ->
                                engine?.command(arrayOf("discnav", "mouse-move", nx.toString(), ny.toString()))
                            MotionEvent.ACTION_UP ->
                                engine?.command(arrayOf("discnav", "mouse-click", nx.toString(), ny.toString()))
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
                IconButton(onClick = onBack) {
                    Icon(Icons.Default.ArrowBack, "Voltar", tint = Color.White)
                }
                Column(Modifier.weight(1f)) {
                    Text("CINEMAFLOW • DVD", color = Color(0xFF63E4F2), fontSize = 10.sp)
                    Text(status, color = Color.LightGray, fontSize = 10.sp)
                }
                if (isoMode) {
                    TextButton(
                        onClick = {
                            runCatching {
                                engine?.command(arrayOf("discnav", "menu"))
                                dvdNavigationVisible = true
                                DiagnosticsLogger.record("MPV_DVD_MENU_REQUEST", "action=discnav menu; iso=true")
                            }.onFailure {
                                DiagnosticsLogger.record("MPV_DVD_MENU_ERROR", it.stackTraceToString())
                                status = "Não foi possível abrir o menu do DVD"
                            }
                        },
                        enabled = loaded
                    ) {
                        Icon(Icons.Default.Menu, "Ir para o menu do DVD", tint = Color(0xFF63E4F2))
                        Spacer(Modifier.width(4.dp))
                        Text("MENU", color = Color(0xFF63E4F2), fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    }
                }
                Text(if (isoMode) "DVD" else "VOB", color = Color(0xFF63E4F2), fontSize = 11.sp)
            }
            if (isoMode && dvdNavigationVisible) {
                Column(
                    Modifier.align(Alignment.CenterEnd).padding(end = 18.dp)
                        .background(Color(0xD908101C), RoundedCornerShape(20.dp))
                        .padding(10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text("NAVEGAÇÃO DVD", color = Color(0xFF63E4F2), fontSize = 9.sp, fontWeight = FontWeight.Bold)
                    IconButton(onClick = { engine?.command(arrayOf("discnav", "up")) }, enabled = loaded) {
                        Icon(Icons.Default.KeyboardArrowUp, "DVD para cima", tint = Color.White)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { engine?.command(arrayOf("discnav", "left")) }, enabled = loaded) {
                            Icon(Icons.Default.KeyboardArrowLeft, "DVD para esquerda", tint = Color.White)
                        }
                        IconButton(
                            onClick = { engine?.command(arrayOf("discnav", "select")) },
                            enabled = loaded,
                            modifier = Modifier.size(48.dp).background(Color(0xFF63E4F2), RoundedCornerShape(50))
                        ) {
                            Icon(Icons.Default.Check, "Confirmar opção do DVD", tint = Color(0xFF07121C))
                        }
                        IconButton(onClick = { engine?.command(arrayOf("discnav", "right")) }, enabled = loaded) {
                            Icon(Icons.Default.KeyboardArrowRight, "DVD para direita", tint = Color.White)
                        }
                    }
                    IconButton(onClick = { engine?.command(arrayOf("discnav", "down")) }, enabled = loaded) {
                        Icon(Icons.Default.KeyboardArrowDown, "DVD para baixo", tint = Color.White)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(onClick = { engine?.command(arrayOf("discnav", "prev")) }, enabled = loaded) {
                            Text("VOLTAR", color = Color.White, fontSize = 9.sp)
                        }
                        TextButton(onClick = { engine?.command(arrayOf("discnav", "menu")) }, enabled = loaded) {
                            Text("MENU", color = Color(0xFF63E4F2), fontSize = 9.sp)
                        }
                    }
                }
            }
            Row(
                Modifier.align(Alignment.Center).background(Color(0x99070B14), RoundedCornerShape(50))
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(26.dp)
            ) {
                IconButton(
                    onClick = { engine?.command(arrayOf("seek", "-10", "relative")) },
                    enabled = loaded
                ) {
                    Icon(Icons.Default.Replay10, "Voltar 10 segundos", tint = Color.White, modifier = Modifier.size(34.dp))
                }
                IconButton(
                    onClick = { engine?.setPropertyBoolean("pause", playing) },
                    enabled = loaded,
                    modifier = Modifier.size(58.dp).background(Color(0xFF63E4F2), RoundedCornerShape(50))
                ) {
                    Icon(if (playing) Icons.Default.Pause else Icons.Default.PlayArrow,
                        if (playing) "Pausar" else "Reproduzir", tint = Color(0xFF07121C),
                        modifier = Modifier.size(34.dp))
                }
                IconButton(
                    onClick = { engine?.command(arrayOf("seek", "10", "relative")) },
                    enabled = loaded
                ) {
                    Icon(Icons.Default.Forward10, "Avançar 10 segundos", tint = Color.White, modifier = Modifier.size(34.dp))
                }
            }
            Column(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                    .background(Color(0xF20A101C))
                    .padding(start = 22.dp, end = 22.dp, top = 16.dp, bottom = 12.dp)
            ) {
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
                        TextButton(onClick = { audioMenu = true }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) {
                            Text("ÁUDIO", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        }
                        DropdownMenu(expanded = audioMenu, onDismissRequest = { audioMenu = false }) {
                            DropdownMenuItem(text = { Text("Próxima faixa") }, onClick = {
                                engine?.command(arrayOf("cycle", "audio")); audioMenu = false
                            })
                            DropdownMenuItem(text = { Text("Faixa anterior") }, onClick = {
                                engine?.command(arrayOf("cycle", "audio", "down")); audioMenu = false
                            })
                        }
                    }
                    Box {
                        TextButton(onClick = { subtitleMenu = true }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) {
                            Text("LEGENDAS", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        }
                        DropdownMenu(expanded = subtitleMenu, onDismissRequest = { subtitleMenu = false }) {
                            DropdownMenuItem(text = { Text("Desativar legendas") }, onClick = {
                                engine?.command(arrayOf("set", "sid", "no")); subtitleMenu = false
                            })
                            DropdownMenuItem(text = { Text("Próxima faixa") }, onClick = {
                                engine?.command(arrayOf("cycle", "sid")); subtitleMenu = false
                            })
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
    }
}

private fun formatDvdTime(seconds: Float): String {
    val total = seconds.toInt().coerceAtLeast(0)
    return String.format(Locale.ROOT, "%02d:%02d", total / 60, total % 60)
}
