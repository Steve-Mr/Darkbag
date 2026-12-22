package top.maary.darkbag.viewer.chrome

import android.content.Context
import android.graphics.RectF
import android.view.LayoutInflater
import android.widget.ImageView
import androidx.test.core.app.ApplicationProvider
import com.google.android.material.shape.StateListShapeAppearanceModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import top.maary.darkbag.R
import top.maary.darkbag.databinding.FragmentImageViewerBinding

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class BentoSplitButtonTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.setTheme(R.style.AppTheme)
    }

    @Test
    fun leadingButtonUsesPressedStateListAndSpringForce() {
        val binding = FragmentImageViewerBinding.inflate(LayoutInflater.from(context))
        val leading = binding.btnActionMain
        val density = context.resources.displayMetrics.density
        val bounds = RectF(0f, 0f, 120f * density, 48f * density)

        assertEquals(0, leading.strokeWidth)
        assertNotNull(leading.cornerSpringForce)

        val stateList = leading.shapeAppearance as? StateListShapeAppearanceModel
        assertNotNull("Expected StateListShapeAppearanceModel on BentoSplitLeadingButton", stateList)

        val restShape = stateList!!.getShapeForState(intArrayOf())
        val pressedShape = stateList.getShapeForState(intArrayOf(android.R.attr.state_pressed))

        assertEquals(18f * density, restShape.topLeftCornerSize.getCornerSize(bounds), 0.5f)
        assertEquals(18f * density, restShape.bottomLeftCornerSize.getCornerSize(bounds), 0.5f)
        assertEquals(5f * density, restShape.topRightCornerSize.getCornerSize(bounds), 0.5f)
        assertEquals(5f * density, restShape.bottomRightCornerSize.getCornerSize(bounds), 0.5f)

        assertEquals(13f * density, pressedShape.topLeftCornerSize.getCornerSize(bounds), 0.5f)
        assertEquals(13f * density, pressedShape.bottomLeftCornerSize.getCornerSize(bounds), 0.5f)
        assertEquals(5f * density, pressedShape.topRightCornerSize.getCornerSize(bounds), 0.5f)
        assertEquals(5f * density, pressedShape.bottomRightCornerSize.getCornerSize(bounds), 0.5f)
    }

    @Test
    fun chevronButtonMorphsSynchronouslyWhenDetached() {
        val binding = FragmentImageViewerBinding.inflate(LayoutInflater.from(context))
        val chevron = binding.btnActionMenu
        val density = context.resources.displayMetrics.density
        val bounds = RectF(0f, 0f, 48f * density, 48f * density)
        val icon = chevron.getChildAt(0) as ImageView

        // Resting state
        assertEquals(5f * density, chevron.shapeAppearanceModel.topLeftCornerSize.getCornerSize(bounds), 0.5f)
        assertEquals(18f * density, chevron.shapeAppearanceModel.topRightCornerSize.getCornerSize(bounds), 0.5f)
        assertEquals(0f, icon.rotation, 0.1f)

        // Expanded state while detached applies synchronously (24dp circle + 180° rotation)
        chevron.isChecked = true
        assertTrue(chevron.isChecked)
        assertEquals(24f * density, chevron.shapeAppearanceModel.topLeftCornerSize.getCornerSize(bounds), 0.5f)
        assertEquals(24f * density, chevron.shapeAppearanceModel.topRightCornerSize.getCornerSize(bounds), 0.5f)
        assertEquals(180f, icon.rotation, 0.1f)

        // Collapse back while detached
        chevron.isChecked = false
        assertEquals(5f * density, chevron.shapeAppearanceModel.topLeftCornerSize.getCornerSize(bounds), 0.5f)
        assertEquals(18f * density, chevron.shapeAppearanceModel.topRightCornerSize.getCornerSize(bounds), 0.5f)
        assertEquals(0f, icon.rotation, 0.1f)
    }
}
