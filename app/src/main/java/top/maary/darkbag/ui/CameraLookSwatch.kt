package top.maary.darkbag.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View
import top.maary.darkbag.models.ColorLook

/** Static decorative palette cue for the active color look family (no UI-thread sampling). */
class CameraLookSwatch @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private enum class Palette(vararg val colors: Int) {
        DAY(0xEBE0BC, 0xBCC0A5, 0x799994, 0x445C58),
        FILM(0xFFD99F, 0xE79661, 0x9C4837, 0x43474B),
        SLIDE(0xF7C061, 0xDF6247, 0x3A8B9D, 0x1E3855),
        MONO(0xEDEBE4, 0xBBB7B2, 0x797571, 0x262524),
        LOG(0xCAC4BB, 0xA39F94, 0x807F79, 0x55554F),
        LUT(0xF9B96E, 0xD27044, 0x398483, 0x11364A)
    }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var palette = Palette.DAY

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun bind(look: ColorLook, hasLut: Boolean) {
        val next = resolvePalette(look, hasLut)
        if (palette == next) return
        palette = next
        invalidate()
    }

    companion object {
        @JvmStatic
        fun primarySeedColor(look: ColorLook, hasLut: Boolean): Int {
            return 0xFF000000.toInt() or resolvePalette(look, hasLut).colors[1]
        }

        @JvmStatic
        fun paletteColors(look: ColorLook, hasLut: Boolean = false): IntArray {
            val colors = resolvePalette(look, hasLut).colors
            return IntArray(colors.size) { idx -> 0xFF000000.toInt() or colors[idx] }
        }

        private fun resolvePalette(look: ColorLook, hasLut: Boolean): Palette = when (look) {
            ColorLook.Everyday, is ColorLook.Standard -> Palette.DAY
            is ColorLook.LogLut -> if (hasLut) Palette.LUT else Palette.LOG
            is ColorLook.ModernFilm -> when {
                look.recipe.stock.isMono -> Palette.MONO
                look.recipe.stock.isSlide -> Palette.SLIDE
                else -> Palette.FILM
            }
        }
    }

    override fun onDraw(canvas: Canvas) {
        if (width <= 0 || height <= 0) return
        val gap = resources.displayMetrics.density * 1.5f
        val unit = (width - 3 * gap) / 4.5f
        var start = 0f
        palette.colors.forEachIndexed { index, color ->
            val end = start + if (index == 1) unit * 1.5f else unit
            paint.color = 0xFF000000.toInt() or color
            canvas.drawRoundRect(start, 0f, end, height.toFloat(), gap, gap, paint)
            start = end + gap
        }
    }
}
