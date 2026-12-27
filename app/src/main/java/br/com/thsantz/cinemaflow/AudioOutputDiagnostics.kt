package br.com.thsantz.cinemaflow

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack

/**
 * Captures Android's advertised direct-playback capabilities.
 * This is diagnostic only: it does not force passthrough or claim that a codec is active.
 */
object AudioOutputDiagnostics {
    fun record(context: Context) {
        if (android.os.Build.VERSION.SDK_INT < 29) return
        runCatching {
            val manager = context.getSystemService(AudioManager::class.java) ?: return
            val devices = manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                .filter { it.isSink }
                .joinToString(" || ") { device ->
                    "name=${device.productName};type=${device.type};" +
                        "channels=${device.channelCounts.joinToString(",")};" +
                        "encodings=${device.encodings.joinToString(",")};" +
                        "sampleRates=${device.sampleRates.joinToString(",")}"
                }
            DiagnosticsLogger.record(
                "AUDIO_OUTPUT_DEVICES",
                if (devices.isBlank()) "No output devices reported" else devices
            )

            val attributes = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                .build()
            val codecs = listOf(
                "PCM_16BIT" to AudioFormat.ENCODING_PCM_16BIT,
                "AAC_LC" to AudioFormat.ENCODING_AAC_LC,
                "AC3" to AudioFormat.ENCODING_AC3,
                "E_AC3" to AudioFormat.ENCODING_E_AC3,
                "E_AC3_JOC_ATMOS" to AudioFormat.ENCODING_E_AC3_JOC
            )
            val layouts = listOf(
                "2.0" to AudioFormat.CHANNEL_OUT_STEREO,
                "5.1" to AudioFormat.CHANNEL_OUT_5POINT1,
                "7.1" to AudioFormat.CHANNEL_OUT_7POINT1
            )
            val supported = buildList {
                codecs.forEach { (codecName, encoding) ->
                    layouts.forEach { (layoutName, channelMask) ->
                        val format = AudioFormat.Builder()
                            .setEncoding(encoding)
                            .setSampleRate(48_000)
                            .setChannelMask(channelMask)
                            .build()
                        val direct = runCatching {
                            AudioTrack.isDirectPlaybackSupported(format, attributes)
                        }.getOrDefault(false)
                        if (direct) add("$codecName/$layoutName")
                    }
                }
            }
            DiagnosticsLogger.record(
                "AUDIO_DIRECT_PLAYBACK_CAPS",
                "sampleRate=48000; supported=${supported.joinToString(",").ifBlank { "none reported" }}; " +
                    "note=system capability query only, not proof of active passthrough"
            )
        }.onFailure { error ->
            DiagnosticsLogger.record("AUDIO_CAPABILITY_QUERY_ERROR", "${error.javaClass.simpleName}: ${error.message}")
        }
    }
}
