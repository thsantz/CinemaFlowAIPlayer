package br.com.thsantz.cinemaflow

import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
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
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.util.VLCVideoLayout

/** Fallback backend for files that Media3 cannot decode, plus direct DVD ISO/VOB playback. */
@Composable
internal fun LibVlcCinemaPlayer(uri: Uri, isoMode: Boolean = false, onBack: () -> Unit, onError: (String) -> Unit) {
    val context = LocalContext.current
    val activity = context as? ComponentActivity
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    var videoLayout by remember { mutableStateOf<VLCVideoLayout?>(null) }
    var controlsVisible by remember { mutableStateOf(false) }
    var playing by remember { mutableStateOf(false) }
    var buffering by remember { mutableStateOf(true) }
    var positionMs by remember(uri) { mutableLongStateOf(0L) }
    var durationMs by remember(uri) { mutableLongStateOf(0L) }
    var seekValue by remember(uri) { mutableFloatStateOf(0f) }
    var scrubbing by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("Iniciando mecanismo alternativo…") }
    var audioTracks by remember(uri) { mutableStateOf<List<MediaPlayer.TrackDescription>>(emptyList()) }
    var subtitleTracks by remember(uri) { mutableStateOf<List<MediaPlayer.TrackDescription>>(emptyList()) }
    var audioMenu by remember { mutableStateOf(false) }
    var subtitleMenu by remember { mutableStateOf(false) }

    val libVlc = remember(context) {
        LibVLC(context, arrayListOf("--no-video-title-show", "--file-caching=1000", "--network-caching=1500"))
    }
    val mediaPlayer = remember(libVlc) { MediaPlayer(libVlc) }
    val isoDescriptor = remember(uri) { AtomicReference<ParcelFileDescriptor?>(null) }

    DisposableEffect(uri) {
        onDispose { runCatching { isoDescriptor.getAndSet(null)?.close() } }
    }

    DisposableEffect(activity) {
        val window = activity?.window
        val wasKeepingOn = window?.attributes?.flags?.and(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) != 0
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { if (wasKeepingOn != true) window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }

    DisposableEffect(mediaPlayer, uri) {
        val listener = MediaPlayer.EventListener { event ->
            mainHandler.post {
                when (event.type) {
                    MediaPlayer.Event.Opening, MediaPlayer.Event.Buffering -> {
                        buffering = true
                        status = "Carregando mídia…"
                    }
                    MediaPlayer.Event.Playing -> {
                        buffering = false
                        playing = true
                        status = "LibVLC ativo • decodificação alternativa"
                        audioTracks = runCatching { mediaPlayer.getAudioTracks()?.toList() ?: emptyList() }.getOrDefault(emptyList())
                        subtitleTracks = runCatching { mediaPlayer.getSpuTracks()?.toList() ?: emptyList() }.getOrDefault(emptyList())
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
                        DiagnosticsLogger.record("LIBVLC_ERROR", "uri=$uri; event=EncounteredError")
                        onError("O mecanismo alternativo também não conseguiu abrir este arquivo. Consulte o relatório de diagnóstico.")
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
        }
    }

    LaunchedEffect(videoLayout, uri) {
        val layout = videoLayout ?: return@LaunchedEffect
        try {
            // Compose may recreate AndroidView while the remembered LibVLC player survives.
            // Always detach any previous VLCVideoLayout before binding the new surface.
            runCatching { mediaPlayer.detachViews() }
            mediaPlayer.attachViews(layout, null, true, false)
            // Use LibVLC's native FileDescriptor input for SAF content:// URIs.
            // Passing content:// directly to nativeNewFromLocation is not supported by
            // every Android document provider and was throwing IllegalStateException.
            val descriptor = context.contentResolver.openFileDescriptor(uri, "r")
                ?: error("O provedor não disponibilizou acesso ao arquivo.")
            val media = try {
                // DVD navigation and MPEG-PS seeking both require a seekable source.
                Os.lseek(descriptor.fileDescriptor, 0L, OsConstants.SEEK_SET)
                isoDescriptor.set(descriptor)
                DiagnosticsLogger.record(
                    if (isoMode) "DVD_ISO_DIRECT" else "LIBVLC_FD_INPUT",
                    "seekable=true; extraction=false; fd=" + descriptor.fd + "; isoMode=" + isoMode
                )
                Media(libVlc, descriptor.fileDescriptor)
            } catch (t: Throwable) {
                descriptor.close()
                throw IllegalStateException(
                    if (isoMode) "Não foi possível entregar o ISO diretamente ao LibVLC."
                    else "Não foi possível entregar o arquivo ao LibVLC.",
                    t
                )
            }
            try {
                if (isoMode) {
                    // Let VLC's DVD demuxer inspect the ISO image from the seekable FD.
                    media.addOption(":demux=dvdnav")
                    media.addOption(":dvdnav-caching=1000")
                }
                mediaPlayer.setMedia(media)
            } finally { media.release() }
            mediaPlayer.play()
            DiagnosticsLogger.record("LIBVLC_OPEN", "uri=$uri; isoMode=$isoMode; directRead=$isoMode; videoLayoutAttached=true")
        } catch (t: Throwable) {
            DiagnosticsLogger.record("LIBVLC_OPEN_ERROR", "uri=$uri; ${t.stackTraceToString()}")
            onError("Falha ao iniciar LibVLC: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    LaunchedEffect(mediaPlayer) {
        while (true) {
            runCatching {
                val length = mediaPlayer.getLength().coerceAtLeast(0L)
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

    Box(Modifier.fillMaxSize().background(Color.Black).pointerInput(Unit) {
        detectTapGestures { controlsVisible = !controlsVisible }
    }) {
        AndroidView(
            factory = { viewContext -> VLCVideoLayout(viewContext).also { videoLayout = it } },
            modifier = Modifier.fillMaxSize(),
            onRelease = { view ->
                // Release the native surface before Compose disposes/replaces its AndroidView.
                runCatching { mediaPlayer.detachViews() }
                if (videoLayout === view) videoLayout = null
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
                    Spacer(Modifier.weight(1f))
                    Text(formatLibVlcPlaybackTime(durationMs), color = Color(0xFFB7C4D6), fontSize = 11.sp)
                }
            }
        }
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
