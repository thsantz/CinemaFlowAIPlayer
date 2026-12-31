package br.com.thsantz.cinemaflow

import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.RgbMatrix

/**
 * Mutable single-pass SDR grade.
 *
 * All controls start at a mathematically neutral value. HDR frames are intentionally
 * left untouched so the source transfer and dynamic range are preserved.
 */
@UnstableApi
internal class ColorGradeEffect : RgbMatrix {
    @Volatile private var saturationPercent: Float = 100f
    @Volatile private var contrastPercent: Float = 0f
    @Volatile private var brightnessPercent: Float = 0f
    @Volatile private var shadowsPercent: Float = 0f
    @Volatile private var bypassProcessing: Boolean = false

    fun update(
        saturationPercent: Float,
        contrastPercent: Float,
        brightnessPercent: Float,
        shadowsPercent: Float,
        bypass: Boolean = false
    ) {
        this.saturationPercent = saturationPercent.coerceIn(0f, 200f)
        this.contrastPercent = contrastPercent.coerceIn(-100f, 100f)
        this.brightnessPercent = brightnessPercent.coerceIn(-100f, 100f)
        this.shadowsPercent = shadowsPercent.coerceIn(-100f, 100f)
        this.bypassProcessing = bypass
    }

    override fun getMatrix(presentationTimeUs: Long, useHdr: Boolean): FloatArray {
        // High-resolution playback bypasses every image transform. Native HDR/DV
        // also remains untouched regardless of the user's SDR controls.
        if (bypassProcessing || useHdr) return IDENTITY_MATRIX

        val saturation = saturationPercent / 100f
        val contrast = (contrastPercent / 100f) * 0.6f
        val contrastFactor = (1f + contrast) / (1.0001f - contrast)
        val wr = 0.2126f
        val wg = 0.7152f
        val wb = 0.0722f
        val inverseSat = 1f - saturation

        val rR = (inverseSat * wr + saturation) * contrastFactor
        val rG = (inverseSat * wg) * contrastFactor
        val rB = (inverseSat * wb) * contrastFactor
        val gR = (inverseSat * wr) * contrastFactor
        val gG = (inverseSat * wg + saturation) * contrastFactor
        val gB = (inverseSat * wb) * contrastFactor
        val bR = (inverseSat * wr) * contrastFactor
        val bG = (inverseSat * wg) * contrastFactor
        val bB = (inverseSat * wb + saturation) * contrastFactor

        val lift = (brightnessPercent / 100f) * 0.10f +
            (shadowsPercent / 100f) * 0.06f
        val offset = ((1f - contrastFactor) * 0.5f) + lift

        return floatArrayOf(
            rR, gR, bR, 0f,
            rG, gG, bG, 0f,
            rB, gB, bB, 0f,
            offset, offset, offset, 1f
        )
    }

    override fun isNoOp(inputWidth: Int, inputHeight: Int): Boolean =
        bypassProcessing ||
            maxOf(inputWidth, inputHeight) > 1920 || minOf(inputWidth, inputHeight) > 1080 ||
            (saturationPercent == 100f &&
                contrastPercent == 0f &&
                brightnessPercent == 0f &&
                shadowsPercent == 0f)

    private companion object {
        val IDENTITY_MATRIX = floatArrayOf(
            1f, 0f, 0f, 0f,
            0f, 1f, 0f, 0f,
            0f, 0f, 1f, 0f,
            0f, 0f, 0f, 1f
        )
    }
}
