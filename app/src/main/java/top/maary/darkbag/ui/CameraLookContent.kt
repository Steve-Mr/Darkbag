package top.maary.darkbag.ui

import android.content.Context
import android.util.AttributeSet
import android.widget.LinearLayout
import android.widget.TextView
import top.maary.darkbag.R
import kotlin.math.roundToInt

/** Adapt the decorative swatch to the actual slot left by the visible quick actions. */
class CameraLookContent(context: Context, attrs: AttributeSet) : LinearLayout(context, attrs) {
    private val swatch by lazy { findViewById<CameraLookSwatch>(R.id.camera_look_swatch) }
    private val category by lazy { findViewById<TextView>(R.id.camera_look_category) }
    private val name by lazy { findViewById<TextView>(R.id.camera_look_name) }
    private fun dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val compact = width < dp(156) || MeasureSpec.getSize(heightMeasureSpec) <= dp(40)
        val inset = dp(if (compact) 5 else 7)
        val gap = dp(if (compact) 4 else 6)
        val textWidth = maxOf(category.paint.measureText(category.text.toString()), name.paint.measureText(name.text.toString()))
        val swatchWidth = (width - 2 * inset - gap - textWidth.roundToInt())
            .coerceIn(dp(22), dp(if (compact) 28 else 34))
        setPaddingRelative(inset, 0, inset, 0)
        val params = swatch.layoutParams as LayoutParams
        params.width = swatchWidth
        params.height = minOf(swatchWidth, dp(28))
        params.marginEnd = gap
        params.resolveLayoutDirection(layoutDirection)
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }
}
