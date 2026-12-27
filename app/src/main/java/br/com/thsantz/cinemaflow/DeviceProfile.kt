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
            val manager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            val display = manager.defaultDisplay
            val refresh = display?.refreshRate ?: 0f
            val hdrTypes: IntArray = display?.hdrCapabilities?.supportedHdrTypes ?: intArrayOf()
            val hdrNames = buildList<String> {
                if (2 in hdrTypes) add("HDR10")
                if (3 in hdrTypes) add("HLG")
                if (4 in hdrTypes) add("HDR10+")
                if (1 in hdrTypes) add("Dolby Vision")
            }.ifEmpty { listOf("Não anunciado pelo display") }.joinToString(" • ")

            val decoderTypes: Set<String> = runCatching {
                MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
                    .asSequence()
                    .filterNot { codec -> codec.isEncoder }
                    .flatMap { codec -> codec.supportedTypes.asSequence() }
                    .map { type -> type.lowercase(java.util.Locale.ROOT) }
                    .toSet()
            }.getOrDefault(emptySet())

            return DeviceProfile(
                deviceName = "${Build.MANUFACTURER} ${Build.MODEL}",
                refreshRate = String.format(java.util.Locale.US, "%.0f Hz", refresh),
                hdrFormats = hdrNames,
                hevcDecoder = "video/hevc" in decoderTypes,
                av1Decoder = "video/av01" in decoderTypes
            )
        }
    }
}
