package top.maary.darkbag.ui.bento

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import androidx.core.graphics.ColorUtils
import com.google.android.material.R as MaterialR
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors
import kotlin.math.roundToInt

/**
 * Miniature visual camera-deck schematic card for the Settings UI tier selector
 * (P&S / FILM / PRO / Custom), preserving [MaterialButton] compatibility.
 */
class MiniDeckTierButton @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = MaterialR.attr.materialButtonTonalStyle
) : MaterialButton(context, attrs, defStyleAttr) {

    enum class TierSchematic { PS, FILM, PRO, CUSTOM }

    private val dp = resources.displayMetrics.density
    private val rect = RectF()
    private val blockPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * dp
    }

    var schematic: TierSchematic = TierSchematic.FILM
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    val schematicTopPaddingPx: Int = (44f * dp).roundToInt()
    val schematicBottomPaddingPx: Int = (8f * dp).roundToInt()

    init {
        insetTop = 0
        insetBottom = 0
        insetLeft = 0
        insetRight = 0
        minWidth = 0
        minimumWidth = 0
        minHeight = (92f * dp).roundToInt()
        minimumHeight = minHeight
        isAllCaps = false
        maxLines = 2
        gravity = Gravity.CENTER_HORIZONTAL or Gravity.BOTTOM
        setPadding((4f * dp).roundToInt(), schematicTopPaddingPx, (4f * dp).roundToInt(), schematicBottomPaddingPx)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
    }

    override fun onDraw(canvas: Canvas) {
        if (width > 0 && height > 0) {
            val padX = 8f * dp
            val top = 9f * dp
            val zoneH = 34f * dp
            val left = padX
            val right = width - padX
            val w = (right - left).coerceAtLeast(12f * dp)
            val gap = 2.5f * dp
            val r = 2.5f * dp
            val ink = currentTextColor
            val primary = MaterialColors.getColor(this, android.R.attr.colorPrimary, ink)
            val softInk = ColorUtils.setAlphaComponent(ink, 46)
            val midInk = ColorUtils.setAlphaComponent(ink, 110)
            val heroInk = if (isSelected) ColorUtils.setAlphaComponent(ink, 230) else ColorUtils.setAlphaComponent(primary, 210)

            when (schematic) {
                TierSchematic.PS -> {
                    // Compact lens strip + tall prominent shutter dock (2-row minimal deck)
                    val lensH = 7f * dp
                    val lensY = top + 6f * dp
                    blockPaint.color = midInk
                    rect.set(left + w * 0.12f, lensY, right - w * 0.12f, lensY + lensH)
                    canvas.drawRoundRect(rect, r, r, blockPaint)

                    val shutterY = lensY + lensH + gap + 1f * dp
                    val shutterH = (top + zoneH) - shutterY
                    blockPaint.color = heroInk
                    rect.set(left + w * 0.1f, shutterY, right - w * 0.1f, shutterY + shutterH)
                    canvas.drawRoundRect(rect, r * 1.3f, r * 1.3f, blockPaint)
                }
                TierSchematic.FILM -> {
                    // Hero Film Back Window + compact lens strip + shutter row
                    val filmH = 12f * dp
                    blockPaint.color = heroInk
                    rect.set(left, top, right - w * 0.28f, top + filmH)
                    canvas.drawRoundRect(rect, r, r, blockPaint)
                    blockPaint.color = softInk
                    rect.set(right - w * 0.24f, top, right, top + filmH)
                    canvas.drawRoundRect(rect, r, r, blockPaint)

                    val lensY = top + filmH + gap
                    val lensH = 6f * dp
                    blockPaint.color = midInk
                    rect.set(left, lensY, right, lensY + lensH)
                    canvas.drawRoundRect(rect, r, r, blockPaint)

                    val shutterY = lensY + lensH + gap
                    val shutterH = (top + zoneH) - shutterY
                    blockPaint.color = softInk
                    rect.set(left, shutterY, left + w * 0.22f, shutterY + shutterH)
                    canvas.drawRoundRect(rect, r, r, blockPaint)
                    blockPaint.color = midInk
                    rect.set(left + w * 0.26f, shutterY, right - w * 0.26f, shutterY + shutterH)
                    canvas.drawRoundRect(rect, r, r, blockPaint)
                    blockPaint.color = softInk
                    rect.set(right - w * 0.22f, shutterY, right, shutterY + shutterH)
                    canvas.drawRoundRect(rect, r, r, blockPaint)
                }
                TierSchematic.PRO -> {
                    // Dense 4-row instrument deck: 5 telemetry pills + recipe + lens + shutter
                    val rowH = 6f * dp
                    val pillGap = 2f * dp
                    val pillW = (w - pillGap * 4) / 5f
                    blockPaint.color = heroInk
                    for (i in 0 until 5) {
                        val px = left + i * (pillW + pillGap)
                        rect.set(px, top, px + pillW, top + rowH)
                        canvas.drawRoundRect(rect, 1.5f * dp, 1.5f * dp, blockPaint)
                    }

                    val r2 = top + rowH + gap
                    blockPaint.color = midInk
                    rect.set(left, r2, right, r2 + rowH)
                    canvas.drawRoundRect(rect, r, r, blockPaint)

                    val r3 = r2 + rowH + gap
                    blockPaint.color = softInk
                    rect.set(left, r3, right, r3 + rowH)
                    canvas.drawRoundRect(rect, r, r, blockPaint)

                    val r4 = r3 + rowH + gap
                    val shutterH = (top + zoneH) - r4
                    blockPaint.color = midInk
                    rect.set(left + w * 0.16f, r4, right - w * 0.16f, r4 + shutterH)
                    canvas.drawRoundRect(rect, r, r, blockPaint)
                }
                TierSchematic.CUSTOM -> {
                    // Modular outlined 2x2 grid schematic
                    val cellW = (w - gap) / 2f
                    val cellH = (zoneH - gap) / 2f
                    strokePaint.color = midInk
                    for (row in 0..1) {
                        for (col in 0..1) {
                            val cx = left + col * (cellW + gap)
                            val cy = top + row * (cellH + gap)
                            rect.set(cx, cy, cx + cellW, cy + cellH)
                            if (row == 0 && col == 0) {
                                blockPaint.color = heroInk
                                canvas.drawRoundRect(rect, r, r, blockPaint)
                            } else {
                                blockPaint.color = softInk
                                canvas.drawRoundRect(rect, r, r, blockPaint)
                                canvas.drawRoundRect(rect, r, r, strokePaint)
                            }
                        }
                    }
                }
            }
        }

        super.onDraw(canvas)
    }
}
