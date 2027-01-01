package br.com.thsantz.cinemaflow

import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Build
import android.view.Display
import android.view.WindowManager

/**
 * Reports the physical display's HDR capabilities.
 *
 * This is deliberately separate from source metadata: an HDR-capable display
 * does not mean an SDR frame has been converted to HDR10.
 */
data class HdrDisplayCapabilities(
    val hdr10Supported: Boolean,
    val hdr10PlusSupported: Boolean,
    val hlgSupported: Boolean,
    val dolbyVisionSupported: Boolean,
    val hdrTypes: List<Int>,
    val wideColorGamut: Boolean
) {
    val summary: String
        get() = when {
            dolbyVisionSupported -> "Tela anuncia Dolby Vision"
            hdr10PlusSupported -> "Tela anuncia HDR10+"
            hdr10Supported -> "Tela anuncia HDR10" +
                if (wideColorGamut) " + wide color gamut" else ""
            hlgSupported -> "Tela anuncia HLG"
            else -> "Tela sem HDR anunciado"
        }

    companion object {
        fun read(context: Context): HdrDisplayCapabilities {
            val display = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                context.getSystemService(DisplayManager::class.java)
                    ?.getDisplay(Display.DEFAULT_DISPLAY)
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(WindowManager::class.java)?.defaultDisplay
            }
            val types = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                display?.hdrCapabilities?.supportedHdrTypes?.toList().orEmpty()
            } else emptyList()
            val wide = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                display?.isWideColorGamut == true
            return HdrDisplayCapabilities(
                hdr10Supported = types.contains(Display.HdrCapabilities.HDR_TYPE_HDR10),
                hdr10PlusSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                    types.contains(Display.HdrCapabilities.HDR_TYPE_HDR10_PLUS),
                hlgSupported = types.contains(Display.HdrCapabilities.HDR_TYPE_HLG),
                dolbyVisionSupported = types.contains(Display.HdrCapabilities.HDR_TYPE_DOLBY_VISION),
                hdrTypes = types,
                wideColorGamut = wide
            )
        }
    }
}
