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
                DvdPlaybackRouter(
                    uri = videoUri!!,
                    mediaMimeType = videoMimeType,
                    onBack = { videoUri = null },
                    onError = { message -> errorMessage = message; videoUri = null }
                )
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
    var backend by remember(uri) { mutableStateOf("MPV") }

    Box(Modifier.fillMaxSize()) {
        when (backend) {
            "MPV" -> MpvDvdCinemaPlayer(
                uri = uri,
                isoMode = isIso,
                onBack = onBack,
                onError = { message ->
                    DiagnosticsLogger.record("DVD_BACKEND_FALLBACK", "mpv failed; switching to LibVLC; iso=" + isIso + "; reason=" + message)
                    backend = "LIBVLC"
                }
            )
            "LIBVLC" -> LibVlcCinemaPlayer(
                uri = uri,
                isoMode = isIso,
                onBack = onBack,
                onError = { message ->
                    if (!isIso) {
                        DiagnosticsLogger.record("DVD_BACKEND_FALLBACK", "LibVLC failed; switching to Media3; reason=" + message)
                        backend = "MEDIA3"
                    } else {
                        DiagnosticsLogger.record("DVD_ISO_ALL_ENGINES_FAILED", message)
                        onError("mpv e LibVLC não conseguiram abrir este ISO. Você ainda pode encaminhá-lo a outro aplicativo compatível.")
                    }
                }
            )
            else -> CinemaPlayer(
                uri = uri,
                mediaMimeType = MimeTypes.VIDEO_PS,
                forceLibVlcFallback = false,
                dvdMedia3Backend = true,
                onBack = onBack,
                onError = { message ->
                    DiagnosticsLogger.record("DVD_BACKEND_ERROR", "Media3 VOB alternative failed; reason=" + message)
                    backend = "MPV"
                }
            )
        }

        Row(
            Modifier.align(Alignment.TopEnd).padding(top = 12.dp, end = 12.dp)
                .background(Color(0xCC101827), RoundedCornerShape(14.dp))
                .padding(horizontal = 5.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(onClick = {
                if (isIso) {
                    if (backend == "MPV") backend = "LIBVLC"
                    else {
                        val intent = Intent(Intent.ACTION_VIEW).apply {
                            setDataAndType(uri, "application/x-cd-image")
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        runCatching {
                            context.startActivity(Intent.createChooser(intent, "Abrir DVD ISO com"))
                            DiagnosticsLogger.record("DVD_EXTERNAL_PLAYER", "chooser launched; format=ISO")
                        }.onFailure { onError("Nenhum aplicativo externo aceitou abrir este ISO.") }
                    }
                } else {
                    backend = when (backend) {
                        "MPV" -> "LIBVLC"
                        "LIBVLC" -> "MEDIA3"
                        else -> "MPV"
                    }
                    DiagnosticsLogger.record("DVD_BACKEND_SWITCH", "format=VOB; backend=" + backend)
                }
            }) {
                Text(
                    if (isIso) if (backend == "MPV") "TESTAR LIBVLC" else "OUTRO PLAYER"
                    else when (backend) {
                        "MPV" -> "TESTAR LIBVLC"
                        "LIBVLC" -> "TESTAR MEDIA3"
                        else -> "VOLTAR MPV"
                    },
                    color = Color(0xFF63E4F2),
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}
