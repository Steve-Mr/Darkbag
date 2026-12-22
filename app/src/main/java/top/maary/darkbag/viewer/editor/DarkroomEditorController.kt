package top.maary.darkbag.viewer.editor

import android.content.Context
import android.content.res.ColorStateList
import android.view.GestureDetector
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import androidx.constraintlayout.widget.ConstraintLayout
import com.google.android.material.R as MaterialR
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors
import com.google.android.material.slider.Slider
import com.google.android.material.tabs.TabLayout
import top.maary.darkbag.R
import top.maary.darkbag.databinding.FragmentImageViewerBinding
import top.maary.darkbag.ui.bento.M3ExpressiveMotion
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 图像编辑器视图控制器 (DarkroomEditorController).
 * 负责封装暗房调节面板 (editAdjustmentPanel) 的所有 View 交互、滑块绑定、Tab 切换与 M3 动画。
 * 遵循 Architectural Invariant 4 与 Invariant 5 (Bento Matrix & M3 Expressive 规范).
 */
class DarkroomEditorController(
    private val binding: FragmentImageViewerBinding,
    private val viewModel: DarkroomEditorViewModel,
    private val onViewportPaddingRequested: () -> Unit,
    private val onEditStateChanged: (isEditing: Boolean, isAdjusted: Boolean) -> Unit,
    private val onHalfFrameOverlayChanged: (active: Boolean, isTopBottom: Boolean, selectedIndex: Int) -> Unit = { _, _, _ -> }
) {

    private var isAnimating = false

    fun setup() {
        // Tab 点击绑定
        binding.btnTabLight.setOnClickListener { viewModel.processIntent(DarkroomEditorUserIntent.SelectTab(0)) }
        binding.btnTabRange.setOnClickListener { viewModel.processIntent(DarkroomEditorUserIntent.SelectTab(1)) }
        binding.btnTabTone.setOnClickListener { viewModel.processIntent(DarkroomEditorUserIntent.SelectTab(2)) }
        binding.btnTabWb.setOnClickListener { viewModel.processIntent(DarkroomEditorUserIntent.SelectTab(3)) }
        binding.btnTabColor.setOnClickListener { viewModel.processIntent(DarkroomEditorUserIntent.SelectTab(4)) }
        binding.btnTabFilm.setOnClickListener { viewModel.processIntent(DarkroomEditorUserIntent.SelectTab(5)) }

        // 白平衡模式 Chip 绑定 (0: Neutral, 1: Ambience)
        binding.btnWbChipAmbience.setOnClickListener {
            viewModel.processIntent(DarkroomEditorUserIntent.SetWbMode(1))
        }
        binding.btnWbChipNeutral.setOnClickListener {
            viewModel.processIntent(DarkroomEditorUserIntent.SetWbMode(0))
        }

        binding.editTabs.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab?) {
                tab?.position?.let { viewModel.processIntent(DarkroomEditorUserIntent.SelectTab(it)) }
            }
            override fun onTabUnselected(tab: TabLayout.Tab?) {}
            override fun onTabReselected(tab: TabLayout.Tab?) {}
        })

        // 半格单帧切换
        binding.groupFrameSelectionIntegrated.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (isChecked) {
                val index = if (checkedId == R.id.btn_select_frame1_integrated) 0 else 1
                viewModel.processIntent(DarkroomEditorUserIntent.SelectHalfFrameIndex(index))
            }
        }

        binding.hfSelection1.setOnClickListener {
            viewModel.processIntent(DarkroomEditorUserIntent.SelectHalfFrameIndex(0))
        }

        binding.hfSelection2.setOnClickListener {
            viewModel.processIntent(DarkroomEditorUserIntent.SelectHalfFrameIndex(1))
        }

        // 滑块变动监听
        binding.slider1.addOnChangeListener { _: Slider, value: Float, fromUser: Boolean ->
            if (fromUser) {
                viewModel.processIntent(DarkroomEditorUserIntent.UpdateSlider1(value))
            }
        }

        binding.slider2.addOnChangeListener { _: Slider, value: Float, fromUser: Boolean ->
            if (fromUser) {
                viewModel.processIntent(DarkroomEditorUserIntent.UpdateSlider2(value))
            }
        }

        // 双击数值快速复位 (0f for Light/Range/Tone/WB/Color, 1.0f for Film Grain/Halation)
        bindDoubleTapReset(binding.tvValue1, 1)
        bindDoubleTapReset(binding.tvValue2, 2)

        // 完成与取消
        binding.btnEditDone.setOnClickListener {
            viewModel.processIntent(DarkroomEditorUserIntent.ExitEditMode(apply = true))
        }

        binding.btnEditCancel.setOnClickListener {
            viewModel.processIntent(DarkroomEditorUserIntent.ExitEditMode(apply = false))
        }
    }

    fun render(state: DarkroomEditorUiState) {
        val context = binding.root.context

        // 1. 面板进出场动画与可见性
        if (state.isEditing) {
            if (binding.editAdjustmentPanel.visibility != View.VISIBLE) {
                binding.editAdjustmentPanel.visibility = View.VISIBLE
                binding.editAdjustmentPanel.alpha = 0f
                binding.editAdjustmentPanel.translationX = 0f
                binding.editAdjustmentPanel.translationY = 100f
                binding.editAdjustmentPanel.animate()
                    .alpha(1f)
                    .translationX(0f)
                    .translationY(0f)
                    .setDuration(300)
                    .withEndAction {
                        onViewportPaddingRequested()
                    }
                    .start()
            }
        } else {
            if (binding.editAdjustmentPanel.visibility == View.VISIBLE && !isAnimating) {
                isAnimating = true
                binding.editAdjustmentPanel.animate()
                    .alpha(0f)
                    .translationY(100f)
                    .setDuration(200)
                    .withEndAction {
                        binding.editAdjustmentPanel.visibility = View.GONE
                        isAnimating = false
                        onViewportPaddingRequested()
                    }
                    .start()
            }
        }

        onEditStateChanged(state.isEditing, state.isAdjusted)

        // 2. Tab 激活样式与选中状态
        val isFilmMode = state.activeConfig?.colorEngineMode == top.maary.darkbag.processor.ColorProcessor.COLOR_ENGINE_C41_FILM
        val nextFilmVis = if (isFilmMode) View.VISIBLE else View.GONE
        val nextWbChipsVis = if (state.selectedTab == 3) View.VISIBLE else View.GONE
        val nextFilmControlsVis = if (state.selectedTab == 5 && isFilmMode) View.VISIBLE else View.GONE
        val nextSlider2Vis = if (state.isSlider2Visible) View.VISIBLE else View.GONE
        if (binding.btnTabFilm.visibility != nextFilmVis ||
            binding.layoutWbModeChips.visibility != nextWbChipsVis ||
            binding.layoutFilmControls.visibility != nextFilmControlsVis ||
            binding.layoutSlider2.visibility != nextSlider2Vis
        ) {
            M3ExpressiveMotion.animateVisibilityTransition(binding.sliderContainer)
        }
        binding.btnTabFilm.visibility = nextFilmVis
        updateAdjustmentTabButtons(context, state.selectedTab)
        if (binding.editTabs.selectedTabPosition != state.selectedTab) {
            binding.editTabs.getTabAt(state.selectedTab)?.select()
        }

        // 2.1 白平衡模式 Chip 显示与选中反馈 (仅在 WB Tab 下可见)
        if (state.selectedTab == 3) {
            binding.layoutWbModeChips.visibility = View.VISIBLE
            updateWbModeChips(context, state.wbMode)
        } else {
            binding.layoutWbModeChips.visibility = View.GONE
        }

        // 2.2 胶片控制条显示 (仅在 Film Tab 下可见)
        binding.layoutFilmControls.visibility = nextFilmControlsVis

        // 3. 半格单帧选择器
        if (state.isHalfFrame && state.isEditing) {
            binding.groupFrameSelectionIntegrated.visibility = View.VISIBLE
            val expectedCheckId = if (state.selectedHalfFrameIndex == 0) {
                R.id.btn_select_frame1_integrated
            } else {
                R.id.btn_select_frame2_integrated
            }
            if (binding.groupFrameSelectionIntegrated.checkedButtonId != expectedCheckId) {
                binding.groupFrameSelectionIntegrated.check(expectedCheckId)
            }
        } else {
            binding.groupFrameSelectionIntegrated.visibility = View.GONE
        }

        // 4. 半格高亮框覆盖层
        updateSelectionFeedback(state)

        // 5. 滑块 1 状态
        binding.tvLabel1.text = localizeSliderLabel(state.slider1Label)
        val safeSlider1Value = state.slider1Value.coerceIn(state.slider1Min, state.slider1Max)
        if (binding.slider1.valueFrom > state.slider1Min) binding.slider1.valueFrom = state.slider1Min
        if (binding.slider1.valueTo < state.slider1Max) binding.slider1.valueTo = state.slider1Max
        if (abs(binding.slider1.value - safeSlider1Value) > 0.005f) {
            binding.slider1.value = safeSlider1Value
        }
        binding.slider1.valueFrom = state.slider1Min
        binding.slider1.valueTo = state.slider1Max
        binding.tvValue1.text = state.slider1DisplayValue

        // 6. 滑块 2 状态
        if (state.isSlider2Visible) {
            binding.layoutSlider2.visibility = View.VISIBLE
            binding.tvLabel2.text = localizeSliderLabel(state.slider2Label)
            val safeSlider2Value = state.slider2Value.coerceIn(state.slider2Min, state.slider2Max)
            if (binding.slider2.valueFrom > state.slider2Min) binding.slider2.valueFrom = state.slider2Min
            if (binding.slider2.valueTo < state.slider2Max) binding.slider2.valueTo = state.slider2Max
            if (abs(binding.slider2.value - safeSlider2Value) > 0.005f) {
                binding.slider2.value = safeSlider2Value
            }
            binding.slider2.valueFrom = state.slider2Min
            binding.slider2.valueTo = state.slider2Max
            binding.tvValue2.text = state.slider2DisplayValue
        } else {
            binding.layoutSlider2.visibility = View.GONE
        }

        // 7. 防抖渲染加载指示器
        if (state.isEditing) {
            binding.initialLoadingIndicator.visibility = if (state.isGeneratingPreview) View.VISIBLE else View.GONE
        }
    }

    private fun updateAdjustmentTabButtons(context: Context, selectedTab: Int) {
        listOf(
            binding.btnTabLight,
            binding.btnTabRange,
            binding.btnTabTone,
            binding.btnTabWb,
            binding.btnTabColor,
            binding.btnTabFilm
        ).forEachIndexed { idx, btn ->
            styleConnectedTab(btn, idx == selectedTab)
        }
    }

    private fun styleConnectedTab(button: MaterialButton, selected: Boolean) {
        val bgAttr = if (selected) MaterialR.attr.colorPrimaryContainer else MaterialR.attr.colorSurface
        val fgAttr = if (selected) MaterialR.attr.colorOnPrimaryContainer else MaterialR.attr.colorOnSurface
        button.isSelected = selected
        button.backgroundTintList = ColorStateList.valueOf(MaterialColors.getColor(button, bgAttr))
        button.setTextColor(MaterialColors.getColor(button, fgAttr))
        button.strokeWidth = 0
    }

    private fun bindDoubleTapReset(target: View, sliderIndex: Int) {
        val detector = GestureDetector(target.context, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean = true
            override fun onDoubleTap(e: MotionEvent): Boolean {
                target.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                resetSliderToDefault(sliderIndex)
                return true
            }
        })
        target.setOnTouchListener { _, event -> detector.onTouchEvent(event) }
    }

    fun resetSliderToDefault(sliderIndex: Int) {
        val state = viewModel.uiState.value
        val defaultVal = if (state.selectedTab == 5) 1.0f else 0.0f
        if (sliderIndex == 1) {
            val clamped = defaultVal.coerceIn(state.slider1Min, state.slider1Max)
            viewModel.processIntent(DarkroomEditorUserIntent.UpdateSlider1(clamped))
        } else {
            val clamped = defaultVal.coerceIn(state.slider2Min, state.slider2Max)
            viewModel.processIntent(DarkroomEditorUserIntent.UpdateSlider2(clamped))
        }
    }

    private fun updateWbModeChips(context: Context, wbMode: Int) {
        styleChoice(context, binding.btnWbChipAmbience, wbMode == 1)
        styleChoice(context, binding.btnWbChipNeutral, wbMode == 0)
    }

    private fun styleChoice(context: Context, button: MaterialButton, selected: Boolean) {
        val density = context.resources.displayMetrics.density
        val bgAttr = if (selected) MaterialR.attr.colorPrimaryContainer else MaterialR.attr.colorSurface
        val fgAttr = if (selected) MaterialR.attr.colorOnPrimaryContainer else MaterialR.attr.colorOnSurface
        button.isSelected = selected
        button.backgroundTintList = ColorStateList.valueOf(MaterialColors.getColor(button, bgAttr))
        button.setTextColor(MaterialColors.getColor(button, fgAttr))
        button.strokeColor = ColorStateList.valueOf(MaterialColors.getColor(button, androidx.appcompat.R.attr.colorPrimary))
        button.strokeWidth = if (selected) (1.5f * density).roundToInt() else 0
        M3ExpressiveMotion.applyBentoButtonShape(button, isActive = selected)
    }

    private fun updateSelectionFeedback(state: DarkroomEditorUiState) {
        val activeLayout = state.activeConfig?.hfLayout
        val isTB = activeLayout == "TB" || activeLayout?.contains("top", ignoreCase = true) == true
        // Keep legacy full-screen dimmer views hidden; HalfFrameDimOverlayView renders strictly over the image.
        binding.hfSelection1.visibility = View.GONE
        binding.hfSelection2.visibility = View.GONE
        onHalfFrameOverlayChanged(state.isEditing && state.isHalfFrame, isTB, state.selectedHalfFrameIndex)
    }

    private fun localizeSliderLabel(key: String): String {
        val resId = when (key) {
            "Exposure" -> R.string.edit_slider_exposure
            "Brightness" -> R.string.edit_slider_brightness
            "Contrast" -> R.string.edit_slider_contrast
            "Highlights" -> R.string.edit_slider_highlights
            "Shadows" -> R.string.edit_slider_shadows
            "Whites" -> R.string.edit_slider_whites
            "Blacks" -> R.string.edit_slider_blacks
            "Temp" -> R.string.edit_slider_temperature
            "Tint" -> R.string.edit_slider_tint
            "Saturation" -> R.string.edit_slider_saturation
            "Vibrance" -> R.string.edit_slider_vibrance
            "Clarity" -> R.string.edit_slider_clarity
            "Dehaze" -> R.string.edit_slider_dehaze
            "Gamma" -> R.string.edit_slider_gamma
            "Grain" -> R.string.film_slider_grain
            "Halation" -> R.string.film_slider_halation
            else -> return key
        }
        return binding.root.context.getString(resId)
    }
}
