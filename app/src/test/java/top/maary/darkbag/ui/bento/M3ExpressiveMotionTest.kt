package top.maary.darkbag.ui.bento

import android.content.Context
import android.graphics.RectF
import android.view.ContextThemeWrapper
import androidx.core.content.ContextCompat
import androidx.test.core.app.ApplicationProvider
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.MaterialColors
import com.google.android.material.shape.StateListShapeAppearanceModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import top.maary.darkbag.R
import kotlin.math.roundToInt

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class M3ExpressiveMotionTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        context = ContextThemeWrapper(app, R.style.AppTheme)
    }

    @Test
    fun themeSpringsResolveValidStiffnessAndDamping() {
        val fastSpatial = M3ExpressiveMotion.fastSpatialSpring(context)
        val defaultSpatial = M3ExpressiveMotion.defaultSpatialSpring(context)
        val fastEffects = M3ExpressiveMotion.fastEffectsSpring(context)

        assertTrue(fastSpatial.stiffness > 0f)
        assertTrue(fastSpatial.dampingRatio > 0f)
        assertTrue(defaultSpatial.stiffness > 0f)
        assertTrue(defaultSpatial.dampingRatio > 0f)
        assertTrue(fastEffects.stiffness > 0f)
        assertTrue(fastEffects.dampingRatio > 0f)
        assertNotNull(M3ExpressiveMotion.emphasizedInterpolator(context))
    }

    @Test
    fun applyBentoButtonShapeSetsCornerRadiusPressedStateAndSpring() {
        val button = MaterialButton(context)
        val density = context.resources.displayMetrics.density
        val bounds = RectF(0f, 0f, 200f, 100f)

        M3ExpressiveMotion.applyBentoButtonShape(button, isActive = false)
        assertEquals((14f * density).roundToInt(), button.cornerRadius)
        assertNotNull(button.cornerSpringForce)
        val restingStateShape = button.shapeAppearance as StateListShapeAppearanceModel
        assertEquals(
            14f * density,
            restingStateShape.defaultShape.topLeftCornerSize.getCornerSize(bounds),
            0.5f
        )
        assertEquals(
            8f * density,
            restingStateShape.getShapeForState(intArrayOf(android.R.attr.state_pressed))
                .topLeftCornerSize.getCornerSize(bounds),
            0.1f
        )

        M3ExpressiveMotion.applyBentoButtonShape(button, isActive = true)
        assertEquals((10f * density).roundToInt(), button.cornerRadius)
        val activeStateShape = button.shapeAppearance as StateListShapeAppearanceModel
        assertEquals(
            10f * density,
            activeStateShape.defaultShape.topLeftCornerSize.getCornerSize(bounds),
            0.5f
        )
        assertEquals(
            8f * density,
            activeStateShape.getShapeForState(intArrayOf(android.R.attr.state_pressed))
                .topLeftCornerSize.getCornerSize(bounds),
            0.1f
        )

        // Custom radii branch
        M3ExpressiveMotion.applyBentoButtonShape(button, isActive = false, restingDp = 18f, activeDp = 12f, pressedDp = 6f)
        assertEquals((18f * density).roundToInt(), button.cornerRadius)
        val customStateShape = button.shapeAppearance as StateListShapeAppearanceModel
        assertEquals(18f * density, customStateShape.defaultShape.topLeftCornerSize.getCornerSize(bounds), 0.5f)
        assertEquals(6f * density, customStateShape.getShapeForState(intArrayOf(android.R.attr.state_pressed)).topLeftCornerSize.getCornerSize(bounds), 0.5f)
    }

    @Test
    fun animateCardRadiusAndRotationAreSynchronousWhenDetachedAndClampNegative() {
        val card = MaterialCardView(context)
        M3ExpressiveMotion.animateCardRadius(card, -5f)
        assertEquals(0f, card.radius, 0.01f)
        M3ExpressiveMotion.animateCardRadius(card, 20f)
        assertEquals(20f, card.radius, 0.01f)
        assertNull(card.getTag(R.id.tag_bento_radius_spring))

        M3ExpressiveMotion.animateRotationSpring(card, 180f)
        assertEquals(180f, card.rotation, 0.01f)
        assertNull(card.getTag(R.id.tag_bento_rotation_spring))
    }

    @Test
    fun animatedCardRadiusAndRotationPreserveFinalPositionAndCancelCleanly() {
        val card = MaterialCardView(context)
        M3ExpressiveMotion.animateCardRadius(card, 10f, animated = true)
        val radiusSpring = card.getTag(R.id.tag_bento_radius_spring) as androidx.dynamicanimation.animation.SpringAnimation
        assertEquals(10f, radiusSpring.spring.finalPosition, 0.01f)

        M3ExpressiveMotion.animateRotationSpring(card, 180f, animated = true)
        val rotationSpring = card.getTag(R.id.tag_bento_rotation_spring) as androidx.dynamicanimation.animation.SpringAnimation
        assertEquals(180f, rotationSpring.spring.finalPosition, 0.01f)

        M3ExpressiveMotion.cancelSprings(card)
        assertNull(card.getTag(R.id.tag_bento_radius_spring))
        assertNull(card.getTag(R.id.tag_bento_rotation_spring))
    }

    @Test
    fun choiceColorStateListsIncludeCheckedAndDisabledStates() {
        val bg = checkNotNull(ContextCompat.getColorStateList(context, R.color.bento_choice_background))
        val fg = checkNotNull(ContextCompat.getColorStateList(context, R.color.bento_choice_foreground))
        val primaryContainer = MaterialColors.getColor(context, com.google.android.material.R.attr.colorPrimaryContainer, 0)
        val onPrimaryContainer = MaterialColors.getColor(context, com.google.android.material.R.attr.colorOnPrimaryContainer, 0)
        val surface = MaterialColors.getColor(context, com.google.android.material.R.attr.colorSurface, 0)
        val onSurface = MaterialColors.getColor(context, com.google.android.material.R.attr.colorOnSurface, 0)

        assertEquals(primaryContainer, bg.getColorForState(intArrayOf(android.R.attr.state_enabled, android.R.attr.state_checked), 0))
        assertEquals(surface, bg.getColorForState(intArrayOf(android.R.attr.state_enabled), 0))
        assertNotEquals(surface, bg.getColorForState(intArrayOf(-android.R.attr.state_enabled), 0))

        assertEquals(onPrimaryContainer, fg.getColorForState(intArrayOf(android.R.attr.state_enabled, android.R.attr.state_checked), 0))
        assertEquals(onSurface, fg.getColorForState(intArrayOf(android.R.attr.state_enabled), 0))
        assertNotEquals(onSurface, fg.getColorForState(intArrayOf(-android.R.attr.state_enabled), 0))
    }
}
