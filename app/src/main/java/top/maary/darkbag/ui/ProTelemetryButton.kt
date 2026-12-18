package top.maary.darkbag.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View
import com.google.android.material.button.MaterialButton
import top.maary.darkbag.R

/** A compact readout of the open dial. The wheel owns both the stops and all gestures. */
class ProTelemetryButton @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : MaterialButton(context, attrs) {
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG)
    private val unit = resources.displayMetrics.density
    private var dial: ProDialWheelView? = null

    internal fun bindDial(active: Boolean) {
        if (active == (dial != null)) return
        dial?.let { if (it.readout === this) it.readout = null }
        // Search only the local PRO module: settings can show multiple decks.
        dial = if (active) (parent?.parent as? View)?.findViewById(R.id.dial_wheel_view) else null
        dial?.readout = this
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val fraction = dial?.stopFraction ?: return
        val inset = 10f * unit
        val span = width - 2 * inset
        val y = height - 5f * unit
        // Never paint over the value when accessibility text fills a compact row.
        val content = layout ?: return
        if (span < 12f * unit || (height + content.height) / 2f > y - 2f * unit) return
        val x = inset + fraction * span
        ink.color = currentTextColor
        ink.alpha = 75
        canvas.drawRoundRect(inset, y - unit, width - inset, y + unit, unit, unit, ink)
        ink.alpha = 255
        canvas.drawRoundRect(x - 3f * unit, y - 1.5f * unit, x + 3f * unit, y + 1.5f * unit, unit, unit, ink)
    }
}
