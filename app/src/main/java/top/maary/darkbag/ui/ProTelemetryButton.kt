package top.maary.darkbag.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View
import com.google.android.material.button.MaterialButton

/**
 * Compact PRO camera telemetry tile with a subtle bottom range rail mirroring either
 * a live normalized [rangeFraction] or the currently open [ProDialWheelView].
 */
class ProTelemetryButton @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = com.google.android.material.R.attr.materialButtonTonalStyle
) : MaterialButton(context, attrs, defStyleAttr) {

    private val ink = Paint(Paint.ANTI_ALIAS_FLAG)
    private val unit = resources.displayMetrics.density
    private var dial: ProDialWheelView? = null

    var rangeFraction: Float? = null
        set(value) {
            val clamped = value?.coerceIn(0f, 1f)
            if (field != clamped) {
                field = clamped
                invalidate()
            }
        }

    fun bindDial(target: ProDialWheelView?) {
        if (dial === target) return
        dial?.let { if (it.readout === this) it.readout = null }
        dial = target
        target?.readout = this
        invalidate()
    }

    override fun onDetachedFromWindow() {
        dial?.let { if (it.readout === this) it.readout = null }
        dial = null
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val fraction = (dial?.stopFraction ?: rangeFraction)?.coerceIn(0f, 1f) ?: return
        val inset = 9f * unit
        val span = width - 2f * inset
        val y = height - 5f * unit
        val content = layout ?: return
        if (span < 12f * unit || (height + content.height) / 2f > y - 1.5f * unit) return

        val rtl = layoutDirection == View.LAYOUT_DIRECTION_RTL
        val effectiveFraction = if (rtl) 1f - fraction else fraction
        val x = inset + effectiveFraction * span

        ink.color = currentTextColor
        ink.alpha = 56
        val railHalf = 1.25f * unit
        canvas.drawRoundRect(inset, y - railHalf, width - inset, y + railHalf, railHalf, railHalf, ink)

        ink.alpha = 255
        val pillHalfW = 4f * unit
        val pillHalfH = 2.1f * unit
        canvas.drawRoundRect(x - pillHalfW, y - pillHalfH, x + pillHalfW, y + pillHalfH, pillHalfH, pillHalfH, ink)
    }
}
