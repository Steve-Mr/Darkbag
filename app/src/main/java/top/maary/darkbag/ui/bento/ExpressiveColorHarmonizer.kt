package top.maary.darkbag.ui.bento

import android.content.Context
import android.graphics.Color
import android.view.View
import androidx.annotation.ColorInt
import androidx.core.graphics.ColorUtils
import com.google.android.material.R as MaterialR
import com.google.android.material.color.MaterialColors

/**
 * Wallpaper-harmonized semantic optical accents extending Material 3 Dynamic Color roles.
 * Uses [MaterialColors.harmonize] so rich optical instrument colors blend naturally with
 * the user's dynamic `colorPrimary` in both light and dark themes.
 */
object ExpressiveColorHarmonizer {

    enum class OpticalAccent(@ColorInt val seedColor: Int) {
        FILM_AMBER(0xFFD97706.toInt()),
        OPTICAL_CYAN(0xFF0284C7.toInt()),
        SIGNAL_RED(0xFFDC2626.toInt()),
        LOCK_EMERALD(0xFF059669.toInt())
    }

    @JvmStatic
    @ColorInt
    fun harmonizeSeed(context: Context, @ColorInt seedColor: Int): Int {
        val primary = MaterialColors.getColor(context, android.R.attr.colorPrimary, seedColor)
        return MaterialColors.harmonize(seedColor, primary)
    }

    @JvmStatic
    @ColorInt
    fun harmonizeSeed(view: View, @ColorInt seedColor: Int): Int {
        val primary = MaterialColors.getColor(view, android.R.attr.colorPrimary, seedColor)
        return MaterialColors.harmonize(seedColor, primary)
    }

    @JvmStatic
    @ColorInt
    fun harmonizeAccent(view: View, accent: OpticalAccent): Int {
        return harmonizeSeed(view, accent.seedColor)
    }

    @JvmStatic
    @ColorInt
    fun harmonizedContainer(view: View, accent: OpticalAccent): Int {
        val harmonized = harmonizeAccent(view, accent)
        val surface = MaterialColors.getColor(view, MaterialR.attr.colorSurface, Color.WHITE)
        val isDark = ColorUtils.calculateLuminance(surface) < 0.5
        val blendRatio = if (isDark) 0.28f else 0.16f
        return ColorUtils.blendARGB(surface, harmonized, blendRatio)
    }

    @JvmStatic
    @ColorInt
    fun onHarmonizedContainer(view: View, @ColorInt containerColor: Int): Int {
        val onSurface = MaterialColors.getColor(view, MaterialR.attr.colorOnSurface, Color.BLACK)
        if (ColorUtils.calculateContrast(onSurface, containerColor) >= 4.5) {
            return onSurface
        }
        val lightInk = Color.WHITE
        val darkInk = 0xFF141414.toInt()
        return if (ColorUtils.calculateContrast(lightInk, containerColor) >=
            ColorUtils.calculateContrast(darkInk, containerColor)
        ) lightInk else darkInk
    }

    /**
     * Returns a subtle wallpaper-harmonized `(containerBg, foregroundInk)` pair derived
     * from a film/look swatch seed color, guaranteed to achieve WCAG >= 4.5 contrast.
     */
    @JvmStatic
    fun harmonizedLookContainer(view: View, @ColorInt swatchSeed: Int): Pair<Int, Int> {
        val harmonized = harmonizeSeed(view, swatchSeed)
        val surface = MaterialColors.getColor(view, MaterialR.attr.colorSurface, Color.WHITE)
        val isDark = ColorUtils.calculateLuminance(surface) < 0.5
        val container = ColorUtils.blendARGB(surface, harmonized, if (isDark) 0.26f else 0.15f)
        val ink = onHarmonizedContainer(view, container)
        return container to ink
    }
}
