package top.maary.darkbag.fragments.settings

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.text.TextPaint
import android.text.TextUtils
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import com.google.android.material.R as MaterialR
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors
import kotlin.math.roundToInt

/** An optical preset button. The marks follow the same ordered choices as the picker. */
class OpticalValueTile(context: Context, attrs: AttributeSet?) : MaterialButton(context, attrs) {
    private val dp = resources.displayMetrics.density
    private val labelPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 12f, resources.displayMetrics)
        isFakeBoldText = true
    }
    private val marks = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
        strokeWidth = 3f * dp
    }
    private var label = ""
    private var position = -1
    private var count = 0

    fun bindValue(title: String, value: String, index: Int, size: Int, emphasized: Boolean = false) {
        label = title
        position = index
        count = size
        text = value
        contentDescription = "$title, $value"
        val fill = if (emphasized) androidx.appcompat.R.attr.colorPrimary else MaterialR.attr.colorSurface
        val ink = if (emphasized) MaterialR.attr.colorOnPrimary else MaterialR.attr.colorOnSurface
        backgroundTintList = ColorStateList.valueOf(MaterialColors.getColor(this, fill))
        setTextColor(MaterialColors.getColor(this, ink))
        setPaddingRelative(paddingStart, (labelPaint.fontSpacing + 16f * dp).roundToInt(), paddingEnd, paddingBottom)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val inset = 10f * dp
        val available = width - inset * 2
        if (available <= 0f || label.isEmpty()) return
        val rtl = layoutDirection == View.LAYOUT_DIRECTION_RTL
        val step = 7f * dp
        val center = inset + labelPaint.fontSpacing / 2
        val showScale = count > 1 && position in 0 until count &&
            labelPaint.measureText(label) + step * count + 6f * dp <= available
        if (showScale) {
            marks.color = currentTextColor
            for (i in 0 until count) {
                val fromEnd = inset + 2f * dp + (count - 1 - i) * step
                val x = if (rtl) fromEnd else width - fromEnd
                marks.alpha = if (i == position) 255 else 110
                val half = if (i == position) 4f * dp else dp
                canvas.drawLine(x, center - half, x, center + half, marks)
            }
        }
        labelPaint.color = currentTextColor
        labelPaint.textAlign = if (rtl) Paint.Align.RIGHT else Paint.Align.LEFT
        val display = TextUtils.ellipsize(label, labelPaint, available, TextUtils.TruncateAt.END)
        canvas.drawText(display.toString(), if (rtl) width - inset else inset, inset - labelPaint.ascent(), labelPaint)
    }
}
