package br.com.thsantz.cinemaflow

import android.content.Context
import android.media.MediaCodecList
import android.os.Build
import android.view.WindowManager

data class DeviceProfile(
    val deviceName: String,
    val refreshRate: String,
    val hdrFormats: String,
    val hevcDecoder: Boolean,
    val av1Decoder: Boolean
) {
    companion object {
        fun read(context: Context): DeviceProfile {
            val display = context.getSystemService(WindowManager::class.java).defaultDisplay
            val refresh = display.refreshRate
            val hdrTypes = display.hdrCapabilities?.supportedHdrTypes.orEmpty()
            val hdrNames = buildList {
                if (2 in hdrTypes) add("HDR10")
                if (3 in hdrTypes) add("HLG")
                if (4 in hdrTypes) add("HDR10+")
                if (1 in hdrTypes) add("Dolby Vision")
            }.ifEmpty { listOf("Não anunciado pelo display") }.joinToString(" • ")
            val decoders = runCatching {
                MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
                    .filterNot { it.isEncoder }
                    .flatMap { it.supportedTypes }
                    .map { it.lowercase() }
                    .toSet()
            }.getOrDefault(emptySet())
            return DeviceProfile(
                deviceName = "${Build.MANUFACTURER} ${Build.MODEL}",
                refreshRate = String.format(java.util.Locale.US, "%.0f Hz", refresh),
                hdrFormats = hdrNames,
                hevcDecoder = decoders.any { it == "video/hevc" },
                av1Decoder = decoders.any { it == "video/av01" }
            )
        }
    }
}
