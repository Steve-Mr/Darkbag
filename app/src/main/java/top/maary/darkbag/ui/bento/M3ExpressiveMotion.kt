package top.maary.darkbag.ui.bento

import android.animation.TimeInterpolator
import android.content.Context
import android.graphics.RectF
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import androidx.annotation.StyleRes
import androidx.dynamicanimation.animation.DynamicAnimation
import androidx.dynamicanimation.animation.FloatPropertyCompat
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce
import androidx.transition.ChangeBounds
import androidx.transition.Fade
import androidx.transition.TransitionManager
import androidx.transition.TransitionSet
import com.google.android.material.R as MaterialR
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.motion.MotionUtils
import com.google.android.material.shape.AbsoluteCornerSize
import com.google.android.material.shape.ShapeAppearanceModel
import com.google.android.material.shape.StateListShapeAppearanceModel
import top.maary.darkbag.R
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Shared Material 3 Expressive spring physics, shape morphing, and motion helpers
 * for Darkbag's Bento Matrix UI components.
 */
object M3ExpressiveMotion {

    private val CARD_RADIUS_PROPERTY = object : FloatPropertyCompat<MaterialCardView>("cardRadius") {
        override fun getValue(card: MaterialCardView): Float = card.radius
        override fun setValue(card: MaterialCardView, value: Float) {
            card.radius = value.coerceAtLeast(0f)
        }
    }

    @JvmStatic
    fun fastSpatialSpring(context: Context): SpringForce =
        MotionUtils.resolveThemeSpringForce(
            context,
            MaterialR.attr.motionSpringFastSpatial,
            MaterialR.style.Motion_Material3_Spring_Expressive_Fast_Spatial
        )

    @JvmStatic
    fun defaultSpatialSpring(context: Context): SpringForce =
        MotionUtils.resolveThemeSpringForce(
            context,
            MaterialR.attr.motionSpringDefaultSpatial,
            MaterialR.style.Motion_Material3_Spring_Expressive_Default_Spatial
        )

    @JvmStatic
    fun fastEffectsSpring(context: Context): SpringForce =
        MotionUtils.resolveThemeSpringForce(
            context,
            MaterialR.attr.motionSpringFastEffects,
            MaterialR.style.Motion_Material3_Spring_Expressive_Fast_Effects
        )

    @JvmStatic
    fun emphasizedInterpolator(context: Context): TimeInterpolator =
        MotionUtils.resolveThemeInterpolator(
            context,
            MaterialR.attr.motionEasingEmphasizedInterpolator,
            DecelerateInterpolator()
        )

    /**
     * Loads a declarative [StateListShapeAppearanceModel] from a style defining
     * `app:shapeAppearance` pointing to an XML `<selector>` resource.
     */
    @JvmStatic
    fun loadStateListShape(
        context: Context,
        @StyleRes shapeStyleRes: Int
    ): StateListShapeAppearanceModel? {
        val attrs = context.obtainStyledAttributes(
            shapeStyleRes,
            intArrayOf(MaterialR.attr.shapeAppearance)
        )
        return try {
            StateListShapeAppearanceModel.create(context, attrs, 0)
        } finally {
            attrs.recycle()
        }
    }

    /**
     * Applies concentric Bento resting/active corners plus a native M3 Expressive
     * pressed-state [StateListShapeAppearanceModel] driven by [fastSpatialSpring].
     *
     * Sets [MaterialButton.setCornerRadius] FIRST so `cornerRadius` stays consistent
     * with MaterialButton internals and unit tests.
     */
    @JvmStatic
    @JvmOverloads
    fun applyBentoButtonShape(
        button: MaterialButton,
        isActive: Boolean,
        restingDp: Float = 14f,
        activeDp: Float = 10f,
        pressedDp: Float = 8f
    ) {
        val density = button.resources.displayMetrics.density
        val targetPx = ((if (isActive) activeDp else restingDp) * density).roundToInt()
        button.cornerRadius = targetPx
        val usesStandardRadii = restingDp == 14f && activeDp == 10f && pressedDp == 8f
        val defaultSize = targetPx.toFloat()
        val stateListShape: StateListShapeAppearanceModel = if (usesStandardRadii) {
            loadStateListShape(
                button.context,
                if (isActive) R.style.Widget_Darkbag_BentoTile_Shape_Active
                else R.style.Widget_Darkbag_BentoTile_Shape_Resting
            ) ?: singleStateShape(defaultSize)
        } else {
            val pressedSize = pressedDp * density
            val template = loadStateListShape(
                button.context,
                if (isActive) R.style.Widget_Darkbag_BentoTile_Shape_Active
                else R.style.Widget_Darkbag_BentoTile_Shape_Resting
            )
            if (template != null) {
                val sampleBounds = RectF(0f, 0f, 100f, 100f)
                val baseRef = template.defaultShape.topLeftCornerSize.getCornerSize(sampleBounds)
                val pressedRef = template.getShapeForState(intArrayOf(android.R.attr.state_pressed))
                    .topLeftCornerSize.getCornerSize(sampleBounds)
                if (pressedRef != baseRef) {
                    val transformed = template.withTransformedCornerSizes { cornerSize ->
                        val ref = cornerSize.getCornerSize(sampleBounds)
                        val mapped = if (abs(ref - pressedRef) < 0.01f) pressedSize else defaultSize
                        AbsoluteCornerSize(mapped)
                    }
                    // Builder.withTransformedCornerSizes leaves defaultShape untransformed in Material 1.14.0.
                    checkNotNull(
                        transformed.toBuilder()
                            .addStateShapeAppearanceModel(
                                android.util.StateSet.WILD_CARD,
                                ShapeAppearanceModel.builder().setAllCornerSizes(defaultSize).build()
                            )
                            .build()
                    )
                } else {
                    singleStateShape(defaultSize)
                }
            } else {
                singleStateShape(defaultSize)
            }
        }
        button.setShapeAppearance(stateListShape)
        button.setCornerSpringForce(fastSpatialSpring(button.context))
    }

    private fun singleStateShape(radiusPx: Float): StateListShapeAppearanceModel =
        checkNotNull(
            StateListShapeAppearanceModel.Builder(
                ShapeAppearanceModel.builder().setAllCornerSizes(radiusPx).build()
            ).build()
        )

    /**
     * Cancels any active Bento spring animations tracked on [view].
     */
    @JvmStatic
    fun cancelSprings(view: View) {
        (view.getTag(R.id.tag_bento_radius_spring) as? SpringAnimation)?.cancel()
        view.setTag(R.id.tag_bento_radius_spring, null)
        (view.getTag(R.id.tag_bento_rotation_spring) as? SpringAnimation)?.cancel()
        view.setTag(R.id.tag_bento_rotation_spring, null)
    }

    private fun attachTrackedSpring(view: View, tagId: Int, spring: SpringAnimation) {
        (view.getTag(tagId) as? SpringAnimation)?.cancel()
        val detachListener = object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = Unit
            override fun onViewDetachedFromWindow(v: View) {
                spring.cancel()
            }
        }
        view.addOnAttachStateChangeListener(detachListener)
        spring.addEndListener { _, _, _, _ ->
            view.removeOnAttachStateChangeListener(detachListener)
            if (view.getTag(tagId) === spring) {
                view.setTag(tagId, null)
            }
        }
        view.setTag(tagId, spring)
        spring.start()
    }

    /**
     * Animates a [MaterialCardView]'s corner radius with the M3E fast spatial spring,
     * falling back to a synchronous assignment when detached/unlaid-out or [animated] is false.
     */
    @JvmStatic
    @JvmOverloads
    fun animateCardRadius(
        card: MaterialCardView,
        targetRadiusPx: Float,
        animated: Boolean = card.isAttachedToWindow && card.isLaidOut
    ) {
        val clamped = targetRadiusPx.coerceAtLeast(0f)
        if (!animated || card.radius == clamped) {
            (card.getTag(R.id.tag_bento_radius_spring) as? SpringAnimation)?.cancel()
            card.setTag(R.id.tag_bento_radius_spring, null)
            card.radius = clamped
            return
        }
        val spring = SpringAnimation(card, CARD_RADIUS_PROPERTY, clamped).apply {
            this.spring = fastSpatialSpring(card.context).setFinalPosition(clamped)
        }
        attachTrackedSpring(card, R.id.tag_bento_radius_spring, spring)
    }

    /**
     * Animates a view's rotation with the M3E default spatial spring,
     * falling back to synchronous assignment when detached/unlaid-out or [animated] is false.
     */
    @JvmStatic
    @JvmOverloads
    fun animateRotationSpring(
        view: View,
        targetDegrees: Float,
        animated: Boolean = view.isAttachedToWindow && view.isLaidOut
    ) {
        if (!animated || view.rotation == targetDegrees) {
            (view.getTag(R.id.tag_bento_rotation_spring) as? SpringAnimation)?.cancel()
            view.setTag(R.id.tag_bento_rotation_spring, null)
            view.rotation = targetDegrees
            return
        }
        val spring = SpringAnimation(view, DynamicAnimation.ROTATION, targetDegrees).apply {
            this.spring = defaultSpatialSpring(view.context).setFinalPosition(targetDegrees)
        }
        attachTrackedSpring(view, R.id.tag_bento_rotation_spring, spring)
    }

    /**
     * Applies a full-circle resting ear shape (24dp) morphing to a crisp active squircle (14dp)
     * with the M3E fast spatial spring.
     */
    @JvmStatic
    @JvmOverloads
    fun applyCircleEarShape(
        button: MaterialButton,
        isActive: Boolean,
        circleDp: Float = 24f,
        activeDp: Float = 14f,
        pressedDp: Float = 12f
    ) {
        applyBentoButtonShape(
            button = button,
            isActive = isActive,
            restingDp = circleDp,
            activeDp = activeDp,
            pressedDp = pressedDp
        )
    }

    /**
     * Runs a smooth M3E emphasized ChangeBounds + Fade transition for in-place layout
     * expansions, drawer toggles, and tier switches. No-op when detached or unlaid-out.
     */
    @JvmStatic
    @JvmOverloads
    fun animateVisibilityTransition(
        sceneRoot: ViewGroup,
        durationMs: Long = 260L
    ) {
        if (!sceneRoot.isAttachedToWindow || !sceneRoot.isLaidOut) return
        val transition = TransitionSet().apply {
            ordering = TransitionSet.ORDERING_TOGETHER
            addTransition(ChangeBounds())
            addTransition(Fade())
            duration = durationMs
            interpolator = emphasizedInterpolator(sceneRoot.context)
        }
        TransitionManager.beginDelayedTransition(sceneRoot, transition)
    }
}
