package top.maary.darkbag.ui

import android.animation.ValueAnimator
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.util.AttributeSet
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import androidx.appcompat.widget.AppCompatImageButton
import androidx.core.graphics.ColorUtils
import com.google.android.material.color.MaterialColors
import top.maary.darkbag.ui.bento.M3ExpressiveMotion

/**
 * Material 3 Expressive Bento "Tofu Block" (豆腐块) Shutter Button.
 *
 * Features:
 * - Bento Tofu Block rounded rectangle shape with rest radius 16dp morphing to 12dp on press.
 * - Dynamic M3 tonal container fill and subtle primary border stroke.
 * - Perimeter orientation pill indicator smoothly interpolating along the Tofu Block perimeter.
 * - Internal progress fill (determinate) and sweeping highlight wave (indeterminate burst/capture).
 * - Dual mini-shutter split mode for Half-Frame capture (Frame 1 Left vs Frame 2 Right)
 *   with animated 54%/46% width allocation and locked checkmark indicator.
 * - Warm coral/red overlay and indicator during video recording.
 */
class ExpressiveShutterButton @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : AppCompatImageButton(context, attrs, defStyleAttr) {

    // Paint allocations
    private val blockFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val blockStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val progressFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val sweepPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val standbyDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val checkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val recordingOverlayPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val recordingDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val outerShellPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val outerShellStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }

    // Geometry caches
    private val boundsRect = RectF()
    private val innerRect = RectF()
    private val leftMiniRect = RectF()
    private val rightMiniRect = RectF()
    private val outerShellPath = Path()
    private val activeBlockPath = Path()
    private val standbyBlockPath = Path()
    private val lockedBlockPath = Path()
    private val pillRect = RectF()
    private val checkPath = Path()

    // Dynamic Colors
    private var colorPrimary: Int = 0
    private var colorOnPrimary: Int = 0
    private var colorPrimaryContainer: Int = 0
    private var colorOnPrimaryContainer: Int = 0
    private var colorSecondaryContainer: Int = 0
    private var colorOnSecondaryContainer: Int = 0
    private var colorSurfaceContainerHigh: Int = 0
    private var colorSurfaceContainerHighest: Int = 0
    private var colorOutlineVariant: Int = 0
    private var colorOnSurfaceVariant: Int = 0
    private val recordingDotColor = Color.parseColor("#E53935") // Warm recording red/coral

    // State
    private var progress = 0f
    private var dotRotation = 0f
    private var dotRotationAnimator: ValueAnimator? = null
    private var isRotating = false
    private var continuousRotation = 0f
    private var clickRotation = 0f

    // Corner Morphing: 22dp rest -> 12dp press (full pill during recording)
    private var currentCornerRadiusDp = 22f
    private var cornerMorphAnimator: ValueAnimator? = null
    private val frameLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD)
    }
    private val wavePath = Path()
    private val wavePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }

    // Half-Frame split state
    private var isHalfFrame = false
    private var halfFrameStep = 0 // 0 = Frame 1 (Left active), 1 = Frame 2 (Right active)
    private var splitRatio = 0.54f // 0.54f for left active, 0.46f for right active
    private var splitRatioAnimator: ValueAnimator? = null
    private var halfFramePreviewBitmap: android.graphics.Bitmap? = null
    private var pendingHalfFrameStep: Int? = null
    private var pendingHalfFramePreviewBitmap: android.graphics.Bitmap? = null
    private val previewSrcRect = android.graphics.Rect()
    private val previewPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val previewScrimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ColorUtils.setAlphaComponent(Color.BLACK, 72)
    }

    // Long press and recording
    private var isHoldingLongPress = false
    var isLongPressHoldEnabled: Boolean = false
    var onLongPressHoldStarted: (() -> Unit)? = null
    var onLongPressHoldReleased: (() -> Unit)? = null
    private var isRecordingVideo = false

    private val longPressRunnable = Runnable {
        if (!isEnabled || !isLongPressHoldEnabled) return@Runnable
        isHoldingLongPress = true
        isRecordingVideo = true
        if (!rotationAnimator.isRunning) rotationAnimator.start()
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        invalidate()
        onLongPressHoldStarted?.invoke()
    }

    // Continuous rotation for sweeping highlight
    private val rotationAnimator = ValueAnimator.ofFloat(0f, 360f).apply {
        duration = 1500L
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            continuousRotation = it.animatedValue as Float
            invalidate()
        }
    }

    private val emphasizedInterpolator by lazy { M3ExpressiveMotion.emphasizedInterpolator(context) }

    // Click spin animator for tactile feedback
    private val clickSpinAnimator = ValueAnimator.ofFloat(0f, 45f).apply {
        duration = 250L
        interpolator = M3ExpressiveMotion.emphasizedInterpolator(context)
        addUpdateListener {
            clickRotation = it.animatedValue as Float
            invalidate()
        }
    }

    init {
        background = null
        setupColors()
        elevation = 0f
        stateListAnimator = null
    }

    private fun setupColors() {
        colorPrimary = MaterialColors.getColor(this, android.R.attr.colorPrimary)
        colorOnPrimary = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnPrimary)
        colorPrimaryContainer = MaterialColors.getColor(this, com.google.android.material.R.attr.colorPrimaryContainer)
        colorOnPrimaryContainer = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnPrimaryContainer)
        colorSecondaryContainer = MaterialColors.getColor(this, com.google.android.material.R.attr.colorSecondaryContainer)
        colorOnSecondaryContainer = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSecondaryContainer)
        colorSurfaceContainerHighest = MaterialColors.getColor(this, com.google.android.material.R.attr.colorSurfaceContainerHighest)
        colorSurfaceContainerHigh = MaterialColors.getColor(
            this,
            com.google.android.material.R.attr.colorSurfaceContainerHigh,
            colorSurfaceContainerHighest
        )
        colorOutlineVariant = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOutlineVariant)
        colorOnSurfaceVariant = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurfaceVariant)
    }

    override fun setEnabled(enabled: Boolean) {
        if (isEnabled == enabled) return
        super.setEnabled(enabled)
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        updateOutlineAndRipple()
    }

    private fun updateOutlineAndRipple() {
        if (width <= 0 || height <= 0) return
        val dp = resources.displayMetrics.density
        val inset = 2f * dp

        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                val r = currentCornerRadiusDp * dp
                outline.setRoundRect(
                    inset.toInt(),
                    inset.toInt(),
                    (width - inset).toInt(),
                    (height - inset).toInt(),
                    r
                )
            }
        }
        clipToOutline = false

        val rippleColor = MaterialColors.getColor(this, android.R.attr.colorControlHighlight)
        val maskDrawable = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 22f * dp
            setColor(Color.WHITE)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            foreground = RippleDrawable(ColorStateList.valueOf(rippleColor), null, maskDrawable)
        } else {
            background = RippleDrawable(ColorStateList.valueOf(rippleColor), null, maskDrawable)
        }
    }

    private fun animateCornerRadius(targetDp: Float, durationMs: Long) {
        cornerMorphAnimator?.cancel()
        cornerMorphAnimator = ValueAnimator.ofFloat(currentCornerRadiusDp, targetDp).apply {
            duration = durationMs
            interpolator = emphasizedInterpolator
            addUpdateListener {
                currentCornerRadiusDp = it.animatedValue as Float
                invalidateOutline()
                invalidate()
            }
            start()
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled) return super.onTouchEvent(event)

        val dp = resources.displayMetrics.density
        val inset = 2f * dp
        val hitBounds = RectF(inset, inset, width - inset, height - inset)

        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                if (!hitBounds.contains(event.x, event.y)) {
                    return false
                }
                isHoldingLongPress = false
                if (isLongPressHoldEnabled) {
                    removeCallbacks(longPressRunnable)
                    postDelayed(longPressRunnable, 350L)
                }
                animateCornerRadius(12f, 120L)
                animate().scaleX(0.96f).scaleY(0.96f).setDuration(120).start()
            }
            MotionEvent.ACTION_UP -> {
                removeCallbacks(longPressRunnable)
                animateCornerRadius(22f, 200L)
                animate().scaleX(1.0f).scaleY(1.0f).setDuration(160).withEndAction {
                    if (!isRotating) {
                        clickSpinAnimator.cancel()
                        clickSpinAnimator.start()
                    }
                }.start()

                if (isHoldingLongPress) {
                    isHoldingLongPress = false
                    setRecordingState(false)
                    onLongPressHoldReleased?.invoke()
                    return true
                }
            }
            MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(longPressRunnable)
                animateCornerRadius(22f, 200L)
                animate().scaleX(1.0f).scaleY(1.0f).setDuration(160).start()
                if (isHoldingLongPress) {
                    isHoldingLongPress = false
                    setRecordingState(false)
                    onLongPressHoldReleased?.invoke()
                    return true
                }
            }
        }
        return super.onTouchEvent(event)
    }

    // Public API compatibility
    fun setRecordingState(recording: Boolean) {
        isRecordingVideo = recording
        if (recording) {
            if (!rotationAnimator.isRunning) rotationAnimator.start()
        } else if (!isRotating) {
            rotationAnimator.cancel()
            continuousRotation = 0f
        }
        invalidate()
    }

    fun setProgress(value: Float) {
        val clamped = value.coerceIn(0f, 1f)
        if (progress != clamped) {
            progress = clamped
            invalidate()
        }
    }

    fun setDotRotation(degrees: Float) {
        dotRotationAnimator?.cancel()
        dotRotationAnimator = null
        if (dotRotation != degrees) {
            dotRotation = degrees
            invalidate()
        }
    }

    fun animateDotRotation(targetDegrees: Float, durationMs: Long = 280L) {
        val start = dotRotation
        val diff = ((targetDegrees - start) % 360f + 540f) % 360f - 180f
        if (kotlin.math.abs(diff) < 0.01f) {
            setDotRotation(targetDegrees)
            return
        }
        dotRotationAnimator?.cancel()
        var wasCancelled = false
        dotRotationAnimator = ValueAnimator.ofFloat(start, start + diff).apply {
            duration = durationMs
            interpolator = emphasizedInterpolator
            addUpdateListener {
                dotRotation = it.animatedValue as Float
                invalidate()
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationCancel(animation: android.animation.Animator) {
                    wasCancelled = true
                }

                override fun onAnimationEnd(animation: android.animation.Animator) {
                    if (!wasCancelled) {
                        dotRotation = targetDegrees
                        invalidate()
                    }
                    if (dotRotationAnimator === animation) {
                        dotRotationAnimator = null
                    }
                }
            })
            start()
        }
    }

    fun getDotRotation(): Float = dotRotation

    @androidx.annotation.VisibleForTesting
    internal val dotRotationAnimatorForTest: ValueAnimator? get() = dotRotationAnimator

    fun cancelClickSpin() {
        clickSpinAnimator.cancel()
        clickRotation = 0f
        invalidate()
    }

    fun startRotation() {
        clickSpinAnimator.cancel()
        clickRotation = 0f
        if (!isRotating) {
            isRotating = true
            rotationAnimator.start()
        }
    }

    fun stopRotation() {
        clickSpinAnimator.cancel()
        clickRotation = 0f
        if (isRotating) {
            isRotating = false
            rotationAnimator.cancel()
            continuousRotation = 0f
            val pendingStep = pendingHalfFrameStep
            pendingHalfFrameStep = null
            val pendingBitmap = pendingHalfFramePreviewBitmap
            pendingHalfFramePreviewBitmap = null
            if (pendingStep != null && isHalfFrame) {
                applyHalfFrameState(enabled = true, stepClamped = pendingStep)
                if (pendingStep == 1 && pendingBitmap != null && !pendingBitmap.isRecycled) {
                    clearHalfFramePreviewBitmap()
                    halfFramePreviewBitmap = pendingBitmap
                    invalidate()
                } else if (pendingBitmap != null && !pendingBitmap.isRecycled) {
                    pendingBitmap.recycle()
                }
            } else {
                if (pendingBitmap != null && !pendingBitmap.isRecycled) {
                    pendingBitmap.recycle()
                }
                invalidate()
            }
        }
    }

    fun simulateClick(delay: Long = 50L) {
        performClick()
        isPressed = true
        invalidate()
        postDelayed({
            isPressed = false
            invalidate()
        }, delay)
    }

    // Half-Frame Split API
    fun setHalfFrameState(enabled: Boolean, step: Int) {
        val stepClamped = if (step <= 0) 0 else 1
        if (isHalfFrame && enabled && isRotating) {
            if (stepClamped == halfFrameStep) {
                pendingHalfFrameStep = null
                clearPendingHalfFramePreviewBitmap()
            } else {
                pendingHalfFrameStep = stepClamped
                if (stepClamped == 0) {
                    clearPendingHalfFramePreviewBitmap()
                }
            }
            return
        }
        pendingHalfFrameStep = null
        clearPendingHalfFramePreviewBitmap()
        applyHalfFrameState(enabled, stepClamped)
    }

    private fun applyHalfFrameState(enabled: Boolean, stepClamped: Int) {
        val wasEnabled = isHalfFrame
        val wasStep = halfFrameStep

        isHalfFrame = enabled
        halfFrameStep = stepClamped
        if (!enabled || stepClamped == 0) {
            clearHalfFramePreviewBitmap()
        }

        val targetRatio = if (stepClamped == 0) 0.54f else 0.46f

        if (wasEnabled && enabled && wasStep != stepClamped) {
            splitRatioAnimator?.cancel()
            splitRatioAnimator = ValueAnimator.ofFloat(splitRatio, targetRatio).apply {
                duration = 280L
                interpolator = emphasizedInterpolator
                addUpdateListener {
                    splitRatio = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
        } else {
            splitRatioAnimator?.cancel()
            splitRatio = targetRatio
            invalidate()
        }
    }

    private fun copyScaledPreviewBitmap(bitmap: android.graphics.Bitmap): android.graphics.Bitmap {
        val maxSide = 160
        val scale = minOf(1f, maxSide.toFloat() / maxOf(bitmap.width, bitmap.height).toFloat())
        val targetW = (bitmap.width * scale).toInt().coerceAtLeast(1)
        val targetH = (bitmap.height * scale).toInt().coerceAtLeast(1)
        return if (scale < 1f) {
            android.graphics.Bitmap.createScaledBitmap(bitmap, targetW, targetH, true)
        } else {
            bitmap.copy(bitmap.config ?: android.graphics.Bitmap.Config.ARGB_8888, false)
        }
    }

    fun setHalfFramePreviewBitmap(bitmap: android.graphics.Bitmap?) {
        val valid = bitmap != null && !bitmap.isRecycled && bitmap.width > 0 && bitmap.height > 0
        if (isHalfFrame && isRotating && pendingHalfFrameStep != null) {
            if (pendingHalfFrameStep == 1 && valid) {
                val copy = copyScaledPreviewBitmap(bitmap!!)
                clearPendingHalfFramePreviewBitmap()
                pendingHalfFramePreviewBitmap = copy
            } else {
                clearPendingHalfFramePreviewBitmap()
            }
            return
        }
        if (!valid) {
            clearHalfFramePreviewBitmap()
            invalidate()
            return
        }
        val copy = copyScaledPreviewBitmap(bitmap!!)
        clearHalfFramePreviewBitmap()
        halfFramePreviewBitmap = copy
        invalidate()
    }

    private fun clearPendingHalfFramePreviewBitmap() {
        val prev = pendingHalfFramePreviewBitmap
        pendingHalfFramePreviewBitmap = null
        if (prev != null && !prev.isRecycled) {
            prev.recycle()
        }
    }

    private fun clearHalfFramePreviewBitmap() {
        val prev = halfFramePreviewBitmap
        halfFramePreviewBitmap = null
        if (prev != null && !prev.isRecycled) {
            prev.recycle()
        }
    }

    fun isHalfFrameEnabled(): Boolean = isHalfFrame

    fun getHalfFrameStep(): Int = halfFrameStep

    fun getSplitRatio(): Float = splitRatio

    fun isSplitRatioAnimating(): Boolean = splitRatioAnimator?.isRunning == true

    @androidx.annotation.VisibleForTesting
    internal val splitRatioAnimatorForTest: ValueAnimator? get() = splitRatioAnimator

    @androidx.annotation.VisibleForTesting
    internal val boundsRectForTest: RectF get() = boundsRect

    @androidx.annotation.VisibleForTesting
    internal val innerRectForTest: RectF get() = innerRect

    @androidx.annotation.VisibleForTesting
    internal val leftMiniRectForTest: RectF get() = leftMiniRect

    @androidx.annotation.VisibleForTesting
    internal val rightMiniRectForTest: RectF get() = rightMiniRect

    @androidx.annotation.VisibleForTesting
    internal val hasHalfFramePreviewBitmapForTest: Boolean
        get() = halfFramePreviewBitmap?.let { !it.isRecycled } == true

    override fun onDraw(canvas: Canvas) {
        if (width <= 0 || height <= 0) return
        val dp = resources.displayMetrics.density
        val inset = 2f * dp
        boundsRect.set(inset, inset, width - inset, height - inset)

        val activeCornerRadius = if (isRecordingVideo && !isHalfFrame) {
            boundsRect.height() / 2f
        } else {
            currentCornerRadiusDp * dp
        }

        if (!isHalfFrame) {
            drawActiveBlock(canvas, boundsRect, activeCornerRadius, dp)
        } else {
            // 1. Outer Bento Tray / Shell (boundsRect)
            outerShellPath.reset()
            outerShellPath.addRoundRect(boundsRect, activeCornerRadius, activeCornerRadius, Path.Direction.CW)
            outerShellPaint.color = colorSurfaceContainerHigh
            canvas.drawPath(outerShellPath, outerShellPaint)

            outerShellStrokePaint.strokeWidth = 1.5f * dp
            outerShellStrokePaint.color = colorOutlineVariant
            canvas.drawPath(outerShellPath, outerShellStrokePaint)

            // 2. Inner Concentric Bento Partitioning
            val innerPad = 4f * dp
            innerRect.set(
                boundsRect.left + innerPad,
                boundsRect.top + innerPad,
                boundsRect.right - innerPad,
                boundsRect.bottom - innerPad
            )
            val gap = 4f * dp
            val availableW = innerRect.width() - gap
            val leftW = availableW * splitRatio
            val rightW = availableW * (1f - splitRatio)

            leftMiniRect.set(innerRect.left, innerRect.top, innerRect.left + leftW, innerRect.bottom)
            rightMiniRect.set(innerRect.left + leftW + gap, innerRect.top, innerRect.right, innerRect.bottom)

            val miniCornerRadius = maxOf(4f * dp, activeCornerRadius - innerPad)

            if (halfFrameStep == 0) {
                // Step 0: Frame 1 (Left active 54%), Standby (Right 46%)
                drawActiveBlock(canvas, leftMiniRect, miniCornerRadius, dp)
                drawStandbyBlock(canvas, rightMiniRect, miniCornerRadius, dp)
                drawFrameLabel(canvas, leftMiniRect, "01", colorOnPrimaryContainer, dp)
                drawFrameLabel(canvas, rightMiniRect, "02", colorOnSurfaceVariant, dp)
            } else {
                // Step 1: Captured/Locked (Left 46% with Frame 1 thumbnail if available), Frame 2 (Right active 54%)
                val preview = halfFramePreviewBitmap
                if (preview != null && !preview.isRecycled) {
                    activeBlockPath.reset()
                    activeBlockPath.addRoundRect(leftMiniRect, miniCornerRadius, miniCornerRadius, Path.Direction.CW)
                    canvas.save()
                    canvas.clipPath(activeBlockPath)
                    computeCenterCropSrcRect(preview.width, preview.height, leftMiniRect.width(), leftMiniRect.height(), previewSrcRect)
                    canvas.drawBitmap(preview, previewSrcRect, leftMiniRect, previewPaint)
                    canvas.drawRect(leftMiniRect, previewScrimPaint)
                    canvas.restore()
                    drawFrameLabel(canvas, leftMiniRect, "01", Color.WHITE, dp)
                } else {
                    drawLockedBlock(canvas, leftMiniRect, miniCornerRadius, dp)
                }
                drawActiveBlock(canvas, rightMiniRect, miniCornerRadius, dp)
                drawFrameLabel(canvas, rightMiniRect, "02", colorOnPrimaryContainer, dp)
            }
        }

        if (drawable != null) {
            super.onDraw(canvas)
        }
    }

    private fun drawActiveBlock(canvas: Canvas, rect: RectF, radius: Float, dp: Float) {
        activeBlockPath.reset()
        activeBlockPath.addRoundRect(rect, radius, radius, Path.Direction.CW)

        // 1. Base fill color (Normal / Multi-Cam mode): Hero prominent M3 colorPrimary tonal accent
        val baseFill = if (!isEnabled) {
            colorSecondaryContainer
        } else {
            colorPrimaryContainer
        }
        blockFillPaint.color = baseFill
        canvas.drawPath(activeBlockPath, blockFillPaint)

        // Warm recording red/coral overlay if recording video
        if (isRecordingVideo) {
            recordingOverlayPaint.color = ColorUtils.setAlphaComponent(recordingDotColor, 65)
            canvas.drawPath(activeBlockPath, recordingOverlayPaint)
        }

        // 2. Internal progress / sweeping highlight fill (clipped)
        canvas.save()
        canvas.clipPath(activeBlockPath)

        if (progress > 0f) {
            val fillW = rect.width() * progress
            val progressShader = LinearGradient(
                rect.left, rect.top, rect.left + fillW, rect.top,
                ColorUtils.setAlphaComponent(colorPrimary, 110),
                ColorUtils.setAlphaComponent(colorPrimary, 200),
                Shader.TileMode.CLAMP
            )
            progressFillPaint.shader = progressShader
            canvas.drawRect(rect.left, rect.top, rect.left + fillW, rect.bottom, progressFillPaint)
        } else if (isRotating && progress <= 0.01f) {
            val phase = (continuousRotation % 360f) / 360f
            val bandW = rect.width() * 0.5f
            val sweepStart = rect.left - bandW
            val sweepDist = rect.width() + 2 * bandW
            val bandCenter = sweepStart + sweepDist * phase
            val sweepShader = LinearGradient(
                bandCenter - bandW / 2f, rect.top, bandCenter + bandW / 2f, rect.top,
                intArrayOf(
                    ColorUtils.setAlphaComponent(colorPrimary, 0),
                    ColorUtils.setAlphaComponent(colorPrimary, 130),
                    ColorUtils.setAlphaComponent(colorPrimary, 0)
                ),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP
            )
            sweepPaint.shader = sweepShader
            canvas.drawRect(rect, sweepPaint)
        }

        canvas.restore()

        // 3. 1.5dp border stroke of ColorUtils.setAlphaComponent(colorPrimary, 150)
        blockStrokePaint.strokeWidth = 1.5f * dp
        blockStrokePaint.color = if (isRecordingVideo) {
            recordingDotColor
        } else {
            ColorUtils.setAlphaComponent(colorPrimary, 150)
        }
        canvas.drawPath(activeBlockPath, blockStrokePaint)

        // 4. If recording video, draw subtle recording dot + animated wavy pulse
        if (isRecordingVideo) {
            recordingDotPaint.color = recordingDotColor
            val recRadius = 4f * dp
            val dotCx = rect.centerX()
            val dotCy = rect.centerY()
            val waveHalfSpan = minOf(28f * dp, rect.width() * 0.28f)
            if (waveHalfSpan > 12f * dp) {
                wavePath.reset()
                val startX = dotCx - waveHalfSpan
                val endX = dotCx + waveHalfSpan
                val phaseRad = Math.toRadians(continuousRotation.toDouble()).toFloat()
                val steps = 20
                for (i in 0..steps) {
                    val t = i / steps.toFloat()
                    val x = startX + (endX - startX) * t
                    val env = kotlin.math.sin(t * Math.PI).toFloat()
                    val y = dotCy + kotlin.math.sin(t * 4f * Math.PI.toFloat() + phaseRad) * 3.5f * dp * env
                    if (i == 0) wavePath.moveTo(x, y) else wavePath.lineTo(x, y)
                }
                wavePaint.color = ColorUtils.setAlphaComponent(recordingDotColor, 210)
                wavePaint.strokeWidth = 2f * dp
                canvas.drawPath(wavePath, wavePaint)
            }
            canvas.drawCircle(dotCx, dotCy, recRadius, recordingDotPaint)
        }

        // 5. Perimeter Orientation Indicator Pill (dotRotation)
        drawOrientationPill(canvas, rect, dp)
    }

    private fun drawStandbyBlock(canvas: Canvas, rect: RectF, radius: Float, dp: Float) {
        standbyBlockPath.reset()
        standbyBlockPath.addRoundRect(rect, radius, radius, Path.Direction.CW)

        // Standby fill: colorSurfaceContainerHighest
        blockFillPaint.color = colorSurfaceContainerHighest
        canvas.drawPath(standbyBlockPath, blockFillPaint)

        // Standby border: colorOutlineVariant, 1dp
        blockStrokePaint.strokeWidth = 1f * dp
        blockStrokePaint.color = colorOutlineVariant
        canvas.drawPath(standbyBlockPath, blockStrokePaint)

        // Small centered standby dot
        standbyDotPaint.color = colorOutlineVariant
        canvas.drawCircle(rect.centerX(), rect.centerY(), 2.5f * dp, standbyDotPaint)
    }

    private fun drawLockedBlock(canvas: Canvas, rect: RectF, radius: Float, dp: Float) {
        lockedBlockPath.reset()
        lockedBlockPath.addRoundRect(rect, radius, radius, Path.Direction.CW)

        // Captured/locked fill: colorSecondaryContainer
        blockFillPaint.color = colorSecondaryContainer
        canvas.drawPath(lockedBlockPath, blockFillPaint)

        // Locked border: colorOutlineVariant, 1dp
        blockStrokePaint.strokeWidth = 1f * dp
        blockStrokePaint.color = ColorUtils.setAlphaComponent(colorOutlineVariant, 160)
        canvas.drawPath(lockedBlockPath, blockStrokePaint)

        // Subtle check in colorOnSecondaryContainer at 60% alpha
        val cx = rect.centerX()
        val cy = rect.centerY()
        val checkW = 10f * dp
        val checkH = 8f * dp
        checkPath.reset()
        checkPath.moveTo(cx - checkW * 0.45f, cy + checkH * 0.05f)
        checkPath.lineTo(cx - checkW * 0.1f, cy + checkH * 0.45f)
        checkPath.lineTo(cx + checkW * 0.45f, cy - checkH * 0.45f)

        checkPaint.color = ColorUtils.setAlphaComponent(colorOnSecondaryContainer, (255 * 0.60f).toInt())
        checkPaint.strokeWidth = 2f * dp
        canvas.drawPath(checkPath, checkPaint)
    }

    private fun drawFrameLabel(canvas: Canvas, rect: RectF, label: String, color: Int, dp: Float) {
        if (rect.width() < 28f * dp || rect.height() < 28f * dp) return
        frameLabelPaint.color = color
        frameLabelPaint.textSize = 11f * dp
        val fm = frameLabelPaint.fontMetrics
        val textY = rect.centerY() - (fm.ascent + fm.descent) / 2f
        canvas.drawText(label, rect.centerX(), textY, frameLabelPaint)
    }

    private fun drawOrientationPill(canvas: Canvas, rect: RectF, dp: Float) {
        val edgeInset = (if (isHalfFrame) 4f else 6f) * dp
        val baseHorizW = (if (isHalfFrame) 18f else 24f) * dp
        val horizW = minOf(baseHorizW, rect.width() - 2 * edgeInset)
        val horizH = 4f * dp
        val vertW = 4f * dp
        val baseVertH = (if (isHalfFrame) 16f else 20f) * dp
        val vertH = minOf(baseVertH, rect.height() - 2 * edgeInset)

        val topY = rect.top + edgeInset + horizH / 2f
        val bottomY = rect.bottom - edgeInset - horizH / 2f
        val leftX = rect.left + edgeInset + vertW / 2f
        val rightX = rect.right - edgeInset - vertW / 2f

        val centerX = rect.centerX()
        val centerY = rect.centerY()
        val halfX = (rightX - leftX) / 2f
        val halfY = (bottomY - topY) / 2f

        val norm = ((dotRotation % 360f) + 360f) % 360f
        val angleRad = Math.toRadians((norm - 90.0))
        val cosA = Math.cos(angleRad)
        val sinA = Math.sin(angleRad)

        val factorX = (Math.signum(cosA) * Math.pow(Math.abs(cosA), 0.5)).toFloat()
        val factorY = (Math.signum(sinA) * Math.pow(Math.abs(sinA), 0.5)).toFloat()

        val cx = centerX + factorX * halfX
        val cy = centerY + factorY * halfY

        val verticalness = Math.abs(cosA).toFloat()
        val w = horizW * (1f - verticalness) + vertW * verticalness
        val h = horizH * (1f - verticalness) + vertH * verticalness

        pillRect.set(cx - w / 2f, cy - h / 2f, cx + w / 2f, cy + h / 2f)
        val pillRadius = minOf(w, h) / 2f

        pillPaint.color = if (isRecordingVideo) recordingDotColor else colorPrimary
        canvas.drawRoundRect(pillRect, pillRadius, pillRadius, pillPaint)
    }

    private fun computeCenterCropSrcRect(
        srcW: Int,
        srcH: Int,
        dstW: Float,
        dstH: Float,
        out: android.graphics.Rect
    ) {
        if (dstW <= 0f || dstH <= 0f) {
            out.set(0, 0, srcW, srcH)
            return
        }
        val srcAspect = srcW.toFloat() / srcH.toFloat()
        val dstAspect = dstW / dstH
        if (srcAspect > dstAspect) {
            val cropW = (srcH * dstAspect).toInt().coerceIn(1, srcW)
            val left = (srcW - cropW) / 2
            out.set(left, 0, left + cropW, srcH)
        } else {
            val cropH = (srcW / dstAspect).toInt().coerceIn(1, srcH)
            val top = (srcH - cropH) / 2
            out.set(0, top, srcW, top + cropH)
        }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        animate().cancel()
        dotRotationAnimator?.cancel()
        dotRotationAnimator = null
        rotationAnimator.cancel()
        clickSpinAnimator.cancel()
        cornerMorphAnimator?.cancel()
        splitRatioAnimator?.cancel()
        pendingHalfFrameStep = null
        clearPendingHalfFramePreviewBitmap()
        clearHalfFramePreviewBitmap()
        removeCallbacks(longPressRunnable)
    }
}
