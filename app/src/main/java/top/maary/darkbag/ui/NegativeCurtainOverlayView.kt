package top.maary.darkbag.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs

/**
 * Real-time Positive / Negative split-curtain overlay rendered inside `item_image_group.xml`'s
 * `image_container`, aligned 1:1 with [ZoomableImageView]'s [ImageDisplayGeometry].
 *
 * Left of `splitX`: underlying Positive print in [ZoomableImageView].
 * Right of `splitX`: developed Digital Negative [negativeBitmap].
 *
 * Touch handling is strictly scoped to `[splitX - 28dp, splitX + 28dp]` so panning, zooming,
 * and `ViewPager2` horizontal swiping work uninterrupted outside the handle hit band.
 */
class NegativeCurtainOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    companion object {
        const val DEFAULT_SPLIT_RATIO = 0.5f
        const val MIN_SPLIT_RATIO = 0.05f
        const val MAX_SPLIT_RATIO = 0.95f
        private const val HIT_HALF_WIDTH_DP = 28f
        private const val DETENT_SNAP_THRESHOLD = 0.015f

        fun computeSplitX(rect: RectF, ratio: Float): Float {
            val r = ratio.coerceIn(MIN_SPLIT_RATIO, MAX_SPLIT_RATIO)
            return rect.left + rect.width() * r
        }

        fun isWithinDragHitBand(touchX: Float, splitX: Float, hitHalfWidthPx: Float): Boolean {
            return abs(touchX - splitX) <= hitHalfWidthPx
        }

        fun computeRatioFromTouchX(touchX: Float, rect: RectF): Float {
            val width = rect.width()
            if (width <= 1f) return DEFAULT_SPLIT_RATIO
            return ((touchX - rect.left) / width).coerceIn(MIN_SPLIT_RATIO, MAX_SPLIT_RATIO)
        }
    }

    private val density = context.resources.displayMetrics.density
    private val hitHalfWidthPx = HIT_HALF_WIDTH_DP * density

    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val dividerShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x55000000
        strokeWidth = 3.5f * density
        style = Paint.Style.STROKE
    }
    private val dividerLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        strokeWidth = 1.5f * density
        style = Paint.Style.STROKE
    }
    private val handleFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xF5FFFFFF.toInt()
        style = Paint.Style.FILL
    }
    private val handleBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x44000000
        strokeWidth = 1f * density
        style = Paint.Style.STROKE
    }
    private val handleGlyphPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF1F1F1F.toInt()
        strokeWidth = 1.6f * density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        style = Paint.Style.STROKE
    }

    private val outlineClipPath = Path()
    private val glyphPath = Path()

    private var isSplitActive = false
    private var splitRatio = DEFAULT_SPLIT_RATIO
    private var negativeBitmap: Bitmap? = null
    private var displayGeometry: ImageDisplayGeometry? = null
    private var isDragging = false
    private var wasNearCenter = true

    var onSplitRatioChanged: ((Float) -> Unit)? = null

    private val gestureDetector = GestureDetector(
        context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (!isSplitActive) return false
                splitRatio = DEFAULT_SPLIT_RATIO
                wasNearCenter = true
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                onSplitRatioChanged?.invoke(splitRatio)
                invalidate()
                return true
            }
        }
    )

    fun setDisplayGeometry(geometry: ImageDisplayGeometry?) {
        displayGeometry = geometry
        if (isSplitActive) invalidate()
    }

    fun setNegativeBitmap(bitmap: Bitmap?) {
        negativeBitmap = bitmap
        if (isSplitActive) invalidate()
    }

    fun setSplitActive(active: Boolean) {
        if (isSplitActive == active) return
        isSplitActive = active
        visibility = if (active) VISIBLE else GONE
        isDragging = false
        invalidate()
    }

    fun setSplitRatio(ratio: Float) {
        val clean = ratio.coerceIn(MIN_SPLIT_RATIO, MAX_SPLIT_RATIO)
        if (abs(splitRatio - clean) > 1e-4f) {
            splitRatio = clean
            if (isSplitActive) invalidate()
        }
    }

    override fun onDraw(canvas: Canvas) {
        if (!isSplitActive) return
        val geom = displayGeometry ?: return
        val outline = geom.outlineRect
        if (outline.isEmpty) return

        val splitX = computeSplitX(outline, splitRatio)
        val neg = negativeBitmap

        if (neg != null && !neg.isRecycled && !geom.contentRect.isEmpty) {
            canvas.save()
            outlineClipPath.reset()
            outlineClipPath.addRoundRect(outline, geom.outlineRadius, geom.outlineRadius, Path.Direction.CW)
            canvas.clipPath(outlineClipPath)
            canvas.clipRect(splitX, outline.top, outline.right, outline.bottom)
            canvas.drawBitmap(neg, null, geom.contentRect, bitmapPaint)
            canvas.restore()
        }

        // Draw divider line & centered circular drag handle inside outline bounds
        canvas.save()
        outlineClipPath.reset()
        outlineClipPath.addRoundRect(outline, geom.outlineRadius, geom.outlineRadius, Path.Direction.CW)
        canvas.clipPath(outlineClipPath)
        canvas.drawLine(splitX, outline.top, splitX, outline.bottom, dividerShadowPaint)
        canvas.drawLine(splitX, outline.top, splitX, outline.bottom, dividerLinePaint)
        canvas.restore()

        val cy = outline.centerY()
        val handleRadius = 14f * density
        canvas.drawCircle(splitX, cy, handleRadius, handleFillPaint)
        canvas.drawCircle(splitX, cy, handleRadius, handleBorderPaint)

        // Subtle left/right chevrons inside handle
        val arrowDx = 4.5f * density
        val arrowSize = 3f * density
        glyphPath.reset()
        glyphPath.moveTo(splitX - arrowDx + arrowSize, cy - arrowSize)
        glyphPath.lineTo(splitX - arrowDx, cy)
        glyphPath.lineTo(splitX - arrowDx + arrowSize, cy + arrowSize)
        glyphPath.moveTo(splitX + arrowDx - arrowSize, cy - arrowSize)
        glyphPath.lineTo(splitX + arrowDx, cy)
        glyphPath.lineTo(splitX + arrowDx - arrowSize, cy + arrowSize)
        canvas.drawPath(glyphPath, handleGlyphPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isSplitActive) return false
        val geom = displayGeometry ?: return false
        val outline = geom.outlineRect
        if (outline.isEmpty) return false

        gestureDetector.onTouchEvent(event)

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val splitX = computeSplitX(outline, splitRatio)
                if (event.y in outline.top..outline.bottom &&
                    isWithinDragHitBand(event.x, splitX, hitHalfWidthPx)
                ) {
                    isDragging = true
                    parent?.requestDisallowInterceptTouchEvent(true)
                    return true
                }
                return false
            }
            MotionEvent.ACTION_MOVE -> {
                if (!isDragging) return false
                var nextRatio = computeRatioFromTouchX(event.x, outline)
                val nearCenter = abs(nextRatio - DEFAULT_SPLIT_RATIO) <= DETENT_SNAP_THRESHOLD
                if (nearCenter) {
                    nextRatio = DEFAULT_SPLIT_RATIO
                    if (!wasNearCenter) {
                        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    }
                }
                wasNearCenter = nearCenter
                splitRatio = nextRatio
                onSplitRatioChanged?.invoke(splitRatio)
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (isDragging) {
                    isDragging = false
                    parent?.requestDisallowInterceptTouchEvent(false)
                    return true
                }
                return false
            }
        }
        return false
    }
}
