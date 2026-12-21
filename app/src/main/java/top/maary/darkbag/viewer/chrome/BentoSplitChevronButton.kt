package top.maary.darkbag.viewer.chrome

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.util.AttributeSet
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.core.widget.ImageViewCompat
import androidx.dynamicanimation.animation.FloatPropertyCompat
import androidx.dynamicanimation.animation.SpringAnimation
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.MaterialColors
import com.google.android.material.shape.ShapeAppearanceModel
import top.maary.darkbag.R
import top.maary.darkbag.ui.bento.M3ExpressiveMotion
import kotlin.math.roundToInt

/**
 * Custom Bento split trailing menu ear inspired by Material 3 Expressive Split Button:
 * - Rest: asymmetric [5dp, 18dp, 18dp, 5dp] primaryContainer pill with downward chevron.
 * - Expanded (isChecked): spring-morphs to 24dp full circle, primary fill, onPrimary chevron rotated 180°.
 */
class BentoSplitChevronButton @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : MaterialCardView(context, attrs, defStyleAttr) {

    private val density = context.resources.displayMetrics.density
    private val innerCornerPx = 5f * density
    private val outerCornerPx = 18f * density
    private val circleCornerPx = 24f * density

    private val colorPrimary = MaterialColors.getColor(context, android.R.attr.colorPrimary, Color.WHITE)
    private val colorOnPrimary = MaterialColors.getColor(context, com.google.android.material.R.attr.colorOnPrimary, Color.BLACK)
    private val colorPrimaryContainer = MaterialColors.getColor(context, com.google.android.material.R.attr.colorPrimaryContainer, Color.DKGRAY)
    private val colorOnPrimaryContainer = MaterialColors.getColor(context, com.google.android.material.R.attr.colorOnPrimaryContainer, Color.WHITE)

    private val iconView = ImageView(context).apply {
        val size = (20f * density).roundToInt()
        layoutParams = FrameLayout.LayoutParams(size, size, Gravity.CENTER)
        setImageResource(R.drawable.ic_expand_more_22px)
        scaleType = ImageView.ScaleType.FIT_CENTER
    }

    private var morphSpring: SpringAnimation? = null
    private var currentMorphFraction: Float = 0f

    init {
        isCheckable = true
        isClickable = true
        isFocusable = true
        cardElevation = 0f
        strokeWidth = 0
        checkedIcon = null
        checkedIconSize = 0
        checkedIconMargin = 0
        setCardForegroundColor(ColorStateList.valueOf(Color.TRANSPARENT))
        setContentPadding(0, 0, 0, 0)
        preventCornerOverlap = false
        addView(iconView)
        applyVisualState(checked = false, animate = false)
    }

    override fun setChecked(checked: Boolean) {
        val changed = isChecked != checked
        super.setChecked(checked)
        if (changed) {
            applyVisualState(checked = checked, animate = isAttachedToWindow && isLaidOut)
        }
    }

    private fun applyVisualState(checked: Boolean, animate: Boolean) {
        setCardBackgroundColor(if (checked) colorPrimary else colorPrimaryContainer)
        ImageViewCompat.setImageTintList(
            iconView,
            ColorStateList.valueOf(if (checked) colorOnPrimary else colorOnPrimaryContainer)
        )

        val targetFraction = if (checked) 1f else 0f
        val targetRotation = if (checked) 180f else 0f

        morphSpring?.cancel()
        morphSpring = null

        if (!animate) {
            currentMorphFraction = targetFraction
            applyMorphFraction(targetFraction)
            M3ExpressiveMotion.animateRotationSpring(iconView, targetRotation, animated = false)
            return
        }

        val spring = SpringAnimation(this, MORPH_FRACTION_PROPERTY, targetFraction).apply {
            this.spring = M3ExpressiveMotion.defaultSpatialSpring(context).setFinalPosition(targetFraction)
            minimumVisibleChange = 0.005f
            addEndListener { animation, _, _, _ ->
                if (morphSpring === animation) morphSpring = null
            }
        }
        morphSpring = spring
        spring.start()
        M3ExpressiveMotion.animateRotationSpring(iconView, targetRotation, animated = true)
    }

    private fun applyMorphFraction(f: Float) {
        val clamped = f.coerceIn(0f, 1.15f)
        val inner = (innerCornerPx + (circleCornerPx - innerCornerPx) * clamped).coerceAtLeast(0f)
        val outer = (outerCornerPx + (circleCornerPx - outerCornerPx) * clamped).coerceAtLeast(0f)
        shapeAppearanceModel = ShapeAppearanceModel.builder()
            .setTopLeftCornerSize(inner)
            .setBottomLeftCornerSize(inner)
            .setTopRightCornerSize(outer)
            .setBottomRightCornerSize(outer)
            .build()
    }

    override fun onDetachedFromWindow() {
        morphSpring?.cancel()
        morphSpring = null
        M3ExpressiveMotion.cancelSprings(iconView)
        super.onDetachedFromWindow()
    }

    companion object {
        private val MORPH_FRACTION_PROPERTY = object : FloatPropertyCompat<BentoSplitChevronButton>("morphFraction") {
            override fun getValue(view: BentoSplitChevronButton): Float = view.currentMorphFraction
            override fun setValue(view: BentoSplitChevronButton, value: Float) {
                view.currentMorphFraction = value
                view.applyMorphFraction(value)
            }
        }
    }
}
