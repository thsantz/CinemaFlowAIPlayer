package br.com.thsantz.cinemaflow

import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.RgbMatrix

/**
 * Mutable single-pass SDR grade.
 *
 * The neutral UI position (100%) includes a restrained +5% saturation baseline to
 * compensate for the slightly muted appearance of many SDR transfers. HDR frames are
 * intentionally left untouched until they are explicitly tone-mapped to SDR.
 */
@UnstableApi
internal class ColorGradeEffect : RgbMatrix {
    @Volatile private var saturationPercent: Float = 105f
    @Volatile private var contrastPercent: Float = 0f
    @Volatile private var brightnessPercent: Float = 0f
    @Volatile private var shadowsPercent: Float = 0f

    fun update(
        saturationPercent: Float,
        contrastPercent: Float,
        brightnessPercent: Float,
        shadowsPercent: Float
    ) {
        this.saturationPercent = (saturationPercent.coerceIn(0f, 200f) * 1.05f).coerceIn(0f, 210f)
        this.contrastPercent = contrastPercent.coerceIn(-100f, 100f)
        this.brightnessPercent = brightnessPercent.coerceIn(-100f, 100f)
        this.shadowsPercent = shadowsPercent.coerceIn(-100f, 100f)
    }

    override fun getMatrix(presentationTimeUs: Long, useHdr: Boolean): FloatArray {
        // Never apply an SDR matrix directly to native HDR/Dolby Vision frames.
        if (useHdr) return IDENTITY_MATRIX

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
        saturationPercent == 100f &&
            contrastPercent == 0f &&
            brightnessPercent == 0f &&
            shadowsPercent == 0f

    private companion object {
        val IDENTITY_MATRIX = floatArrayOf(
            1f, 0f, 0f, 0f,
            0f, 1f, 0f, 0f,
            0f, 0f, 1f, 0f,
            0f, 0f, 0f, 1f
        )
    }
}
