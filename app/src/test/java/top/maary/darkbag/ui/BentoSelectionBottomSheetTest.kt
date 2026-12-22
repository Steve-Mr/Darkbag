package top.maary.darkbag.ui

import android.graphics.Color
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.fragment.app.FragmentActivity
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.MaterialColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import top.maary.darkbag.R

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class BentoSelectionBottomSheetTest {

    @Test
    fun selectedAndUnselectedOptionCardsMatchM3ExpressiveContract() {
        val activity = Robolectric.buildActivity(FragmentActivity::class.java).setup().get()
        activity.setTheme(R.style.AppTheme)

        val sheet = BentoSelectionBottomSheet.show(
            fragmentManager = activity.supportFragmentManager,
            title = "Select Format",
            options = listOf("Option A", "Option B", "Option C"),
            selectedIndex = 1,
            badge = "FORMAT",
            descriptions = listOf("Desc A", "Desc B", "Desc C"),
            onSelected = {}
        )
        ShadowLooper.idleMainLooper()

        val root = checkNotNull(sheet.view)
        val container = root.findViewById<LinearLayout>(R.id.container_bento_options)
        assertEquals(3, container.childCount)

        val density = activity.resources.displayMetrics.density
        val colorPrimary = MaterialColors.getColor(root, android.R.attr.colorPrimary, Color.WHITE)
        val colorPrimaryContainer = MaterialColors.getColor(root, com.google.android.material.R.attr.colorPrimaryContainer, Color.DKGRAY)
        val colorOnPrimaryContainer = MaterialColors.getColor(root, com.google.android.material.R.attr.colorOnPrimaryContainer, colorPrimary)
        val colorSurface = MaterialColors.getColor(root, com.google.android.material.R.attr.colorSurface, Color.WHITE)

        val unselectedCard = container.getChildAt(0) as MaterialCardView
        assertFalse(unselectedCard.isSelected)
        assertEquals(colorSurface, unselectedCard.cardBackgroundColor.defaultColor)
        assertEquals(0, unselectedCard.strokeWidth)
        assertEquals(14f * density, unselectedCard.radius, 0.5f)
        assertEquals(View.INVISIBLE, unselectedCard.findViewById<ImageView>(R.id.iv_option_check).visibility)
        assertEquals(View.GONE, unselectedCard.findViewById<TextView>(R.id.tv_option_badge).visibility)

        val selectedCard = container.getChildAt(1) as MaterialCardView
        assertTrue(selectedCard.isSelected)
        assertEquals(colorPrimaryContainer, selectedCard.cardBackgroundColor.defaultColor)
        assertEquals(colorPrimary, selectedCard.strokeColorStateList?.defaultColor)
        assertEquals((1.5f * density).toInt(), selectedCard.strokeWidth)
        assertEquals(10f * density, selectedCard.radius, 0.5f)
        assertEquals(colorOnPrimaryContainer, selectedCard.findViewById<TextView>(R.id.tv_option_title).currentTextColor)
        assertEquals(View.VISIBLE, selectedCard.findViewById<ImageView>(R.id.iv_option_check).visibility)
        val badgeView = selectedCard.findViewById<TextView>(R.id.tv_option_badge)
        assertEquals(View.VISIBLE, badgeView.visibility)
        assertEquals(activity.getString(R.string.recipe_choice_active), badgeView.text.toString())

        // Verify last item omits bottomMargin for concentric tray padding
        val lastLp = container.getChildAt(2).layoutParams as android.view.ViewGroup.MarginLayoutParams
        assertEquals(0, lastLp.bottomMargin)

        sheet.dismissAllowingStateLoss()
        ShadowLooper.idleMainLooper()
    }
}
