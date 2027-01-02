package br.com.thsantz.cinemaflow

import android.net.Uri
import android.content.Intent
import android.content.pm.ActivityInfo
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import android.media.MediaMetadataRetriever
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
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material3.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.media3.ui.TrackSelectionDialogBuilder
import io.github.ivorisnoob.smoothmotion.media3.SmoothMotion
import io.github.ivorisnoob.smoothmotion.media3.SmoothMotionConfig
import io.github.ivorisnoob.smoothmotion.ui.bindSmoothMotion
import io.github.ivorisnoob.smoothmotion.ui.unbindSmoothMotion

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
    var forceLibVlcFallback by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var errorMessage by remember { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            errorMessage = null
            forceLibVlcFallback = false
            scope.launch {
                try {
                    val displayName = DvdIsoSupport.displayName(context, uri)?.lowercase(java.util.Locale.ROOT).orEmpty()
                    val mime = context.contentResolver.getType(uri)?.lowercase(java.util.Locale.ROOT).orEmpty()
                    if (DvdIsoSupport.isIso(context, uri)) {
                        // ISO images go straight to the MPV DVD backend. It stages the
                        // SAF stream once as a seekable private image for libdvdnav.
                        // Skipping LibVLC here prevents the previous duplicate 4.6 GB
                        // staging pass and avoids retrying a backend that already failed.
                        videoUri = uri
                        videoMimeType = "application/x-cinemaflow-dvd-iso"
                        DiagnosticsLogger.record("MEDIA_OPEN", "kind=DVD_ISO_VIRTUAL_DRIVE; name=${displayName.take(80)}; sourceMime=$mime; staging=single; backend=mpv-libdvdnav")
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
            if (videoMimeType == MimeTypes.VIDEO_PS || videoMimeType == "application/x-cinemaflow-dvd-iso") {
                DvdPlaybackRouter(uri = videoUri!!, mediaMimeType = videoMimeType,
                    onBack = { videoUri = null },
                    onError = { message -> errorMessage = message; videoUri = null })
            } else {
                CinemaPlayer(uri = videoUri!!, mediaMimeType = videoMimeType, forceLibVlcFallback = forceLibVlcFallback, onBack = { videoUri = null },
                    onError = { message ->
                        if (!forceLibVlcFallback) {
                            forceLibVlcFallback = true
                            errorMessage = "Falha no decodificador principal. Tentando mecanismo alternativo…"
                            DiagnosticsLogger.record("BACKEND_FALLBACK", "Media3 failed; retrying same URI with LibVLC; reason=" + message)
                        } else {
                            errorMessage = message
                            videoUri = null
                        }
                    })
            }
        }
    }
}

@Composable
private fun HomeScreen(onOpen: () -> Unit, errorMessage: String?, onCopyDiagnostics: () -> Unit, onShareDiagnostics: () -> Unit) {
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
                            FeatureChip("CODEC FALLBACK", violet)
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
                    EngineRow("Playback Engine", "Media3 • MediaCodec • fallback LibVLC", "ATIVO")
                    HorizontalDivider(color = Color(0x223C5878))
                    EngineRow("Audio Engine", "MediaCodec + FFmpeg • fallback LibVLC", "ATIVO")
                    HorizontalDivider(color = Color(0x223C5878))
                    EngineRow("HDR Engine", "HDR10 • HDR10+ • HLG • Dolby Vision (conforme suporte do aparelho)", if (HdrDisplayCapabilities.read(context).hdr10Supported || HdrDisplayCapabilities.read(context).hdr10PlusSupported || HdrDisplayCapabilities.read(context).hlgSupported || HdrDisplayCapabilities.read(context).dolbyVisionSupported) "HDR DETECTADO" else "SEM HDR ANUNCIADO")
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

@Composable
private fun DvdPlaybackRouter(
    uri: Uri,
    mediaMimeType: String?,
    onBack: () -> Unit,
    onError: (String) -> Unit
) {
    val context = LocalContext.current
    val isIso = mediaMimeType == "application/x-cinemaflow-dvd-iso"
    // ISO: use one MPV/libdvdnav virtual-drive path and stage the SAF image once.
    // VOB: retain LibVLC as the first backend with MPV fallback.
    // Ordinary media (including the proven MKV path) never enters this router.
    var backend by remember(uri) { mutableStateOf(if (isIso) "MPV" else "LIBVLC") }
    Box(Modifier.fillMaxSize()) {
        when (backend) {
            "LIBVLC" -> LibVlcCinemaPlayer(uri, isIso, onBack) { message ->
                DiagnosticsLogger.record(
                    "DVD_BACKEND_FALLBACK",
                    "libvlc failed; switching to MPV; iso=$isIso; reason=${message.take(240)}"
                )
                backend = "MPV"
            }
            "MPV" -> MpvDvdCinemaPlayer(uri, isIso, onBack, onTestLibVlc = {
                DiagnosticsLogger.record("DVD_BACKEND_RETRY", "user requested LibVLC; iso=$isIso")
                backend = "LIBVLC"
            }) { message ->
                DiagnosticsLogger.record(
                    "DVD_ALL_BACKENDS_FAILED",
                    "first=LibVLC; second=MPV; iso=$isIso; reason=${message.take(240)}"
                )
                onError("LibVLC e MPV não conseguiram abrir este DVD/VOB. O relatório de diagnóstico foi atualizado.")
            }
            else -> CinemaPlayer(
                uri = uri, mediaMimeType = MimeTypes.VIDEO_PS,
                forceLibVlcFallback = false, dvdMedia3Backend = true,
                onBack = onBack,
                onError = { backend = "MPV" }
            )
        }
    }
}
@Composable
private fun CinemaPlayer(
    uri: Uri,
    mediaMimeType: String?,
    forceLibVlcFallback: Boolean,
    dvdMedia3Backend: Boolean = false,
    onBack: () -> Unit,
    onError: (String) -> Unit
) {
    if (!dvdMedia3Backend && (forceLibVlcFallback || mediaMimeType == MimeTypes.VIDEO_PS || mediaMimeType == "application/x-cinemaflow-dvd-iso")) {
        DvdPlaybackRouter(uri = uri, mediaMimeType = mediaMimeType,
            onBack = onBack, onError = onError)
        return
    }
    val context = LocalContext.current
    val activity = context as? ComponentActivity
    val subtitleStyle = rememberSubtitleStyle()
    val trackSelector = remember(context) { DefaultTrackSelector(context) }
    val deviceProfile = remember(context) { DeviceProfile.read(context) }
    val audioCodecReport = remember(context) { AudioCodecCompatibility.scan() }
    var playbackState by remember { mutableIntStateOf(Player.STATE_IDLE) }
    var streamInfo by remember { mutableStateOf("Analisando fluxo de mídia…") }
    var liveStatsText by remember(uri) { mutableStateOf("Aguardando bitrate do demuxer…") }
    val hdrDisplay = remember(context) { HdrDisplayCapabilities.read(context) }
    var playbackSpeed by remember(uri) { mutableFloatStateOf(1f) }
    var aspectMode by remember(uri) { mutableIntStateOf(AspectRatioFrameLayout.RESIZE_MODE_FIT) }
    var stereoCompatibility by remember(uri) { mutableStateOf(true) }
    var subtitlesDisabled by remember(uri) { mutableStateOf(false) }
    var imageSaturation by remember(uri) { mutableFloatStateOf(100f) }
    var imageContrast by remember(uri) { mutableFloatStateOf(0f) }
    var imageBrightness by remember(uri) { mutableFloatStateOf(0f) }
    var imageShadows by remember(uri) { mutableFloatStateOf(0f) }
    var imageSharpness by remember(uri) { mutableFloatStateOf(0f) }
    var videoWidth by remember(uri) { mutableIntStateOf(0) }
    var videoHeight by remember(uri) { mutableIntStateOf(0) }
    var resolutionPreflightComplete by remember(uri) { mutableStateOf(false) }
    var processingAllowed by remember(uri) { mutableStateOf(false) }
    var preflightColorTransfer by remember(uri) { mutableIntStateOf(-1) }
    var preflightColorStandard by remember(uri) { mutableIntStateOf(-1) }
    var preflightColorRange by remember(uri) { mutableIntStateOf(-1) }
    var hdrContent by remember(uri) { mutableStateOf(false) }
    var highResolutionProcessingBlocked by remember(uri) { mutableStateOf(true) }
    var interpolationEnabled by remember(uri) { mutableStateOf(false) }
    var interpolationTargetFps by remember(uri) { mutableIntStateOf(60) }
    var interpolationMenu by remember { mutableStateOf(false) }
    val colorGradeEffect = remember(uri) { ColorGradeEffect() }
    val sharpnessEffect = remember(uri) { SharpnessEffect() }
    var speedMenu by remember { mutableStateOf(false) }
    var subtitleMenu by remember { mutableStateOf(false) }
    var aspectMenu by remember { mutableStateOf(false) }
    var controlsVisible by remember { mutableStateOf(false) }
    var settingsVisible by remember { mutableStateOf(false) }
    var showMediaInfo by remember(uri) { mutableStateOf(false) }
    var currentPosition by remember(uri) { mutableLongStateOf(0L) }
    var totalDuration by remember(uri) { mutableLongStateOf(0L) }
    var scrubPosition by remember(uri) { mutableFloatStateOf(0f) }
    var isScrubbing by remember { mutableStateOf(false) }
    var isPlaying by remember(uri) { mutableStateOf(true) }
    var resumePositionMs by remember(uri) { mutableLongStateOf(0L) }
    var resumeWhenReady by remember(uri) { mutableStateOf(true) }
    var playerViewRef by remember(uri) { mutableStateOf<PlayerView?>(null) }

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

    // Optional SDR grading is neutral by default; native HDR remains untouched.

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

    // Read dimensions before preparing Media3. High-resolution sources must never
    // enter the SmoothMotion/GL effect graph; unknown dimensions fail closed.
    LaunchedEffect(uri, context) {
        val dimensions = withContext(Dispatchers.IO) {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, uri)
                val width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
                val height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
                // Container metadata can confirm SDR when Media3's decoder omits colorInfo.
                val transfer = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_COLOR_TRANSFER)?.toIntOrNull() ?: -1
                val standard = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_COLOR_STANDARD)?.toIntOrNull() ?: -1
                } else -1
                val range = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_COLOR_RANGE)?.toIntOrNull() ?: -1
                } else -1
                intArrayOf(width, height, transfer, standard, range)
            } catch (_: Exception) {
                intArrayOf(0, 0, -1, -1, -1)
            } finally {
                try { retriever.release() } catch (_: Exception) { }
            }
        }
        val width = dimensions[0]
        val height = dimensions[1]
        preflightColorTransfer = dimensions[2]
        preflightColorStandard = dimensions[3]
        preflightColorRange = dimensions[4]
        val longEdge = maxOf(width, height)
        val shortEdge = minOf(width, height)
        val above1080p = width <= 0 || height <= 0 || longEdge > 1920 || shortEdge > 1080
        videoWidth = width
        videoHeight = height
        // Keep image processing disabled until Media3 confirms SDR color metadata.
        // Filters are available for SDR sources up to 1920x1080.
        processingAllowed = false
        highResolutionProcessingBlocked = above1080p
        if (above1080p) interpolationEnabled = false
        resolutionPreflightComplete = true
        DiagnosticsLogger.record(
            "VIDEO_PROCESSING_PREFLIGHT",
            "resolution=${width}x${height}; containerColorTransfer=$preflightColorTransfer; containerColorStandard=$preflightColorStandard; containerColorRange=$preflightColorRange; result=waiting_for_stream_color_metadata; imageFiltersLimit=1080p; interpolationBlocked=$above1080p"
        )
    }

    val player = remember(uri, trackSelector) {
        val renderersFactory = DefaultRenderersFactory(context)
            .setEnableDecoderFallback(true)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER)
        val builtPlayer = ExoPlayer.Builder(context)
            .setRenderersFactory(renderersFactory)
            .setTrackSelector(trackSelector)
            .build()
        builtPlayer.setHandleAudioBecomingNoisy(true)
        builtPlayer.setAudioAttributes(AudioAttributes.DEFAULT, true)
        builtPlayer.volume = 1f
        DiagnosticsLogger.record("MEDIA3_ENGINE", "ExoPlayer; decoderFallback=true; FFmpeg audio extension preferred; native HDR passthrough; audioFocus=managed")
        builtPlayer
    }
    // SmoothMotion must be installed before the player's first prepare().
    // Keep the pipeline installed for the player's lifetime; runtime policy below
    // controls enabled/maxFps, while the image effects themselves remain bypassed
    // until confirmed SDR metadata and a source up to 1080p are available.
    val smoothMotion = remember(player) {
        SmoothMotion.install(
            player, context,
            SmoothMotionConfig(enabled = false, maxFps = 90),
            otherEffects = listOf(colorGradeEffect, sharpnessEffect)
        )
    }
    LaunchedEffect(player, resolutionPreflightComplete) {
        if (!resolutionPreflightComplete) return@LaunchedEffect
        val mediaItem = MediaItem.Builder().setUri(uri).apply {
            if (mediaMimeType != null) setMimeType(mediaMimeType)
        }.build()
        player.setMediaItem(mediaItem)
        DiagnosticsLogger.record("AUDIO_OUTPUT_CONFIG", "volume=${player.volume}; audioAttributes=DEFAULT; focus=true; preferredChannels=${if (stereoCompatibility) 2 else 8}")
        if (resumePositionMs > 0L) player.seekTo(resumePositionMs)
        player.playWhenReady = resumeWhenReady
        player.prepare()
    }
    LaunchedEffect(smoothMotion, interpolationEnabled, interpolationTargetFps, highResolutionProcessingBlocked, hdrContent) {
        val engineTargetFps = interpolationTargetFps.coerceIn(60, 120)
        val motionAllowed = !highResolutionProcessingBlocked && !hdrContent && interpolationEnabled && smoothMotion?.isSupported == true
        smoothMotion?.let {
            it.maxFps = engineTargetFps
            it.enabled = motionAllowed
        }
        DiagnosticsLogger.record(
            "INTERPOLATION_SETTING",
            "enabled=$motionAllowed; processingAllowed=$processingAllowed; hdrContent=$hdrContent; blockedAbove1080p=$highResolutionProcessingBlocked; resolution=${videoWidth}x${videoHeight}; requestedTargetFps=$interpolationTargetFps; engineTargetFps=$engineTargetFps; supported=${smoothMotion?.isSupported == true}"
        )
    }
    LaunchedEffect(colorGradeEffect, imageSaturation, imageContrast, imageBrightness, imageShadows, processingAllowed, highResolutionProcessingBlocked) {
        colorGradeEffect.update(
            imageSaturation, imageContrast, imageBrightness, imageShadows,
            bypass = !processingAllowed || highResolutionProcessingBlocked
        )
        DiagnosticsLogger.record(
            "IMAGE_GRADE",
            "saturation=$imageSaturation; contrast=$imageContrast; brightness=$imageBrightness; shadows=$imageShadows; bypass=${!processingAllowed || highResolutionProcessingBlocked}; blockedAbove1080p=$highResolutionProcessingBlocked"
        )
    }
    LaunchedEffect(sharpnessEffect, imageSharpness, processingAllowed, highResolutionProcessingBlocked) {
        sharpnessEffect.amount = if (processingAllowed && !highResolutionProcessingBlocked) imageSharpness / 100f else 0f
        DiagnosticsLogger.record("IMAGE_SHARPNESS", "amount=$imageSharpness; unsharpMask=${processingAllowed && !highResolutionProcessingBlocked && imageSharpness > 0f}; resolutionBlocked=$highResolutionProcessingBlocked; hdrBypass=insideEffect")
    }
    LaunchedEffect(player) {
        while (true) {
            val video = player.videoFormat
            val audio = player.audioFormat
            fun kbps(value: Int?): String = if (value == null || value <= 0) "n/d" else "${value / 1000} kb/s"
            liveStatsText = buildString {
                append("Vídeo: ${kbps(video?.averageBitrate)}")
                append(" • Áudio: ${kbps(audio?.averageBitrate)}")
                append(" • FPS fonte: ${video?.frameRate?.takeIf { it > 0f }?.let { String.format(java.util.Locale.US, "%.3f", it) } ?: "n/d"}")
                append(" • Posição: ${formatPlaybackTime(player.currentPosition)}")
                appendLine()
                append("Bitrate = valor reportado pelo formato/demuxer; não é medição instantânea de rede.")
            }
            delay(1_000)
        }
    }
    LaunchedEffect(player) {
        while (true) {
            delay(10_000)
            DiagnosticsLogger.record("PLAYBACK_HEARTBEAT", "positionMs=${player.currentPosition}; state=${player.playbackState}; playing=${player.isPlaying}; speed=${player.playbackParameters.speed}")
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

    LaunchedEffect(controlsVisible, settingsVisible, playbackState) {
        if (controlsVisible) {
            delay(10_000)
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

    DisposableEffect(smoothMotion) {
        onDispose { smoothMotion?.release() }
    }

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            private var lastResolutionSignature = ""
            private fun updateResolutionPolicy(width: Int, height: Int) {
                if (width <= 0 || height <= 0) return
                videoWidth = width
                videoHeight = height
                val longEdge = maxOf(width, height)
                val shortEdge = minOf(width, height)
                val blocked = longEdge > 1920 || shortEdge > 1080
                highResolutionProcessingBlocked = blocked
                // Actual image-filter permission is decided after HDR metadata below.
                processingAllowed = false
                if (blocked) interpolationEnabled = false
                val signature = "${width}x$height"
                if (signature != lastResolutionSignature) {
                    lastResolutionSignature = signature
                    DiagnosticsLogger.record(
                        "VIDEO_PROCESSING_POLICY",
                        "resolution=$signature; imageFilterLimit=1080p_SDR_only; interpolation=${if (blocked) "disabled_above_1080p" else "user-controlled"}"
                    )
                }
            }
            private fun updateStreamInfo() {
                player.videoFormat?.let { updateResolutionPolicy(it.width, it.height) }
                val video = player.videoFormat
                val audio = player.audioFormat
                val transfer = video?.colorInfo?.colorTransfer
                val codec = video?.codecs?.lowercase(java.util.Locale.US).orEmpty()
                val colorInfo = video?.colorInfo
                val standard = colorInfo?.colorSpace ?: preflightColorStandard
                val colorStandardLabel = when (standard) {
                    C.COLOR_SPACE_BT601 -> when (preflightColorStandard) {
                        android.media.MediaFormat.COLOR_STANDARD_BT601_NTSC -> "BT.601 NTSC"
                        android.media.MediaFormat.COLOR_STANDARD_BT601_PAL -> "BT.601 PAL"
                        else -> "BT.601"
                    }
                    C.COLOR_SPACE_BT709, android.media.MediaFormat.COLOR_STANDARD_BT709 -> "BT.709"
                    C.COLOR_SPACE_BT2020, android.media.MediaFormat.COLOR_STANDARD_BT2020 -> "BT.2020"
                    else -> "Não identificado"
                }
                val range = colorInfo?.colorRange ?: preflightColorRange
                val colorRangeLabel = when (range) {
                    C.COLOR_RANGE_LIMITED, android.media.MediaFormat.COLOR_RANGE_LIMITED -> "limitada (vídeo)"
                    C.COLOR_RANGE_FULL, android.media.MediaFormat.COLOR_RANGE_FULL -> "completa (PC)"
                    else -> "não identificada"
                }
                val colorTransferLabel = when (transfer ?: preflightColorTransfer) {
                    C.COLOR_TRANSFER_SDR, android.media.MediaFormat.COLOR_TRANSFER_SDR_VIDEO -> "SDR"
                    C.COLOR_TRANSFER_ST2084, android.media.MediaFormat.COLOR_TRANSFER_ST2084 -> "PQ / HDR10"
                    C.COLOR_TRANSFER_HLG, android.media.MediaFormat.COLOR_TRANSFER_HLG -> "HLG"
                    else -> "não identificado"
                }
                val colorDescription = "Cor: $colorStandardLabel • faixa $colorRangeLabel • $colorTransferLabel"
                val sourceHdr = when {
                    codec.startsWith("dvhe") || codec.startsWith("dvh1") -> {
                        val profile = Regex("\\.(\\d{2})").find(codec)?.groupValues?.getOrNull(1)
                        if (profile != null) "Dolby Vision • perfil $profile" else "Dolby Vision"
                    }
                    codec.contains("hdr10+") || codec.contains("smpte2094") -> "HDR10+ • metadados dinâmicos"
                    transfer == C.COLOR_TRANSFER_ST2084 ->
                        if (colorInfo?.hdrStaticInfo != null) "HDR10/PQ • ST 2084 • metadados estáticos"
                        else "HDR PQ • ST 2084"
                    transfer == C.COLOR_TRANSFER_HLG -> "HLG • Hybrid Log-Gamma"
                    video == null -> "Aguardando identificação do vídeo"
                    else -> "SDR • sem sinal HDR reconhecido"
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
                hdrContent = codec.startsWith("dvhe") || codec.startsWith("dvh1") ||
                    codec.contains("hdr10+", ignoreCase = true) ||
                    transfer == C.COLOR_TRANSFER_ST2084 || transfer == C.COLOR_TRANSFER_HLG
                val width = video?.width ?: 0
                val height = video?.height ?: 0
                val filterResolutionAllowed = width > 0 && height > 0 && maxOf(width, height) <= 1920 && minOf(width, height) <= 1080
                val containerTransferConfirmsSdr = preflightColorTransfer == C.COLOR_TRANSFER_SDR
                // Some Android demuxers omit colorInfo for ordinary AVC/SDR files.
                // Permit that narrow fallback only when neither stream nor container
                // reports HDR, and never infer SDR for HEVC/Dolby Vision.
                val mime = video?.sampleMimeType?.lowercase(java.util.Locale.US).orEmpty()
                val streamExplicitlyHdr = transfer == C.COLOR_TRANSFER_ST2084 ||
                    transfer == C.COLOR_TRANSFER_HLG ||
                    codec.startsWith("dvhe") || codec.startsWith("dvh1") ||
                    codec.contains("hdr10+") || codec.contains("smpte2094")
                val containerExplicitlyHdr = preflightColorTransfer == C.COLOR_TRANSFER_ST2084 ||
                    preflightColorTransfer == C.COLOR_TRANSFER_HLG
                // Missing/UNSET transfer metadata is common on SDR AVC and HEVC.
                // Treat it as SDR only when no stream/container HDR signal exists.
                val metadataAllowsSdr = !streamExplicitlyHdr && !containerExplicitlyHdr
                val sdrMetadataConfirmed = metadataAllowsSdr && !streamExplicitlyHdr && !containerExplicitlyHdr
                processingAllowed = filterResolutionAllowed && !hdrContent && sdrMetadataConfirmed
                DiagnosticsLogger.record(
                    "IMAGE_FILTER_POLICY",
                    "allowed=$processingAllowed; resolution=${width}x${height}; limit=1080p; hdr=$hdrContent; media3Transfer=$transfer; containerTransfer=$preflightColorTransfer; containerSdrConfirmed=$containerTransferConfirmsSdr; nonHdrTransferFallback=$metadataAllowsSdr; sdrMetadataConfirmed=$sdrMetadataConfirmed; reason=${if (hdrContent) "HDR" else if (!filterResolutionAllowed) "above_1080p_or_unknown" else if (!sdrMetadataConfirmed) "color_metadata_unconfirmed" else "SDR_within_1080p"}"
                )
                DiagnosticsLogger.record("HDR_PROCESSING_POLICY", "hdrContent=$hdrContent; imageFilters=disabled_for_HDR; interpolation=disabled_for_HDR; signal=$sourceHdr")
                streamInfo = videoText + "\n" + colorDescription + "\n" + audioText + "\nSinal: " + sourceHdr +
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
                    "groups=${tracks.groups.size}; video=${player.videoFormat?.sampleMimeType} ${player.videoFormat?.width}x${player.videoFormat?.height}; codecs=${player.videoFormat?.codecs}; colorSpace=${player.videoFormat?.colorInfo?.colorSpace}; colorRange=${player.videoFormat?.colorInfo?.colorRange}; colorTransfer=${player.videoFormat?.colorInfo?.colorTransfer}; colorStandardLabel=$colorStandardLabel; colorRangeLabel=$colorRangeLabel; colorTransferLabel=$colorTransferLabel; audio=${player.audioFormat?.sampleMimeType}; details=$trackDetails"
                )
            }
            override fun onVideoSizeChanged(videoSize: androidx.media3.common.VideoSize) {
                updateResolutionPolicy(videoSize.width, videoSize.height)
                updateStreamInfo()
            }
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
        DiagnosticsLogger.record("PLAYER_CREATED", "uri=$uri; backend=Media3; audioFallback=FFmpeg; hdr=source-passthrough")
        onDispose {
            DiagnosticsLogger.record("PLAYER_RELEASE", "positionMs=${player.currentPosition}; state=${player.playbackState}; playWhenReady=${player.playWhenReady}")
            resumePositionMs = player.currentPosition
            resumeWhenReady = player.playWhenReady
            player.removeListener(listener)
            player.removeAnalyticsListener(decoderAnalytics)
            player.release()
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            factory = { viewContext ->
                PlayerView(viewContext).apply {
                    playerViewRef = this
                    this.player = player
                    smoothMotion?.let { bindSmoothMotion(it) }
                    useController = false
                    resizeMode = aspectMode
                    setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                }
            },
            update = { view ->
                if (view.player !== player) {
                    view.player = player
                }
                if (smoothMotion != null) view.bindSmoothMotion(smoothMotion) else view.unbindSmoothMotion()
                view.resizeMode = aspectMode
                view.subtitleView?.apply {
                    val style = subtitleStyle.value
                    setStyle(
                        androidx.media3.ui.CaptionStyleCompat(
                            style.colorHex.toInt(),
                            android.graphics.Color.TRANSPARENT,
                            android.graphics.Color.TRANSPARENT,
                            androidx.media3.ui.CaptionStyleCompat.EDGE_TYPE_OUTLINE,
                            android.graphics.Color.BLACK,
                            android.graphics.Typeface.create(
                                style.fontFamily,
                                if (style.bold) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL
                            )
                        )
                    )
                    setFixedTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, style.fontSize)
                }
            },
            onRelease = { view ->
                view.unbindSmoothMotion()
                view.player = null
                if (playerViewRef === view) playerViewRef = null
            },
            modifier = Modifier.fillMaxSize()
        )

        // Captura toques sobre a superfície nativa do vídeo. Os controles Compose ficam acima desta camada.
        Box(
            Modifier.fillMaxSize().pointerInput(Unit) {
                detectTapGestures {
                    controlsVisible = true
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
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = {
                        TrackSelectionDialogBuilder(context, "Selecionar áudio", player, C.TRACK_TYPE_AUDIO).build().show()
                    }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp)) {
                        Text("ÁUDIO", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    }
                    SubtitleStyleButton(subtitleStyle)
                    Box {
                        TextButton(onClick = { subtitleMenu = true },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp)) {
                            Text("LEGENDAS", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        }
                        DropdownMenu(expanded = subtitleMenu, onDismissRequest = { subtitleMenu = false }) {
                            DropdownMenuItem(
                                text = { Text("Desativar legendas") },
                                onClick = {
                                    subtitlesDisabled = true
                                    trackSelector.parameters = trackSelector.buildUponParameters()
                                        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
                                    subtitleMenu = false
                                    DiagnosticsLogger.record("SUBTITLE_SETTING", "disabled=true; source=playback_bar")
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Selecionar faixa…") },
                                onClick = {
                                    subtitlesDisabled = false
                                    trackSelector.parameters = trackSelector.buildUponParameters()
                                        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false).build()
                                    subtitleMenu = false
                                    TrackSelectionDialogBuilder(context, "Selecionar legendas", player, C.TRACK_TYPE_TEXT).build().show()
                                }
                            )
                        }
                    }
                    Box {
                        val aspectLabel = when (aspectMode) {
                            AspectRatioFrameLayout.RESIZE_MODE_ZOOM -> "TELA: CORTAR"
                            AspectRatioFrameLayout.RESIZE_MODE_FILL -> "TELA: ESTICAR"
                            else -> "TELA: AJUSTAR"
                        }
                        TextButton(onClick = { aspectMenu = true },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) {
                            Text(aspectLabel, color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                        }
                        DropdownMenu(expanded = aspectMenu, onDismissRequest = { aspectMenu = false }) {
                            listOf(
                                "Ajustar" to AspectRatioFrameLayout.RESIZE_MODE_FIT,
                                "Pan & Scan 16:9 • cortar laterais" to AspectRatioFrameLayout.RESIZE_MODE_ZOOM,
                                "Esticar" to AspectRatioFrameLayout.RESIZE_MODE_FILL
                            ).forEach { (label, mode) ->
                                DropdownMenuItem(
                                    text = { Text(label, color = if (aspectMode == mode) Color(0xFF168C9A) else Color.Unspecified) },
                                    onClick = { aspectMode = mode; aspectMenu = false }
                                )
                            }
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = {
                        showMediaInfo = !showMediaInfo
                        DiagnosticsLogger.record("MEDIA_INFO_OVERLAY", "visible=$showMediaInfo")
                    }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp)) {
                        Text(if (showMediaInfo) "INFO: LIGADA" else "INFO DO VÍDEO",
                            color = if (showMediaInfo) Color(0xFF63E4F2) else Color.White,
                            fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    }
                    IconButton(
                        onClick = {
                            capturePlayerViewFrame(context, playerViewRef) { saved ->
                                Toast.makeText(
                                    context,
                                    if (saved) "Frame salvo em Imagens/CinemaFlow" else "Não foi possível capturar este frame",
                                    Toast.LENGTH_SHORT
                                ).show()
                                DiagnosticsLogger.record("FRAME_CAPTURE", "backend=Media3; saved=$saved")
                            }
                        },
                        enabled = playerViewRef != null,
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(Icons.Default.PhotoCamera, "Capturar frame", tint = Color(0xFF63E4F2))
                    }
                }
            }
            Text("Toque na tela para ocultar os controles",
                Modifier.align(Alignment.BottomCenter).padding(bottom = 76.dp),
                color = Color(0x99FFFFFF), fontSize = 9.sp)
        }

        if (showMediaInfo) {
            Column(
                Modifier.align(Alignment.TopStart).padding(start = 14.dp, top = 18.dp, end = 14.dp)
                    .fillMaxWidth(0.72f).widthIn(max = 520.dp).heightIn(max = 560.dp)
                    .background(Color(0xE6101722), RoundedCornerShape(16.dp))
                    .verticalScroll(rememberScrollState())
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("INFORMAÇÕES DO VÍDEO", color = Color(0xFF63E4F2), fontSize = 10.sp,
                        fontWeight = FontWeight.Black, letterSpacing = 1.sp)
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { showMediaInfo = false }) { Text("FECHAR", color = Color.White, fontSize = 9.sp) }
                }
                Text(buildDetailedMediaInfo(player, uri, mediaMimeType) + "\n\nFILTROS DE IMAGEM\n" +
                    "Estado: " + (if (processingAllowed && !hdrContent) "LIBERADOS • SDR até 1080p" else "BLOQUEADOS • HDR/metadados desconhecidos/resolução acima de 1080p") + "\n" +
                    "Saturação: ${imageSaturation.toInt()}% • Contraste: ${signedPercent(imageContrast)} • Brilho: ${signedPercent(imageBrightness)} • Sombras: ${signedPercent(imageShadows)} • Nitidez/unsharp: ${imageSharpness.toInt()}%" +
                    "\n\nBITRATE / MONITORAMENTO\n" + liveStatsText,
                    color = Color(0xFFE0E8F5), fontSize = 10.sp, lineHeight = 15.sp)
            }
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
                    }
                    HorizontalDivider(color = Color(0x334D647E))
                    Text("INTERPOLAÇÃO DE QUADROS", color = Color(0xFF63E4F2), fontSize = 9.sp, fontWeight = FontWeight.Bold)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = interpolationEnabled, onCheckedChange = { interpolationEnabled = it },
                            enabled = smoothMotion?.isSupported == true && processingAllowed && !highResolutionProcessingBlocked && !hdrContent, modifier = Modifier.size(34.dp))
                        Column(Modifier.weight(1f)) {
                            Text("Interpolar movimento", color = Color.White, fontSize = 10.sp)
                            Text(if (smoothMotion?.isSupported == true) "GPU disponível • processamento opcional"
                                else "Processamento nativo • sem filtros nesta resolução",
                                color = Color(0xFF8DA6C2), fontSize = 8.sp)
                        }
                        Box {
                            TextButton(onClick = { interpolationMenu = true }) {
                                Text("$interpolationTargetFps FPS", color = Color(0xFF63E4F2), fontSize = 9.sp)
                            }
                            DropdownMenu(expanded = interpolationMenu, onDismissRequest = { interpolationMenu = false }) {
                                listOf(60, 90).forEach { fps ->
                                    DropdownMenuItem(
                                        text = { Text(if (interpolationTargetFps == fps) "✓ $fps FPS" else "$fps FPS") },
                                        onClick = { interpolationTargetFps = fps; interpolationMenu = false }
                                    )
                                }
                            }
                        }
                    }
                    Text(
                        when {
                            !resolutionPreflightComplete -> "Analisando resolução antes de iniciar o vídeo."
                            !processingAllowed || highResolutionProcessingBlocked -> if (hdrContent) "Conteúdo HDR/Dolby Vision: reprodução original, sem filtros." else if (videoWidth <= 0 || videoHeight <= 0) "Resolução ou sinal de cor não identificado: filtros desligados por segurança." else "Filtros disponíveis para SDR até 1920×1080. HDR/Dolby Vision permanece intacto."
                            else -> "Escolha manualmente a meta. A interpolação permanece desligada até você ativá-la."
                        },
                        color = Color(0xFF8DA6C2), fontSize = 8.sp, lineHeight = 11.sp
                    )
                    HorizontalDivider(color = Color(0x334D647E))
                    Text("AJUSTES DE IMAGEM • SDR", color = Color(0xFF63E4F2), fontSize = 9.sp, fontWeight = FontWeight.Bold)
                    Text(
                        if (!resolutionPreflightComplete) "Aguardando identificação da resolução."
                        else if (hdrContent) "HDR/Dolby Vision detectado: todos os filtros e a interpolação estão desativados."
                        else if (!processingAllowed) "Filtros disponíveis para SDR até 1920×1080; HDR e resoluções maiores permanecem intactos."
                        else "Filtros disponíveis para SDR até 1920×1080. HDR/Dolby Vision permanece intocado.",
                        color = Color(0xFF8DA6C2), fontSize = 8.sp, lineHeight = 11.sp
                    )
                    ImageAdjustmentSlider("Saturação", imageSaturation, "${imageSaturation.toInt()}%", 0f..200f, enabled = processingAllowed && !highResolutionProcessingBlocked && !hdrContent) { imageSaturation = it }
                    ImageAdjustmentSlider("Contraste", imageContrast, signedPercent(imageContrast), -100f..100f, enabled = processingAllowed && !highResolutionProcessingBlocked && !hdrContent) { imageContrast = it }
                    ImageAdjustmentSlider("Brilho", imageBrightness, signedPercent(imageBrightness), -100f..100f, enabled = processingAllowed && !highResolutionProcessingBlocked && !hdrContent) { imageBrightness = it }
                    ImageAdjustmentSlider("Sombras", imageShadows, signedPercent(imageShadows), -100f..100f, enabled = processingAllowed && !highResolutionProcessingBlocked && !hdrContent) { imageShadows = it }
                    ImageAdjustmentSlider("Nitidez • Unsharp Mask", imageSharpness, "${imageSharpness.toInt()}%", 0f..100f, enabled = processingAllowed && !highResolutionProcessingBlocked && !hdrContent) { imageSharpness = it }
                    TextButton(onClick = {
                        imageSaturation = 100f
                        imageContrast = 0f
                        imageBrightness = 0f
                        imageShadows = 0f
                        imageSharpness = 0f
                    }, enabled = processingAllowed && !highResolutionProcessingBlocked && !hdrContent) { Text("RESTAURAR IMAGEM ORIGINAL", color = Color(0xFF63E4F2), fontSize = 8.sp) }
                    HorizontalDivider(color = Color(0x334D647E))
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
                    HorizontalDivider(color = Color(0x334D647E))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = subtitlesDisabled,
                            onCheckedChange = { subtitlesDisabled = it },
                            modifier = Modifier.size(34.dp)
                        )
                        Text("Desativar todas as legendas", color = Color.White, fontSize = 10.sp)
                    }
                    Text("HDR em modo automático: o player preserva o sinal original quando o decodificador e a tela oferecem suporte.", color = Color(0xFF8DA6C2), fontSize = 9.sp, lineHeight = 13.sp)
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
    enabled: Boolean = true,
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
            enabled = enabled,
            modifier = Modifier.fillMaxWidth().height(25.dp),
            colors = SliderDefaults.colors(
                thumbColor = Color(0xFF63E4F2),
                activeTrackColor = Color(0xFF63E4F2),
                inactiveTrackColor = Color(0x665D718C)
            )
        )
    }
}


private fun buildDetailedMediaInfo(player: Player, uri: Uri, sourceMime: String?): String {
    val tracks = player.currentTracks.groups
    fun selectedFormat(type: Int): androidx.media3.common.Format? {
        for (group in tracks) {
            if (group.type != type) continue
            for (index in 0 until group.length) {
                if (group.isTrackSelected(index)) return group.getTrackFormat(index)
            }
        }
        return null
    }
    val video = selectedFormat(C.TRACK_TYPE_VIDEO)
    val audio = selectedFormat(C.TRACK_TYPE_AUDIO)
    val metadata = player.currentMediaItem?.mediaMetadata
    val audioTracks = tracks.filter { it.type == C.TRACK_TYPE_AUDIO }
    val textTracks = tracks.filter { it.type == C.TRACK_TYPE_TEXT }

    fun trackLines(groups: List<androidx.media3.common.Tracks.Group>): String =
        groups.flatMap { group ->
            (0 until group.length).map { index ->
                val f = group.getTrackFormat(index)
                val selected = if (group.isTrackSelected(index)) " • ATIVA" else ""
                val supported = if (group.isTrackSupported(index)) "compatível" else "não suportada"
                buildString {
                    append("  - ")
                    append(f.language ?: "idioma não informado")
                    append(" • ")
                    append(f.label ?: f.sampleMimeType ?: f.codecs ?: "formato desconhecido")
                    if (!f.codecs.isNullOrBlank()) append(" • ${f.codecs}")
                    if (f.channelCount > 0) append(" • ${f.channelCount} canais")
                    if (f.sampleRate > 0) append(" • ${f.sampleRate} Hz")
                    if (f.averageBitrate > 0) append(" • ${f.averageBitrate / 1000} kb/s")
                    append(" • $supported$selected")
                }
            }
        }.joinToString("\n").ifBlank { "  - Nenhuma faixa encontrada" }

    return buildString {
        appendLine("ARQUIVO")
        appendLine("Nome: ${uri.lastPathSegment?.substringAfterLast('/') ?: "não informado"}")
        appendLine("Origem: ${uri.scheme ?: "?"} • MIME: ${sourceMime ?: "automático/não informado"}")
        appendLine("Título: ${metadata?.title ?: "não informado"}")
        appendLine("Duração: ${player.duration.takeIf { it > 0 }?.let { formatPlaybackTime(it) } ?: "não identificada"}")
        appendLine("Posição: ${formatPlaybackTime(player.currentPosition)} • Velocidade: ${String.format(java.util.Locale.US, "%.2f", player.playbackParameters.speed)}x")
        appendLine()
        appendLine("VÍDEO")
        appendLine(if (video != null) {
            buildString {
                append("${video.width} × ${video.height}")
                if (video.frameRate > 0f) append(" • ${String.format(java.util.Locale.US, "%.3f", video.frameRate)} fps")
                appendLine()
                append("Codec/MIME: ${video.codecs ?: video.sampleMimeType ?: "não identificado"}")
                if (video.averageBitrate > 0) append(" • bitrate informado: ${video.averageBitrate / 1000} kb/s")
                appendLine()
                val color = video.colorInfo
                val codecId = video.codecs?.lowercase(java.util.Locale.US).orEmpty()
                val hdrType = when {
                    codecId.startsWith("dvhe") || codecId.startsWith("dvh1") -> {
                        val profile = Regex("\\.(\\d{2})").find(codecId)?.groupValues?.getOrNull(1)
                        if (profile != null) "Dolby Vision • perfil $profile" else "Dolby Vision"
                    }
                    codecId.contains("hdr10+") || codecId.contains("smpte2094") -> "HDR10+ • metadados dinâmicos"
                    color?.colorTransfer == C.COLOR_TRANSFER_ST2084 ->
                        if (color.hdrStaticInfo != null) "HDR10/PQ • ST 2084" else "HDR PQ • ST 2084"
                    color?.colorTransfer == C.COLOR_TRANSFER_HLG -> "HLG • Hybrid Log-Gamma"
                    else -> "SDR • sem sinal HDR reconhecido"
                }
                appendLine("Tipo de HDR: $hdrType")
                append("Cor: ${if (color != null) "espaço=${color.colorSpace}, faixa=${color.colorRange}, transferência=${color.colorTransfer}" else "metadados não informados"}")
                append(" • rotação=${video.rotationDegrees}°")
            }
        } else "Aguardando formato de vídeo")
        appendLine()
        appendLine("ÁUDIO ATIVO")
        appendLine(if (audio != null) {
            buildString {
                append(audio.codecs ?: audio.sampleMimeType ?: "codec não identificado")
                append(" • ${audio.channelCount} canais • ${audio.sampleRate} Hz")
                if (audio.averageBitrate > 0) append(" • bitrate informado: ${audio.averageBitrate / 1000} kb/s")
                append(" • ${audio.language ?: "idioma não informado"}")
            }
        } else "Nenhuma faixa ativa")
        appendLine()
        appendLine("TODAS AS FAIXAS DE ÁUDIO")
        appendLine(trackLines(audioTracks))
        appendLine()
        appendLine("LEGENDAS")
        appendLine("Legendas desativadas: ${player.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT)}")
        appendLine(trackLines(textTracks))
        appendLine()
        appendLine("ESTADO DO PLAYER")
        appendLine("Reproduzindo: ${player.isPlaying} • Estado: ${stateLabel(player.playbackState)}")
        appendLine("Volume: ${String.format(java.util.Locale.US, "%.2f", player.volume)} • Grupos de faixas: ${tracks.size}")
    }
}

private fun signedPercent(value: Float): String =
    (if (value > 0f) "+" else "") + value.toInt() + "%"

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
