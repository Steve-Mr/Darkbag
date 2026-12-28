package top.maary.darkbag.ui

import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import kotlin.math.roundToInt

/**
 * Shared edge-to-edge configuration helper for all modal bottom sheets.
 *
 * Keeps the sheet surface extending cleanly behind the transparent navigation bar
 * (`paddingBottomSystemWindowInsets=false` in `Widget.Darkbag.BottomSheet.Modal`)
 * while applying bottom `navigationBars` / `ime` insets idempotently to the inner
 * scroll container (`clipToPadding=false`) or static content root.
 */
object BottomSheetEdgeToEdge {

    fun configureWindow(dialog: BottomSheetDialog) {
        val window = dialog.window ?: return
        window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }
        val isNightMode =
            (dialog.context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
        WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightNavigationBars =
            !isNightMode
    }

    fun applyScrollableBottomInsets(scrollView: ViewGroup, extraBottomDp: Float = 0f) {
        scrollView.clipToPadding = false
        applyBottomInsetsIdempotent(scrollView, extraBottomDp)
    }

    fun applyContentBottomInsets(contentView: View, extraBottomDp: Float = 0f) {
        applyBottomInsetsIdempotent(contentView, extraBottomDp)
    }

    private fun applyBottomInsetsIdempotent(target: View, extraBottomDp: Float) {
        val initialBottom = target.paddingBottom
        val extraPx = (extraBottomDp * target.resources.displayMetrics.density).roundToInt()
        ViewCompat.setOnApplyWindowInsetsListener(target) { v, insets ->
            val navBottom = insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom
            val imeBottom = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom
            v.setPadding(
                v.paddingLeft,
                v.paddingTop,
                v.paddingRight,
                initialBottom + maxOf(navBottom, imeBottom) + extraPx
            )
            insets
        }
        requestApplyInsetsWhenAttached(target)
    }

    fun configureBehavior(dialog: BottomSheetDialog, expandByDefault: Boolean) {
        val apply = {
            configureWindow(dialog)
            if (expandByDefault) {
                val sheet =
                    dialog.findViewById<FrameLayout>(com.google.android.material.R.id.design_bottom_sheet)
                if (sheet != null) {
                    val behavior = BottomSheetBehavior.from(sheet)
                    behavior.skipCollapsed = true
                    behavior.state = BottomSheetBehavior.STATE_EXPANDED
                }
            }
        }
        if (dialog.isShowing) {
            apply()
        } else {
            dialog.setOnShowListener { apply() }
        }
    }

    private fun requestApplyInsetsWhenAttached(view: View) {
        if (view.isAttachedToWindow) {
            ViewCompat.requestApplyInsets(view)
        } else {
            view.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) {
                    v.removeOnAttachStateChangeListener(this)
                    ViewCompat.requestApplyInsets(v)
                }

                override fun onViewDetachedFromWindow(v: View) = Unit
            })
        }
    }
}

fun BottomSheetDialogFragment.applyDarkbagEdgeToEdge(
    scrollContainer: ViewGroup? = null,
    contentContainer: View? = null,
    expandByDefault: Boolean = false,
    extraBottomDp: Float = 0f
) {
    val bsDialog = dialog as? BottomSheetDialog
    if (bsDialog != null) {
        BottomSheetEdgeToEdge.configureWindow(bsDialog)
        BottomSheetEdgeToEdge.configureBehavior(bsDialog, expandByDefault)
    }
    when {
        scrollContainer != null -> BottomSheetEdgeToEdge.applyScrollableBottomInsets(scrollContainer, extraBottomDp)
        contentContainer != null -> BottomSheetEdgeToEdge.applyContentBottomInsets(contentContainer, extraBottomDp)
    }
}
