package top.maary.darkbag.ui.bento

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.text.TextPaint
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import androidx.core.graphics.ColorUtils
import com.google.android.material.R as MaterialR
import com.google.android.material.color.MaterialColors
import top.maary.darkbag.ui.bento.ExpressiveColorHarmonizer.OpticalAccent

/**
 * Lightweight live composition schematic for the Settings Half-Frame tray.
 * Reacts immediately to layout orientation (SBS vs. TB), Date Stamp, and Light Leak toggles.
 */
class HalfFramePreviewWindowView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private val dp = resources.displayMetrics.density
    private val outerRect = RectF()
    private val frame1Rect = RectF()
    private val frame2Rect = RectF()
    private val sprocketRect = RectF()
    private val clipPath = Path()

    private val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val framePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val sprocketPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val leakPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val stampPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 9f, resources.displayMetrics)
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
    }

    private var isTopBottom: Boolean = false
    private var showDateStamp: Boolean = false
    private var showLightLeak: Boolean = false

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun bindState(isTopBottom: Boolean, dateStamp: Boolean, lightLeak: Boolean) {
        if (this.isTopBottom == isTopBottom && this.showDateStamp == dateStamp && this.showLightLeak == lightLeak) {
            return
        }
        this.isTopBottom = isTopBottom
        this.showDateStamp = dateStamp
        this.showLightLeak = lightLeak
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0) return

        val outerR = 14f * dp
        outerRect.set(0f, 0f, width.toFloat(), height.toFloat())
        val surface = MaterialColors.getColor(this, MaterialR.attr.colorSurface, Color.WHITE)
        val onSurface = MaterialColors.getColor(this, MaterialR.attr.colorOnSurface, Color.BLACK)
        val surfaceHigh = MaterialColors.getColor(this, MaterialR.attr.colorSurfaceContainerHighest, Color.LTGRAY)
        val amber = ExpressiveColorHarmonizer.harmonizeAccent(this, OpticalAccent.FILM_AMBER)

        bodyPaint.color = surface
        clipPath.reset()
        clipPath.addRoundRect(outerRect, outerR, outerR, Path.Direction.CW)
        canvas.drawPath(clipPath, bodyPaint)

        // Subtle film sprocket holes top & bottom
        sprocketPaint.color = ColorUtils.setAlphaComponent(onSurface, 36)
        val holeW = 7f * dp
        val holeH = 4f * dp
        val holeStep = 14f * dp
        var hx = 10f * dp
        while (hx + holeW < width - 8f * dp) {
            sprocketRect.set(hx, 4f * dp, hx + holeW, 4f * dp + holeH)
            canvas.drawRoundRect(sprocketRect, 1.5f * dp, 1.5f * dp, sprocketPaint)
            sprocketRect.set(hx, height - 4f * dp - holeH, hx + holeW, height - 4f * dp)
            canvas.drawRoundRect(sprocketRect, 1.5f * dp, 1.5f * dp, sprocketPaint)
            hx += holeStep
        }

        // Dual half-frame windows
        val padX = 12f * dp
        val padY = 12f * dp
        val gap = 6f * dp
        val availW = width - padX * 2f
        val availH = height - padY * 2f
        val frameR = 6f * dp
        if (isTopBottom) {
            val fh = (availH - gap) * 0.5f
            frame1Rect.set(padX, padY, width - padX, padY + fh)
            frame2Rect.set(padX, padY + fh + gap, width - padX, height - padY)
        } else {
            val fw = (availW - gap) * 0.5f
            frame1Rect.set(padX, padY, padX + fw, height - padY)
            frame2Rect.set(padX + fw + gap, padY, width - padX, height - padY)
        }

        framePaint.color = ColorUtils.blendARGB(surfaceHigh, onSurface, 0.08f)
        canvas.drawRoundRect(frame1Rect, frameR, frameR, framePaint)
        canvas.drawRoundRect(frame2Rect, frameR, frameR, framePaint)

        // Subtle frame indices
        stampPaint.color = ColorUtils.setAlphaComponent(onSurface, 120)
        canvas.drawText("01", frame1Rect.left + 6f * dp, frame1Rect.top + 13f * dp, stampPaint)
        canvas.drawText("02", frame2Rect.left + 6f * dp, frame2Rect.top + 13f * dp, stampPaint)

        // Soft warm light leak glow along the center gap when enabled
        if (showLightLeak) {
            canvas.save()
            canvas.clipPath(clipPath)
            leakPaint.color = ColorUtils.setAlphaComponent(amber, 68)
            val cx = if (isTopBottom) width * 0.25f else (frame1Rect.right + frame2Rect.left) * 0.5f
            val cy = if (isTopBottom) (frame1Rect.bottom + frame2Rect.top) * 0.5f else height * 0.45f
            canvas.drawCircle(cx, cy, 26f * dp, leakPaint)
            leakPaint.color = ColorUtils.setAlphaComponent(amber, 40)
            canvas.drawCircle(cx, cy, 42f * dp, leakPaint)
            canvas.restore()
        }

        // Glowing quartz date stamp corner mark when enabled
        if (showDateStamp) {
            stampPaint.color = amber
            val dateText = "'98 12 21"
            val tw = stampPaint.measureText(dateText)
            canvas.drawText(dateText, frame2Rect.right - tw - 6f * dp, frame2Rect.bottom - 5f * dp, stampPaint)
        }
    }
}
