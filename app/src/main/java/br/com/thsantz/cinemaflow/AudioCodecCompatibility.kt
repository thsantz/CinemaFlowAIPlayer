package br.com.thsantz.cinemaflow

import android.media.MediaCodecList

object AudioCodecCompatibility {
    private val popular = linkedMapOf(
        "AAC / AAC-LC" to listOf("audio/mp4a-latm"),
        "MP3" to listOf("audio/mpeg"),
        "FLAC" to listOf("audio/flac"),
        "Opus" to listOf("audio/opus"),
        "Vorbis" to listOf("audio/vorbis"),
        "PCM / WAV" to listOf("audio/raw", "audio/g711-alaw", "audio/g711-mlaw"),
        "AC-3 / Dolby Digital" to listOf("audio/ac3"),
        "E-AC-3 / Dolby Digital Plus" to listOf("audio/eac3"),
        "E-AC-3 JOC / Atmos" to listOf("audio/eac3-joc"),
        "DTS" to listOf("audio/vnd.dts"),
        "DTS-HD" to listOf("audio/vnd.dts.hd"),
        "Dolby TrueHD" to listOf("audio/true-hd"),
        "AMR" to listOf("audio/3gpp", "audio/amr-wb"),
        "ALAC" to listOf("audio/alac"),
        "MPEG-H 3D Audio" to listOf("audio/mha1", "audio/mhm1"),
        "IAMF" to listOf("audio/iamf")
    )

    data class Report(val available: List<String>, val decoders: List<String>)

    fun scan(): Report {
        val infos = runCatching { MediaCodecList(MediaCodecList.ALL_CODECS).codecInfos.toList() }
            .getOrDefault(emptyList()).filter { !it.isEncoder }
        val mimeSet = infos.flatMap { it.supportedTypes.map(String::lowercase) }.toSet()
        val available = popular.mapNotNull { (label, mimes) ->
            if (mimes.any { it in mimeSet }) label else null
        }
        val decoders = infos.flatMap { info ->
            info.supportedTypes.filter { it.startsWith("audio/", true) }.map { info.name + " [" + it.lowercase() + "]" }
        }.distinct().sorted()
        return Report(available, decoders)
    }

    fun record() {
        val report = scan()
        DiagnosticsLogger.record("AUDIO_CODEC_INVENTORY",
            "advertised=" + report.available.joinToString(",") +
                "; decoders=" + report.decoders.joinToString(" || ") +
                "; note=Android decoder inventory; stream profile/layout support must still be tested")
    }
}
