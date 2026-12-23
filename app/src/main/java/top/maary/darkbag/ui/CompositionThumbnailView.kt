package top.maary.darkbag.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import top.maary.darkbag.models.CompositionOverlayMode
import top.maary.darkbag.models.CompositionTemplate
import top.maary.darkbag.models.GeometryKind
import kotlin.math.min

/**
 * Compact dark-surface miniature preview of a [CompositionTemplate] used inside
 * [CompositionTemplateBottomSheet] cards.
 */
class CompositionThumbnailView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    var template: CompositionTemplate? = null
        set(value) {
            field = value
            invalidate()
        }

    var previewBitmap: Bitmap? = null
        set(value) {
            field = value
            invalidate()
        }

    private val density = resources.displayMetrics.density
    private val cornerRadius = 10f * density
    private val bgRect = RectF()
    private val arcRect = RectF()
    private val guidePath = Path()
    private val clipPath = Path()
    private val dashEffect = DashPathEffect(floatArrayOf(3f * density, 2.5f * density), 0f)

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#181A1F")
        style = Paint.Style.FILL
    }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(220, 255, 255, 255)
        style = Paint.Style.STROKE
        strokeWidth = 1.1f * density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(180, 255, 255, 255)
        style = Paint.Style.FILL
    }
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        bgRect.set(0f, 0f, w, h)
        clipPath.reset()
        clipPath.addRoundRect(bgRect, cornerRadius, cornerRadius, Path.Direction.CW)
        canvas.save()
        canvas.clipPath(clipPath)
        canvas.drawRoundRect(bgRect, cornerRadius, cornerRadius, bgPaint)

        val tpl = template
        if (tpl != null) {
            strokePaint.pathEffect = null
            when (tpl.overlayMode) {
                CompositionOverlayMode.GEOMETRIC_GRID -> drawMiniGrid(canvas, w, h, tpl.geometryKind ?: GeometryKind.RULE_OF_THIRDS)
                CompositionOverlayMode.VECTOR_GUIDE -> drawMiniVector(canvas, w, h, tpl)
                CompositionOverlayMode.REFERENCE_IMAGE -> {
                    val bmp = previewBitmap
                    if (bmp != null && !bmp.isRecycled) {
                        val scale = maxOf(w / bmp.width.coerceAtLeast(1), h / bmp.height.coerceAtLeast(1))
                        val dw = bmp.width * scale
                        val dh = bmp.height * scale
                        val left = (w - dw) / 2f
                        val top = (h - dh) / 2f
                        arcRect.set(left, top, left + dw, top + dh)
                        canvas.drawBitmap(bmp, null, arcRect, bitmapPaint)
                    } else {
                        strokePaint.pathEffect = dashEffect
                        canvas.drawRect(w * 0.2f, h * 0.2f, w * 0.8f, h * 0.8f, strokePaint)
                        strokePaint.pathEffect = null
                    }
                }
            }
        }
        canvas.restore()
    }

    private fun drawMiniGrid(canvas: Canvas, w: Float, h: Float, kind: GeometryKind) {
        when (kind) {
            GeometryKind.RULE_OF_THIRDS -> {
                canvas.drawLine(w / 3f, 0f, w / 3f, h, strokePaint)
                canvas.drawLine(2f * w / 3f, 0f, 2f * w / 3f, h, strokePaint)
                canvas.drawLine(0f, h / 3f, w, h / 3f, strokePaint)
                canvas.drawLine(0f, 2f * h / 3f, w, 2f * h / 3f, strokePaint)
            }
            GeometryKind.CENTER_SYMMETRY -> {
                canvas.drawLine(w / 2f, 0f, w / 2f, h, strokePaint)
                canvas.drawLine(0f, h / 2f, w, h / 2f, strokePaint)
                strokePaint.pathEffect = dashEffect
                canvas.drawRect(w * 0.26f, h * 0.26f, w * 0.74f, h * 0.74f, strokePaint)
                strokePaint.pathEffect = null
            }
            GeometryKind.DIAGONALS -> {
                canvas.drawLine(0f, 0f, w, h, strokePaint)
                canvas.drawLine(w, 0f, 0f, h, strokePaint)
            }
            GeometryKind.HORIZON_LOWER_THIRD -> {
                canvas.drawLine(0f, h * (2f / 3f), w, h * (2f / 3f), strokePaint)
                strokePaint.pathEffect = dashEffect
                canvas.drawLine(0f, h * (1f / 3f), w, h * (1f / 3f), strokePaint)
                strokePaint.pathEffect = null
            }
            GeometryKind.GOLDEN_TRIANGLE -> {
                canvas.drawLine(0f, h, w, 0f, strokePaint)
                val lenSq = w * w + h * h
                val t1 = (w * w) / lenSq
                canvas.drawLine(0f, 0f, w * t1, h * (1f - t1), strokePaint)
                val t2 = (h * h) / lenSq
                canvas.drawLine(w, h, w * t2, h * (1f - t2), strokePaint)
            }
            GeometryKind.GOLDEN_SPIRAL -> {
                val phi = 0.618f
                var left = 0f
                var top = 0f
                var right = w
                var bottom = h
                guidePath.reset()
                for (i in 0 until 5) {
                    val rw = right - left
                    val rh = bottom - top
                    when (i % 4) {
                        0 -> {
                            val split = left + rw * phi
                            arcRect.set(left, top, left + rw * phi * 2f, bottom)
                            guidePath.arcTo(arcRect, 180f, 90f, i == 0)
                            left = split
                        }
                        1 -> {
                            val split = top + rh * phi
                            arcRect.set(left - rw, top, right, top + rh * phi * 2f)
                            guidePath.arcTo(arcRect, 270f, 90f, false)
                            top = split
                        }
                        2 -> {
                            val split = right - rw * phi
                            arcRect.set(right - rw * phi * 2f, top - rh, right, bottom)
                            guidePath.arcTo(arcRect, 0f, 90f, false)
                            right = split
                        }
                        3 -> {
                            val split = bottom - rh * phi
                            arcRect.set(left, bottom - rh * phi * 2f, right + rw, bottom)
                            guidePath.arcTo(arcRect, 90f, 90f, false)
                            bottom = split
                        }
                    }
                }
                canvas.drawPath(guidePath, strokePaint)
            }
        }
    }

    private fun drawMiniVector(canvas: Canvas, w: Float, h: Float, tpl: CompositionTemplate) {
        for (stroke in tpl.strokes) {
            val pts = stroke.points
            if (pts.isEmpty()) continue
            guidePath.reset()
            guidePath.moveTo(pts[0].first * w, pts[0].second * h)
            for (i in 1 until pts.size) {
                guidePath.lineTo(pts[i].first * w, pts[i].second * h)
            }
            if (stroke.closed) guidePath.close()
            strokePaint.pathEffect = if (stroke.dashed) dashEffect else null
            canvas.drawPath(guidePath, strokePaint)
        }
        strokePaint.pathEffect = null
        val minDim = min(w, h)
        for (anchor in tpl.anchors) {
            val cx = anchor.x * w
            val cy = anchor.y * h
            val r = (anchor.radius * minDim).coerceAtLeast(2.2f * density)
            if (anchor.isPrimary) {
                canvas.drawCircle(cx, cy, r, fillPaint)
            } else {
                canvas.drawCircle(cx, cy, r, strokePaint)
            }
        }
    }
}
