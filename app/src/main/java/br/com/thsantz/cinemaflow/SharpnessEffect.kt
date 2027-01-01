package br.com.thsantz.cinemaflow

import android.content.Context
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.ConvolutionFunction1D
import androidx.media3.effect.GlShaderProgram
import androidx.media3.effect.RgbMatrix
import androidx.media3.effect.SeparableConvolution

/**
 * Lightweight separable high-boost sharpener (unsharp-mask style).
 * The horizontal and vertical passes use a normalized 3-tap kernel.
 * HDR input is routed through an identity RGB matrix, never sharpened.
 */
@UnstableApi
internal class SharpnessEffect : SeparableConvolution() {
    @Volatile
    var amount: Float = 0f

    override fun getConvolution(presentationTimeUs: Long): ConvolutionFunction1D {
        val strength = amount.coerceIn(0f, 1f) * 0.25f
        return object : ConvolutionFunction1D {
            override fun domainStart(): Float = -1f
            override fun domainEnd(): Float = 1f

            override fun value(samplePosition: Float): Float = when {
                kotlin.math.abs(samplePosition) < 0.5f -> 1f + 2f * strength
                kotlin.math.abs(kotlin.math.abs(samplePosition) - 1f) < 0.5f -> -strength
                else -> 0f
            }
        }
    }

    override fun isNoOp(inputWidth: Int, inputHeight: Int): Boolean =
        amount <= 0.0001f

    @Throws(VideoFrameProcessingException::class)
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram {
        if (!useHdr) return super.toGlShaderProgram(context, false)
        val identity = object : RgbMatrix {
            override fun getMatrix(presentationTimeUs: Long, useHdr: Boolean): FloatArray =
                IDENTITY_MATRIX
        }
        return identity.toGlShaderProgram(context, true)
    }

    private companion object {
        val IDENTITY_MATRIX = floatArrayOf(
            1f, 0f, 0f, 0f,
            0f, 1f, 0f, 0f,
            0f, 0f, 1f, 0f,
            0f, 0f, 0f, 1f
        )
    }
}
