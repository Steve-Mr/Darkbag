package top.maary.darkbag.ui

import android.content.res.TypedArray
import android.view.ContextThemeWrapper
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ApplicationProvider
import com.google.android.material.R as MaterialR
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import top.maary.darkbag.R

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class BottomSheetEdgeToEdgeTest {

    private fun themedContext(): ContextThemeWrapper {
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        return ContextThemeWrapper(app, R.style.AppTheme)
    }

    private fun buildInsets(navBottom: Int, imeBottom: Int = 0): WindowInsetsCompat {
        return WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, navBottom))
            .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, imeBottom))
            .build()
    }

    @Test
    fun applyScrollableBottomInsets_setsClipToPaddingFalse_andIsIdempotent() {
        val ctx = themedContext()
        val scroll = FrameLayout(ctx).apply {
            setPadding(10, 12, 14, 16)
        }
        BottomSheetEdgeToEdge.applyScrollableBottomInsets(scroll, extraBottomDp = 0f)
        assertFalse(scroll.clipToPadding)

        val insets = buildInsets(navBottom = 48, imeBottom = 0)
        val out1 = ViewCompat.dispatchApplyWindowInsets(scroll, insets)
        assertSame(insets, out1)
        assertEquals(16 + 48, scroll.paddingBottom)

        // Dispatching again must NOT compound padding
        ViewCompat.dispatchApplyWindowInsets(scroll, insets)
        assertEquals(16 + 48, scroll.paddingBottom)

        // IME taller than nav bar takes precedence via maxOf
        ViewCompat.dispatchApplyWindowInsets(scroll, buildInsets(navBottom = 48, imeBottom = 220))
        assertEquals(16 + 220, scroll.paddingBottom)
    }

    @Test
    fun applyContentBottomInsets_addsExtraDpAndDoesNotCompound() {
        val ctx = themedContext()
        val density = ctx.resources.displayMetrics.density
        val container = LinearLayout(ctx).apply {
            setPadding(8, 8, 8, 10)
        }
        BottomSheetEdgeToEdge.applyContentBottomInsets(container, extraBottomDp = 12f)
        val expectedExtra = Math.round(12f * density)

        val insets = buildInsets(navBottom = 36)
        val returned = ViewCompat.dispatchApplyWindowInsets(container, insets)
        assertSame(insets, returned)
        assertEquals(10 + 36 + expectedExtra, container.paddingBottom)

        ViewCompat.dispatchApplyWindowInsets(container, insets)
        assertEquals(10 + 36 + expectedExtra, container.paddingBottom)
    }

    @Test
    fun themeAndModalStyle_enableEdgeToEdgeAndDisableBottomSystemPadding() {
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        val sheetThemeCtx = ContextThemeWrapper(app, R.style.ThemeOverlay_Darkbag_BottomSheetDialog)
        val ta: TypedArray = sheetThemeCtx.obtainStyledAttributes(intArrayOf(MaterialR.attr.enableEdgeToEdge))
        try {
            assertTrue(ta.getBoolean(0, false))
        } finally {
            ta.recycle()
        }

        val modalTa: TypedArray = sheetThemeCtx.obtainStyledAttributes(
            R.style.Widget_Darkbag_BottomSheet_Modal,
            intArrayOf(MaterialR.attr.paddingBottomSystemWindowInsets)
        )
        try {
            assertFalse(modalTa.getBoolean(0, true))
        } finally {
            modalTa.recycle()
        }
    }

    @Test
    fun applyScrollableOrFooterBottomInsets_routesInsetsDynamicallyByFooterVisibility() {
        val ctx = themedContext()
        val density = ctx.resources.displayMetrics.density
        val extraPx = Math.round(12f * density)

        val root = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val list = FrameLayout(ctx).apply { setPadding(0, 0, 0, 8) }
        val empty = FrameLayout(ctx).apply { setPadding(0, 0, 0, 24) }
        val footer = LinearLayout(ctx).apply {
            setPadding(0, 0, 0, 4)
            visibility = android.view.View.GONE
        }
        root.addView(list)
        root.addView(empty)
        root.addView(footer)

        val sync = BottomSheetEdgeToEdge.applyScrollableOrFooterBottomInsets(
            rootView = root,
            scrollView = list,
            footerView = footer,
            emptyView = empty,
            extraBottomDp = 12f
        )
        assertFalse(list.clipToPadding)

        // Dispatch nav bar insets while footer is GONE: list & empty receive inset, root stays 0
        ViewCompat.dispatchApplyWindowInsets(root, buildInsets(navBottom = 48))
        assertEquals(0, root.paddingBottom)
        assertEquals(8 + 48 + extraPx, list.paddingBottom)
        assertEquals(24 + 48 + extraPx, empty.paddingBottom)
        assertEquals(4, footer.paddingBottom)

        // Show footer and re-sync: footer absorbs inset, list & empty return to base padding
        footer.visibility = android.view.View.VISIBLE
        sync()
        assertEquals(0, root.paddingBottom)
        assertEquals(8, list.paddingBottom)
        assertEquals(24, empty.paddingBottom)
        assertEquals(4 + 48 + extraPx, footer.paddingBottom)

        // Re-dispatching insets while footer is visible must stay idempotent
        ViewCompat.dispatchApplyWindowInsets(root, buildInsets(navBottom = 48))
        assertEquals(4 + 48 + extraPx, footer.paddingBottom)

        // Hide footer again: inset returns cleanly to list & empty
        footer.visibility = android.view.View.GONE
        sync()
        assertEquals(8 + 48 + extraPx, list.paddingBottom)
        assertEquals(24 + 48 + extraPx, empty.paddingBottom)
        assertEquals(4, footer.paddingBottom)
    }
}
