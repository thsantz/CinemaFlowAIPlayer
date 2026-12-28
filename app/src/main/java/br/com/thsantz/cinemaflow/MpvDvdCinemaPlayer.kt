package br.com.thsantz.cinemaflow

import android.app.Activity
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import dev.jdtech.mpv.MPVLib
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

/** DVD-focused libmpv backend. The pinned AAR includes libdvdnav and libdvdread. */
@Composable
internal fun MpvDvdCinemaPlayer(
    uri: Uri,
    isoMode: Boolean,
    onBack: () -> Unit,
    onError: (String) -> Unit
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val main = remember { Handler(Looper.getMainLooper()) }
    val surface = remember { SurfaceView(context) }
    var descriptor by remember(uri) { mutableStateOf<ParcelFileDescriptor?>(null) }
    var engine by remember { mutableStateOf<MPVLib?>(null) }
    var loaded by remember(uri) { mutableStateOf(false) }
    var playing by remember(uri) { mutableStateOf(false) }
    var position by remember(uri) { mutableFloatStateOf(0f) }
    var duration by remember(uri) { mutableFloatStateOf(0f) }
    var status by remember(uri) { mutableStateOf("Preparando mpv DVD…") }
    var controls by remember { mutableStateOf(true) }

    LaunchedEffect(uri) {
        descriptor = withContext(Dispatchers.IO) {
            context.contentResolver.openFileDescriptor(uri, "r")
        }
        DiagnosticsLogger.record("MPV_DVD_FD", "opened=" + (descriptor != null) + "; iso=" + isoMode + "; direct=true")
    }

    DisposableEffect(uri, descriptor, surface, activity) {
        val fd = descriptor
        val host = activity
        if (fd == null || host == null) {
            onDispose { }
        } else {
            val path = "/proc/self/fd/" + fd.fd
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
                            "time-pos" -> position = value.toFloat().coerceAtLeast(0f)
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
        AndroidView(factory = { surface }, modifier = Modifier.fillMaxSize())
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
                    Text("CINEMAFLOW • MPV DVD", color = Color(0xFF63E4F2), fontSize = 10.sp)
                    Text(status, color = Color.LightGray, fontSize = 10.sp)
                }
                Text(if (isoMode) "DVD" else "VOB", color = Color(0xFF63E4F2), fontSize = 11.sp)
            }
            Column(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                    .background(Color(0xD908101C)).padding(horizontal = 16.dp, vertical = 10.dp)
            ) {
                Slider(
                    value = if (duration > 0f) (position / duration).coerceIn(0f, 1f) else 0f,
                    onValueChange = { fraction -> if (duration > 0f) position = fraction * duration },
                    onValueChangeFinished = {
                        if (duration > 0f) engine?.command(arrayOf("seek", position.toString(), "absolute"))
                    },
                    enabled = loaded && duration > 0f
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = {
                        engine?.setPropertyBoolean("pause", playing)
                    }) {
                        Icon(if (playing) Icons.Default.Pause else Icons.Default.PlayArrow,
                            if (playing) "Pausar" else "Reproduzir", tint = Color.White)
                    }
                    Text(
                        String.format(Locale.ROOT, "%02d:%02d / %02d:%02d",
                            (position / 60).toInt(), (position % 60).toInt(),
                            (duration / 60).toInt(), (duration % 60).toInt()),
                        color = Color.White, fontSize = 11.sp
                    )
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { controls = false }) { Text("OCULTAR", color = Color(0xFF63E4F2)) }
                }
            }
        } else {
            TextButton(onClick = { controls = true }, modifier = Modifier.align(Alignment.Center)) {
                Text("CONTROLES", color = Color.White)
            }
        }
    }
}
