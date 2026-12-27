package br.com.thsantz.cinemaflow

import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.RgbMatrix

/**
 * Mutable, single-pass RGB grade. Media3's GL shader reads these values for each frame,
 * so sliders update the picture without replacing SmoothMotion's effect chain.
 *
 * Brightness and black-level lift are subtle linear-light offsets to reduce HDR clipping.
 */
@UnstableApi
internal class ColorGradeEffect : RgbMatrix {
    @Volatile private var saturationPercent: Float = 100f
    @Volatile private var contrastPercent: Float = 0f
    @Volatile private var brightnessPercent: Float = 0f
    @Volatile private var shadowsPercent: Float = 0f

    fun update(
        saturationPercent: Float,
        contrastPercent: Float,
        brightnessPercent: Float,
        shadowsPercent: Float
    ) {
        this.saturationPercent = saturationPercent.coerceIn(0f, 200f)
        this.contrastPercent = contrastPercent.coerceIn(-100f, 100f)
        this.brightnessPercent = brightnessPercent.coerceIn(-100f, 100f)
        this.shadowsPercent = shadowsPercent.coerceIn(-100f, 100f)
    }

    override fun getMatrix(presentationTimeUs: Long, useHdr: Boolean): FloatArray {
        // Keep native HDR/Dolby Vision pixels untouched by this SDR-oriented RGB grade.
        if (useHdr) return floatArrayOf(1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f)

        val saturation = saturationPercent / 100f
        val contrast = (contrastPercent / 100f) * 0.6f
        val contrastFactor = (1f + contrast) / (1.0001f - contrast)

        // Linear-light luma coefficients: BT.2020 for HDR, BT.709 for SDR.
        val wr = if (useHdr) 0.2627f else 0.2126f
        val wg = if (useHdr) 0.6780f else 0.7152f
        val wb = if (useHdr) 0.0593f else 0.0722f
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

        // Lift adjusts the black floor; brightness is a separate exposure offset.
        val lift = (brightnessPercent / 100f) * 0.10f +
            (shadowsPercent / 100f) * 0.06f
        val offset = ((1f - contrastFactor) * 0.5f) + lift

        // Android/OpenGL column-major 4x4 color matrix.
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
}
