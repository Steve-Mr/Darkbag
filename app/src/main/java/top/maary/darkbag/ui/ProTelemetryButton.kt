package top.maary.darkbag.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.util.AttributeSet
import android.view.View
import android.widget.TextView
import androidx.annotation.VisibleForTesting
import androidx.core.graphics.ColorUtils
import com.google.android.material.R as MaterialR
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors
import top.maary.darkbag.ui.bento.ExpressiveColorHarmonizer
import top.maary.darkbag.ui.bento.ExpressiveColorHarmonizer.OpticalAccent

/**
 * PRO camera telemetry Bento tile that doubles as a full-tile liquid fill meter.
 * - Auto state: pure porcelain surface (no liquid fill).
 * - [MeterMode.UNIPOLAR] (ISO, Shutter, Focus): left-to-right fill mirroring live value or dial.
 * - [MeterMode.BIPOLAR] (EV, WB): center-outward fill from 0.5 with harmonized cool/warm accents.
 * Uses dual-ink `clipRect` text passes so text over the filled region renders in container-on ink
 * while text over the unfilled porcelain region renders in `colorOnSurface`.
 */
class ProTelemetryButton @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = MaterialR.attr.materialButtonTonalStyle
) : MaterialButton(context, attrs, defStyleAttr) {

    enum class MeterMode { UNIPOLAR, BIPOLAR }

    private val unit = resources.displayMetrics.density
    private val clipPath = Path()
    private val boundsRect = RectF()
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val edgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * unit
    }
    private val centerTickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * unit
    }
    private var dial: ProDialWheelView? = null

    @VisibleForTesting
    internal var lastFillColorForTest: Int? = null
        private set

    var meterMode: MeterMode = MeterMode.UNIPOLAR
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    var isAutoState: Boolean = true
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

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

    /**
     * Strips baked [ForegroundColorSpan]s once on text assignment so [onDraw] can paint
     * dual-ink filled vs. unfilled text passes with zero per-frame allocations.
     */
    override fun setText(text: CharSequence?, type: TextView.BufferType?) {
        val sanitized = if (text is Spanned && text.getSpans(0, text.length, ForegroundColorSpan::class.java).isNotEmpty()) {
            SpannableStringBuilder(text).apply {
                getSpans(0, length, ForegroundColorSpan::class.java).forEach { removeSpan(it) }
            }
        } else {
            text
        }
        super.setText(sanitized, type)
    }

    override fun onDetachedFromWindow() {
        dial?.let { if (it.readout === this) it.readout = null }
        dial = null
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val rawFraction = (dial?.stopFraction ?: rangeFraction)?.coerceIn(0f, 1f)
        val shouldFill = (!isAutoState || isSelected) && rawFraction != null && width > 0 && height > 0
        if (!shouldFill) {
            lastFillColorForTest = null
            super.onDraw(canvas)
            return
        }

        val surface = MaterialColors.getColor(this, MaterialR.attr.colorSurface, Color.WHITE)
        val onSurface = MaterialColors.getColor(this, MaterialR.attr.colorOnSurface, Color.BLACK)
        val isDark = ColorUtils.calculateLuminance(surface) < 0.5
        val inset = strokeWidth * 0.5f
        boundsRect.set(inset, inset, width - inset, height - inset)
        val r = (cornerRadius.toFloat() - inset).coerceAtLeast(0f)

        clipPath.reset()
        clipPath.addRoundRect(boundsRect, r, r, Path.Direction.CW)

        val rtl = layoutDirection == View.LAYOUT_DIRECTION_RTL
        val geomFrac = if (rtl) 1f - rawFraction else rawFraction
        val w = width.toFloat()
        val h = height.toFloat()

        var fillLeft = 0f
        var fillRight = 0f
        var fillColor = surface
        var filledInk = onSurface

        when (meterMode) {
            MeterMode.UNIPOLAR -> {
                val primaryContainer = MaterialColors.getColor(this, MaterialR.attr.colorPrimaryContainer, surface)
                val onPrimaryContainer = MaterialColors.getColor(this, MaterialR.attr.colorOnPrimaryContainer, onSurface)
                fillColor = ColorUtils.blendARGB(surface, primaryContainer, if (isDark) 0.85f else 0.78f)
                filledInk = onPrimaryContainer
                fillLeft = if (rtl) w * geomFrac else 0f
                fillRight = if (rtl) w else w * geomFrac
            }
            MeterMode.BIPOLAR -> {
                val mid = w * 0.5f
                val fillX = w * geomFrac
                val ratio = if (isDark) 0.36f else 0.24f
                // Semantic polarity ALWAYS uses unmirrored rawFraction (cool < 0.5, warm > 0.5)
                if (rawFraction < 0.495f) {
                    val cool = ExpressiveColorHarmonizer.harmonizeAccent(this, OpticalAccent.OPTICAL_CYAN)
                    fillColor = ColorUtils.blendARGB(surface, cool, ratio)
                    filledInk = ExpressiveColorHarmonizer.onHarmonizedContainer(this, fillColor)
                    fillLeft = minOf(fillX, mid)
                    fillRight = maxOf(fillX, mid)
                } else if (rawFraction > 0.505f) {
                    val warm = ExpressiveColorHarmonizer.harmonizeAccent(this, OpticalAccent.FILM_AMBER)
                    fillColor = ColorUtils.blendARGB(surface, warm, ratio)
                    filledInk = ExpressiveColorHarmonizer.onHarmonizedContainer(this, fillColor)
                    fillLeft = minOf(mid, fillX)
                    fillRight = maxOf(mid, fillX)
                }
            }
        }

        lastFillColorForTest = if (fillRight > fillLeft) fillColor else null

        // 1. Draw rounded liquid fill background + edge / center baseline tick
        canvas.save()
        canvas.clipPath(clipPath)
        if (fillRight > fillLeft) {
            fillPaint.color = fillColor
            canvas.drawRect(fillLeft, 0f, fillRight, h, fillPaint)
        }
        if (meterMode == MeterMode.UNIPOLAR && fillRight > fillLeft) {
            val primary = MaterialColors.getColor(this, android.R.attr.colorPrimary, Color.DKGRAY)
            val edgeX = if (rtl) fillLeft else fillRight
            if (edgeX > 2f * unit && edgeX < w - 2f * unit) {
                edgePaint.color = ColorUtils.setAlphaComponent(primary, 110)
                canvas.drawLine(edgeX, 0f, edgeX, h, edgePaint)
            }
        } else if (meterMode == MeterMode.BIPOLAR) {
            val mid = w * 0.5f
            centerTickPaint.color = ColorUtils.setAlphaComponent(onSurface, 64)
            canvas.drawLine(mid, h * 0.22f, mid, h * 0.78f, centerTickPaint)
        }
        canvas.restore()

        // 2. Dual-ink clipRect text passes (draw Layout directly with paint.color — NO setTextColor/invalidate inside onDraw!)
        val textLayout = layout
        if (textLayout == null) {
            super.onDraw(canvas)
            return
        }
        val previousPaintColor = paint.color
        val textOffsetX = totalPaddingLeft.toFloat()
        val textOffsetY = (height - textLayout.height) * 0.5f

        if (fillRight > fillLeft) {
            // Unfilled region(s): crisp colorOnSurface
            textLayout.paint.color = onSurface
            if (fillLeft > 0f) {
                canvas.save()
                canvas.clipRect(0f, 0f, fillLeft, h)
                canvas.translate(textOffsetX, textOffsetY)
                textLayout.draw(canvas)
                canvas.restore()
            }
            if (fillRight < w) {
                canvas.save()
                canvas.clipRect(fillRight, 0f, w, h)
                canvas.translate(textOffsetX, textOffsetY)
                textLayout.draw(canvas)
                canvas.restore()
            }
            // Filled region: container-on ink
            textLayout.paint.color = filledInk
            canvas.save()
            canvas.clipRect(fillLeft, 0f, fillRight, h)
            canvas.translate(textOffsetX, textOffsetY)
            textLayout.draw(canvas)
            canvas.restore()
        } else {
            textLayout.paint.color = onSurface
            canvas.save()
            canvas.translate(textOffsetX, textOffsetY)
            textLayout.draw(canvas)
            canvas.restore()
        }
        paint.color = previousPaintColor
    }
}
