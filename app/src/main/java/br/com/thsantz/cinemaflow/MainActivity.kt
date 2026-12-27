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
import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.res.painterResource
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
        primary = Color(0xFF63E4F2), secondary = Color(0xFF9B8CFF),
        tertiary = Color(0xFFFFC36B), background = Color(0xFF070B14),
        surface = Color(0xFF111A2B), surfaceVariant = Color(0xFF1A2740)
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
    val cyan = Color(0xFF63E4F2)
    val violet = Color(0xFF9B8CFF)
    val amber = Color(0xFFFFC36B)
    val muted = Color(0xFF9BAAC2)
    Box(
        Modifier.fillMaxSize().background(
            Brush.verticalGradient(listOf(Color(0xFF17233D), Color(0xFF090F1C), Color(0xFF060911)))
        )
    ) {
        Column(
            Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()
                .padding(horizontal = 22.dp, vertical = 18.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.foundation.Image(
                    painter = painterResource(id = R.drawable.ic_cinemaflow_logo),
                    contentDescription = "CinemaFlow",
                    modifier = Modifier.size(58.dp)
                )
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("CINEMAFLOW", fontSize = 22.sp, fontWeight = FontWeight.Black,
                        letterSpacing = 2.4.sp, color = Color.White)
                    Text("AI CINEMA PLAYER  /  0.5.0", color = cyan, fontSize = 10.sp,
                        fontWeight = FontWeight.Bold, letterSpacing = 1.8.sp)
                }
                Surface(color = Color(0x332CE0E8), shape = RoundedCornerShape(50),
                    border = BorderStroke(1.dp, Color(0x6663E4F2))) {
                    Text("BETA", Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        color = cyan, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
                }
            }

            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(30.dp),
                colors = CardDefaults.cardColors(containerColor = Color.Transparent)
            ) {
                Box(Modifier.background(
                    Brush.linearGradient(listOf(Color(0xFF253A5B), Color(0xFF17233B), Color(0xFF241F43)))
                )) {
                    Column(Modifier.padding(22.dp), verticalArrangement = Arrangement.spacedBy(13.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Surface(color = Color(0x332CE0E8), shape = RoundedCornerShape(50)) {
                                Text("A EXPERIÊNCIA CINEMA", Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
                                    color = cyan, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.3.sp)
                            }
                            Spacer(Modifier.weight(1f))
                            Text("✦", color = amber, fontSize = 22.sp)
                        }
                        Text("Sua sala de cinema.\nSem sair da tela.", color = Color.White,
                            fontSize = 29.sp, lineHeight = 34.sp, fontWeight = FontWeight.ExtraBold)
                        Text("Reprodução avançada, imagem imersiva e tecnologia inteligente em um só lugar.",
                            color = Color(0xFFD0D9E8), fontSize = 13.sp, lineHeight = 19.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FeatureChip("HDR", cyan)
                            FeatureChip("GPU MOTION", violet)
                            FeatureChip("MEDIA3", amber)
                        }
                        Spacer(Modifier.height(2.dp))
                        Button(
                            onClick = onOpen,
                            modifier = Modifier.fillMaxWidth().height(58.dp),
                            shape = RoundedCornerShape(18.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = cyan, contentColor = Color(0xFF07121C))
                        ) {
                            Icon(Icons.Default.FolderOpen, null)
                            Spacer(Modifier.width(10.dp))
                            Text("ESCOLHER UM VÍDEO", fontWeight = FontWeight.ExtraBold,
                                letterSpacing = 1.sp)
                        }
                    }
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("TECNOLOGIA CINEMAFLOW", color = Color.White, fontSize = 11.sp,
                    fontWeight = FontWeight.Bold, letterSpacing = 1.6.sp)
                Spacer(Modifier.weight(1f))
                Text("ENGINE STATUS", color = muted, fontSize = 9.sp, letterSpacing = 1.sp)
            }
            Card(
                colors = CardDefaults.cardColors(containerColor = Color(0xCC111B2D)),
                shape = RoundedCornerShape(22.dp),
                border = BorderStroke(1.dp, Color(0x332F5475)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    EngineRow("Playback Engine", "Media3 • ExoPlayer • MediaCodec", "ATIVO")
                    HorizontalDivider(color = Color(0x223C5878))
                    EngineRow("Motion Engine", "Interpolação real por GPU • até 120 FPS",
                        if (motionSupported) "COMPATÍVEL" else "INDISPONÍVEL")
                    HorizontalDivider(color = Color(0x223C5878))
                    EngineRow("HDR Engine", "Detecção do sinal HDR presente no arquivo", "DETECÇÃO")
                    HorizontalDivider(color = Color(0x223C5878))
                    EngineRow("Cinema AI", "Restauração e melhoria em tempo real", "EM EVOLUÇÃO")
                }
            }

            Card(
                colors = CardDefaults.cardColors(containerColor = Color(0xAA111B2D)),
                shape = RoundedCornerShape(22.dp),
                border = BorderStroke(1.dp, Color(0x223F4C70)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Movie, null, tint = violet)
                        Spacer(Modifier.width(8.dp))
                        Text("SEU DISPOSITIVO", color = violet, fontSize = 10.sp,
                            fontWeight = FontWeight.Bold, letterSpacing = 1.4.sp)
                    }
                    Text(profile.deviceName, color = Color.White, fontWeight = FontWeight.SemiBold)
                    Text("Tela: ${profile.refreshRate} • ${profile.hdrFormats}",
                        color = muted, fontSize = 11.sp)
                    Text("HEVC: ${if (profile.hevcDecoder) "sim" else "não anunciado"}  •  AV1: ${if (profile.av1Decoder) "sim" else "não anunciado"}",
                        color = muted, fontSize = 11.sp)
                }
            }
            if (errorMessage != null) {
                Text(errorMessage, color = Color(0xFFFF8F9A), fontSize = 12.sp)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                Text("FEITO PARA VER MAIS. SENTIR CADA CENA.", color = Color(0xFF71839E),
                    fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
            }
        }
    }
}

@Composable
private fun FeatureChip(label: String, tint: Color) {
    Surface(color = tint.copy(alpha = 0.12f), shape = RoundedCornerShape(50),
        border = BorderStroke(1.dp, tint.copy(alpha = 0.35f))) {
        Text(label, Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            color = tint, fontSize = 8.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp)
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
            Text("CINEMAFLOW", color = Color(0xFF63E4F2), fontSize = 12.sp,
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
                Text("CINEMA CONTROL • SINAL REAL", color = Color.White, fontSize = 12.sp,
                    fontWeight = FontWeight.Bold)
                Text(stateLabel(playbackState), color = Color(0xFF9EADC0), fontSize = 11.sp)
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("MOTION ENGINE • INTERPOLAÇÃO", color = Color.White,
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
