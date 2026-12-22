package top.maary.darkbag.ui.bento

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.text.TextPaint
import android.text.TextUtils
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import com.google.android.material.R as MaterialR
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors
import kotlin.math.roundToInt

/**
 * Optical instrument Bento tile displaying a compact top-left label, top-right discrete
 * step tick scale matching the picker's real option count, and a bold tabular-nums value.
 */
class OpticalValueTile @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = MaterialR.attr.materialButtonTonalStyle
) : MaterialButton(context, attrs, defStyleAttr) {

    private val dp = resources.displayMetrics.density
    private val labelPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 12f, resources.displayMetrics)
        isFakeBoldText = true
    }
    private val marksPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
        strokeWidth = 3f * dp
    }

    private var label: String = ""
    private var position: Int = -1
    private var count: Int = 0
    private var isEmphasized: Boolean = false
    private val baseTopPaddingPx: Int = (labelPaint.fontSpacing + 14f * dp).roundToInt()
    private val baseHorizontalPaddingPx: Int = (10f * dp).roundToInt()
    private val baseBottomPaddingPx: Int = (10f * dp).roundToInt()

    init {
        insetTop = 0
        insetBottom = 0
        insetLeft = 0
        insetRight = 0
        isAllCaps = false
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        minHeight = (84f * dp).roundToInt()
        minimumHeight = minHeight
        strokeWidth = 0
        gravity = Gravity.START or Gravity.BOTTOM
        textAlignment = View.TEXT_ALIGNMENT_VIEW_START
        fontFeatureSettings = "tnum"
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 21f)
        setTypeface(typeface, android.graphics.Typeface.BOLD)
        setPaddingRelative(baseHorizontalPaddingPx, baseTopPaddingPx, baseHorizontalPaddingPx, baseBottomPaddingPx)
    }

    fun bindValue(
        title: String,
        value: String,
        index: Int,
        size: Int,
        emphasized: Boolean = false
    ) {
        label = title
        position = index
        count = size
        isEmphasized = emphasized
        text = value
        contentDescription = "$title, $value"
        isSelected = emphasized

        val fillAttr = if (emphasized) android.R.attr.colorPrimary else MaterialR.attr.colorSurface
        val inkAttr = if (emphasized) MaterialR.attr.colorOnPrimary else MaterialR.attr.colorOnSurface
        backgroundTintList = ColorStateList.valueOf(MaterialColors.getColor(this, fillAttr))
        setTextColor(MaterialColors.getColor(this, inkAttr))
        strokeWidth = 0
        setPaddingRelative(baseHorizontalPaddingPx, baseTopPaddingPx, baseHorizontalPaddingPx, baseBottomPaddingPx)
        M3ExpressiveMotion.applyBentoButtonShape(
            button = this,
            isActive = emphasized,
            restingDp = 16f,
            activeDp = 14f,
            pressedDp = 10f
        )
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val inset = 10f * dp
        val available = width - inset * 2
        if (available <= 0f || label.isEmpty()) return

        val rtl = layoutDirection == View.LAYOUT_DIRECTION_RTL
        val step = 7f * dp
        val centerY = inset + labelPaint.fontSpacing / 2f
        val showScale = count > 1 && position in 0 until count &&
            labelPaint.measureText(label) + step * count + 8f * dp <= available

        if (showScale) {
            marksPaint.color = currentTextColor
            for (i in 0 until count) {
                val fromEnd = inset + 2f * dp + (count - 1 - i) * step
                val x = if (rtl) fromEnd else width - fromEnd
                marksPaint.alpha = if (i == position) 255 else 102
                val halfH = if (i == position) 4.5f * dp else 1.5f * dp
                canvas.drawLine(x, centerY - halfH, x, centerY + halfH, marksPaint)
            }
        }

        val labelColor = if (isEmphasized) {
            currentTextColor
        } else {
            MaterialColors.getColor(this, MaterialR.attr.colorOnSurfaceVariant, currentTextColor)
        }
        labelPaint.color = labelColor
        labelPaint.textAlign = if (rtl) Paint.Align.RIGHT else Paint.Align.LEFT
        val maxLabelWidth = if (showScale) {
            (available - step * count - 8f * dp).coerceAtLeast(0f)
        } else {
            available
        }
        val display = TextUtils.ellipsize(label, labelPaint, maxLabelWidth, TextUtils.TruncateAt.END)
        val labelX = if (rtl) width - inset else inset
        canvas.drawText(display.toString(), labelX, inset - labelPaint.ascent(), labelPaint)
    }
}
