package top.maary.darkbag.ui

import android.content.Context
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import top.maary.darkbag.ui.bento.M3ExpressiveMotion
import java.util.WeakHashMap
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * BentoSegmentedButtonGroup overrides MaterialButtonToggleGroup's aggressive
 * updateChildShapes() so that all child buttons maintain concentric rounded corners
 * (e.g. 14dp unselected, 10dp active squircle) at all times, without right-angle (0dp) edges.
 */
class BentoSegmentedButtonGroup @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = com.google.android.material.R.attr.materialButtonToggleGroupStyle
) : MaterialButtonToggleGroup(context, attrs, defStyleAttr) {

    private data class SegmentShapeState(
        val isActive: Boolean,
        val restingDp: Float,
        val activeDp: Float
    )

    private val density = context.resources.displayMetrics.density
    private val appliedStates = WeakHashMap<MaterialButton, SegmentShapeState>()
    var activeCornerRadiusPx: Float = 10f * density
    var inactiveCornerRadiusPx: Float = 14f * density

    init {
        addOnButtonCheckedListener { _, _, _ ->
            enforceConcentricShapes()
        }
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        enforceConcentricShapes()
    }

    override fun check(id: Int) {
        super.check(id)
        enforceConcentricShapes()
    }

    /**
     * Enforces individual concentric corner radii on each child MaterialButton,
     * overriding any 0dp right-angle resets from MaterialButtonToggleGroup.
     */
    fun enforceConcentricShapes() {
        val testBounds = RectF(0f, 0f, 100f, 100f)
        val restingDp = inactiveCornerRadiusPx / density
        val activeDp = activeCornerRadiusPx / density
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            if (child is MaterialButton) {
                val isActive = (child.id != View.NO_ID && child.id == checkedButtonId) || child.isChecked
                if (child.isSelected != isActive) {
                    child.isSelected = isActive
                }
                val targetPx = ((if (isActive) activeDp else restingDp) * density).roundToInt().toFloat()
                val currentRadius = child.shapeAppearanceModel.topLeftCornerSize.getCornerSize(testBounds)
                val state = SegmentShapeState(isActive, restingDp, activeDp)
                val needsApply = appliedStates[child] != state ||
                    abs(currentRadius - targetPx) > 0.5f ||
                    child.cornerSpringForce == null
                if (needsApply) {
                    appliedStates[child] = state
                    M3ExpressiveMotion.applyBentoButtonShape(
                        button = child,
                        isActive = isActive,
                        restingDp = restingDp,
                        activeDp = activeDp
                    )
                }
            }
        }
    }
}
