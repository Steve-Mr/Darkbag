package top.maary.darkbag.viewer.chrome

import android.content.Context
import android.util.AttributeSet
import com.google.android.material.button.MaterialButton
import com.google.android.material.shape.ShapeAppearanceModel
import top.maary.darkbag.R
import top.maary.darkbag.ui.bento.M3ExpressiveMotion

/**
 * Leading half of the custom Bento split action button:
 * keeps asymmetric [18dp, 5dp, 5dp, 18dp] corners and morphs outer corners
 * to 13dp on press via Material 3 Expressive StateListShapeAppearanceModel + spring force.
 */
class BentoSplitLeadingButton @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = com.google.android.material.R.attr.materialButtonTonalStyle
) : MaterialButton(context, attrs, defStyleAttr) {

    init {
        strokeWidth = 0
        val density = context.resources.displayMetrics.density
        val stateListShape = M3ExpressiveMotion.loadStateListShape(
            context,
            R.style.Widget_Darkbag_SplitLeading_Shape
        )
        if (stateListShape != null) {
            setShapeAppearance(stateListShape)
        } else {
            val outerPx = 18f * density
            val innerPx = 5f * density
            shapeAppearanceModel = ShapeAppearanceModel.builder()
                .setTopLeftCornerSize(outerPx)
                .setBottomLeftCornerSize(outerPx)
                .setTopRightCornerSize(innerPx)
                .setBottomRightCornerSize(innerPx)
                .build()
        }
        setCornerSpringForce(M3ExpressiveMotion.fastSpatialSpring(context))
    }
}
