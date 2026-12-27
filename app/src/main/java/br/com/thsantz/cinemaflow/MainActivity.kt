package br.com.thsantz.cinemaflow

import android.net.Uri
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.platform.LocalContext
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import io.github.ivorisnoob.smoothmotion.media3.FrameInterpolationStatus
import io.github.ivorisnoob.smoothmotion.media3.SmoothMotion
import io.github.ivorisnoob.smoothmotion.media3.SmoothMotionConfig
import io.github.ivorisnoob.smoothmotion.ui.bindSmoothMotion
import io.github.ivorisnoob.smoothmotion.ui.unbindSmoothMotion
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = android.graphics.Color.rgb(8, 13, 22)
        window.navigationBarColor = android.graphics.Color.rgb(8, 13, 22)
        setContent { CinemaFlowApp() }
    }
}

@Composable
private fun CinemaFlowApp() {
    val context = LocalContext.current
    var videoUri by remember { mutableStateOf<Uri?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var motionEnabled by remember { mutableStateOf(true) }
    val motionSupported = remember(context) { SmoothMotion.isSupported(context) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            videoUri = uri
            errorMessage = null
        }
    }
    MaterialTheme(colorScheme = darkColorScheme(
        primary = Color(0xFF77D8FF), secondary = Color(0xFFB5A1FF),
        background = Color(0xFF080D16), surface = Color(0xFF121B2A)
    )) {
        if (videoUri == null) {
            HomeScreen(
                onOpen = { picker.launch(arrayOf("video/*")) },
                errorMessage = errorMessage,
                motionSupported = motionSupported
            )
        } else {
            BackHandler { videoUri = null }
            CinemaPlayer(uri = videoUri!!, motionEnabled = motionEnabled, motionSupported = motionSupported,
                onMotionEnabledChange = { motionEnabled = it }, onBack = { videoUri = null },
                onError = { errorMessage = it; videoUri = null })
        }
    }
}

@Composable
private fun HomeScreen(onOpen: () -> Unit, errorMessage: String?, motionSupported: Boolean) {
    val context = LocalContext.current
    val profile = remember { DeviceProfile.read(context) }
    val bg = Color(0xFF080D16)
    Box(Modifier.fillMaxSize().background(
        Brush.verticalGradient(listOf(Color(0xFF172A43), bg, Color(0xFF080D16)))
    )) {
        Column(
            Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()
                .padding(horizontal = 24.dp, vertical = 22.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Movie, null, tint = Color(0xFF77D8FF), modifier = Modifier.size(34.dp))
                Spacer(Modifier.width(10.dp))
                Column {
                    Text("CINEMAFLOW", fontSize = 22.sp, fontWeight = FontWeight.Black, letterSpacing = 2.sp)
                    Text("AI PLAYER  •  0.4.0", color = Color.LightGray, fontSize = 11.sp, letterSpacing = 1.5.sp)
                }
            }
            Spacer(Modifier.height(8.dp))
            Text("Sua sala de cinema.", fontSize = 30.sp, fontWeight = FontWeight.Bold)
            Text("Abra seus vídeos e reproduza com o mecanismo Media3, usando a decodificação disponível no aparelho.",
                color = Color(0xFFB7C4D6), fontSize = 14.sp)
            Card(colors = CardDefaults.cardColors(containerColor = Color(0xCC142338)),
                shape = RoundedCornerShape(24.dp), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(15.dp)) {
                    Text("CINEMA ENGINE", color = Color(0xFF77D8FF), fontSize = 11.sp,
                        fontWeight = FontWeight.Bold, letterSpacing = 1.4.sp)
                    EngineRow("Playback Engine", "Media3 / ExoPlayer / MediaCodec", "ATIVO")
                    EngineRow("Acesso a arquivos", "Seletor Android • SAF", "ATIVO")
                    EngineRow("Motion Engine", "Interpolação real por GPU • até 120 FPS", if (motionSupported) "COMPATÍVEL" else "INDISPONÍVEL")
                    EngineRow("HDR Engine", "Leitura do HDR presente no arquivo", "DETECÇÃO")
                    EngineRow("Cinema AI", "Restauração e melhoria em tempo real", "NÃO IMPLEMENTADO")
                }
            }
            Card(colors = CardDefaults.cardColors(containerColor = Color(0xCC142338)),
                shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("APARELHO DETECTADO", color = Color(0xFF77D8FF), fontSize = 11.sp,
                        fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
                    Text(profile.deviceName, color = Color.White, fontWeight = FontWeight.SemiBold)
                    Text("Tela: ${profile.refreshRate} • ${profile.hdrFormats}",
                        color = Color(0xFFB7C4D6), fontSize = 11.sp)
                    Text("HEVC: ${if (profile.hevcDecoder) "sim" else "não anunciado"}  •  AV1: ${if (profile.av1Decoder) "sim" else "não anunciado"}",
                        color = Color(0xFF9EADC0), fontSize = 11.sp)
                }
            }
            if (errorMessage != null) {
                Text(errorMessage, color = Color(0xFFFF9B9B), fontSize = 12.sp)
            }
            Spacer(Modifier.weight(1f))
            Button(onClick = onOpen, modifier = Modifier.fillMaxWidth().height(58.dp),
                shape = RoundedCornerShape(18.dp)) {
                Icon(Icons.Default.FolderOpen, null)
                Spacer(Modifier.width(10.dp))
                Text("ABRIR VÍDEO", fontWeight = FontWeight.Bold)
            }
            Text("0.4.0 • Reprodução nativa com interpolação GPU experimental.",
                color = Color(0xFF8796AA), fontSize = 11.sp)
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun CinemaPlayer(
    uri: Uri,
    motionEnabled: Boolean,
    motionSupported: Boolean,
    onMotionEnabledChange: (Boolean) -> Unit,
    onBack: () -> Unit,
    onError: (String) -> Unit
) {
    val context = LocalContext.current
    val trackSelector = remember(context) { DefaultTrackSelector(context) }
    val deviceProfile = remember(context) { DeviceProfile.read(context) }
    var playbackState by remember { mutableIntStateOf(Player.STATE_IDLE) }
    var streamInfo by remember { mutableStateOf("Analisando fluxo de mídia…") }
    val playback = remember(uri, trackSelector) {
        val builtPlayer = ExoPlayer.Builder(context).setTrackSelector(trackSelector).build()
        val motion = SmoothMotion.install(builtPlayer, context,
            SmoothMotionConfig(enabled = motionEnabled && motionSupported, maxFps = 120))
        builtPlayer.setMediaItem(MediaItem.fromUri(uri))
        builtPlayer.playWhenReady = true
        builtPlayer.prepare()
        builtPlayer to motion
    }
    val player = playback.first
    val smoothMotion = playback.second
    val motionStatus by smoothMotion.status.collectAsState()
    LaunchedEffect(motionEnabled, motionSupported) {
        smoothMotion.enabled = motionEnabled && motionSupported
    }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            private fun updateStreamInfo() {
                val video = player.videoFormat
                val audio = player.audioFormat
                val transfer = video?.colorInfo?.colorTransfer
                val sourceHdr = when (transfer) {
                    C.COLOR_TRANSFER_ST2084 -> "HDR PQ / ST 2084"
                    C.COLOR_TRANSFER_HLG -> "HDR HLG"
                    else -> "SDR ou HDR não identificado"
                }
                val videoText = if (video != null && video.width > 0 && video.height > 0) {
                    val fps = if (video.frameRate > 0f) " • " + String.format(java.util.Locale.US, "%.2f", video.frameRate) + " fps" else ""
                    video.width.toString() + "×" + video.height + fps + " • " + (video.sampleMimeType ?: "vídeo")
                } else "Vídeo: aguardando formato"
                val audioText = audio?.let {
                    val channels = if (it.channelCount > 0) " • " + it.channelCount + " canais" else ""
                    (it.sampleMimeType ?: "áudio") + channels
                } ?: "Áudio: aguardando faixa"
                val displayText = "Sinal: " + sourceHdr + "\nTela: " + deviceProfile.hdrFormats
                streamInfo = videoText + "\n" + audioText + "\n" + displayText
            }
            override fun onPlaybackStateChanged(state: Int) { playbackState = state }
            override fun onTracksChanged(tracks: androidx.media3.common.Tracks) { updateStreamInfo() }
            override fun onVideoSizeChanged(videoSize: androidx.media3.common.VideoSize) { updateStreamInfo() }
            override fun onPlayerError(error: PlaybackException) {
                onError("Não foi possível reproduzir este arquivo: " + error.errorCodeName)
            }
        }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            smoothMotion.release()
            player.release()
        }
    }
    Column(Modifier.fillMaxSize().background(Color.Black).statusBarsPadding()
        .navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().background(Color(0xFF101722)).padding(14.dp),
            verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("VOLTAR") }
            Spacer(Modifier.weight(1f))
            Text("CINEMAFLOW PLAYER", color = Color(0xFF77D8FF), fontSize = 12.sp,
                fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
        }
        Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
            AndroidView(
                factory = { viewContext ->
                    PlayerView(viewContext).apply {
                        this.player = player
                        bindSmoothMotion(smoothMotion)
                        useController = true
                        resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                        setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                    }
                },
                update = { view ->
                    if (view.player !== player) {
                        view.player = player
                        view.bindSmoothMotion(smoothMotion)
                    }
                },
                onRelease = { view ->
                    view.unbindSmoothMotion()
                    view.player = null
                },
                modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f)
            )
        }
        Row(Modifier.fillMaxWidth().background(Color(0xFF101722)).padding(16.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Tune, null, tint = Color(0xFF77D8FF))
            Spacer(Modifier.width(10.dp))
            Column {
                Text("DIAGNÓSTICO REAL DO SINAL", color = Color.White, fontSize = 12.sp,
                    fontWeight = FontWeight.Bold)
                Text(stateLabel(playbackState), color = Color(0xFF9EADC0), fontSize = 11.sp)
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("INTERPOLAÇÃO REAL DE MOVIMENTO", color = Color.White,
                            fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        Text("Quadros intermediários por GPU • até 120 FPS",
                            color = Color(0xFF8DA6C2), fontSize = 9.sp)
                    }
                    Switch(checked = motionEnabled, onCheckedChange = onMotionEnabledChange,
                        enabled = motionSupported)
                }
                Text(motionStatusLabel(motionStatus),
                    color = if (motionStatus is FrameInterpolationStatus.Active) Color(0xFF77D8FF) else Color(0xFFB7C4D6),
                    fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                Text(streamInfo, color = Color(0xFF8DA6C2), fontSize = 10.sp, lineHeight = 15.sp)
            }
        }
    }
}

private fun motionStatusLabel(status: FrameInterpolationStatus): String = when (status) {
    FrameInterpolationStatus.Disabled -> "Interpolação desligada"
    FrameInterpolationStatus.NeedsRestart -> "Aguardando reinicialização do player"
    FrameInterpolationStatus.Measuring -> "Analisando movimento do vídeo…"
    is FrameInterpolationStatus.Active -> "${status.sourceFps} → ${status.outputFps} FPS • interpolando quadros"
    is FrameInterpolationStatus.NotNeeded -> "Não necessária: vídeo já está em ${status.playingFps} FPS"
    FrameInterpolationStatus.Live -> "Pausada para transmissão ao vivo"
    FrameInterpolationStatus.Hdr -> "Pausada para preservar o HDR original"
    FrameInterpolationStatus.Hot -> "Pausada para proteger a temperatura do aparelho"
    FrameInterpolationStatus.BatterySaver -> "Pausada pelo modo economia de bateria"
    FrameInterpolationStatus.CannotKeepUp -> "Pausada: GPU não acompanhou este vídeo"
    FrameInterpolationStatus.Unsupported -> "GPU incompatível: reprodução normal mantida"
}

private fun stateLabel(state: Int): String = when (state) {
    Player.STATE_BUFFERING -> "Carregando vídeo…"
    Player.STATE_READY -> "Pronto • reprodução ativa"
    Player.STATE_ENDED -> "Reprodução concluída"
    else -> "Preparando mecanismo de reprodução…"
}

@Composable
private fun EngineRow(title: String, subtitle: String, state: String) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.SemiBold)
            Text(subtitle, color = Color(0xFF9EADC0), fontSize = 12.sp)
        }
        Text(state, color = Color(0xFF77D8FF), fontSize = 10.sp,
            fontWeight = FontWeight.Bold)
    }
}
