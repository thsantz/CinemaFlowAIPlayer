package br.com.thsantz.cinemaflow

import android.net.Uri
import android.content.Intent
import android.content.pm.ActivityInfo
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.view.MotionEvent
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
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material3.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.platform.LocalContext
import androidx.media3.common.C
import androidx.media3.common.AudioAttributes
import androidx.media3.common.MimeTypes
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
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.effect.Presentation
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.media3.ui.TrackSelectionDialogBuilder

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        DiagnosticsLogger.initialize(this)
        DiagnosticsLogger.record("APP_START", "MainActivity created")
        window.statusBarColor = android.graphics.Color.rgb(8, 13, 22)
        window.navigationBarColor = android.graphics.Color.rgb(8, 13, 22)
        // Leave color-mode selection to Android/MediaCodec per decoded stream.
        // Forcing COLOR_MODE_HDR for every file can mis-handle SDR and some MKV
        // HDR transfer paths; the decoder must signal HDR metadata on its surface.
        val hdrCaps = HdrDisplayCapabilities.read(this)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            window.colorMode = ActivityInfo.COLOR_MODE_DEFAULT
        }
        DiagnosticsLogger.record(
            "DISPLAY_MODE",
            "windowColorMode=DEFAULT_AUTO; hdr10=" + hdrCaps.hdr10Supported +
                "; dolbyVision=" + hdrCaps.dolbyVisionSupported +
                "; wideColor=" + hdrCaps.wideColorGamut
        )
        setContent { CinemaFlowApp() }
    }

    override fun onResume() {
        super.onResume()
        DiagnosticsLogger.record("APP_LIFECYCLE", "MainActivity resumed")
    }

    override fun onPause() {
        DiagnosticsLogger.record("APP_LIFECYCLE", "MainActivity paused")
        super.onPause()
    }
}

@Composable
private fun CinemaFlowApp() {
    val context = LocalContext.current
    var videoUri by remember { mutableStateOf<Uri?>(null) }
    var videoMimeType by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var motionEnabled by remember { mutableStateOf(true) }
    var motionTargetFps by remember { mutableIntStateOf(48) }
    val motionSupported = remember(context) { SmoothMotion.isSupported(context) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            errorMessage = null
            scope.launch {
                try {
                    val displayName = DvdIsoSupport.displayName(context, uri)?.lowercase(java.util.Locale.ROOT).orEmpty()
                    val mime = context.contentResolver.getType(uri)?.lowercase(java.util.Locale.ROOT).orEmpty()
                    if (DvdIsoSupport.isIso(context, uri)) {
                        // Keep the SAF URI; LibVLC reads the seekable descriptor in place.
                        videoUri = uri
                        videoMimeType = "application/x-cinemaflow-dvd-iso"
                        DiagnosticsLogger.record("MEDIA_OPEN", "kind=DVD_ISO_DIRECT; name=${displayName.take(80)}; sourceMime=$mime; extraction=false; backend=libvlc-dvdnav")
                    } else {
                        val isVob = DvdIsoSupport.isMpegProgramStream(context, uri, displayName, mime)
                        videoMimeType = if (isVob) MimeTypes.VIDEO_PS else null
                        DiagnosticsLogger.record("MEDIA_OPEN", "kind=${if (isVob) "MPEG_PS" else "AUTO"}; name=${displayName.take(80)}; sourceMime=$mime; playbackMime=${videoMimeType ?: "auto"}")
                        videoUri = uri
                    }
                } catch (t: Throwable) {
                    videoUri = null
                    videoMimeType = null
                    errorMessage = "Falha ao abrir DVD ISO: ${t.message ?: t.javaClass.simpleName}"
                }
            }
        }
    }
    MaterialTheme(colorScheme = darkColorScheme(
        primary = Color(0xFF63E4F2), secondary = Color(0xFF9B8CFF),
        tertiary = Color(0xFFFFC36B), background = Color(0xFF070B14),
        surface = Color(0xFF111A2B), surfaceVariant = Color(0xFF1A2740)
    )) {
        if (videoUri == null) {
            HomeScreen(
                onOpen = { picker.launch(arrayOf("*/*")) },
                errorMessage = errorMessage,
                motionSupported = motionSupported,
                onCopyDiagnostics = {
                    val clipboard = context.getSystemService(android.content.ClipboardManager::class.java)
                    clipboard?.setPrimaryClip(android.content.ClipData.newPlainText("CinemaFlow diagnostics", DiagnosticsLogger.report(context)))
                },
                onShareDiagnostics = {
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_SUBJECT, "CinemaFlow — relatório de diagnóstico")
                        putExtra(Intent.EXTRA_TEXT, DiagnosticsLogger.report(context))
                    }
                    context.startActivity(Intent.createChooser(send, "Enviar relatório CinemaFlow"))
                }
            )
        } else {
            BackHandler { videoUri = null }
            CinemaPlayer(uri = videoUri!!, mediaMimeType = videoMimeType, motionEnabled = motionEnabled, motionSupported = motionSupported,
                motionTargetFps = motionTargetFps, onMotionTargetFpsChange = { motionTargetFps = it },
                onMotionEnabledChange = { motionEnabled = it }, onBack = { videoUri = null },
                onError = { errorMessage = it; videoUri = null })
        }
    }
}

@Composable
private fun HomeScreen(onOpen: () -> Unit, errorMessage: String?, motionSupported: Boolean, onCopyDiagnostics: () -> Unit, onShareDiagnostics: () -> Unit) {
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
                    Text("AI CINEMA PLAYER  /  ${BuildConfig.VERSION_NAME}", color = cyan, fontSize = 10.sp,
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

            Card(
                colors = CardDefaults.cardColors(containerColor = Color(0xCC111B2D)),
                shape = RoundedCornerShape(20.dp),
                border = BorderStroke(1.dp, Color(0x445FC8D8)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    Text("DIAGNÓSTICO E RELATÓRIOS", color = cyan, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
                    Text("Histórico salvo continuamente. Se o player fechar inesperadamente, volte aqui para recuperar os registros da sessão anterior.", color = Color(0xFFB7C4D6), fontSize = 11.sp, lineHeight = 16.sp)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = onCopyDiagnostics, modifier = Modifier.weight(1f)) { Text("COPIAR RELATÓRIO", fontSize = 9.sp, maxLines = 1) }
                        Button(onClick = onShareDiagnostics, modifier = Modifier.weight(1f)) { Text("COMPARTILHAR", fontSize = 9.sp, maxLines = 1) }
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
                    EngineRow("HDR Engine", "Leitura HDR da tela e do fluxo • conversor em desenvolvimento", if (HdrDisplayCapabilities.read(context).hdr10Supported) "TELA HDR10" else "TELA SDR")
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
                Text(errorMessage, color = if (errorMessage.startsWith("Preparando")) Color(0xFFFFC36B) else Color(0xFFFF8F9A), fontSize = 12.sp)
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

@OptIn(UnstableApi::class, ExperimentalComposeUiApi::class)
@Composable
private fun CinemaPlayer(
    uri: Uri,
    mediaMimeType: String?,
    motionEnabled: Boolean,
    motionSupported: Boolean,
    motionTargetFps: Int,
    onMotionTargetFpsChange: (Int) -> Unit,
    onMotionEnabledChange: (Boolean) -> Unit,
    onBack: () -> Unit,
    onError: (String) -> Unit
) {
    if (mediaMimeType == MimeTypes.VIDEO_PS || mediaMimeType == "application/x-cinemaflow-dvd-iso") {
        LibVlcCinemaPlayer(uri = uri, isoMode = mediaMimeType == "application/x-cinemaflow-dvd-iso",
            onBack = onBack, onError = onError)
        return
    }
    val context = LocalContext.current
    val activity = context as? ComponentActivity
    val trackSelector = remember(context) { DefaultTrackSelector(context) }
    val deviceProfile = remember(context) { DeviceProfile.read(context) }
    val audioCodecReport = remember(context) { AudioCodecCompatibility.scan() }
    var exportStatus by remember { mutableStateOf("") }
    var exportBusy by remember { mutableStateOf(false) }
    var playbackState by remember { mutableIntStateOf(Player.STATE_IDLE) }
    var streamInfo by remember { mutableStateOf("Analisando fluxo de mídia…") }
    val hdrDisplay = remember(context) { HdrDisplayCapabilities.read(context) }
    val isDvdIsoPlayback = remember(uri, mediaMimeType) { mediaMimeType == "application/x-cinemaflow-dvd-iso" }
    var dvdUpscaleHeight by remember(uri) { mutableIntStateOf(if (isDvdIsoPlayback) 720 else 0) }
    var dvdUpscaleMenu by remember { mutableStateOf(false) }
    var playbackSpeed by remember(uri) { mutableFloatStateOf(1f) }
    var aspectMode by remember(uri) { mutableIntStateOf(AspectRatioFrameLayout.RESIZE_MODE_FIT) }
    var stereoCompatibility by remember(uri) { mutableStateOf(true) }
    var subtitlesDisabled by remember(uri) { mutableStateOf(false) }
    var dolbyVisionEnabled by remember(uri) { mutableStateOf(false) }
    var imageSaturation by remember(uri) { mutableFloatStateOf(100f) }
    var imageContrast by remember(uri) { mutableFloatStateOf(0f) }
    var imageBrightness by remember(uri) { mutableFloatStateOf(0f) }
    var imageShadows by remember(uri) { mutableFloatStateOf(0f) }
    val colorGradeEffect = remember(uri) { ColorGradeEffect() }
    var speedMenu by remember { mutableStateOf(false) }
    var fpsMenu by remember { mutableStateOf(false) }
    var controlsVisible by remember { mutableStateOf(false) }
    var settingsVisible by remember { mutableStateOf(false) }
    var currentPosition by remember(uri) { mutableLongStateOf(0L) }
    var totalDuration by remember(uri) { mutableLongStateOf(0L) }
    var scrubPosition by remember(uri) { mutableFloatStateOf(0f) }
    var isScrubbing by remember { mutableStateOf(false) }
    var isPlaying by remember(uri) { mutableStateOf(true) }
    var resumePositionMs by remember(uri) { mutableLongStateOf(0L) }
    var resumeWhenReady by remember(uri) { mutableStateOf(true) }

    // Keep the decoder alive across rotation: the Activity declares orientation config changes.
    DisposableEffect(activity) {
        val decor = activity?.window?.decorView
        val oldFlags = decor?.systemUiVisibility ?: 0
        decor?.systemUiVisibility = (
            View.SYSTEM_UI_FLAG_FULLSCREEN or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            )
        onDispose {
            decor?.systemUiVisibility = oldFlags
        }
    }

    // Color processing is intentionally bypassed to preserve decoded source values.

    LaunchedEffect(stereoCompatibility) {
        val params = trackSelector.buildUponParameters()
        if (stereoCompatibility) params.setMaxAudioChannelCount(2)
        else params.setMaxAudioChannelCount(8)
        trackSelector.parameters = params.build()
        DiagnosticsLogger.record("AUDIO_COMPAT", if (stereoCompatibility) "Stereo compatibility enabled (max 2 channels)" else "Original audio channel selection")
    }

    LaunchedEffect(subtitlesDisabled) {
        trackSelector.parameters = trackSelector.buildUponParameters()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, subtitlesDisabled)
            .build()
        DiagnosticsLogger.record("SUBTITLE_SETTING", "disabled=" + subtitlesDisabled)
    }

    val playback = remember(uri, trackSelector, dvdUpscaleHeight, dolbyVisionEnabled) {
        // The Dolby Vision decoder path is user-selectable. When disabled, Media3
        // falls back to a compatible HEVC base layer where the stream provides one.
        val dvDisabledCodecSelector = MediaCodecSelector { mimeType, secure, tunneling ->
            if (!dolbyVisionEnabled && mimeType == MimeTypes.VIDEO_DOLBY_VISION) {
                emptyList()
            } else {
                MediaCodecSelector.DEFAULT.getDecoderInfos(mimeType, secure, tunneling)
            }
        }
        val renderersFactory = DefaultRenderersFactory(context)
            .setMediaCodecSelector(dvDisabledCodecSelector)
            .setEnableDecoderFallback(true)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER)
        val builtPlayer = ExoPlayer.Builder(context)
            .setRenderersFactory(renderersFactory)
            .setTrackSelector(trackSelector)
            .build()
        builtPlayer.setHandleAudioBecomingNoisy(true)
        builtPlayer.setAudioAttributes(AudioAttributes.DEFAULT, true)
        builtPlayer.volume = 1f
        DiagnosticsLogger.record("MEDIA3_ENGINE", "ExoPlayer restored; decoderFallback=true; DolbyVisionDecoder=${if (dolbyVisionEnabled) "ENABLED" else "DISABLED"}; compatible DV fallback when disabled; extensionRenderers=prefer; audioFocus=managed")
        val motion = SmoothMotion.install(
            builtPlayer, context,
            SmoothMotionConfig(enabled = motionEnabled && motionSupported, maxFps = motionTargetFps),
            otherEffects = buildList {
                if (isDvdIsoPlayback && dvdUpscaleHeight > 0) add(Presentation.createForHeight(dvdUpscaleHeight))
            }
        )
        val mediaItem = MediaItem.Builder().setUri(uri).apply {
            if (mediaMimeType != null) setMimeType(mediaMimeType)
        }.build()
        builtPlayer.setMediaItem(mediaItem)
        DiagnosticsLogger.record("AUDIO_OUTPUT_CONFIG", "volume=${builtPlayer.volume}; audioAttributes=DEFAULT; focus=true; preferredChannels=${if (stereoCompatibility) 2 else 8}")
        if (resumePositionMs > 0L) builtPlayer.seekTo(resumePositionMs)
        builtPlayer.playWhenReady = resumeWhenReady
        builtPlayer.prepare()
        builtPlayer to motion
    }
    val player = playback.first
    val smoothMotion = playback.second
    val sdrOutputPicker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("video/mp4")) { outputUri ->
        if (outputUri != null) {
            player.pause()
            exportBusy = true
            HdrSdrExport.start(context, uri, outputUri,
                onStatus = { exportStatus = it },
                onFinished = { success, message ->
                    exportBusy = false
                    exportStatus = message
                    DiagnosticsLogger.record("HDR_SDR_EXPORT_FINISHED", "success=$success; message=$message")
                })
        } else {
            exportStatus = "Exportação cancelada."
        }
    }
    val motionStatus by smoothMotion.status.collectAsState()

    LaunchedEffect(motionStatus) {
        DiagnosticsLogger.record("MOTION_STATUS", motionStatusLabel(motionStatus))
    }

    LaunchedEffect(player) {
        while (true) {
            delay(10_000)
            DiagnosticsLogger.record("PLAYBACK_HEARTBEAT", "positionMs=${player.currentPosition}; state=${player.playbackState}; playing=${player.isPlaying}; speed=${player.playbackParameters.speed}; motion=${motionStatusLabel(motionStatus)}")
        }
    }
    // Audio formats may arrive after the initial tracks callback; log changes as the decoder settles.
    LaunchedEffect(player) {
        var lastAudioSignature = ""
        while (true) {
            val audio = player.audioFormat
            val candidates = player.currentTracks.groups
                .filter { it.type == C.TRACK_TYPE_AUDIO }
                .flatMap { group ->
                    (0 until group.length).map { index ->
                        val format = group.getTrackFormat(index)
                        "selected=${group.isTrackSelected(index)},supported=${group.isTrackSupported(index)}," +
                            "lang=${format.language ?: "und"},mime=${format.sampleMimeType ?: "?"}," +
                            "codecs=${format.codecs ?: "?"},channels=${format.channelCount}," +
                            "sampleRate=${format.sampleRate},bitrate=${format.bitrate}"
                    }
                }
            val signature = "active=${audio?.sampleMimeType}/${audio?.codecs}/${audio?.channelCount}ch/${audio?.sampleRate}Hz; candidates=${candidates.joinToString(" || ")}"
            if (signature != lastAudioSignature) {
                DiagnosticsLogger.record("AUDIO_TRACK_STATE", signature)
                lastAudioSignature = signature
            }
            delay(1_000)
        }
    }

    LaunchedEffect(motionEnabled, motionSupported) {
        smoothMotion.enabled = motionEnabled && motionSupported
        DiagnosticsLogger.record("MOTION_SETTING", "enabled=" + (motionEnabled && motionSupported) + "; supported=" + motionSupported)
    }

    LaunchedEffect(motionTargetFps) {
        smoothMotion.maxFps = motionTargetFps
        DiagnosticsLogger.record("MOTION_TARGET", "maxFps=" + motionTargetFps)
    }

    LaunchedEffect(player, smoothMotion) {
        DiagnosticsLogger.record("MOTION_DIAGNOSIS", SmoothMotion.diagnose(context))
        while (true) {
            val c = smoothMotion.control
            val counters = "status=" + motionStatusLabel(smoothMotion.status.value) +
                "; supported=" + smoothMotion.isSupported + "; active=" + c.active +
                "; engine=" + c.engine + "; sourceFps=" + c.sourceFps +
                "; outputFps=" + c.outputFps + "; targetFps=" + c.targetFps +
                "; synthesized=" + c.synthesized + "; emitted=" + c.emitted +
                "; pairs=" + c.pairs + "; unmatched=" + c.unmatchedPercent +
                "; cuts=" + c.sampledCuts + "; shaderUnsupported=" + c.unsupported +
                "; isHdr=" + androidx.media3.common.ColorInfo.isTransferHdr(player.videoFormat?.colorInfo) +
                "; videoMime=" + (player.videoFormat?.sampleMimeType ?: "?") +
                "; videoCodecs=" + (player.videoFormat?.codecs ?: "?") +
                "; videoSize=" + player.videoFormat?.width + "x" + player.videoFormat?.height +
                "; declaredFps=" + player.videoFormat?.frameRate +
                "; speed=" + player.playbackParameters.speed +
                "; playbackState=" + player.playbackState +
                "; isPlaying=" + player.isPlaying +
                "; live=" + player.isCurrentMediaItemLive +
                "; powerSave=" + (context.getSystemService(android.os.PowerManager::class.java)?.isPowerSaveMode) +
                "; thermal=" + (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) context.getSystemService(android.os.PowerManager::class.java)?.currentThermalStatus else "n/a") +
                "; displayHz=" + context.getSystemService(android.hardware.display.DisplayManager::class.java)?.getDisplay(android.view.Display.DEFAULT_DISPLAY)?.refreshRate
            DiagnosticsLogger.record("MOTION_GPU_COUNTERS", counters)
            delay(5_000)
        }
    }
    LaunchedEffect(player) {
        while (true) {
            if (!isScrubbing) {
                currentPosition = player.currentPosition.coerceAtLeast(0L)
                totalDuration = player.duration.takeIf { it > 0L } ?: 0L
                scrubPosition = if (totalDuration > 0L) currentPosition.toFloat() / totalDuration else 0f
            }
            isPlaying = player.isPlaying
            delay(350)
        }
    }

    LaunchedEffect(controlsVisible, settingsVisible, isPlaying, playbackState) {
        if (controlsVisible && isPlaying) {
            delay(5000)
            controlsVisible = false
            settingsVisible = false
        }
    }

    LaunchedEffect(playbackSpeed, player) {
        player.setPlaybackParameters(androidx.media3.common.PlaybackParameters(playbackSpeed))
    }

    DisposableEffect(activity, player) {
        val window = activity?.window
        val wasKeepingScreenOn = window?.attributes?.flags?.and(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) != 0
        fun updateScreenAwake() {
            val shouldStayAwake = player.playWhenReady &&
                player.playbackState != Player.STATE_IDLE &&
                player.playbackState != Player.STATE_ENDED
            if (shouldStayAwake) {
                window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            } else if (wasKeepingScreenOn != true) {
                window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }
        val wakeListener = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) = updateScreenAwake()
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) = updateScreenAwake()
            override fun onPlaybackStateChanged(playbackState: Int) = updateScreenAwake()
        }
        player.addListener(wakeListener)
        updateScreenAwake()
        onDispose {
            player.removeListener(wakeListener)
            if (wasKeepingScreenOn == true) {
                window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            } else {
                window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }
    }

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            private fun updateStreamInfo() {
                val video = player.videoFormat
                val audio = player.audioFormat
                val transfer = video?.colorInfo?.colorTransfer
                val codec = video?.codecs?.lowercase(java.util.Locale.US).orEmpty()
                val isDolbyVisionP8 = codec.startsWith("dvhe.08") || codec.startsWith("dvh1.08")
                val sourceHdr = when {
                    isDolbyVisionP8 -> "Dolby Vision P8 → HDR10 • camada-base PQ"
                    transfer == C.COLOR_TRANSFER_ST2084 -> "HDR10/PQ • ST 2084"
                    transfer == C.COLOR_TRANSFER_HLG -> "HDR HLG"
                    else -> "SDR"
                }
                val videoText = if (video != null && video.width > 0 && video.height > 0) {
                    val fps = if (video.frameRate > 0f) " • " + String.format(java.util.Locale.US, "%.2f", video.frameRate) + " fps" else ""
                    val codecLabel = video.codecs ?: video.sampleMimeType ?: "vídeo"
                    video.width.toString() + "×" + video.height + fps + " • " + codecLabel
                } else "Vídeo: aguardando formato"
                val audioText = audio?.let {
                    val channels = if (it.channelCount > 0) " • " + it.channelCount + " canais" else ""
                    val rate = if (it.sampleRate > 0) " • " + it.sampleRate + " Hz" else ""
                    val audioCodec = when {
                        it.codecs?.contains("ec-3", ignoreCase = true) == true -> "E-AC-3 (Atmos depende do decoder)"
                        it.codecs?.contains("ac-3", ignoreCase = true) == true -> "AC-3"
                        else -> it.sampleMimeType ?: it.codecs ?: "áudio"
                    }
                    audioCodec + channels + rate
                } ?: "Áudio: faixa ainda não selecionada"
                streamInfo = videoText + "\n" + audioText + "\nSinal: " + sourceHdr +
                    " • Tela: " + deviceProfile.hdrFormats + "\nSaída: " + hdrDisplay.summary +
                    "\nFallback de decoder: ativado • HDR10+ dinâmico depende do decoder/tela"
            }
            override fun onPlaybackStateChanged(state: Int) {
                playbackState = state
                DiagnosticsLogger.record("PLAYER_STATE", "state=$state (${stateLabel(state)}); positionMs=${player.currentPosition}; durationMs=${player.duration}")
            }
            override fun onIsPlayingChanged(isPlayingNow: Boolean) {
                DiagnosticsLogger.record("PLAYBACK", "isPlaying=$isPlayingNow; positionMs=${player.currentPosition}; speed=${player.playbackParameters.speed}")
            }
            override fun onTracksChanged(tracks: androidx.media3.common.Tracks) {
                updateStreamInfo()
                val trackDetails = tracks.groups.joinToString(separator = " || ") { group ->
                    val kind = when (group.type) {
                        C.TRACK_TYPE_VIDEO -> "VIDEO"
                        C.TRACK_TYPE_AUDIO -> "AUDIO"
                        C.TRACK_TYPE_TEXT -> "TEXT"
                        else -> "TYPE_${group.type}"
                    }
                    val entries = (0 until group.length).joinToString(";") { index ->
                        val format = group.getTrackFormat(index)
                        val selected = group.isTrackSelected(index)
                        val supported = group.isTrackSupported(index)
                        "${if (selected) "*" else ""}${format.language ?: "und"}:${format.sampleMimeType ?: format.codecs ?: "unknown"}:${format.channelCount}ch:${if (supported) "supported" else "unsupported"}"
                    }
                    "$kind[$entries]"
                }
                DiagnosticsLogger.record(
                    "TRACKS",
                    "groups=${tracks.groups.size}; video=${player.videoFormat?.sampleMimeType} ${player.videoFormat?.width}x${player.videoFormat?.height}; codecs=${player.videoFormat?.codecs}; colorSpace=${player.videoFormat?.colorInfo?.colorSpace}; colorRange=${player.videoFormat?.colorInfo?.colorRange}; colorTransfer=${player.videoFormat?.colorInfo?.colorTransfer}; audio=${player.audioFormat?.sampleMimeType}; details=$trackDetails"
                )
            }
            override fun onVideoSizeChanged(videoSize: androidx.media3.common.VideoSize) { updateStreamInfo() }
            override fun onPlayerError(error: PlaybackException) {
                DiagnosticsLogger.record("MEDIA3_PLAYER_ERROR", "code=${error.errorCode}; name=${error.errorCodeName}; message=${error.message}\ncause=${error.cause}\n${error.stackTraceToString()}")
                onError("Não foi possível reproduzir este arquivo: " + error.errorCodeName)
            }
        }
        val decoderAnalytics = object : AnalyticsListener {
            override fun onVideoDecoderInitialized(
                eventTime: AnalyticsListener.EventTime,
                decoderName: String,
                initializationDurationMs: Long
            ) {
                val format = player.videoFormat
                DiagnosticsLogger.record(
                    "VIDEO_DECODER_INITIALIZED",
                    "decoder=$decoderName; initMs=$initializationDurationMs; mime=${format?.sampleMimeType}; codecs=${format?.codecs}; size=${format?.width}x${format?.height}; transfer=${format?.colorInfo?.colorTransfer}; colorSpace=${format?.colorInfo?.colorSpace}; colorRange=${format?.colorInfo?.colorRange}"
                )
            }

            override fun onAudioDecoderInitialized(
                eventTime: AnalyticsListener.EventTime,
                decoderName: String,
                initializationDurationMs: Long
            ) {
                val format = player.audioFormat
                DiagnosticsLogger.record(
                    "AUDIO_DECODER_INITIALIZED",
                    "decoder=$decoderName; initMs=$initializationDurationMs; mime=${format?.sampleMimeType}; codecs=${format?.codecs}; channels=${format?.channelCount}; sampleRate=${format?.sampleRate}"
                )
            }
        }
        player.addAnalyticsListener(decoderAnalytics)
        player.addListener(listener)
        DiagnosticsLogger.record("PLAYER_CREATED", "uri=$uri; motionSupported=$motionSupported; motionEnabled=$motionEnabled; targetFps=$motionTargetFps")
        onDispose {
            DiagnosticsLogger.record("PLAYER_RELEASE", "positionMs=${player.currentPosition}; state=${player.playbackState}; playWhenReady=${player.playWhenReady}")
            resumePositionMs = player.currentPosition
            resumeWhenReady = player.playWhenReady
            player.removeListener(listener)
            player.removeAnalyticsListener(decoderAnalytics)
            smoothMotion.release()
            player.release()
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            factory = { viewContext ->
                PlayerView(viewContext).apply {
                    this.player = player
                    bindSmoothMotion(smoothMotion)
                    useController = false
                    resizeMode = aspectMode
                    setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                }
            },
            update = { view ->
                if (view.player !== player) {
                    view.player = player
                    view.bindSmoothMotion(smoothMotion)
                }
                view.resizeMode = aspectMode
            },
            onRelease = { view ->
                view.unbindSmoothMotion()
                view.player = null
            },
            modifier = Modifier.fillMaxSize()
        )

        // Captura toques sobre a superfície nativa do vídeo. Os controles Compose ficam acima desta camada.
        Box(
            Modifier.fillMaxSize().pointerInput(Unit) {
                detectTapGestures {
                    controlsVisible = !controlsVisible
                    if (!controlsVisible) settingsVisible = false
                }
            }
        )

        if (controlsVisible) {
            Row(
                Modifier.align(Alignment.Center).background(Color(0x99070B14), RoundedCornerShape(50))
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(26.dp)
            ) {
                IconButton(onClick = { player.seekTo((player.currentPosition - 10_000L).coerceAtLeast(0L)) }) {
                    Icon(Icons.Default.Replay10, "Voltar 10 segundos", tint = Color.White, modifier = Modifier.size(34.dp))
                }
                IconButton(onClick = { if (player.isPlaying) player.pause() else player.play() },
                    modifier = Modifier.size(58.dp).background(Color(0xFF63E4F2), RoundedCornerShape(50))) {
                    Icon(if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                        if (isPlaying) "Pausar" else "Reproduzir", tint = Color(0xFF07121C),
                        modifier = Modifier.size(34.dp))
                }
                IconButton(onClick = { player.seekTo((player.currentPosition + 10_000L).coerceAtMost(totalDuration.takeIf { it > 0 } ?: Long.MAX_VALUE)) }) {
                    Icon(Icons.Default.Forward10, "Avançar 10 segundos", tint = Color.White, modifier = Modifier.size(34.dp))
                }
            }
            Column(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xF20A101C))))
                    .padding(start = 22.dp, end = 22.dp, top = 26.dp, bottom = 18.dp)
            ) {
                Slider(
                    value = scrubPosition.coerceIn(0f, 1f),
                    onValueChange = {
                        isScrubbing = true
                        scrubPosition = it
                    },
                    onValueChangeFinished = {
                        if (totalDuration > 0L) player.seekTo((scrubPosition * totalDuration).toLong())
                        isScrubbing = false
                    },
                    modifier = Modifier.fillMaxWidth().height(28.dp),
                    colors = SliderDefaults.colors(
                        thumbColor = Color.White,
                        activeTrackColor = Color(0xFF63E4F2),
                        inactiveTrackColor = Color(0x665D718C),
                        activeTickColor = Color.Transparent,
                        inactiveTickColor = Color.Transparent
                    )
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(formatPlaybackTime(if (isScrubbing) (scrubPosition * totalDuration).toLong() else currentPosition),
                        color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.weight(1f))
                    Text(if (totalDuration > 0L) "CINEMAFLOW" else "CARREGANDO…",
                        color = Color(0xFF63E4F2), fontSize = 9.sp, fontWeight = FontWeight.Bold,
                        letterSpacing = 1.5.sp)
                    Spacer(Modifier.weight(1f))
                    Text(formatPlaybackTime(totalDuration), color = Color(0xFFB7C4D6), fontSize = 12.sp)
                }
            }
            Text("Toque na tela para ocultar os controles",
                Modifier.align(Alignment.BottomCenter).padding(bottom = 76.dp),
                color = Color(0x99FFFFFF), fontSize = 9.sp)
        }

        if (controlsVisible) {
            Column(
                Modifier.align(Alignment.TopEnd).padding(top = 18.dp, end = 14.dp)
                    .widthIn(max = 360.dp).heightIn(max = 620.dp)
                    .background(Color(0xD9101722), RoundedCornerShape(18.dp))
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("CINEMAFLOW", color = Color(0xFF63E4F2), fontSize = 10.sp,
                        fontWeight = FontWeight.Black, letterSpacing = 1.2.sp)
                    Spacer(Modifier.weight(1f))
                    IconButton(onClick = { settingsVisible = !settingsVisible },
                        modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Default.Tune, "Configurações de reprodução", tint = Color.White)
                    }
                    TextButton(onClick = onBack, contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)) {
                        Text("FECHAR", color = Color.White, fontSize = 10.sp)
                    }
                }
                if (settingsVisible) {
                    HorizontalDivider(color = Color(0x334D647E))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box {
                            TextButton(onClick = { speedMenu = true }) {
                                Text("VELOCIDADE  " + String.format(java.util.Locale.US, "%.2fx", playbackSpeed),
                                    color = Color.White, fontSize = 10.sp)
                            }
                            DropdownMenu(expanded = speedMenu, onDismissRequest = { speedMenu = false }) {
                                listOf(0.25f, 0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f, 3f, 4f).forEach { speed ->
                                    DropdownMenuItem(
                                        text = { Text(String.format(java.util.Locale.US, "%.2fx", speed)) },
                                        onClick = { playbackSpeed = speed; speedMenu = false }
                                    )
                                }
                            }
                        }
                        Box {
                            TextButton(onClick = { fpsMenu = true }) {
                                Text("MOTION  ${motionTargetFps} FPS", color = Color(0xFF9B8CFF), fontSize = 10.sp)
                            }
                            DropdownMenu(expanded = fpsMenu, onDismissRequest = { fpsMenu = false }) {
                                listOf(40, 48, 50, 60, 70, 90).forEach { fps ->
                                    DropdownMenuItem(
                                        text = { Text("${fps} FPS") },
                                        onClick = { resumePositionMs = player.currentPosition; resumeWhenReady = player.playWhenReady; onMotionTargetFpsChange(fps); fpsMenu = false }
                                    )
                                }
                            }
                        }
                    }
                    HorizontalDivider(color = Color(0x334D647E))
                    Text("IMAGEM ORIGINAL", color = Color(0xFF63E4F2), fontSize = 9.sp, fontWeight = FontWeight.Bold)
                    Text("Processamento de cor desativado para preservar as cores e a faixa dinâmica do arquivo.", color = Color(0xFF8DA6C2), fontSize = 8.sp, lineHeight = 11.sp)
                    HorizontalDivider(color = Color(0x334D647E))
                    if (isDvdIsoPlayback) {
                        HorizontalDivider(color = Color(0x334D647E))
                        Text("UPSCALE DO DVD • GPU", color = Color(0xFFFFC36B),
                            fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                        Box {
                            TextButton(onClick = { dvdUpscaleMenu = true }) {
                                Text(if (dvdUpscaleHeight == 0) "RESOLUÇÃO ORIGINAL" else "${dvdUpscaleHeight}P • ESCALONAMENTO GPU",
                                    color = Color.White, fontSize = 10.sp)
                            }
                            DropdownMenu(expanded = dvdUpscaleMenu, onDismissRequest = { dvdUpscaleMenu = false }) {
                                listOf(0 to "Original (480p)", 720 to "Upscale 720p", 1080 to "Upscale 1080p").forEach { (height, label) ->
                                    DropdownMenuItem(text = { Text(label) }, onClick = {
                                        resumePositionMs = player.currentPosition
                                        resumeWhenReady = player.playWhenReady
                                        dvdUpscaleHeight = height
                                        dvdUpscaleMenu = false
                                        DiagnosticsLogger.record("DVD_UPSCALE", "height=$height; method=Media3 Presentation GPU")
                                    })
                                }
                            }
                        }
                        Text("Escalonamento por GPU para 720p/1080p; não é super-resolução por IA nem recupera detalhes ausentes do DVD.",
                            color = Color(0xFF8DA6C2), fontSize = 8.sp, lineHeight = 11.sp)
                    }
                    Text("FORMATO DA TELA", color = Color(0xFF63E4F2),
                        fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        listOf(
                            "Ajustar" to AspectRatioFrameLayout.RESIZE_MODE_FIT,
                            "Preencher / cortar" to AspectRatioFrameLayout.RESIZE_MODE_ZOOM,
                            "Esticar" to AspectRatioFrameLayout.RESIZE_MODE_FILL
                        ).forEach { (label, mode) ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                RadioButton(
                                    selected = aspectMode == mode,
                                    onClick = { aspectMode = mode },
                                    modifier = Modifier.size(32.dp)
                                )
                                Text(label, color = Color.White, fontSize = 10.sp)
                            }
                        }
                    }
                    Text("ÁUDIO • COMPATIBILIDADE", color = Color(0xFF63E4F2),
                        fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = stereoCompatibility,
                            onCheckedChange = { stereoCompatibility = it },
                            modifier = Modifier.size(34.dp)
                        )
                        Text("Priorizar faixas estéreo (2.0)", color = Color.White, fontSize = 10.sp)
                    }
                    Text("Se o áudio multicanal falhar, ative esta opção e escolha uma faixa estéreo, se existir.",
                        color = Color(0xFF8DA6C2), fontSize = 8.sp, lineHeight = 11.sp)
                    Text("CODECS DISPONÍVEIS NO APARELHO", color = Color(0xFF9B8CFF),
                        fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp)
                    Text(audioCodecReport.available.joinToString(" • ").ifBlank { "Nenhum decoder listado pelo Android" },
                        color = Color.White, fontSize = 9.sp, lineHeight = 13.sp)
                    Text("Inventário do Android: AAC, MP3, FLAC, Opus, Vorbis, PCM, AC-3, E-AC-3/Atmos, DTS, DTS-HD, TrueHD e outros são verificados. Só aparecem os decodificadores realmente anunciados pelo aparelho; isso não garante todos os perfis ou canais.",
                        color = Color(0xFF8DA6C2), fontSize = 8.sp, lineHeight = 11.sp)
                    HorizontalDivider(color = Color(0x334D647E))
                    Text("CONVERSÃO HDR / DOLBY VISION → SDR", color = Color(0xFFFFC36B),
                        fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp)
                    OutlinedButton(onClick = { sdrOutputPicker.launch("CinemaFlow_SDR.mp4") },
                        enabled = !exportBusy, modifier = Modifier.fillMaxWidth()) {
                        Text(if (exportBusy) "CONVERTENDO PARA SDR…" else "EXPORTAR CÓPIA EM SDR • MP4", fontSize = 9.sp)
                    }
                    if (exportStatus.isNotBlank()) {
                        Text(exportStatus, color = if (exportBusy) Color(0xFFFFC36B) else Color(0xFF8DA6C2),
                            fontSize = 8.sp, lineHeight = 11.sp)
                    }
                    HorizontalDivider(color = Color(0x334D647E))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = {
                            TrackSelectionDialogBuilder(context, "Selecionar áudio", player, C.TRACK_TYPE_AUDIO).build().show()
                        }, contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)) {
                            Text("ÁUDIO", color = Color.White, fontSize = 9.sp)
                        }
                        TextButton(onClick = {
                            TrackSelectionDialogBuilder(context, "Selecionar legendas", player, C.TRACK_TYPE_TEXT).build().show()
                        }, contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)) {
                            Text("LEGENDAS", color = Color.White, fontSize = 9.sp)
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = subtitlesDisabled,
                            onCheckedChange = { subtitlesDisabled = it },
                            modifier = Modifier.size(34.dp)
                        )
                        Text("Desativar todas as legendas", color = Color.White, fontSize = 10.sp)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("DOLBY VISION", color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.width(8.dp))
                        Switch(checked = dolbyVisionEnabled, onCheckedChange = {
                            resumePositionMs = player.currentPosition
                            resumeWhenReady = player.playWhenReady
                            dolbyVisionEnabled = it
                        })
                        Text(if (dolbyVisionEnabled) "ATIVADO" else "DESATIVADO",
                            color = if (dolbyVisionEnabled) Color(0xFF77D8FF) else Color(0xFFB7C4D6),
                            fontSize = 8.sp)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("INTERPOLAÇÃO", color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.width(8.dp))
                        Switch(checked = motionEnabled, onCheckedChange = onMotionEnabledChange,
                            enabled = motionSupported)
                    }
                    Text(motionStatusLabel(motionStatus),
                        color = if (motionStatus is FrameInterpolationStatus.Active) Color(0xFF77D8FF) else Color(0xFFB7C4D6),
                        fontSize = 9.sp, maxLines = 2)
                    Text(streamInfo, color = Color(0xFF8DA6C2), fontSize = 9.sp, lineHeight = 13.sp)
                }
            }
        }

        if (playbackState == Player.STATE_BUFFERING) {
            CircularProgressIndicator(
                modifier = Modifier.align(Alignment.Center).size(38.dp),
                color = Color(0xFF63E4F2), strokeWidth = 3.dp
            )
        }
    }
}

@Composable
private fun ImageAdjustmentSlider(
    label: String,
    value: Float,
    valueLabel: String,
    range: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(0.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.weight(1f))
            Text(valueLabel, color = Color(0xFF63E4F2), fontSize = 9.sp,
                fontWeight = FontWeight.Bold)
        }
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onValueChange,
            valueRange = range,
            modifier = Modifier.fillMaxWidth().height(25.dp),
            colors = SliderDefaults.colors(
                thumbColor = Color(0xFF63E4F2),
                activeTrackColor = Color(0xFF63E4F2),
                inactiveTrackColor = Color(0x665D718C)
            )
        )
    }
}

private fun signedPercent(value: Float): String =
    (if (value > 0f) "+" else "") + value.toInt() + "%"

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

private fun formatPlaybackTime(milliseconds: Long): String {
    val totalSeconds = (milliseconds.coerceAtLeast(0L) / 1000L)
    val seconds = totalSeconds % 60
    val minutes = (totalSeconds / 60) % 60
    val hours = totalSeconds / 3600
    return if (hours > 0) String.format(java.util.Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
    else String.format(java.util.Locale.US, "%02d:%02d", minutes, seconds)
}
