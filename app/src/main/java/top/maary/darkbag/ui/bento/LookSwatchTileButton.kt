package top.maary.darkbag.ui.bento

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import androidx.core.graphics.ColorUtils
import com.google.android.material.R as MaterialR
import com.google.android.material.button.MaterialButton
import top.maary.darkbag.models.ColorLook
import top.maary.darkbag.ui.CameraLookSwatch
import kotlin.math.roundToInt

/**
 * Visual Bento Look card extending [MaterialButton] so existing button lookups
 * remain compatible while rendering a leading 4-band [CameraLookSwatch] palette strip
 * and an optional compact category micro-label above the bold look name.
 */
class LookSwatchTileButton @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = MaterialR.attr.materialButtonTonalStyle
) : MaterialButton(context, attrs, defStyleAttr) {

    private val dp = resources.displayMetrics.density
    private val swatchPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val chevronPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = 1.8f * dp
    }
    private val categoryPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 10f, resources.displayMetrics)
        isFakeBoldText = true
    }

    private var palette: IntArray = CameraLookSwatch.paletteColors(ColorLook.Everyday, hasLut = false)
    private var categoryLabel: String = ""

    private val swatchW = 34f * dp
    private val swatchH = 28f * dp
    private val startInset = 10f * dp
    private val baseEndPadPx = (10f * dp).roundToInt()
    private val chevronEndPadPx = (32f * dp).roundToInt()
    private val textStartPadPx = (startInset + swatchW + 10f * dp).roundToInt()

    var showTrailingChevron: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            updatePadding()
            invalidate()
        }

    private fun currentEndPadPx(): Int = if (showTrailingChevron) chevronEndPadPx else baseEndPadPx

    private fun updatePadding() {
        val topPad = if (categoryLabel.isNotEmpty()) (18f * dp).roundToInt() else (8f * dp).roundToInt()
        val bottomPad = if (categoryLabel.isNotEmpty()) (6f * dp).roundToInt() else (8f * dp).roundToInt()
        setPaddingRelative(textStartPadPx, topPad, currentEndPadPx(), bottomPad)
    }

    init {
        insetTop = 0
        insetBottom = 0
        insetLeft = 0
        insetRight = 0
        isAllCaps = false
        maxLines = 2
        ellipsize = TextUtils.TruncateAt.END
        strokeWidth = 0
        cornerRadius = (14f * dp).roundToInt()
        minimumHeight = (64f * dp).roundToInt()
        minHeight = minimumHeight
        gravity = Gravity.START or Gravity.CENTER_VERTICAL
        textAlignment = View.TEXT_ALIGNMENT_VIEW_START
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
        setTypeface(typeface, Typeface.BOLD)
        setPaddingRelative(textStartPadPx, (8f * dp).roundToInt(), currentEndPadPx(), (8f * dp).roundToInt())
        M3ExpressiveMotion.applyBentoButtonShape(
            button = this,
            isActive = false,
            restingDp = 14f,
            activeDp = 14f,
            pressedDp = 10f
        )
    }

    fun bindSwatch(look: ColorLook, category: String = "", hasLut: Boolean = false) {
        palette = CameraLookSwatch.paletteColors(look, hasLut)
        categoryLabel = category
        updatePadding()
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0) return

        val rtl = layoutDirection == View.LAYOUT_DIRECTION_RTL
        val swatchLeft = if (rtl) width - startInset - swatchW else startInset
        val swatchTop = (height - swatchH) * 0.5f
        val gap = 1.5f * dp
        val unit = (swatchW - 3f * gap) / 4.5f
        var x = swatchLeft
        val corner = 2f * dp

        for (i in palette.indices) {
            val segW = if (i == 1) unit * 1.5f else unit
            swatchPaint.color = palette[i]
            canvas.drawRoundRect(x, swatchTop, x + segW, swatchTop + swatchH, corner, corner, swatchPaint)
            x += segW + gap
        }

        if (categoryLabel.isNotEmpty()) {
            categoryPaint.color = ColorUtils.setAlphaComponent(currentTextColor, 185)
            val maxTextW = (width - textStartPadPx - currentEndPadPx()).toFloat().coerceAtLeast(0f)
            if (maxTextW > 0f) {
                val drawn = TextUtils.ellipsize(categoryLabel, categoryPaint, maxTextW, TextUtils.TruncateAt.END)
                val catY = (10f * dp) - categoryPaint.ascent()
                if (rtl) {
                    val catW = categoryPaint.measureText(drawn, 0, drawn.length)
                    canvas.drawText(drawn, 0, drawn.length, width - textStartPadPx - catW, catY, categoryPaint)
                } else {
                    canvas.drawText(drawn, 0, drawn.length, textStartPadPx.toFloat(), catY, categoryPaint)
                }
            }
        }

        if (showTrailingChevron) {
            chevronPaint.color = ColorUtils.setAlphaComponent(currentTextColor, 140)
            val midY = height * 0.5f
            val arm = 4.5f * dp
            val tipX = if (rtl) 14f * dp else width - 14f * dp
            val baseX = if (rtl) tipX + arm else tipX - arm
            canvas.drawLine(baseX, midY - arm, tipX, midY, chevronPaint)
            canvas.drawLine(tipX, midY, baseX, midY + arm, chevronPaint)
        }
    }
}
