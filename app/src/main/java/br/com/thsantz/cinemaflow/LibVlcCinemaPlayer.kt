package br.com.thsantz.cinemaflow

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import org.videolan.libvlc.util.VLCVideoLayout

/**
 * LibVLC playback surface. Playback is deliberately gated on successful attachment
 * of VLCVideoLayout; starting the native player before the video surface exists can
 * leave playback in a broken/black state on some Android devices.
 */
@Composable
internal fun LibVlcCinemaPlayer(uri: Uri, onBack: () -> Unit, onError: (String) -> Unit) {
    val context = LocalContext.current
    val engine = remember(uri) {
        LibVlcPlaybackEngine(context) { eventType ->
            DiagnosticsLogger.record("LIBVLC_EVENT", "type=$eventType; uri=$uri")
        }
    }
    var videoAttached by remember(uri) { mutableStateOf(false) }
    var playing by remember(uri) { mutableStateOf(false) }
    var position by remember(uri) { mutableLongStateOf(0L) }
    var duration by remember(uri) { mutableLongStateOf(0L) }
    var audioTracks by remember(uri) { mutableStateOf(emptyList<Pair<Int, String>>()) }
    var subtitleTracks by remember(uri) { mutableStateOf(emptyList<Pair<Int, String>>()) }
    var rate by remember(uri) { mutableFloatStateOf(1f) }
    var controls by remember { mutableStateOf(true) }

    DisposableEffect(engine) {
        onDispose {
            DiagnosticsLogger.record("LIBVLC_RELEASE", "uri=$uri; attached=$videoAttached")
            engine.release()
        }
    }

    LaunchedEffect(engine, uri, videoAttached) {
        if (!videoAttached) return@LaunchedEffect
        val current = engine
        var lastAudioTracks: List<Pair<Int, String>>? = null
        var lastSubtitleTracks: List<Pair<Int, String>>? = null
        runCatching {
            DiagnosticsLogger.record("LIBVLC_PLAY_REQUEST", "uri=$uri; surfaceAttached=true; audioPassthrough=false")
            current.play(uri)
            DiagnosticsLogger.record("LIBVLC_PLAY", "uri=$uri; surfaceAttached=true; softwareAudioPreferred=true")
        }.onFailure {
            DiagnosticsLogger.record("LIBVLC_PLAY_ERROR", it.stackTraceToString())
            onError("Falha ao iniciar reprodução: ${it.message ?: it.javaClass.simpleName}")
            return@LaunchedEffect
        }
        while (true) {
            position = current.player.time.coerceAtLeast(0L)
            duration = current.player.length.coerceAtLeast(0L)
            playing = current.player.isPlaying
            val newAudioTracks = current.audioTracks()
            val newSubtitleTracks = current.subtitleTracks()
            audioTracks = newAudioTracks
            subtitleTracks = newSubtitleTracks
            if (newAudioTracks != lastAudioTracks) {
                DiagnosticsLogger.record("LIBVLC_AUDIO_TRACKS", "count=${newAudioTracks.size}; tracks=${newAudioTracks.joinToString { "${it.first}:${it.second}" }}")
                lastAudioTracks = newAudioTracks
            }
            if (newSubtitleTracks != lastSubtitleTracks) {
                DiagnosticsLogger.record("LIBVLC_SUBTITLE_TRACKS", "count=${newSubtitleTracks.size}; tracks=${newSubtitleTracks.joinToString { "${it.first}:${it.second}" }}")
                lastSubtitleTracks = newSubtitleTracks
            }
            delay(500)
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            factory = { viewContext ->
                VLCVideoLayout(viewContext).also { layout ->
                    runCatching { engine.attach(layout) }
                        .onSuccess {
                            DiagnosticsLogger.record("LIBVLC_SURFACE_ATTACHED", "uri=$uri")
                            videoAttached = true
                        }
                        .onFailure {
                            DiagnosticsLogger.record("LIBVLC_ATTACH_ERROR", it.stackTraceToString())
                            onError("Falha ao conectar a tela de vídeo: ${it.message ?: it.javaClass.simpleName}")
                        }
                }
            },
            modifier = Modifier.fillMaxSize()
        )
        if (controls) {
            Column(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                    .background(Color(0xE80A101C), RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
                    .padding(horizontal = 18.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("CINEMAFLOW • VLC", color = Color(0xFF63E4F2), fontSize = 11.sp)
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = onBack) { Text("FECHAR", color = Color.White) }
                }
                Slider(
                    value = if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f,
                    onValueChange = { if (duration > 0) position = (it * duration).toLong() },
                    onValueChangeFinished = { engine.seekTo(position) }
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceEvenly) {
                    IconButton(onClick = { engine.seekTo((position - 10_000L).coerceAtLeast(0L)) }) {
                        Icon(Icons.Default.Replay10, "Voltar 10 segundos", tint = Color.White)
                    }
                    IconButton(onClick = {
                        if (playing) engine.pause() else engine.resume()
                        playing = !playing
                    }) {
                        Icon(if (playing) Icons.Default.Pause else Icons.Default.PlayArrow,
                            if (playing) "Pausar" else "Reproduzir", tint = Color(0xFF63E4F2))
                    }
                    IconButton(onClick = { engine.seekTo((position + 10_000L).coerceAtMost(duration)) }) {
                        Icon(Icons.Default.Forward10, "Avançar 10 segundos", tint = Color.White)
                    }
                    var speedExpanded by remember { mutableStateOf(false) }
                    Box {
                        TextButton(onClick = { speedExpanded = true }) { Text("${rate}x", color = Color.White) }
                        DropdownMenu(expanded = speedExpanded, onDismissRequest = { speedExpanded = false }) {
                            listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f).forEach { value ->
                                DropdownMenuItem(text = { Text("${value}x") }, onClick = {
                                    rate = value
                                    engine.setRate(value)
                                    speedExpanded = false
                                })
                            }
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    var audioExpanded by remember { mutableStateOf(false) }
                    var subtitleExpanded by remember { mutableStateOf(false) }
                    Box {
                        TextButton(onClick = { audioExpanded = true }) { Text("ÁUDIO ${audioTracks.size}", color = Color.White) }
                        DropdownMenu(expanded = audioExpanded, onDismissRequest = { audioExpanded = false }) {
                            audioTracks.forEach { (id, name) ->
                                DropdownMenuItem(text = { Text(name) }, onClick = {
                                    engine.selectAudioTrack(id)
                                    audioExpanded = false
                                    DiagnosticsLogger.record("LIBVLC_AUDIO_TRACK_SELECTED", "id=$id; name=$name")
                                })
                            }
                            if (audioTracks.isEmpty()) DropdownMenuItem(text = { Text("Nenhuma faixa listada") }, onClick = { audioExpanded = false })
                        }
                    }
                    Box {
                        TextButton(onClick = { subtitleExpanded = true }) { Text("LEGENDAS ${subtitleTracks.size}", color = Color.White) }
                        DropdownMenu(expanded = subtitleExpanded, onDismissRequest = { subtitleExpanded = false }) {
                            DropdownMenuItem(text = { Text("Desativar legendas") }, onClick = {
                                engine.selectSubtitleTrack(-1)
                                subtitleExpanded = false
                            })
                            subtitleTracks.forEach { (id, name) ->
                                DropdownMenuItem(text = { Text(name) }, onClick = {
                                    engine.selectSubtitleTrack(id)
                                    subtitleExpanded = false
                                    DiagnosticsLogger.record("LIBVLC_SUBTITLE_SELECTED", "id=$id; name=$name")
                                })
                            }
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    Text(if (duration > 0) "${position / 1000}s / ${duration / 1000}s" else "Conectando vídeo…",
                        color = Color(0xFF9BAAC2), fontSize = 10.sp)
                }
                Text("Áudio decodificado pelo LibVLC • passthrough desativado • PCM quando suportado",
                    color = Color(0xFF8DA6C2), fontSize = 9.sp)
            }
        } else {
            TextButton(onClick = { controls = true }, modifier = Modifier.align(Alignment.BottomCenter)) {
                Text("Mostrar controles", color = Color.White)
            }
        }
    }
}
