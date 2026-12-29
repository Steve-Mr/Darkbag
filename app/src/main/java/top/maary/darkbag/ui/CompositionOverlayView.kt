package top.maary.darkbag.ui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.Surface
import android.view.View
import androidx.annotation.VisibleForTesting
import com.google.android.material.color.MaterialColors
import top.maary.darkbag.R
import top.maary.darkbag.composition.CompositionAngleMath
import top.maary.darkbag.composition.CompositionOrientationResolver
import top.maary.darkbag.models.CompositionOverlayMode
import top.maary.darkbag.models.CompositionTemplate
import top.maary.darkbag.models.GeometryKind
import top.maary.darkbag.models.GuideStroke
import top.maary.darkbag.ui.bento.M3ExpressiveMotion
import java.util.Locale
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Lightweight viewfinder overlay rendering:
 * - Parametric geometric composition grids
 * - Minimalist vector posing/placement silhouettes and target anchors
 * - User-imported reference images ("Onion Skin" / Sobel edge-trace) with pinch/drag Adjust Mode
 * - Live IMU pitch & roll level HUD
 *
 * Pre-allocates drawing primitives so [onDraw] performs zero allocations.
 */
class CompositionOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    var template: CompositionTemplate? = null
        set(value) {
            field = value
            if (value == null) {
                referenceBitmap = null
                tiltSample = null
            }
            visibility = if (value == null) GONE else VISIBLE
            invalidate()
        }

    var overlayOpacity: Float = 0.65f
        set(value) {
            field = value.coerceIn(0.15f, 0.90f)
            invalidate()
        }

    var isMirrored: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    var tiltSample: CompositionAngleMath.TiltSample? = null
        set(value) {
            field = value
            if (template?.angleGuidance != null) {
                invalidate()
            }
        }

    var referenceBitmap: Bitmap? = null
        set(value) {
            field = value
            invalidate()
        }

    var refScale: Float = 1.0f
        set(value) {
            field = value.coerceIn(0.35f, 3.0f)
            invalidate()
        }

    var refOffsetX: Float = 0f
        set(value) {
            field = value.coerceIn(-1.0f, 1.0f)
            invalidate()
        }

    var refOffsetY: Float = 0f
        set(value) {
            field = value.coerceIn(-1.0f, 1.0f)
            invalidate()
        }

    var isAdjustMode: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    private var deviceOrientationDegrees: Int = 0
    private var orientationResolution = CompositionOrientationResolver.OrientationResolution(
        overlayRotationDegrees = 0,
        imuSurfaceRotation = Surface.ROTATION_0,
        isOrientationMismatch = false,
        suggestedOrientation = null
    )
    private var currentDrawRotation: Float = 0f
    private var rotationAnimator: ValueAnimator? = null
    private val emphasizedInterpolator by lazy { M3ExpressiveMotion.emphasizedInterpolator(context) }

    @VisibleForTesting
    internal val currentDrawRotationForTest: Float get() = currentDrawRotation

    @VisibleForTesting
    internal val rotationAnimatorForTest: ValueAnimator? get() = rotationAnimator

    @VisibleForTesting
    internal val isOrientationMismatchForTest: Boolean get() = orientationResolution.isOrientationMismatch

    fun setOrientationState(
        deviceOrientationDegrees: Int,
        resolution: CompositionOrientationResolver.OrientationResolution,
        animate: Boolean = true
    ) {
        this.deviceOrientationDegrees = CompositionOrientationResolver.normalizeDegrees(deviceOrientationDegrees)
        this.orientationResolution = resolution
        val target = resolution.overlayRotationDegrees.toFloat()
        if (!animate || width == 0 || height == 0 || template == null || visibility != VISIBLE) {
            rotationAnimator?.cancel()
            rotationAnimator = null
            currentDrawRotation = target
            invalidate()
            return
        }
        val start = currentDrawRotation
        val diff = ((target - start) % 360f + 540f) % 360f - 180f
        if (abs(diff) < 0.01f) {
            rotationAnimator?.cancel()
            rotationAnimator = null
            currentDrawRotation = target
            invalidate()
            return
        }
        rotationAnimator?.cancel()
        var wasCancelled = false
        rotationAnimator = ValueAnimator.ofFloat(start, start + diff).apply {
            duration = ROTATION_ANIM_DURATION_MS
            interpolator = emphasizedInterpolator
            addUpdateListener {
                currentDrawRotation = it.animatedValue as Float
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationCancel(animation: Animator) {
                    wasCancelled = true
                }

                override fun onAnimationEnd(animation: Animator) {
                    if (!wasCancelled) {
                        currentDrawRotation = target
                        invalidate()
                    }
                    if (rotationAnimator === animation) {
                        rotationAnimator = null
                    }
                }
            })
            start()
        }
    }

    var onTransformChanged: ((scale: Float, offsetX: Float, offsetY: Float) -> Unit)? = null

    private val density = resources.displayMetrics.density
    private val colorTertiary = MaterialColors.getColor(
        this, com.google.android.material.R.attr.colorTertiary, Color.parseColor("#6EE7B7")
    )

    private val lineShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.8f * density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = Color.BLACK
    }

    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.35f * density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = Color.WHITE
    }

    private val dashEffect = DashPathEffect(floatArrayOf(6f * density, 5f * density), 0f)
    private val guidePath = Path()
    private val arcRect = RectF()
    private val pillRect = RectF()
    private val drawMatrix = Matrix()

    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val anchorFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val labelTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 10f * density
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }
    private val labelBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(150, 18, 20, 24)
    }
    private val hudPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.8f * density
        strokeCap = Paint.Cap.ROUND
    }
    private val hudFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val hudTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 10.5f * density
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }
    private val adjustBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
        color = colorTertiary
        pathEffect = DashPathEffect(floatArrayOf(8f * density, 6f * density), 0f)
    }

    private var lastTouchX = 0f
    private var lastTouchY = 0f
    private var activePointerId = MotionEvent.INVALID_POINTER_ID
    private var cachedPitchDeg = Int.MIN_VALUE
    private var cachedTargetPitchDeg = Int.MIN_VALUE
    private var cachedFlatPitchText = ""
    private var cachedLevelPitchText = ""

    private val scaleDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                if (!isAdjustMode) return false
                refScale = (refScale * detector.scaleFactor).coerceIn(0.35f, 3.0f)
                onTransformChanged?.invoke(refScale, refOffsetX, refOffsetY)
                return true
            }
        }
    )

    fun resetReferenceTransform() {
        refScale = 1.0f
        refOffsetX = 0f
        refOffsetY = 0f
        onTransformChanged?.invoke(refScale, refOffsetX, refOffsetY)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isAdjustMode || template?.overlayMode != CompositionOverlayMode.REFERENCE_IMAGE) {
            return false
        }
        scaleDetector.onTouchEvent(event)
        val w = width.toFloat().coerceAtLeast(1f)
        val h = height.toFloat().coerceAtLeast(1f)

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                activePointerId = event.getPointerId(0)
                lastTouchX = event.x
                lastTouchY = event.y
            }
            MotionEvent.ACTION_MOVE -> {
                if (!scaleDetector.isInProgress) {
                    val idx = event.findPointerIndex(activePointerId)
                    if (idx >= 0) {
                        val x = event.getX(idx)
                        val y = event.getY(idx)
                        val dx = x - lastTouchX
                        val dy = y - lastTouchY
                        val rot = CompositionOrientationResolver.normalizeDegrees(orientationResolution.overlayRotationDegrees)
                        val (lx, ly) = when (rot) {
                            90 -> dy to -dx
                            180 -> -dx to -dy
                            270 -> -dy to dx
                            else -> dx to dy
                        }
                        val logicalW = if (rot == 90 || rot == 270) h else w
                        val logicalH = if (rot == 90 || rot == 270) w else h
                        refOffsetX = (refOffsetX + lx / logicalW).coerceIn(-1.0f, 1.0f)
                        refOffsetY = (refOffsetY + ly / logicalH).coerceIn(-1.0f, 1.0f)
                        onTransformChanged?.invoke(refScale, refOffsetX, refOffsetY)
                        lastTouchX = x
                        lastTouchY = y
                    }
                }
            }
            MotionEvent.ACTION_POINTER_UP -> {
                val pointerIndex = event.actionIndex
                val pointerId = event.getPointerId(pointerIndex)
                if (pointerId == activePointerId) {
                    val newIndex = if (pointerIndex == 0) 1 else 0
                    if (newIndex < event.pointerCount) {
                        activePointerId = event.getPointerId(newIndex)
                        lastTouchX = event.getX(newIndex)
                        lastTouchY = event.getY(newIndex)
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                activePointerId = MotionEvent.INVALID_POINTER_ID
            }
        }
        return true
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val tpl = template ?: return
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val fgAlpha = (overlayOpacity * 255f).roundToInt().coerceIn(25, 240)
        val shAlpha = (overlayOpacity * 120f).roundToInt().coerceIn(12, 120)
        linePaint.alpha = fgAlpha
        lineShadowPaint.alpha = shAlpha
        linePaint.pathEffect = null
        lineShadowPaint.pathEffect = null

        val rad = Math.toRadians(currentDrawRotation.toDouble())
        val sinAbs = abs(sin(rad)).toFloat()
        val drawW = w + (h - w) * sinAbs
        val drawH = h + (w - h) * sinAbs

        canvas.save()
        canvas.translate(w / 2f, h / 2f)
        canvas.rotate(currentDrawRotation)
        canvas.translate(-drawW / 2f, -drawH / 2f)

        when (tpl.overlayMode) {
            CompositionOverlayMode.GEOMETRIC_GRID -> {
                val kind = tpl.geometryKind ?: GeometryKind.RULE_OF_THIRDS
                drawGeometricGrid(canvas, drawW, drawH, kind)
            }
            CompositionOverlayMode.VECTOR_GUIDE -> {
                drawVectorGuide(canvas, drawW, drawH, tpl)
            }
            CompositionOverlayMode.REFERENCE_IMAGE -> {
                drawReferenceImage(canvas, drawW, drawH, fgAlpha)
                if (isAdjustMode) {
                    val inset = 2f * density
                    canvas.drawRect(inset, inset, drawW - inset, drawH - inset, adjustBorderPaint)
                }
            }
        }

        val guidance = tpl.angleGuidance
        val sample = tiltSample
        if (guidance != null && sample != null && !isAdjustMode) {
            drawAngleHud(canvas, drawW, drawH, guidance, sample)
        }
        canvas.restore()

        if (orientationResolution.isOrientationMismatch && !isAdjustMode) {
            drawOrientationHintPill(canvas, w, h, guidance != null && sample != null && !guidance.isFlatLay)
        }
    }

    private fun drawOrientationHintPill(canvas: Canvas, w: Float, h: Float, hasTopAnglePill: Boolean) {
        val suggested = orientationResolution.suggestedOrientation ?: return
        val hintText = context.getString(
            if (suggested == CompositionOrientationResolver.SuggestedOrientation.PORTRAIT) {
                R.string.composition_hint_portrait_recommended
            } else {
                R.string.composition_hint_landscape_recommended
            }
        )
        val physicalRot = CompositionOrientationResolver.toOverlayRotation(deviceOrientationDegrees)
        val hintW = if (physicalRot == 90 || physicalRot == 270) h else w
        val hintH = if (physicalRot == 90 || physicalRot == 270) w else h

        canvas.save()
        canvas.translate(w / 2f, h / 2f)
        canvas.rotate(physicalRot.toFloat())
        canvas.translate(-hintW / 2f, -hintH / 2f)

        val cx = hintW / 2f
        val cy = if (hasTopAnglePill) 58f * density else 26f * density
        val tw = hudTextPaint.measureText(hintText)
        val padH = 12f * density
        val pillH = 26f * density
        pillRect.set(cx - tw / 2f - padH, cy - pillH / 2f, cx + tw / 2f + padH, cy + pillH / 2f)
        canvas.drawRoundRect(pillRect, pillH / 2f, pillH / 2f, labelBgPaint)
        hudTextPaint.color = colorTertiary
        canvas.drawText(hintText, cx, cy + 3.5f * density, hudTextPaint)
        canvas.restore()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        rotationAnimator?.cancel()
        rotationAnimator = null
    }

    private fun drawLinePair(canvas: Canvas, x1: Float, y1: Float, x2: Float, y2: Float) {
        canvas.drawLine(x1, y1, x2, y2, lineShadowPaint)
        canvas.drawLine(x1, y1, x2, y2, linePaint)
    }

    private fun drawGeometricGrid(canvas: Canvas, w: Float, h: Float, kind: GeometryKind) {
        when (kind) {
            GeometryKind.RULE_OF_THIRDS -> {
                val x1 = w / 3f
                val x2 = 2f * w / 3f
                val y1 = h / 3f
                val y2 = 2f * h / 3f
                drawLinePair(canvas, x1, 0f, x1, h)
                drawLinePair(canvas, x2, 0f, x2, h)
                drawLinePair(canvas, 0f, y1, w, y1)
                drawLinePair(canvas, 0f, y2, w, y2)

                val r = 4f * density
                canvas.drawCircle(x1, y1, r, linePaint)
                canvas.drawCircle(x2, y1, r, linePaint)
                canvas.drawCircle(x1, y2, r, linePaint)
                canvas.drawCircle(x2, y2, r, linePaint)
            }
            GeometryKind.CENTER_SYMMETRY -> {
                val cx = w / 2f
                val cy = h / 2f
                drawLinePair(canvas, cx, 0f, cx, h)
                drawLinePair(canvas, 0f, cy, w, cy)
                val bw = w * 0.24f
                val bh = h * 0.24f
                linePaint.pathEffect = dashEffect
                lineShadowPaint.pathEffect = dashEffect
                canvas.drawRect(cx - bw, cy - bh, cx + bw, cy + bh, lineShadowPaint)
                canvas.drawRect(cx - bw, cy - bh, cx + bw, cy + bh, linePaint)
                linePaint.pathEffect = null
                lineShadowPaint.pathEffect = null
            }
            GeometryKind.DIAGONALS -> {
                drawLinePair(canvas, 0f, 0f, w, h)
                drawLinePair(canvas, w, 0f, 0f, h)
                val t = 8f * density
                drawLinePair(canvas, w / 2f - t, h / 2f, w / 2f + t, h / 2f)
                drawLinePair(canvas, w / 2f, h / 2f - t, w / 2f, h / 2f + t)
            }
            GeometryKind.HORIZON_LOWER_THIRD -> {
                val yLower = h * (2f / 3f)
                val yUpper = h * (1f / 3f)
                drawLinePair(canvas, 0f, yLower, w, yLower)
                linePaint.pathEffect = dashEffect
                lineShadowPaint.pathEffect = dashEffect
                drawLinePair(canvas, 0f, yUpper, w, yUpper)
                linePaint.pathEffect = null
                lineShadowPaint.pathEffect = null
                val tick = 10f * density
                drawLinePair(canvas, w / 2f, yLower - tick, w / 2f, yLower + tick)
            }
            GeometryKind.GOLDEN_TRIANGLE -> {
                if (!isMirrored) {
                    drawLinePair(canvas, 0f, h, w, 0f)
                    val lenSq = w * w + h * h
                    val t1 = (w * w) / lenSq
                    drawLinePair(canvas, 0f, 0f, w * t1, h * (1f - t1))
                    val t2 = (h * h) / lenSq
                    drawLinePair(canvas, w, h, w * t2, h * (1f - t2))
                } else {
                    drawLinePair(canvas, 0f, 0f, w, h)
                    val lenSq = w * w + h * h
                    val t1 = (h * h) / lenSq
                    drawLinePair(canvas, w, 0f, w * t1, h * t1)
                    val t2 = (w * w) / lenSq
                    drawLinePair(canvas, 0f, h, w * t2, h * t2)
                }
            }
            GeometryKind.GOLDEN_SPIRAL -> {
                drawGoldenSpiral(canvas, w, h)
            }
        }
    }

    private fun drawGoldenSpiral(canvas: Canvas, w: Float, h: Float) {
        val phi = 0.61803398f
        canvas.save()
        if (isMirrored) {
            canvas.scale(-1f, 1f, w / 2f, h / 2f)
        }
        var left = 0f
        var top = 0f
        var right = w
        var bottom = h
        guidePath.reset()
        for (i in 0 until 6) {
            val rw = right - left
            val rh = bottom - top
            when (i % 4) {
                0 -> {
                    val split = left + rw * phi
                    drawLinePair(canvas, split, top, split, bottom)
                    arcRect.set(left, top, left + rw * phi * 2f, bottom)
                    guidePath.arcTo(arcRect, 180f, 90f, i == 0)
                    left = split
                }
                1 -> {
                    val split = top + rh * phi
                    drawLinePair(canvas, left, split, right, split)
                    arcRect.set(left - rw, top, right, top + rh * phi * 2f)
                    guidePath.arcTo(arcRect, 270f, 90f, false)
                    top = split
                }
                2 -> {
                    val split = right - rw * phi
                    drawLinePair(canvas, split, top, split, bottom)
                    arcRect.set(right - rw * phi * 2f, top - rh, right, bottom)
                    guidePath.arcTo(arcRect, 0f, 90f, false)
                    right = split
                }
                3 -> {
                    val split = bottom - rh * phi
                    drawLinePair(canvas, left, split, right, split)
                    arcRect.set(left, bottom - rh * phi * 2f, right + rw, bottom)
                    guidePath.arcTo(arcRect, 90f, 90f, false)
                    bottom = split
                }
            }
        }
        canvas.drawPath(guidePath, lineShadowPaint)
        canvas.drawPath(guidePath, linePaint)
        canvas.restore()
    }

    private fun drawVectorGuide(canvas: Canvas, w: Float, h: Float, tpl: CompositionTemplate) {
        val preserveAspect = tpl.preserveAspectOnRotate && w > h
        val fitW = if (preserveAspect) (h * 0.75f).coerceAtMost(w) else w
        val offsetX = (w - fitW) / 2f

        for (stroke in tpl.strokes) {
            val isFullWidthRule = preserveAspect && isFullSpanHorizontalRule(stroke)
            buildStrokePath(
                stroke = stroke,
                frameW = if (isFullWidthRule) w else fitW,
                frameH = h,
                offsetX = if (isFullWidthRule) 0f else offsetX
            )
            val effect = if (stroke.dashed) dashEffect else null
            linePaint.pathEffect = effect
            lineShadowPaint.pathEffect = effect
            canvas.drawPath(guidePath, lineShadowPaint)
            canvas.drawPath(guidePath, linePaint)
        }
        linePaint.pathEffect = null
        lineShadowPaint.pathEffect = null

        val minDim = min(fitW, h)
        for (anchor in tpl.anchors) {
            val (cx, cy) = mapVectorPoint(anchor.x, anchor.y, w, h, preserveAspect, isMirrored)
            val r = (anchor.radius * minDim).coerceAtLeast(6f * density)

            linePaint.pathEffect = if (anchor.isPrimary) null else dashEffect
            lineShadowPaint.pathEffect = if (anchor.isPrimary) null else dashEffect
            canvas.drawCircle(cx, cy, r, lineShadowPaint)
            canvas.drawCircle(cx, cy, r, linePaint)

            anchorFillPaint.color = if (anchor.isPrimary) {
                Color.argb((overlayOpacity * 170f).roundToInt(), 255, 255, 255)
            } else {
                Color.argb((overlayOpacity * 90f).roundToInt(), 255, 255, 255)
            }
            canvas.drawCircle(cx, cy, 3f * density, anchorFillPaint)

            val label = anchor.resolveLabel(context)
            if (!label.isNullOrBlank()) {
                val tw = labelTextPaint.measureText(label)
                val padH = 6f * density
                val padV = 3f * density
                val pillCenterY = cy + r + 11f * density
                pillRect.set(
                    cx - tw / 2f - padH,
                    pillCenterY - 8f * density - padV / 2f,
                    cx + tw / 2f + padH,
                    pillCenterY + 4f * density + padV / 2f
                )
                canvas.drawRoundRect(pillRect, 8f * density, 8f * density, labelBgPaint)
                labelTextPaint.alpha = (overlayOpacity * 255f).roundToInt().coerceIn(80, 255)
                canvas.drawText(label, cx, pillCenterY + 1.5f * density, labelTextPaint)
            }
        }
        linePaint.pathEffect = null
        lineShadowPaint.pathEffect = null
    }

    private fun buildStrokePath(stroke: GuideStroke, frameW: Float, frameH: Float, offsetX: Float) {
        guidePath.reset()
        val pts = stroke.points
        if (pts.isEmpty()) return

        fun px(i: Int): Float = offsetX + (if (isMirrored) 1f - pts[i].first else pts[i].first) * frameW
        fun py(i: Int): Float = pts[i].second * frameH

        if (!stroke.smooth || pts.size < 3) {
            guidePath.moveTo(px(0), py(0))
            for (i in 1 until pts.size) {
                guidePath.lineTo(px(i), py(i))
            }
            if (stroke.closed) guidePath.close()
            return
        }

        if (stroke.closed) {
            val last = pts.size - 1
            val startMx = (px(last) + px(0)) / 2f
            val startMy = (py(last) + py(0)) / 2f
            guidePath.moveTo(startMx, startMy)
            for (i in pts.indices) {
                val next = (i + 1) % pts.size
                val mx = (px(i) + px(next)) / 2f
                val my = (py(i) + py(next)) / 2f
                guidePath.quadTo(px(i), py(i), mx, my)
            }
            guidePath.close()
        } else {
            guidePath.moveTo(px(0), py(0))
            for (i in 1 until pts.size - 1) {
                val mx = (px(i) + px(i + 1)) / 2f
                val my = (py(i) + py(i + 1)) / 2f
                guidePath.quadTo(px(i), py(i), mx, my)
            }
            guidePath.lineTo(px(pts.size - 1), py(pts.size - 1))
        }
    }

    private fun drawReferenceImage(canvas: Canvas, w: Float, h: Float, fgAlpha: Int) {
        val bmp = referenceBitmap ?: return
        if (bmp.isRecycled) return
        val bw = bmp.width.toFloat().coerceAtLeast(1f)
        val bh = bmp.height.toFloat().coerceAtLeast(1f)

        val baseScale = maxOf(w / bw, h / bh)
        val finalScale = baseScale * refScale

        drawMatrix.reset()
        drawMatrix.postTranslate(-bw / 2f, -bh / 2f)
        drawMatrix.postScale(if (isMirrored) -finalScale else finalScale, finalScale)
        drawMatrix.postTranslate(w / 2f + refOffsetX * w, h / 2f + refOffsetY * h)

        bitmapPaint.alpha = fgAlpha
        canvas.drawBitmap(bmp, drawMatrix, bitmapPaint)
    }

    private fun drawAngleHud(
        canvas: Canvas,
        w: Float,
        h: Float,
        guidance: top.maary.darkbag.models.AngleGuidance,
        sample: CompositionAngleMath.TiltSample
    ) {
        val aligned = CompositionAngleMath.isAligned(sample, guidance)
        val accent = if (aligned) colorTertiary else Color.argb(215, 255, 255, 255)

        if (guidance.isFlatLay) {
            val cx = w / 2f
            val cy = h / 2f
            val outerR = 24f * density
            val innerR = 6f * density
            val maxShift = 38f * density
            val dotX = (cx + sample.normDx * maxShift).coerceIn(cx - maxShift, cx + maxShift)
            val dotY = (cy - sample.normDy * maxShift).coerceIn(cy - maxShift, cy + maxShift)

            hudPaint.color = accent
            canvas.drawCircle(cx, cy, outerR, hudPaint)
            hudFillPaint.color = accent
            canvas.drawCircle(dotX, dotY, innerR, hudFillPaint)

            val pitchInt = sample.pitchDeg.roundToInt()
            if (pitchInt != cachedPitchDeg) {
                cachedPitchDeg = pitchInt
                cachedFlatPitchText = String.format(Locale.US, "%d°", pitchInt)
            }
            val pillY = cy + outerR + 18f * density
            pillRect.set(cx - 24f * density, pillY - 10f * density, cx + 24f * density, pillY + 8f * density)
            canvas.drawRoundRect(pillRect, 9f * density, 9f * density, labelBgPaint)
            hudTextPaint.color = accent
            canvas.drawText(cachedFlatPitchText, cx, pillY + 2.5f * density, hudTextPaint)
        } else {
            val cx = w / 2f
            val cy = 24f * density
            val pillW = 128f * density
            val pillH = 26f * density
            pillRect.set(cx - pillW / 2f, cy - pillH / 2f, cx + pillW / 2f, cy + pillH / 2f)
            canvas.drawRoundRect(pillRect, pillH / 2f, pillH / 2f, labelBgPaint)

            // Mini rotating level line on the left side of pill
            val levelCx = cx - 32f * density
            val lineHalf = 14f * density
            canvas.save()
            canvas.rotate(-sample.rollDeg.coerceIn(-45f, 45f), levelCx, cy)
            hudPaint.color = if (abs(sample.rollDeg - guidance.targetRollDeg) <= guidance.rollToleranceDeg) {
                colorTertiary
            } else {
                Color.argb(210, 255, 255, 255)
            }
            canvas.drawLine(levelCx - lineHalf, cy, levelCx + lineHalf, cy, hudPaint)
            canvas.restore()

            // Target pitch vs current pitch text on right side of pill
            val pitchInt = sample.pitchDeg.roundToInt()
            val targetInt = guidance.targetPitchDeg.roundToInt()
            if (pitchInt != cachedPitchDeg || targetInt != cachedTargetPitchDeg) {
                cachedPitchDeg = pitchInt
                cachedTargetPitchDeg = targetInt
                cachedLevelPitchText = String.format(Locale.US, "%d°/%d°", pitchInt, targetInt)
                cachedFlatPitchText = String.format(Locale.US, "%d°", pitchInt)
            }
            hudTextPaint.color = accent
            canvas.drawText(cachedLevelPitchText, cx + 20f * density, cy + 3.5f * density, hudTextPaint)
        }
    }

    companion object {
        private const val ROTATION_ANIM_DURATION_MS = 260L

        internal fun isFullSpanHorizontalRule(stroke: GuideStroke): Boolean {
            val pts = stroke.points
            if (!stroke.dashed || pts.size != 2) return false
            return abs(pts[0].second - pts[1].second) < 0.02f &&
                minOf(pts[0].first, pts[1].first) <= 0.12f &&
                maxOf(pts[0].first, pts[1].first) >= 0.88f
        }

        internal fun mapVectorPoint(
            nx: Float,
            ny: Float,
            drawW: Float,
            drawH: Float,
            preserveAspect: Boolean,
            isMirrored: Boolean
        ): Pair<Float, Float> {
            val mx = if (isMirrored) 1f - nx else nx
            return if (preserveAspect && drawW > drawH) {
                val fitW = (drawH * 0.75f).coerceAtMost(drawW)
                val offsetX = (drawW - fitW) / 2f
                (offsetX + mx * fitW) to (ny * drawH)
            } else {
                (mx * drawW) to (ny * drawH)
            }
        }
    }
}
