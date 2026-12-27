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
 * Main playback surface backed by LibVLC. Audio bitstreams are decoded by VLC;
 * passthrough is disabled in LibVlcPlaybackEngine so Android receives PCM.
 */
@Composable
internal fun LibVlcCinemaPlayer(uri: Uri, onBack: () -> Unit, onError: (String) -> Unit) {
    val context = LocalContext.current
    var engine by remember(uri) { mutableStateOf<LibVlcPlaybackEngine?>(null) }
    var playing by remember(uri) { mutableStateOf(false) }
    var position by remember(uri) { mutableLongStateOf(0L) }
    var duration by remember(uri) { mutableLongStateOf(0L) }
    var audioTracks by remember(uri) { mutableStateOf(emptyList<Pair<Int, String>>()) }
    var subtitleTracks by remember(uri) { mutableStateOf(emptyList<Pair<Int, String>>()) }
    var selectedAudio by remember(uri) { mutableIntStateOf(-1) }
    var selectedSubtitle by remember(uri) { mutableIntStateOf(-1) }
    var rate by remember(uri) { mutableFloatStateOf(1f) }
    var controls by remember { mutableStateOf(true) }

    DisposableEffect(uri) {
        val playback = runCatching {
            LibVlcPlaybackEngine(context) { event ->
                DiagnosticsLogger.record("LIBVLC_EVENT", "event=$event; uri=$uri")
            }
        }.getOrElse {
            onError("Não foi possível inicializar o LibVLC: ${it.message}")
            return@DisposableEffect onDispose { }
        }
        engine = playback
        onDispose {
            DiagnosticsLogger.record("LIBVLC_RELEASE", "uri=$uri")
            playback.release()
            engine = null
        }
    }

    LaunchedEffect(engine, uri) {
        val current = engine ?: return@LaunchedEffect
        runCatching {
            current.play(uri)
            DiagnosticsLogger.record("LIBVLC_PLAY", "uri=$uri; audioPassthrough=false; softwareAudioPreferred=true")
        }.onFailure {
            DiagnosticsLogger.record("LIBVLC_PLAY_ERROR", it.stackTraceToString())
            onError("Falha ao abrir vídeo no LibVLC: ${it.message}")
        }
        while (true) {
            position = current.player.time.coerceAtLeast(0L)
            duration = current.player.length.coerceAtLeast(0L)
            playing = current.player.isPlaying
            audioTracks = current.audioTracks()
            subtitleTracks = current.subtitleTracks()
            delay(500)
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            factory = { viewContext ->
                VLCVideoLayout(viewContext).also { layout -> engine?.attach(layout) }
            },
            update = { layout -> if (layout.isAttachedToWindow) Unit else engine?.attach(layout) },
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
                    onValueChangeFinished = { engine?.seekTo(position) }
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceEvenly) {
                    IconButton(onClick = { engine?.seekTo((position - 10_000L).coerceAtLeast(0L)) }) {
                        Icon(Icons.Default.Replay10, "Voltar 10 segundos", tint = Color.White)
                    }
                    IconButton(onClick = {
                        if (playing) engine?.pause() else engine?.resume()
                        playing = !playing
                    }) {
                        Icon(if (playing) Icons.Default.Pause else Icons.Default.PlayArrow,
                            if (playing) "Pausar" else "Reproduzir", tint = Color(0xFF63E4F2))
                    }
                    IconButton(onClick = { engine?.seekTo((position + 10_000L).coerceAtMost(duration)) }) {
                        Icon(Icons.Default.Forward10, "Avançar 10 segundos", tint = Color.White)
                    }
                    var speedExpanded by remember { mutableStateOf(false) }
                    Box {
                        TextButton(onClick = { speedExpanded = true }) {
                            Text("${rate}x", color = Color.White)
                        }
                        DropdownMenu(expanded = speedExpanded, onDismissRequest = { speedExpanded = false }) {
                            listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f).forEach { value ->
                                DropdownMenuItem(text = { Text("${value}x") }, onClick = {
                                    rate = value
                                    engine?.setRate(value)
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
                                    engine?.selectAudioTrack(id); selectedAudio = id; audioExpanded = false
                                    DiagnosticsLogger.record("LIBVLC_AUDIO_TRACK", "id=$id; name=$name")
                                })
                            }
                            if (audioTracks.isEmpty()) DropdownMenuItem(text = { Text("Nenhuma faixa listada") }, onClick = { audioExpanded = false })
                        }
                    }
                    Box {
                        TextButton(onClick = { subtitleExpanded = true }) { Text("LEGENDAS ${subtitleTracks.size}", color = Color.White) }
                        DropdownMenu(expanded = subtitleExpanded, onDismissRequest = { subtitleExpanded = false }) {
                            DropdownMenuItem(text = { Text("Desativar legendas") }, onClick = {
                                engine?.selectSubtitleTrack(-1); selectedSubtitle = -1; subtitleExpanded = false
                            })
                            subtitleTracks.forEach { (id, name) ->
                                DropdownMenuItem(text = { Text(name) }, onClick = {
                                    engine?.selectSubtitleTrack(id); selectedSubtitle = id; subtitleExpanded = false
                                    DiagnosticsLogger.record("LIBVLC_SUBTITLE_TRACK", "id=$id; name=$name")
                                })
                            }
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    Text(if (duration > 0) "${position / 1000}s / ${duration / 1000}s" else "Carregando…",
                        color = Color(0xFF9BAAC2), fontSize = 10.sp)
                }
                Text("Áudio decodificado pelo LibVLC • passthrough desativado • saída PCM quando suportada",
                    color = Color(0xFF8DA6C2), fontSize = 9.sp)
            }
        } else {
            TextButton(onClick = { controls = true }, modifier = Modifier.align(Alignment.BottomCenter)) {
                Text("Mostrar controles", color = Color.White)
            }
        }
    }
}
