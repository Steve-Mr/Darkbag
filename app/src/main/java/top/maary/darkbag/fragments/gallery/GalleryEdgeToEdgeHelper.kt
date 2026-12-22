package top.maary.darkbag.fragments.gallery

import android.view.View
import android.view.ViewGroup
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import top.maary.darkbag.R

/**
 * 画廊模块通用的 Edge-to-Edge WindowInsets 辅助工具 (GalleryEdgeToEdgeHelper).
 * 统一 DarkroomGallery 与 PlaygroundGallery 的悬浮 Bento 顶栏、底栏与列表滚动安全留白。
 */
object GalleryEdgeToEdgeHelper {

    fun applyFloatingGalleryInsets(
        rootView: View,
        recyclerView: View,
        topHeaderView: View,
        bottomDockView: View,
        bottomAppBarView: View? = null,
        topClearanceDp: Int = 76,
        bottomClearanceDp: Int = 88,
        applyTopPaddingOnHeaderInsteadOfMargin: Boolean = false,
        applyHorizontalInsets: Boolean = true,
        elevateTopHeader: Boolean = false
    ) {
        val density = rootView.resources.displayMetrics.density
        val topClearancePx = (topClearanceDp * density).toInt()
        val bottomClearancePx = (bottomClearanceDp * density).toInt()
        val margin8 = (8 * density).toInt()
        val margin12 = (12 * density).toInt()

        var statusInset = 0
        var navigationInset = 0
        fun updateContentClearance() {
            val headerEnd = if (applyTopPaddingOnHeaderInsteadOfMargin) topHeaderView.height
                else statusInset + margin8 + topHeaderView.height
            val top = maxOf(statusInset + topClearancePx, headerEnd + margin8)
            val bottom = navigationInset + maxOf(bottomClearancePx, margin12 + bottomDockView.height + margin8)
            if (recyclerView.paddingTop != top || recyclerView.paddingBottom != bottom) {
                recyclerView.updatePadding(top = top, bottom = bottom)
            }
        }
        (topHeaderView.getTag(R.id.tag_gallery_inset_layout_listener) as? View.OnLayoutChangeListener)?.let {
            topHeaderView.removeOnLayoutChangeListener(it)
        }
        (bottomDockView.getTag(R.id.tag_gallery_inset_layout_listener) as? View.OnLayoutChangeListener)?.let {
            bottomDockView.removeOnLayoutChangeListener(it)
        }
        val onIslandLayout = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            updateContentClearance()
        }
        topHeaderView.setTag(R.id.tag_gallery_inset_layout_listener, onIslandLayout)
        bottomDockView.setTag(R.id.tag_gallery_inset_layout_listener, onIslandLayout)
        topHeaderView.addOnLayoutChangeListener(onIslandLayout)
        bottomDockView.addOnLayoutChangeListener(onIslandLayout)

        if (elevateTopHeader) {
            topHeaderView.translationZ = 16f * density
        }
        if (applyTopPaddingOnHeaderInsteadOfMargin) {
            recyclerView.updatePadding(
                top = topClearancePx,
                bottom = bottomClearancePx
            )
        }

        ViewCompat.setOnApplyWindowInsetsListener(rootView) { _, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())

            statusInset = systemBars.top
            navigationInset = systemBars.bottom
            if (applyTopPaddingOnHeaderInsteadOfMargin) {
                topHeaderView.updatePadding(top = systemBars.top)
            } else {
                topHeaderView.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                    topMargin = systemBars.top + margin8
                    if (applyHorizontalInsets) {
                        marginStart = systemBars.left + margin12
                        marginEnd = systemBars.right + margin12
                    }
                }
            }

            if (applyHorizontalInsets) {
                recyclerView.updatePadding(left = systemBars.left + margin8, right = systemBars.right + margin8)
            }
            updateContentClearance()

            bottomDockView.translationY = 0f
            bottomDockView.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                bottomMargin = systemBars.bottom + margin12
                if (applyHorizontalInsets) {
                    marginStart = systemBars.left + margin12
                    marginEnd = systemBars.right + margin12
                }
            }

            bottomAppBarView?.updatePadding(bottom = systemBars.bottom)
            insets
        }
    }
}
