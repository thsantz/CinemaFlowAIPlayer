package br.com.thsantz.cinemaflow

import android.content.Context
import android.net.Uri
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.util.VLCVideoLayout

/**
 * LibVLC-backed playback core.
 *
 * Digital bitstream passthrough is deliberately disabled so compressed audio is decoded
 * inside VLC and sent to Android as PCM. This is the compatibility path for devices that
 * cannot decode or output DTS/TrueHD/E-AC-3 directly.
 */
internal class LibVlcPlaybackEngine(
    context: Context,
    private val onEvent: (Int) -> Unit = {}
) {
    private val libVlc = LibVLC(
        context.applicationContext,
        arrayListOf(
            "--no-spdif",
            "--audio-time-stretch",
            "--no-video-title-show",
            "--file-caching=500"
        )
    )

    val player: MediaPlayer = MediaPlayer(libVlc)

    init {
        player.setEventListener { event -> onEvent(event.type) }
    }

    fun attach(layout: VLCVideoLayout) {
        player.attachViews(layout, null, false, false)
    }

    fun play(uri: Uri) {
        val media = Media(libVlc, uri)
        media.addOption(":no-spdif")
        media.addOption(":audio-time-stretch")
        player.media = media
        media.release()
        player.play()
    }

    fun pause() = player.pause()
    fun resume() = player.play()
    fun seekTo(positionMs: Long) = player.setTime(positionMs.coerceAtLeast(0L))
    fun setRate(rate: Float) = player.setRate(rate.coerceIn(0.25f, 4f))
    fun selectAudioTrack(trackId: Int) = player.setAudioTrack(trackId)
    fun selectSubtitleTrack(trackId: Int) = player.setSpuTrack(trackId)

    fun audioTracks(): List<Pair<Int, String>> =
        player.audioTracks?.map { it.id to it.name }.orEmpty()

    fun subtitleTracks(): List<Pair<Int, String>> =
        player.spuTracks?.map { it.id to it.name }.orEmpty()

    fun release() {
        runCatching { player.stop() }
        runCatching { player.detachViews() }
        runCatching { player.setEventListener(null) }
        runCatching { player.release() }
        runCatching { libVlc.release() }
    }
}
