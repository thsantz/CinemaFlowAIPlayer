package br.com.thsantz.cinemaflow

import android.app.Activity
import android.net.Uri
import android.os.Handler
import android.os.SystemClock
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.view.SurfaceHolder
import android.view.MotionEvent
import android.view.SurfaceView
import android.widget.Toast
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.PhotoCamera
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
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import dev.jdtech.mpv.MPVLib
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.Locale
import java.io.File
import java.security.MessageDigest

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
    val subtitleStyle = rememberSubtitleStyle()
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
    var dvdMenuActive by remember(uri) { mutableStateOf(false) }
    var showVideoInfo by remember(uri) { mutableStateOf(false) }
    var videoInfoText by remember(uri) { mutableStateOf("Aguardando informações do vídeo…") }
    var showImageSettings by remember { mutableStateOf(false) }
    var upscaleFactor by remember(uri) { mutableIntStateOf(1) }
    var upscaleFilter by remember(uri) { mutableStateOf("mitchell") }
    var noiseReduction by remember(uri) { mutableFloatStateOf(0f) }
    var deblocking by remember(uri) { mutableStateOf(false) }
    var deblockingIntensity by remember(uri) { mutableFloatStateOf(50f) }
    var dvdInterpolationEnabled by remember(uri) { mutableStateOf(false) }
    var dvdInterpolationTargetFps by remember(uri) { mutableIntStateOf(90) }
    var dvdInterpolationMenu by remember { mutableStateOf(false) }
    var imageSaturation by remember(uri) { mutableFloatStateOf(100f) }
    var imageContrast by remember(uri) { mutableFloatStateOf(0f) }
    var imageBrightness by remember(uri) { mutableFloatStateOf(0f) }
    var imageSharpness by remember(uri) { mutableFloatStateOf(0f) }
    var dvdImageFiltersAllowed by remember(uri) { mutableStateOf(false) }
    var lastFpsDiagnosticAt by remember(uri) { mutableLongStateOf(0L) }
    var audioTracks by remember(uri) { mutableStateOf<List<MpvTrackInfo>>(emptyList()) }
    var subtitleTracks by remember(uri) { mutableStateOf<List<MpvTrackInfo>>(emptyList()) }

    fun refreshTrackLists(mpv: MPVLib) {
        val audio = mutableListOf<MpvTrackInfo>()
        val subtitles = mutableListOf<MpvTrackInfo>()
        val count = (mpv.getPropertyInt("track-list/count") ?: 0).coerceIn(0, 128)
        for (index in 0 until count) {
            val type = mpv.getPropertyString("track-list/$index/type") ?: continue
            if (type != "audio" && type != "sub") continue
            val id = mpv.getPropertyInt("track-list/$index/id") ?: continue
            val language = mpv.getPropertyString("track-list/$index/lang")
            val title = mpv.getPropertyString("track-list/$index/title")
            val codec = mpv.getPropertyString("track-list/$index/codec")
            val channelLayout = mpv.getPropertyString("track-list/$index/audio-channels")
            val channelCount = mpv.getPropertyInt("track-list/$index/demux-channel-count")
            val channels = channelLayout ?: channelCount?.let { "$it canais" }
            val selected = mpv.getPropertyBoolean("track-list/$index/selected") == true
            val label = buildString {
                append("Faixa $id")
                if (!language.isNullOrBlank()) append(" • ${language.uppercase(Locale.ROOT)}")
                if (!title.isNullOrBlank()) append(" • $title")
                if (!codec.isNullOrBlank()) append(" • ${codec.uppercase(Locale.ROOT)}")
                if (!channels.isNullOrBlank()) append(" • $channels")
            }
            val item = MpvTrackInfo(id, label, selected)
            if (type == "audio") audio += item else subtitles += item
        }
        audioTracks = audio
        subtitleTracks = subtitles
        DiagnosticsLogger.record("MPV_DVD_TRACKS", "audio=${audio.size}; subtitles=${subtitles.size}")
    }

    fun refreshVideoInfo(mpv: MPVLib) {
        fun prop(name: String) = mpv.getPropertyString(name)?.takeIf { it.isNotBlank() }
        fun bitrate(name: String): String {
            val value = mpv.getPropertyDouble(name) ?: return "não informado"
            if (!value.isFinite() || value <= 0.0) return "não informado"
            return if (value >= 1_000_000.0) String.format(Locale.ROOT, "%.2f Mb/s", value / 1_000_000.0)
                else String.format(Locale.ROOT, "%.0f kb/s", value / 1_000.0)
        }
        val width = mpv.getPropertyInt("video-params/w") ?: 0
        val height = mpv.getPropertyInt("video-params/h") ?: 0
        val vfFps = mpv.getPropertyDouble("estimated-vf-fps")
        val containerFps = mpv.getPropertyDouble("container-fps")
        val fps = (vfFps ?: containerFps)?.let { String.format(Locale.ROOT, "%.3f", it) } ?: "não identificado"
        val codec = prop("video-codec") ?: "não identificado"
        val transfer = prop("video-params/transfer") ?: "não identificada"
        val primaries = prop("video-params/primaries") ?: "não identificado"
        val matrix = prop("video-params/colormatrix") ?: "não identificada"
        val levels = prop("video-params/levels") ?: "não identificada"
        val pixelFormat = prop("video-params/pixelformat") ?: "não identificado"
        val matrixLabel = when (matrix.lowercase(Locale.ROOT)) {
            "bt.601", "smpte170m", "smpte-170m", "bt470bg" -> "BT.601"
            "bt.709" -> "BT.709"
            "bt.2020-ncl", "bt.2020-cl", "bt2020nc", "bt2020c" -> "BT.2020"
            "smpte240m" -> "SMPTE 240M"
            "rgb" -> "RGB"
            else -> matrix
        }
        val rangeLabel = when (levels.lowercase(Locale.ROOT)) {
            "limited", "tv" -> "Limitada (TV)"
            "full", "pc" -> "Completa (PC)"
            else -> levels
        }
        val videoBitrate = bitrate("video-bitrate")
        val audioCodec = prop("audio-codec") ?: "não identificado"
        val channels = mpv.getPropertyInt("audio-params/channel-count")?.toString() ?: "?"
        val sampleRate = mpv.getPropertyInt("audio-params/samplerate")?.toString() ?: "?"
        val audioBitrate = bitrate("audio-bitrate")
        val currentChapter = (mpv.getPropertyInt("chapter") ?: -1) + 1
        val chapterCount = mpv.getPropertyInt("chapter-list/count") ?: mpv.getPropertyInt("chapters") ?: 0
        val chapterTitle = prop("chapter-metadata/title")
        val currentDvdTitle = (mpv.getPropertyInt("current-edition") ?: mpv.getPropertyInt("edition") ?: -1) + 1
        val dvdTitleCount = mpv.getPropertyInt("editions") ?: 0
        val discTitle = prop("media-title") ?: prop("filename") ?: if (isoMode) "DVD ISO" else "Arquivo VOB"
        val hdr = when {
            transfer.contains("pq", true) || transfer.contains("2084", true) -> "HDR10/PQ"
            transfer.contains("hlg", true) -> "HLG"
            else -> "SDR ou HDR não sinalizado"
        }
        val lowResolution = width > 0 && height > 0 && maxOf(width, height) <= 1920 && minOf(width, height) <= 1080
        val hdrDetected = transfer.contains("pq", true) || transfer.contains("2084", true) ||
            transfer.contains("hlg", true) || codec.startsWith("dvhe", true) || codec.startsWith("dvh1", true)
        val knownSdrTransfer = listOf("bt.709", "bt709", "bt.1886", "bt1886", "bt.601", "bt601", "smpte170m", "smpte-170m", "bt.470bg", "gamma2.2", "gamma22", "gamma2.8", "gamma28", "smpte240m", "iec61966-2-1", "bt.2020-10", "bt2020-10").any { transfer.contains(it, true) }
        // DVD-Video VOB/ISO is SDR by specification. Some MPEG-2 demuxers omit transfer metadata,
        // so allow this narrowly-scoped SD DVD fallback while keeping unknown modern streams blocked.
        val dvdSdrFallback = (isoMode || codec.contains("mpeg2", true)) &&
            width in 1..720 && height in 1..576 &&
            (transfer.isBlank() || transfer.equals("unknown", true) || transfer.equals("não identificada", true))
        dvdImageFiltersAllowed = lowResolution && (knownSdrTransfer || dvdSdrFallback) && !hdrDetected
        videoInfoText = buildString {
            appendLine(if (isoMode) "DVD ISO / DISCO" else "VOB / ARQUIVO")
            appendLine("Título: $discTitle")
            if (isoMode && currentDvdTitle > 0) appendLine("Título DVD: $currentDvdTitle" + if (dvdTitleCount > 0) " / $dvdTitleCount" else "")
            if (chapterCount > 0) appendLine("Capítulo: $currentChapter / $chapterCount" + (chapterTitle?.let { " • $it" } ?: ""))
            else if (currentChapter > 0) appendLine("Capítulo: $currentChapter")
            appendLine("Posição: ${formatDvdTime(position)} / ${formatDvdTime(duration)}")
            appendLine()
            appendLine("VÍDEO")
            appendLine("Resolução: ${if (width > 0 && height > 0) "$width × $height" else "não identificada"}")
            appendLine("Codec: $codec • FPS saída: $fps")
            appendLine("Bitrate vídeo: $videoBitrate")
            appendLine("Pixel format: $pixelFormat")
            appendLine("Matriz: $matrixLabel • Faixa: $rangeLabel")
            appendLine("Primárias: $primaries")
            appendLine("Transferência: $transfer • HDR: $hdr")
            appendLine()
            appendLine("ÁUDIO ATIVO")
            appendLine("Codec: $audioCodec")
            appendLine("Bitrate áudio: $audioBitrate")
            appendLine("Canais: $channels • Amostragem: $sampleRate Hz")
            appendLine()
            appendLine("FAIXAS")
            appendLine("Áudio: ${audioTracks.size} • Legendas: ${subtitleTracks.size}")
            appendLine("Bitrates atualizados a cada segundo pelo demuxer")
            appendLine("FILTROS DE IMAGEM: " + if (dvdImageFiltersAllowed) "CONFIGURÁVEIS • SDR até 1080p" else "BLOQUEADOS • HDR, metadados desconhecidos ou acima de 1080p")
            appendLine("Upscale ${upscaleFilter.uppercase(Locale.ROOT)}: ${upscaleFactor}× • Redução de ruído: ${noiseReduction.toInt()}% • Deblocking: ${if (deblocking) "${deblockingIntensity.toInt()}%" else "desativado"}")
            appendLine("Saturação: ${imageSaturation.toInt()}% • Contraste: ${signedDvdPercent(imageContrast)} • Brilho: ${signedDvdPercent(imageBrightness)} • Unsharp: ${imageSharpness.toInt()}%")
            appendLine("Interpolação: ${if (dvdInterpolationEnabled) "solicitada • alvo ${dvdInterpolationTargetFps} FPS" else "desativada"}")
        }
    }

    fun applyDvdImageFilters(mpv: MPVLib) {
        val width = mpv.getPropertyInt("video-params/w") ?: 0
        val height = mpv.getPropertyInt("video-params/h") ?: 0
        val transfer = mpv.getPropertyString("video-params/transfer").orEmpty()
        val codec = mpv.getPropertyString("video-codec").orEmpty()
        val hdr = transfer.contains("pq", true) || transfer.contains("2084", true) || transfer.contains("hlg", true) ||
            codec.startsWith("dvhe", true) || codec.startsWith("dvh1", true)
        val lowResolution = width > 0 && height > 0 && maxOf(width, height) <= 1920 && minOf(width, height) <= 1080
        val knownSdr = listOf("bt.709", "bt709", "bt.1886", "bt1886", "bt.601", "bt601", "smpte170m", "smpte-170m", "bt.470bg", "gamma2.2", "gamma22", "gamma2.8", "gamma28", "smpte240m", "iec61966-2-1", "bt.2020-10", "bt2020-10").any { transfer.contains(it, true) }
        // DVD-Video VOB/ISO is SDR; tolerate absent transfer metadata only for SD MPEG-2/DVD sources.
        val dvdSdrFallback = (isoMode || codec.contains("mpeg2", true)) &&
            width in 1..720 && height in 1..576 &&
            (transfer.isBlank() || transfer.equals("unknown", true))
        dvdImageFiltersAllowed = lowResolution && (knownSdr || dvdSdrFallback) && !hdr &&
            codec.isNotBlank() && !codec.startsWith("dvhe", true) && !codec.startsWith("dvh1", true)
        if (!dvdImageFiltersAllowed) {
            runCatching { mpv.command(arrayOf("vf", "clr", "")) }
            DiagnosticsLogger.record("DVD_IMAGE_FILTERS", "applied=false; reason=${if (hdr) "HDR" else if (!lowResolution) "not_low_resolution_or_unknown" else "color_metadata_not_confirmed"}; resolution=${width}x$height; transfer=$transfer; limit=1080p")
            return
        }
        val filters = mutableListOf<String>()
        // Yadif send_frame deinterlaces flagged interlaced frames without
        // doubling output cadence; progressive frames pass through.
        if (isoMode || codec.contains("mpeg2", true)) {
            filters += "yadif=mode=send_frame:parity=auto:deint=interlaced"
        }
        if (upscaleFactor > 1) {
            val scaler = when (upscaleFilter) {
                "bilinear" -> "flags=bilinear"
                "bicubic" -> "flags=bicubic"
                "lanczos" -> "flags=lanczos"
                else -> "flags=bicubic:param0=0.333:param1=0.333" // Mitchell-Netravali B=C=1/3
            }
            filters += "scale=iw*$upscaleFactor:ih*$upscaleFactor:$scaler"
        }
        if (noiseReduction > 0f) {
            // Lightweight adaptive temporal denoising with restrained thresholds.
            val amount = (noiseReduction / 100f).coerceIn(0.01f, 1f)
            val low = 0.01f + amount * 0.05f
            val high = 0.02f + amount * 0.10f
            filters += "atadenoise=0a=$low:0b=$high:1a=$low:1b=$high"
        }
        if (deblocking && deblockingIntensity > 0f) {
            val strength = (deblockingIntensity / 100f).coerceIn(0.05f, 1f)
            filters += "deblock=filter=${if (strength >= 0.5f) "strong" else "weak"}:block=8:alpha=$strength:beta=$strength"
        }
        val contrast = (1f + imageContrast / 100f).coerceIn(0f, 2f)
        val brightness = (imageBrightness / 100f).coerceIn(-1f, 1f)
        val saturation = (imageSaturation / 100f).coerceIn(0f, 2f)
        if (contrast != 1f || brightness != 0f || saturation != 1f) {
            filters += "eq=contrast=$contrast:brightness=$brightness:saturation=$saturation"
        }
        if (imageSharpness > 0f) filters += "unsharp=5:5:${(imageSharpness / 50f).coerceIn(0.05f, 2f)}:5:5:0.0"
        val result = if (filters.isEmpty()) runCatching { mpv.command(arrayOf("vf", "clr", "")) }
            else runCatching { mpv.command(arrayOf("vf", "set", "lavfi=[${filters.joinToString(",")}]")) }
        DiagnosticsLogger.record("DVD_IMAGE_FILTERS", "applied=${result.isSuccess}; upscale=${upscaleFactor}x; scaler=$upscaleFilter; denoise=$noiseReduction; denoiser=atadenoise; deinterlacer=${if (isoMode || codec.contains("mpeg2", true)) "yadif_send_frame" else "not_needed"}; deblock=$deblocking; saturation=$imageSaturation; contrast=$imageContrast; brightness=$imageBrightness; sharpness=$imageSharpness; filters=${filters.joinToString("|")}; error=${result.exceptionOrNull()?.message ?: "none"}")
    }

    LaunchedEffect(engine, loaded, dvdImageFiltersAllowed, upscaleFactor, upscaleFilter, noiseReduction, deblocking, deblockingIntensity, imageSaturation, imageContrast, imageBrightness, imageSharpness) {
        val mpv = engine
        if (loaded && mpv != null) {
            delay(180)
            applyDvdImageFilters(mpv)
        }
    }

    LaunchedEffect(engine, loaded, dvdInterpolationEnabled, dvdInterpolationTargetFps) {
        engine?.let { mpv ->
            val canInterpolate = dvdInterpolationEnabled && dvdImageFiltersAllowed
            runCatching {
                mpv.setPropertyString("video-sync", if (canInterpolate) "display-resample" else "audio")
                mpv.setPropertyString("interpolation", if (canInterpolate) "yes" else "no")
                mpv.setPropertyString("tscale", "oversample")
                mpv.setPropertyString("override-display-fps", if (canInterpolate) dvdInterpolationTargetFps.toString() else "0")
            }.onFailure { DiagnosticsLogger.record("DVD_INTERPOLATION_ERROR", it.message ?: "MPV interpolation setting failed") }
            DiagnosticsLogger.record("DVD_INTERPOLATION", "requested=$dvdInterpolationEnabled; allowed=$canInterpolate; targetFps=$dvdInterpolationTargetFps; backend=mpv; mode=display-resample")
        }
    }

    LaunchedEffect(engine, loaded) {
        while (loaded) {
            engine?.let(::refreshVideoInfo)
            delay(1_000)
        }
    }

    LaunchedEffect(subtitleStyle.value, engine) {
        engine?.let { mpv ->
            val style = subtitleStyle.value
            runCatching {
                mpv.setPropertyString("sub-font", style.fontFamily)
                mpv.setPropertyString("sub-font-size", style.fontSize.toInt().toString())
                mpv.setPropertyString("sub-scale", (style.fontSize / 26f).toString())
                mpv.setPropertyString("sub-color", style.hexColor())
                mpv.setPropertyString("sub-border-color", "#000000")
                mpv.setPropertyString("sub-border-size", "3")
                mpv.setPropertyString("sub-bold", if (style.bold) "yes" else "no")
                mpv.setPropertyString("sub-align-y", "bottom")
                mpv.setPropertyString("sub-pos", "100")
            }.onFailure {
                DiagnosticsLogger.record("MPV_SUBTITLE_STYLE_ERROR", it.message ?: it.javaClass.simpleName)
            }
            DiagnosticsLogger.record("MPV_SUBTITLE_STYLE", "font=${style.fontFamily}; size=${style.fontSize}; color=${style.hexColor()}; bold=${style.bold}")
        }
    }

    LaunchedEffect(controls, loaded) {
        if (controls && loaded) {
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
            // ISO input is read through ContentResolver's stream below; it does not
            // need a ParcelFileDescriptor. VOB still uses a seekable native fd.
            if (!isoMode) {
                opened = withContext(Dispatchers.IO) { context.contentResolver.openFileDescriptor(uri, "r") }
                checkNotNull(opened) { "O Android não forneceu um descritor para o arquivo VOB." }
            }
            if (isoMode) {
                val staged = withContext(Dispatchers.IO) {
                    // SAF providers may return a pipe instead of a seekable descriptor
                    // (statSize=-1; dup()+lseek() then fails). DVD navigation requires
                    // random access, so stage the URI as a regular private file.
                    val reportedSize = runCatching {
                        context.contentResolver.query(
                            uri,
                            arrayOf(android.provider.OpenableColumns.SIZE),
                            null,
                            null,
                            null
                        )?.use { cursor ->
                            if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getLong(0).takeIf { it > 0L }
                            else null
                        }
                    }.getOrNull()
                    val reserveBytes = 128L * 1024L * 1024L
                    val initialFree = context.cacheDir.usableSpace
                    check(initialFree > reserveBytes) { "Espaço insuficiente para preparar a ISO no cache." }
                    if (reportedSize != null) {
                        check(initialFree >= reportedSize + reserveBytes) {
                            "Não há espaço para preparar a ISO no cache: necessário=" + reportedSize + "; livre=" + initialFree
                        }
                    }
                    val dir = File(context.cacheDir, "dvd-iso").apply { mkdirs() }
                    val uriDigest = MessageDigest.getInstance("SHA-256")
                        .digest(uri.toString().toByteArray(Charsets.UTF_8))
                        .take(12)
                        .joinToString("") { "%02x".format(it) }
                    val name = "dvd-image-" + uriDigest + ".iso"
                    val target = File(dir, name)
                    val partial = File(dir, name + ".part")
                    partial.delete()
                    try {
                        val input = context.contentResolver.openInputStream(uri)
                            ?: error("O Android não conseguiu abrir o conteúdo da ISO.")
                        input.buffered(1024 * 1024).use { source ->
                            partial.outputStream().buffered(1024 * 1024).use { output ->
                                val buffer = ByteArray(1024 * 1024)
                                var copied = 0L
                                var reported = 0L
                                var lastSpaceCheck = 0L
                                while (true) {
                                    val count = source.read(buffer)
                                    if (count < 0) break
                                    output.write(buffer, 0, count)
                                    copied += count
                                    if (copied - reported >= 256L * 1024L * 1024L) {
                                        reported = copied
                                        DiagnosticsLogger.record(
                                            "MPV_DVD_ISO_STAGE_PROGRESS",
                                            "copiedBytes=" + copied + "; totalBytes=" + (reportedSize ?: -1L) + "; source=contentResolver.openInputStream"
                                        )
                                    }
                                    if (copied - lastSpaceCheck >= 64L * 1024L * 1024L) {
                                        lastSpaceCheck = copied
                                        check(context.cacheDir.usableSpace > 64L * 1024L * 1024L) {
                                            "Espaço do cache insuficiente durante a cópia da ISO."
                                        }
                                    }
                                }
                                output.flush()
                                check(copied > 0L) { "A ISO está vazia." }
                                if (reportedSize != null) {
                                    check(copied == reportedSize) {
                                        "Cópia ISO incompleta: " + copied + "/" + reportedSize + " bytes."
                                    }
                                }
                                DiagnosticsLogger.record(
                                    "MPV_DVD_ISO_COPY_COMPLETE",
                                    "copiedBytes=" + copied + "; providerSize=" + (reportedSize ?: -1L) + "; source=contentResolver.openInputStream"
                                )
                            }
                        }
                        if (target.exists()) {
                            check(target.delete()) { "Não foi possível substituir a ISO temporária anterior." }
                        }
                        check(partial.renameTo(target)) { "Falha ao finalizar cópia ISO." }
                    } catch (t: Throwable) {
                        partial.delete()
                        throw t
                    }
                    check(target.isFile && target.canRead() && target.length() > 0L) {
                        "ISO temporária ilegível ou incompleta."
                    }
                    DiagnosticsLogger.record(
                        "MPV_DVD_ISO_STAGED",
                        "path=" + target.absolutePath + "; bytes=" + target.length() + "; randomAccess=true; source=contentResolver.openInputStream"
                    )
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
        if ((fd == null && !isoMode) || host == null || (isoMode && stagedIsoPath == null)) {
            onDispose { }
        } else {
            val path = if (isoMode) stagedIsoPath!! else "/proc/self/fd/" + fd!!.fd
            // mpv has a native fd:// protocol; use the already-open SAF descriptor for VOB.
            val directFdInput = "fd://" + (fd?.fd ?: -1)
            var fileLoaded = false
            val logObserver = object : MPVLib.LogObserver {
                override fun logMessage(prefix: String, level: Int, text: String) {
                    // Persist the native message independently of the 100-event UI history.
                    // This captures AVFilterGraph/FFmpeg errors even during noisy FPS updates.
                    if (level <= 5) {
                        DiagnosticsLogger.recordMpvNative(prefix, level, text)
                    }
                    if (level <= MPVLib.MpvLogLevel.MPV_LOG_LEVEL_ERROR) {
                        main.post {
                            status = "Erro MPV: ${text.take(100)}"
                            Toast.makeText(context, "MPV: ${text.take(140)}", Toast.LENGTH_LONG).show()
                        }
                    }
                }
            }
            val observer = object : MPVLib.EventObserver {
                override fun eventProperty(property: String) {
                    if (property == "disc-menu-active") {
                        main.post {
                            val active = engine?.getPropertyBoolean("disc-menu-active") == true
                            dvdMenuActive = active
                            status = if (active) "Menu do DVD ativo • toque no item para selecionar" else if (loaded) "DVD • reprodução" else status
                            DiagnosticsLogger.record("DVD_MENU_STATE", "active=$active")
                        }
                    }
                    if (property == "track-list") {
                        main.post { engine?.let { mpv ->
                            refreshTrackLists(mpv)
                            refreshVideoInfo(mpv)
                        } }
                    }
                }
                override fun eventProperty(property: String, value: Long) {
                    if (property == "chapter") main.post { engine?.let(::refreshVideoInfo) }
                }
                override fun eventProperty(property: String, value: String) {
                    if (property == "chapter-metadata/title" || property == "media-title") {
                        main.post { engine?.let(::refreshVideoInfo) }
                    }
                }
                override fun eventProperty(property: String, value: Double) {
                    main.post {
                        when (property) {
                            "time-pos" -> if (!scrubbing) position = value.toFloat().coerceAtLeast(0f)
                            "duration" -> duration = value.toFloat().coerceAtLeast(0f)
                            "estimated-vf-fps" -> {
                                // Throttle frequent MPV updates so FPS samples cannot evict
                                // DVD navigation and error events from the diagnostic history.
                                val now = SystemClock.elapsedRealtime()
                                if (now - lastFpsDiagnosticAt >= 2_000L) {
                                    lastFpsDiagnosticAt = now
                                    DiagnosticsLogger.record("DVD_OUTPUT_FPS", "estimatedVfFps=${String.format(Locale.ROOT, "%.3f", value)};sampleIntervalMs=2000")
                                    engine?.let { refreshVideoInfo(it) }
                                }
                            }
                        }
                    }
                }
                override fun eventProperty(property: String, value: Boolean) {
                    main.post {
                        when (property) {
                            "pause" -> playing = !value
                            "disc-menu-active" -> {
                                dvdMenuActive = value
                                status = if (value) "Menu do DVD ativo • toque no item para selecionar"
                                    else if (loaded) "DVD • reprodução" else status
                                DiagnosticsLogger.record("DVD_MENU_STATE", "active=$value")
                            }
                        }
                    }
                }
                override fun event(eventId: Int) {
                    main.post {
                        when (eventId) {
                            MPVLib.MpvEvent.MPV_EVENT_FILE_LOADED -> {
                                fileLoaded = true
                                loaded = true
                                playing = true
                                status = if (isoMode) "mpv • DVD ISO ativo" else "mpv • VOB ativo"
                                engine?.let { mpv ->
                                    refreshTrackLists(mpv)
                                    refreshVideoInfo(mpv)
                                    // All optional picture filters start disabled; the user enables them from the control bar.
                                    dvdMenuActive = false
                                    refreshVideoInfo(mpv)
                                }
                                DiagnosticsLogger.record("MPV_DVD_LOADED", "iso=" + isoMode + "; input=" + (if (isoMode) "dvd://menu" else directFdInput) + "; source=" + (if (isoMode) "staged-iso-path" else "saf-fd"))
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
                        DiagnosticsLogger.record("MPV_BOOT_STEP", "step=create_begin; iso=$isoMode; path=$path; exists=${File(path).exists()}; readable=${File(path).canRead()}; bytes=${File(path).length()}")
                        val mpv = MPVLib.create(host) ?: error("MPVLib.create retornou null")
                        DiagnosticsLogger.record("MPV_BOOT_STEP", "step=create_complete")
                        mpv.setOptionString("vo", "gpu")
                        mpv.setOptionString("disc-menu", "yes")
                        mpv.setOptionString("gpu-context", "android")
                        mpv.setOptionString("opengl-es", "yes")
                        // GPU-native MPV post-processing; keep every optional effect OFF by default.
                        // Diagnose black DVD video: force software MPEG-2 decode and use
                        // mpv's native deinterlace switch instead of the lavfi vf chain.
                        // This avoids a failing MediaCodec-copy/lavfi path on some Android GPUs.
                        // Native deinterlacing keeps the original cadence (NTSC ~29.97 / PAL 25).
                        mpv.setOptionString("hwdec", "no")
                        mpv.setOptionString("deinterlace", "yes")
                        mpv.setOptionString("ao", "audiotrack,opensles")
                        mpv.setOptionString("keep-open", "yes")
                        mpv.setOptionString("cache", "yes")
                        mpv.setOptionString("cache-secs", "20")
                        mpv.setOptionString("demuxer-max-bytes", "32MiB")
                        mpv.setOptionString("demuxer-max-back-bytes", "8MiB")
                        mpv.setOptionString("video-sync", "audio")
                         mpv.setOptionString("interpolation", "no")
                         mpv.setOptionString("tscale", "oversample")
                        mpv.setOptionString("framedrop", "vo")
                        mpv.addLogObserver(logObserver)
                        val logRequest = mpv.requestLogMessages("debug")
                        DiagnosticsLogger.record("MPV_LOG_CAPTURE", "level=debug; result=$logRequest")
                        if (isoMode) mpv.setOptionString("dvd-device", path)
                        else mpv.setOptionString("demuxer-lavf-format", "mpeg")
                        DiagnosticsLogger.record("MPV_BOOT_STEP", "step=init_begin")
                        mpv.init()
                        DiagnosticsLogger.record("MPV_BOOT_STEP", "step=init_complete")
                        val runtimeVersion = runCatching { mpv.getPropertyString("mpv-version") }.getOrNull() ?: "indisponível"
                        val runtimeConfig = runCatching { mpv.getPropertyString("mpv-configuration") }.getOrNull() ?: "indisponível"
                        val menuOption = runCatching { mpv.getPropertyString("options/disc-menu") }.getOrNull() ?: "indisponível"
                        val dvdDeviceOption = runCatching { mpv.getPropertyString("options/dvd-device") }.getOrNull() ?: "indisponível"
                        val nativeMpv = File(context.applicationInfo.nativeLibraryDir, "libmpv.so")
                        val nativeMpvSha256 = runCatching { sha256File(nativeMpv) }.getOrElse { "erro:${it.javaClass.simpleName}" }
                        DiagnosticsLogger.record(
                            "MPV_RUNTIME_ID",
                            "version=$runtimeVersion; discMenu=$menuOption; dvdDevice=$dvdDeviceOption; libmpvSha256=$nativeMpvSha256; config=${runtimeConfig.take(1200)}"
                        )
                        mpv.addObserver(observer)
                        mpv.observeProperty("time-pos", MPVLib.MpvFormat.MPV_FORMAT_DOUBLE)
                        mpv.observeProperty("duration", MPVLib.MpvFormat.MPV_FORMAT_DOUBLE)
                        mpv.observeProperty("pause", MPVLib.MpvFormat.MPV_FORMAT_FLAG)
                        mpv.observeProperty("track-list", MPVLib.MpvFormat.MPV_FORMAT_NONE)
                        mpv.observeProperty("disc-menu-active", MPVLib.MpvFormat.MPV_FORMAT_FLAG)
                        mpv.observeProperty("estimated-vf-fps", MPVLib.MpvFormat.MPV_FORMAT_DOUBLE)
                        mpv.observeProperty("video-bitrate", MPVLib.MpvFormat.MPV_FORMAT_DOUBLE)
                        mpv.observeProperty("audio-bitrate", MPVLib.MpvFormat.MPV_FORMAT_DOUBLE)
                        mpv.observeProperty("chapter", MPVLib.MpvFormat.MPV_FORMAT_INT64)
                        mpv.observeProperty("chapter-metadata/title", MPVLib.MpvFormat.MPV_FORMAT_STRING)
                        mpv.observeProperty("media-title", MPVLib.MpvFormat.MPV_FORMAT_STRING)
                        DiagnosticsLogger.record("MPV_BOOT_STEP", "step=attach_surface_begin; valid=${holder.surface.isValid}")
                        mpv.attachSurface(holder.surface)
                        DiagnosticsLogger.record("MPV_BOOT_STEP", "step=attach_surface_complete")
                        engine = mpv
                        val input = if (isoMode) "dvd://menu" else directFdInput
                        DiagnosticsLogger.record("MPV_BOOT_STEP", "step=loadfile_begin; input=$input")
                        mpv.command(arrayOf("loadfile", input))
                        DiagnosticsLogger.record("MPV_BOOT_STEP", "step=loadfile_command_sent")
                        status = if (isoMode) "Abrindo título principal do DVD…" else "Abrindo VOB…"
                        DiagnosticsLogger.record("MPV_DVD_OPEN", "iso=" + isoMode + "; input=" + input + "; dvdDevice=" + (if (isoMode) path else "n/a") + "; source=" + (if (isoMode) "staged-iso-path" else "saf-fd") + "; hwdec=no; nativeDeinterlace=bwdif; deinterlaceOption=yes; optionalFilters=off")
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
                        runCatching { mpv.removeLogObserver(logObserver) }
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
                    runCatching { mpv.removeLogObserver(logObserver) }
                    runCatching { mpv.destroy() }
                }
                engine = null
                runCatching { fd?.close() }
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
        // SurfaceView is only the video surface. Do not consume every touch here:
        // it sits underneath the Compose controls and previously swallowed their taps.
        AndroidView(factory = {
            surface.apply {
                isClickable = false
                isFocusable = false
            }
        }, modifier = Modifier.fillMaxSize())
        // This Compose hit target is above the video and below the control panels,
        // so taps on buttons remain clickable while taps on the picture can select a DVD item.
        Box(
            Modifier.fillMaxSize().pointerInput(controls, loaded, dvdMenuActive, isoMode) {
                detectTapGestures { offset ->
                    // ISO touch is reserved for DVD menu navigation: do not reveal
                    // the playback overlay on every tap. VOB keeps the tap-to-show behavior.
                    if (!isoMode) controls = true
                    if (loaded && isoMode && dvdMenuActive) {
                        val x = (offset.x / size.width).coerceIn(0f, 1f)
                        val y = (offset.y / size.height).coerceIn(0f, 1f)
                        val nx = String.format(Locale.US, "%.5f", x)
                        val ny = String.format(Locale.US, "%.5f", y)
                        runCatching { engine?.command(arrayOf("discnav", "mouse-click", nx, ny)) }
                            .onSuccess { DiagnosticsLogger.record("DVD_TOUCH_NAV", "action=mouse-click;x=$nx;y=$ny") }
                            .onFailure { DiagnosticsLogger.record("DVD_TOUCH_NAV_ERROR", it.message ?: "mouse-click failed") }
                    }
                }
            }
        )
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
                Column(Modifier.weight(1f)) {
                    Text("CINEMAFLOW • DVD", color = Color(0xFF63E4F2), fontSize = 10.sp)
                    Text(status, color = Color.LightGray, fontSize = 10.sp)
                }
                Text(if (isoMode) "DVD" else "VOB", color = Color(0xFF63E4F2), fontSize = 11.sp)
                TextButton(
                    onClick = {
                        controls = false
                        audioMenu = false
                        subtitleMenu = false
                        aspectMenu = false
                    },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Text("OCULTAR", color = Color(0xFF63E4F2), fontSize = 9.sp, fontWeight = FontWeight.Bold)
                }
            }
            Column(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                    .background(Color(0xF20A101C))
                    .padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 10.dp)
            ) {
                if (isoMode) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = { engine?.command(arrayOf("discnav", "left")) }, enabled = loaded, modifier = Modifier.size(38.dp)) {
                            Icon(Icons.Default.KeyboardArrowLeft, "DVD: esquerda", tint = Color.White)
                        }
                        IconButton(onClick = { engine?.command(arrayOf("discnav", "up")) }, enabled = loaded, modifier = Modifier.size(38.dp)) {
                            Icon(Icons.Default.KeyboardArrowUp, "DVD: cima", tint = Color.White)
                        }
                        IconButton(onClick = { engine?.command(arrayOf("discnav", "select")) }, enabled = loaded, modifier = Modifier.size(42.dp).background(Color(0xFF63E4F2), RoundedCornerShape(50))) {
                            Icon(Icons.Default.Check, "DVD: selecionar", tint = Color(0xFF07121C))
                        }
                        IconButton(onClick = { engine?.command(arrayOf("discnav", "down")) }, enabled = loaded, modifier = Modifier.size(38.dp)) {
                            Icon(Icons.Default.KeyboardArrowDown, "DVD: baixo", tint = Color.White)
                        }
                        IconButton(onClick = { engine?.command(arrayOf("discnav", "right")) }, enabled = loaded, modifier = Modifier.size(38.dp)) {
                            Icon(Icons.Default.KeyboardArrowRight, "DVD: direita", tint = Color.White)
                        }
                    }
                }
                Column(
                    Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = onBack, modifier = Modifier.size(36.dp)) {
                            Icon(Icons.Default.ArrowBack, "Voltar", tint = Color.White)
                        }
                        IconButton(onClick = { engine?.command(arrayOf("seek", "-10", "relative")) }, enabled = loaded, modifier = Modifier.size(36.dp)) {
                            Icon(Icons.Default.Replay10, "Voltar 10 segundos", tint = Color.White)
                        }
                        IconButton(
                            onClick = { engine?.setPropertyBoolean("pause", playing) },
                            enabled = loaded,
                            modifier = Modifier.size(42.dp).background(Color(0xFF63E4F2), RoundedCornerShape(50))
                        ) {
                            Icon(if (playing) Icons.Default.Pause else Icons.Default.PlayArrow,
                                if (playing) "Pausar" else "Reproduzir", tint = Color(0xFF07121C))
                        }
                        IconButton(onClick = { engine?.command(arrayOf("seek", "10", "relative")) }, enabled = loaded, modifier = Modifier.size(36.dp)) {
                            Icon(Icons.Default.Forward10, "Avançar 10 segundos", tint = Color.White)
                        }
                        if (isoMode) {
                            TextButton(
                                onClick = {
                                    runCatching { engine?.command(arrayOf("discnav", "title-menu")) }
                                        .onSuccess { DiagnosticsLogger.record("DVD_MENU_COMMAND", "action=discnav-title-menu;command=discnav title-menu;sent=true") }
                                        .onFailure { DiagnosticsLogger.record("DVD_MENU_COMMAND_ERROR", it.message ?: "discnav menu failed") }
                                },
                                enabled = loaded,
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)
                            ) {
                                Text("MENU PRINCIPAL", color = if (dvdMenuActive) Color(0xFF63E4F2) else Color.White,
                                    fontSize = 9.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = { showVideoInfo = !showVideoInfo; if (showVideoInfo) engine?.let(::refreshVideoInfo) },
                            enabled = loaded, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) {
                            Text("INFO", color = if (showVideoInfo) Color(0xFF63E4F2) else Color.White,
                                fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        }
                        TextButton(onClick = { showImageSettings = !showImageSettings },
                            enabled = loaded, contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)) {
                            Text("IMAGEM", color = if (showImageSettings) Color(0xFF63E4F2) else Color.White,
                                fontSize = 9.sp, fontWeight = FontWeight.Bold)
                        }
                        IconButton(
                        onClick = {
                        val frameFile = File(context.cacheDir, "cinemaflow-frame-${System.currentTimeMillis()}.png")
                        val requested = runCatching {
                        engine?.command(arrayOf("screenshot-to-file", frameFile.absolutePath, "video"))
                        true
                        }.getOrDefault(false)
                        if (requested) {
                        main.postDelayed({
                        saveFrameFileAsync(context, frameFile) { saved ->
                        Toast.makeText(
                        context,
                        if (saved) "Frame salvo em Imagens/CinemaFlow" else "Falha ao salvar o frame",
                        Toast.LENGTH_SHORT
                        ).show()
                        DiagnosticsLogger.record("FRAME_CAPTURE", "backend=MPV; saved=$saved; iso=$isoMode")
                        frameFile.delete()
                        }
                        }, 700L)
                        } else {
                        Toast.makeText(context, "Não foi possível capturar este frame", Toast.LENGTH_SHORT).show()
                        }
                        },
                        enabled = loaded,
                        modifier = Modifier.size(36.dp)
                        ) {
                        Icon(Icons.Default.PhotoCamera, "Capturar frame", tint = Color(0xFF63E4F2))
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    }
                }
                if (isoMode || (engine?.getPropertyInt("chapters") ?: 0) > 1) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(onClick = {
                            runCatching { engine?.command(arrayOf("add", "chapter", "-1")) }
                                .onSuccess { DiagnosticsLogger.record("DVD_CHAPTER_COMMAND", "action=previous;command=add chapter -1") }
                                .onFailure { DiagnosticsLogger.record("DVD_CHAPTER_COMMAND_ERROR", it.message ?: "previous chapter failed") }
                        }, enabled = loaded, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp)) {
                            Text("⏮ CAPÍTULO", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        }
                        TextButton(onClick = {
                            runCatching { engine?.command(arrayOf("add", "chapter", "1")) }
                                .onSuccess { DiagnosticsLogger.record("DVD_CHAPTER_COMMAND", "action=next;command=add chapter 1") }
                                .onFailure { DiagnosticsLogger.record("DVD_CHAPTER_COMMAND_ERROR", it.message ?: "next chapter failed") }
                        }, enabled = loaded, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp)) {
                            Text("CAPÍTULO ⏭", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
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
                    Box {
                        TextButton(onClick = {
                            engine?.let { refreshTrackLists(it); audioMenu = true }
                        }, enabled = loaded, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) {
                            Text("ÁUDIO (${audioTracks.size})", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        }
                        DropdownMenu(expanded = audioMenu, onDismissRequest = { audioMenu = false }) {
                            DropdownMenuItem(text = { Text("Sem áudio", color = Color.White) }, onClick = {
                                engine?.setPropertyString("aid", "no")
                                audioMenu = false
                                engine?.let { refreshTrackLists(it); refreshVideoInfo(it) }
                            })
                            audioTracks.forEach { track ->
                                DropdownMenuItem(
                                    text = { Text((if (track.selected) "✓ " else "") + track.label, color = Color.White) },
                                    onClick = {
                                        engine?.setPropertyInt("aid", track.id)
                                        audioMenu = false
                                        engine?.let { refreshTrackLists(it); refreshVideoInfo(it) }
                                    }
                                )
                            }
                            if (audioTracks.isEmpty()) DropdownMenuItem(
                                text = { Text("Nenhuma faixa de áudio identificada", color = Color.LightGray) },
                                onClick = { audioMenu = false }
                            )
                        }
                    }
                    SubtitleStyleButton(subtitleStyle)
                    Box {
                        TextButton(onClick = {
                            engine?.let { refreshTrackLists(it); subtitleMenu = true }
                        }, enabled = loaded, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) {
                            Text("LEGENDAS (${subtitleTracks.size})", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        }
                        DropdownMenu(expanded = subtitleMenu, onDismissRequest = { subtitleMenu = false }) {
                            DropdownMenuItem(text = { Text("Desativar legendas", color = Color.White) }, onClick = {
                                engine?.setPropertyString("sid", "no")
                                subtitleMenu = false
                                engine?.let { refreshTrackLists(it) }
                            })
                            subtitleTracks.forEach { track ->
                                DropdownMenuItem(
                                    text = { Text((if (track.selected) "✓ " else "") + track.label, color = Color.White) },
                                    onClick = {
                                        engine?.setPropertyInt("sid", track.id)
                                        subtitleMenu = false
                                        engine?.let { refreshTrackLists(it) }
                                    }
                                )
                            }
                            if (subtitleTracks.isEmpty()) DropdownMenuItem(
                                text = { Text("Nenhuma legenda encontrada", color = Color.LightGray) },
                                onClick = { subtitleMenu = false }
                            )
                        }
                    }
                    Box {
                        TextButton(onClick = { aspectMenu = true }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) {
                            Text(aspectLabel, color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                        }
                        DropdownMenu(expanded = aspectMenu, onDismissRequest = { aspectMenu = false }) {
                            listOf("ORIGINAL" to "-1", "4:3" to "4:3", "16:9" to "16:9", "PAN & SCAN 16:9" to "panscan").forEach { (label, value) ->
                                DropdownMenuItem(text = { Text(label) }, onClick = {
                                    if (value == "panscan") {
                                        engine?.setPropertyString("video-aspect-override", "-1")
                                        engine?.setPropertyString("panscan", "1")
                                    } else {
                                        engine?.setPropertyString("panscan", "0")
                                        engine?.setPropertyString("video-aspect-override", value)
                                    }
                                    aspectLabel = "TELA: " + label
                                    aspectMenu = false
                                    DiagnosticsLogger.record("DVD_ASPECT_MODE", "mode=$label; panscan=${value == "panscan"}")
                                })
                            }
                        }
                    }
                    Spacer(Modifier.weight(1f))
                }
            }
        }
        if (showImageSettings && loaded) {
            Column(
                Modifier.align(Alignment.CenterEnd).padding(end = 12.dp)
                    .widthIn(max = 360.dp).fillMaxWidth(0.58f)
                    .heightIn(max = 520.dp)
                    .background(Color(0xF2101722), RoundedCornerShape(16.dp))
                    .verticalScroll(rememberScrollState()).padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("AJUSTES DE IMAGEM • DVD SDR", color = Color(0xFF63E4F2), fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { showImageSettings = false }) { Text("FECHAR", color = Color.White, fontSize = 9.sp) }
                }
                Text("Upscale por reamostragem (não é super-resolução por IA). Mitchell oferece resultado mais suave; filtros disponíveis para SDR até 1920×1080. HDR/Dolby Vision e resoluções maiores permanecem intactos.",
                    color = Color(0xFF9BAAC2), fontSize = 8.sp, lineHeight = 11.sp)
                Text(if (dvdImageFiltersAllowed) "Filtros liberados • SDR baixa resolução" else "Filtros bloqueados • este vídeo será reproduzido sem alterações",
                    color = if (dvdImageFiltersAllowed) Color(0xFF63E4F2) else Color(0xFFFFB86B), fontSize = 8.sp)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("UPSCALE", color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.weight(1f))
                    listOf(1, 2, 3).forEach { factor -> FilterChoice("$factor×", upscaleFactor == factor, enabled = dvdImageFiltersAllowed) { upscaleFactor = factor } }
                }
                Text("ALGORITMO DE UPSCALE", color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    listOf("mitchell" to "Suave", "bicubic" to "Bicubic", "bilinear" to "Blur", "lanczos" to "Lanczos").forEach { (key, label) ->
                        FilterChoice(label, upscaleFilter == key, enabled = dvdImageFiltersAllowed) { upscaleFilter = key }
                    }
                }
                DvdAdjustmentSlider("Redução de ruído • ATADENOISE", noiseReduction, "${noiseReduction.toInt()}%", 0f..100f, enabled = dvdImageFiltersAllowed) { noiseReduction = it }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = deblocking, onCheckedChange = { deblocking = it }, enabled = dvdImageFiltersAllowed, modifier = Modifier.size(32.dp))
                    Text("Deblocking MPEG", color = Color.White, fontSize = 9.sp)
                }
                DvdAdjustmentSlider("Intensidade de deblocking", deblockingIntensity, "${deblockingIntensity.toInt()}%", 0f..100f, enabled = dvdImageFiltersAllowed && deblocking) { deblockingIntensity = it }
                DvdAdjustmentSlider("Saturação", imageSaturation, "${imageSaturation.toInt()}%", 0f..200f, enabled = dvdImageFiltersAllowed) { imageSaturation = it }
                DvdAdjustmentSlider("Contraste", imageContrast, signedDvdPercent(imageContrast), -100f..100f, enabled = dvdImageFiltersAllowed) { imageContrast = it }
                DvdAdjustmentSlider("Brilho", imageBrightness, signedDvdPercent(imageBrightness), -100f..100f, enabled = dvdImageFiltersAllowed) { imageBrightness = it }
                DvdAdjustmentSlider("Nitidez • Unsharp", imageSharpness, "${imageSharpness.toInt()}%", 0f..100f, enabled = dvdImageFiltersAllowed) { imageSharpness = it }
                Text("INTERPOLAÇÃO DE QUADROS • DVD/ISO", color = Color(0xFF63E4F2), fontSize = 9.sp, fontWeight = FontWeight.Bold)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = dvdInterpolationEnabled, onCheckedChange = { dvdInterpolationEnabled = it }, enabled = dvdImageFiltersAllowed, modifier = Modifier.size(32.dp))
                    Text("Ativar interpolação", color = Color.White, fontSize = 9.sp, modifier = Modifier.weight(1f))
                    Box {
                        TextButton(onClick = { dvdInterpolationMenu = true }, enabled = dvdImageFiltersAllowed) { Text("$dvdInterpolationTargetFps FPS", color = Color(0xFF63E4F2), fontSize = 9.sp) }
                        DropdownMenu(expanded = dvdInterpolationMenu, onDismissRequest = { dvdInterpolationMenu = false }) {
                            listOf(48, 60, 90).forEach { fps -> DropdownMenuItem(text = { Text("$fps FPS") }, onClick = { dvdInterpolationTargetFps = fps; dvdInterpolationMenu = false }) }
                        }
                    }
                }
                Text("MPV usa sincronização com a tela e reamostragem temporal; a cadência real depende da taxa de atualização disponível no aparelho.", color = Color(0xFF9BAAC2), fontSize = 8.sp, lineHeight = 11.sp)
                TextButton(onClick = {
                    upscaleFactor = 1; upscaleFilter = "mitchell"; noiseReduction = 0f; deblocking = false; deblockingIntensity = 50f
                    imageSaturation = 100f; imageContrast = 0f; imageBrightness = 0f; imageSharpness = 0f
                    dvdInterpolationEnabled = false; dvdInterpolationTargetFps = 90
                }) { Text("RESTAURAR PADRÕES", color = Color(0xFF63E4F2), fontSize = 8.sp) }
            }
        }
        if (!controls && loaded) {
            TextButton(
                onClick = { controls = true },
                modifier = Modifier.align(Alignment.TopEnd).padding(12.dp)
                    .background(Color(0xD908101C), RoundedCornerShape(20.dp)),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 7.dp)
            ) {
                Text("CONTROLES", color = Color(0xFF63E4F2), fontSize = 10.sp, fontWeight = FontWeight.Bold)
            }
        }
        if (showVideoInfo) {
            Column(
                Modifier.align(Alignment.TopEnd).padding(top = 58.dp, end = 14.dp)
                    .widthIn(max = 420.dp).fillMaxWidth(0.62f)
                    .heightIn(max = 420.dp)
                    .background(Color(0xE6101722), RoundedCornerShape(14.dp))
                    .verticalScroll(rememberScrollState())
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("INFORMAÇÕES DO VÍDEO", color = Color(0xFF63E4F2),
                        fontSize = 10.sp, fontWeight = FontWeight.Black)
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { showVideoInfo = false }) {
                        Text("FECHAR", color = Color.White, fontSize = 9.sp)
                    }
                }
                Text(videoInfoText, color = Color(0xFFE0E8F5), fontSize = 11.sp, lineHeight = 16.sp)
            }
        }
    }
}

private fun sha256File(file: File): String {
    require(file.isFile) { "libmpv.so não encontrado" }
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().buffered().use { input ->
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            digest.update(buffer, 0, count)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

private data class MpvTrackInfo(val id: Int, val label: String, val selected: Boolean)

@Composable
private fun FilterChoice(label: String, selected: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    TextButton(onClick = onClick, enabled = enabled, contentPadding = PaddingValues(horizontal = 5.dp, vertical = 0.dp)) {
        Text(if (selected) "✓ $label" else label,
            color = if (selected) Color(0xFF63E4F2) else Color.White, fontSize = 9.sp)
    }
}

@Composable
private fun DvdAdjustmentSlider(
    label: String, value: Float, valueLabel: String,
    range: ClosedFloatingPointRange<Float>, enabled: Boolean = true, onValueChange: (Float) -> Unit
) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, color = Color.White, fontSize = 9.sp)
            Spacer(Modifier.weight(1f))
            Text(valueLabel, color = Color(0xFF63E4F2), fontSize = 9.sp)
        }
        Slider(value = value.coerceIn(range.start, range.endInclusive), onValueChange = onValueChange,
            enabled = enabled, valueRange = range, modifier = Modifier.fillMaxWidth().height(24.dp))
    }
}

private fun signedDvdPercent(value: Float): String =
    (if (value > 0f) "+" else "") + value.toInt() + "%"

/**
 * Replace MPV's live video-filter chain through the documented vf command.
 * vf is an object-list property; setting it as a scalar string can report
 * success without creating the requested filter list on some libmpv builds.
 */
private fun formatDvdTime(seconds: Float): String {
    val total = seconds.toInt().coerceAtLeast(0)
    return String.format(Locale.ROOT, "%02d:%02d", total / 60, total % 60)
}
