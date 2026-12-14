package top.maary.darkbag.viewer.editor

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.slider.Slider
import com.google.android.material.textfield.TextInputEditText
import top.maary.darkbag.R
import top.maary.darkbag.pipeline.model.DigitalEmulsionCatalog
import top.maary.darkbag.pipeline.model.DigitalFilmRecipe
import top.maary.darkbag.pipeline.model.DigitalPrintCatalog
import top.maary.darkbag.repository.DigitalFilmRecipeRepository
import top.maary.darkbag.ui.DarkbagFeedback
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Independent 3-group orthogonal Digital Film darkroom workbench hosted inside
 * `fragment_image_viewer.xml`'s `film_workbench_panel`.
 *
 * Strictly operates with `persistToPrefs = false`: all adjustments mutate only the active
 * photo's [DigitalFilmRecipe] inside [DarkroomEditorViewModel], never global camera prefs.
 */
class DarkroomFilmWorkbenchController(
    private val container: ViewGroup,
    private val viewModel: DarkroomEditorViewModel,
    private val onVisibilityChanged: (isOpen: Boolean) -> Unit
) {

    private var isBuilt = false
    private var isUpdatingUi = false
    private var currentRecipe: DigitalFilmRecipe = DigitalFilmRecipe.DEFAULT

    private val groupTabs = mutableListOf<MaterialButton>()
    private val groupContainers = mutableListOf<View>()
    private val emulsionButtons = mutableListOf<Pair<String, MaterialButton>>()
    private val printButtons = mutableListOf<Pair<String, MaterialButton>>()

    private lateinit var autoMeterSwitch: MaterialSwitch
    private lateinit var negativeToggleBtn: MaterialButton

    // Group 0: Emulsion & Dev
    private lateinit var exposureRatingBinding: SliderBinding
    private lateinit var devPushBinding: SliderBinding
    private lateinit var grainScaleBinding: SliderBinding

    // Group 1: Print & Color Head
    private lateinit var printDensityBinding: SliderBinding
    private lateinit var colorHeadRBinding: SliderBinding
    private lateinit var colorHeadGBinding: SliderBinding
    private lateinit var colorHeadBBinding: SliderBinding
    private lateinit var printContrastBinding: SliderBinding

    // Group 2: Lens Optics
    private lateinit var caBinding: SliderBinding
    private lateinit var vignetteBinding: SliderBinding
    private lateinit var softnessBinding: SliderBinding
    private lateinit var glowBinding: SliderBinding
    private lateinit var halationBinding: SliderBinding

    private data class SliderBinding(
        val valueView: TextView,
        val slider: Slider,
        val format: (Float) -> String
    ) {
        fun bind(value: Float) {
            val safe = value.coerceIn(slider.valueFrom, slider.valueTo)
            if (abs(slider.value - safe) > 0.002f) {
                slider.value = safe
            }
            valueView.text = format(safe)
        }
    }

    fun render(state: DarkroomEditorUiState) {
        val wasOpen = container.visibility == View.VISIBLE
        val shouldOpen = state.isFilmWorkbenchOpen && state.canUseDigitalFilmViewModes
        if (shouldOpen) {
            if (!isBuilt) {
                buildUi(container.context)
                isBuilt = true
            }
            if (!wasOpen) {
                container.visibility = View.VISIBLE
                onVisibilityChanged(true)
            }
            syncFromState(state)
        } else if (wasOpen) {
            container.visibility = View.GONE
            onVisibilityChanged(false)
        }
    }

    private fun syncFromState(state: DarkroomEditorUiState) {
        isUpdatingUi = true
        try {
            val ctx = container.context
            currentRecipe = (state.activeConfig?.digitalFilmRecipe ?: DigitalFilmRecipe.DEFAULT).clamped()
            updateGroupTabs(ctx, state.selectedFilmWorkbenchGroup)
            groupContainers.forEachIndexed { idx, view ->
                view.visibility = if (idx == state.selectedFilmWorkbenchGroup) View.VISIBLE else View.GONE
            }
            updateTileSelection(ctx, emulsionButtons, currentRecipe.emulsionId)
            updateTileSelection(ctx, printButtons, currentRecipe.printStyleId)

            if (autoMeterSwitch.isChecked != currentRecipe.printAdjustments.autoMetering) {
                autoMeterSwitch.isChecked = currentRecipe.printAdjustments.autoMetering
            }
            val isNeg = state.digitalFilmViewMode == top.maary.darkbag.pipeline.model.DigitalFilmViewMode.NEGATIVE
            val density = ctx.resources.displayMetrics.density
            val colorTertiary = MaterialColors.getColor(ctx, com.google.android.material.R.attr.colorTertiary, Color.WHITE)
            val colorTertiaryContainer = MaterialColors.getColor(ctx, com.google.android.material.R.attr.colorTertiaryContainer, Color.DKGRAY)
            val colorOnTertiaryContainer = MaterialColors.getColor(ctx, com.google.android.material.R.attr.colorOnTertiaryContainer, Color.WHITE)
            val colorSurfaceContainerHigh = MaterialColors.getColor(ctx, com.google.android.material.R.attr.colorSurfaceContainerHigh, Color.GRAY)
            val colorOnSurface = MaterialColors.getColor(ctx, com.google.android.material.R.attr.colorOnSurface, Color.WHITE)
            negativeToggleBtn.backgroundTintList = ColorStateList.valueOf(if (isNeg) colorTertiaryContainer else colorSurfaceContainerHigh)
            negativeToggleBtn.setTextColor(if (isNeg) colorOnTertiaryContainer else colorOnSurface)
            negativeToggleBtn.strokeColor = ColorStateList.valueOf(if (isNeg) colorTertiary else Color.TRANSPARENT)
            negativeToggleBtn.strokeWidth = if (isNeg) (1.5f * density).roundToInt() else 0

            exposureRatingBinding.bind(currentRecipe.emulsionOverrides.exposureRatingEv)
            devPushBinding.bind(currentRecipe.emulsionOverrides.developmentPush)
            grainScaleBinding.bind(currentRecipe.emulsionOverrides.grainScale)

            printDensityBinding.bind(currentRecipe.printAdjustments.densityOffset)
            colorHeadRBinding.bind(currentRecipe.printAdjustments.printerLightR)
            colorHeadGBinding.bind(currentRecipe.printAdjustments.printerLightG)
            colorHeadBBinding.bind(currentRecipe.printAdjustments.printerLightB)
            printContrastBinding.bind(currentRecipe.printAdjustments.contrastOffset)

            caBinding.bind(currentRecipe.optics.caStrength)
            vignetteBinding.bind(currentRecipe.optics.vignette)
            softnessBinding.bind(currentRecipe.optics.edgeSoftness)
            glowBinding.bind(currentRecipe.optics.glow)
            halationBinding.bind(currentRecipe.optics.halation)
        } finally {
            isUpdatingUi = false
        }
    }

    private fun dispatchRecipeUpdate(mutator: (DigitalFilmRecipe) -> DigitalFilmRecipe) {
        if (isUpdatingUi) return
        val next = mutator(currentRecipe).clamped()
        currentRecipe = next
        viewModel.processIntent(DarkroomEditorUserIntent.UpdateDigitalFilmRecipe(next))
    }

    private fun buildUi(context: Context) {
        val density = context.resources.displayMetrics.density
        val colorOnSurface = MaterialColors.getColor(context, com.google.android.material.R.attr.colorOnSurface, Color.WHITE)
        val colorOnSurfaceVariant = MaterialColors.getColor(context, com.google.android.material.R.attr.colorOnSurfaceVariant, Color.LTGRAY)
        val colorSurfaceContainerHigh = MaterialColors.getColor(context, com.google.android.material.R.attr.colorSurfaceContainerHigh, Color.GRAY)

        container.removeAllViews()
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        // 1. Header Row: Title + Save Recipe + Reset + Done
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = (8 * density).roundToInt()
            }
        }
        val titleView = TextView(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            text = context.getString(R.string.film_workbench_title)
            textSize = 14f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(colorOnSurface)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        header.addView(titleView)

        fun createCompactHeaderBtn(labelRes: Int, onClick: () -> Unit): MaterialButton =
            MaterialButton(context, null, com.google.android.material.R.attr.materialButtonTonalStyle).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    (32 * density).roundToInt()
                ).apply {
                    marginStart = (4 * density).roundToInt()
                }
                text = context.getString(labelRes)
                textSize = 11.5f
                isAllCaps = false
                insetTop = 0
                insetBottom = 0
                minWidth = 0
                setPadding((10 * density).roundToInt(), 0, (10 * density).roundToInt(), 0)
                cornerRadius = (12 * density).roundToInt()
                backgroundTintList = ColorStateList.valueOf(colorSurfaceContainerHigh)
                setTextColor(colorOnSurface)
                setOnClickListener { onClick() }
            }

        negativeToggleBtn = createCompactHeaderBtn(R.string.film_view_negative) {
            val isNeg = viewModel.uiState.value.digitalFilmViewMode ==
                top.maary.darkbag.pipeline.model.DigitalFilmViewMode.NEGATIVE
            val next = if (isNeg) {
                top.maary.darkbag.pipeline.model.DigitalFilmViewMode.POSITIVE
            } else {
                top.maary.darkbag.pipeline.model.DigitalFilmViewMode.NEGATIVE
            }
            viewModel.processIntent(DarkroomEditorUserIntent.SetDigitalFilmViewMode(next))
        }
        header.addView(negativeToggleBtn)
        header.addView(createCompactHeaderBtn(R.string.film_save_recipe) { showSaveRecipeDialog(context) })
        header.addView(createCompactHeaderBtn(R.string.color_recipe_reset) {
            viewModel.processIntent(DarkroomEditorUserIntent.ResetDigitalFilmRecipe)
        })
        header.addView(createCompactHeaderBtn(R.string.viewer_edit_apply) {
            viewModel.processIntent(DarkroomEditorUserIntent.SetFilmWorkbenchOpen(false))
        })
        root.addView(header)

        // 2. Three-Group Orthogonal Segmented Tabs
        val tabRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (38 * density).roundToInt()
            ).apply {
                bottomMargin = (8 * density).roundToInt()
            }
        }
        listOf(
            R.string.film_workbench_tab_emulsion,
            R.string.film_workbench_tab_print,
            R.string.film_workbench_tab_optics
        ).forEachIndexed { idx, resId ->
            val btn = MaterialButton(context, null, com.google.android.material.R.attr.materialButtonTonalStyle).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
                    if (idx < 2) marginEnd = (6 * density).roundToInt()
                }
                text = context.getString(resId)
                isAllCaps = false
                textSize = 12f
                setTypeface(typeface, Typeface.BOLD)
                insetTop = 0
                insetBottom = 0
                elevation = 0f
                stateListAnimator = null
                setOnClickListener {
                    viewModel.processIntent(DarkroomEditorUserIntent.SelectFilmWorkbenchGroup(idx))
                }
            }
            groupTabs.add(btn)
            tabRow.addView(btn)
        }
        root.addView(tabRow)

        // 3. Scrollable Content Area (max height bounded cleanly for viewports)
        val scroll = ScrollView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            isVerticalScrollBarEnabled = false
        }
        val contentHolder = FrameLayout(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        // Group 0: Emulsion & Dev
        val group0 = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        val emulsionScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (6 * density).roundToInt() }
        }
        val emulsionRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        val emulsions = DigitalEmulsionCatalog.builtInEmulsions()
        emulsions.forEachIndexed { idx, stock ->
            val btn = MaterialButton(context, null, com.google.android.material.R.attr.materialButtonStyle).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    (36 * density).roundToInt()
                ).apply {
                    if (idx < emulsions.lastIndex) marginEnd = (6 * density).roundToInt()
                }
                text = context.getString(stock.nameResId)
                isAllCaps = false
                textSize = 12f
                insetTop = 0
                insetBottom = 0
                elevation = 0f
                stateListAnimator = null
                setPadding((12 * density).roundToInt(), 0, (12 * density).roundToInt(), 0)
                setOnClickListener {
                    dispatchRecipeUpdate { cur ->
                        cur.copy(emulsionId = stock.id, printStyleId = stock.defaultPrintStyleId)
                    }
                }
            }
            emulsionButtons.add(stock.id to btn)
            emulsionRow.addView(btn)
        }
        emulsionScroll.addView(emulsionRow)
        group0.addView(emulsionScroll)

        exposureRatingBinding = addSliderRow(context, group0, R.string.film_exposure_rating, -1.0f, 2.0f, colorOnSurface, colorOnSurfaceVariant, {
            String.format(Locale.US, "%+.2f EV", it)
        }) { v ->
            dispatchRecipeUpdate { it.copy(emulsionOverrides = it.emulsionOverrides.copy(exposureRatingEv = v)) }
        }
        devPushBinding = addSliderRow(context, group0, R.string.film_dev_push, -1.0f, 2.0f, colorOnSurface, colorOnSurfaceVariant, {
            String.format(Locale.US, "%+.2f", it)
        }) { v ->
            dispatchRecipeUpdate { it.copy(emulsionOverrides = it.emulsionOverrides.copy(developmentPush = v)) }
        }
        grainScaleBinding = addSliderRow(context, group0, R.string.film_grain, 0.0f, 2.0f, colorOnSurface, colorOnSurfaceVariant, {
            String.format(Locale.US, "%.2fx", it)
        }) { v ->
            dispatchRecipeUpdate { it.copy(emulsionOverrides = it.emulsionOverrides.copy(grainScale = v)) }
        }
        groupContainers.add(group0)
        contentHolder.addView(group0)

        // Group 1: Print & Color Head
        val group1 = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        val printRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (38 * density).roundToInt()
            ).apply { bottomMargin = (6 * density).roundToInt() }
        }
        val prints = DigitalPrintCatalog.builtInPrintStyles()
        prints.forEachIndexed { idx, ps ->
            val btn = MaterialButton(context, null, com.google.android.material.R.attr.materialButtonStyle).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
                    if (idx < prints.lastIndex) marginEnd = (6 * density).roundToInt()
                }
                text = context.getString(ps.nameResId)
                isAllCaps = false
                textSize = 12f
                insetTop = 0
                insetBottom = 0
                elevation = 0f
                stateListAnimator = null
                setOnClickListener {
                    dispatchRecipeUpdate { it.copy(printStyleId = ps.id) }
                }
            }
            printButtons.add(ps.id to btn)
            printRow.addView(btn)
        }
        group1.addView(printRow)

        val autoMeterRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (4 * density).roundToInt() }
            setPadding((4 * density).roundToInt(), 0, (4 * density).roundToInt(), 0)
        }
        autoMeterRow.addView(TextView(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            text = context.getString(R.string.film_auto_metering)
            textSize = 12.5f
            setTextColor(colorOnSurface)
        })
        autoMeterSwitch = MaterialSwitch(context).apply {
            setOnCheckedChangeListener { _, checked ->
                dispatchRecipeUpdate {
                    it.copy(printAdjustments = it.printAdjustments.copy(autoMetering = checked))
                }
            }
        }
        autoMeterRow.addView(autoMeterSwitch)
        group1.addView(autoMeterRow)

        printDensityBinding = addSliderRow(context, group1, R.string.film_print_density, -0.35f, 0.35f, colorOnSurface, colorOnSurfaceVariant, {
            String.format(Locale.US, "%+.2f", it)
        }) { v ->
            dispatchRecipeUpdate { it.copy(printAdjustments = it.printAdjustments.copy(densityOffset = v)) }
        }
        colorHeadRBinding = addSliderRow(context, group1, R.string.film_color_head_r, -0.20f, 0.20f, colorOnSurface, colorOnSurfaceVariant, {
            String.format(Locale.US, "%+.2f", it)
        }) { v ->
            dispatchRecipeUpdate { it.copy(printAdjustments = it.printAdjustments.copy(printerLightR = v)) }
        }
        colorHeadGBinding = addSliderRow(context, group1, R.string.film_color_head_g, -0.20f, 0.20f, colorOnSurface, colorOnSurfaceVariant, {
            String.format(Locale.US, "%+.2f", it)
        }) { v ->
            dispatchRecipeUpdate { it.copy(printAdjustments = it.printAdjustments.copy(printerLightG = v)) }
        }
        colorHeadBBinding = addSliderRow(context, group1, R.string.film_color_head_b, -0.20f, 0.20f, colorOnSurface, colorOnSurfaceVariant, {
            String.format(Locale.US, "%+.2f", it)
        }) { v ->
            dispatchRecipeUpdate { it.copy(printAdjustments = it.printAdjustments.copy(printerLightB = v)) }
        }
        printContrastBinding = addSliderRow(context, group1, R.string.film_print_contrast, -0.30f, 0.30f, colorOnSurface, colorOnSurfaceVariant, {
            String.format(Locale.US, "%+.2f", it)
        }) { v ->
            dispatchRecipeUpdate { it.copy(printAdjustments = it.printAdjustments.copy(contrastOffset = v)) }
        }
        groupContainers.add(group1)
        contentHolder.addView(group1)

        // Group 2: Lens Optics
        val group2 = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        caBinding = addSliderRow(context, group2, R.string.film_optics_ca, 0.0f, 1.0f, colorOnSurface, colorOnSurfaceVariant, {
            String.format(Locale.US, "%.2f", it)
        }) { v ->
            dispatchRecipeUpdate { it.copy(optics = it.optics.copy(caStrength = v)) }
        }
        vignetteBinding = addSliderRow(context, group2, R.string.film_optics_vignette, 0.0f, 1.0f, colorOnSurface, colorOnSurfaceVariant, {
            String.format(Locale.US, "%.2f", it)
        }) { v ->
            dispatchRecipeUpdate { it.copy(optics = it.optics.copy(vignette = v)) }
        }
        softnessBinding = addSliderRow(context, group2, R.string.film_optics_softness, 0.0f, 1.0f, colorOnSurface, colorOnSurfaceVariant, {
            String.format(Locale.US, "%.2f", it)
        }) { v ->
            dispatchRecipeUpdate { it.copy(optics = it.optics.copy(edgeSoftness = v)) }
        }
        glowBinding = addSliderRow(context, group2, R.string.film_optics_glow, 0.0f, 1.0f, colorOnSurface, colorOnSurfaceVariant, {
            String.format(Locale.US, "%.2f", it)
        }) { v ->
            dispatchRecipeUpdate { it.copy(optics = it.optics.copy(glow = v)) }
        }
        halationBinding = addSliderRow(context, group2, R.string.film_optics_halation, 0.0f, 1.0f, colorOnSurface, colorOnSurfaceVariant, {
            String.format(Locale.US, "%.2f", it)
        }) { v ->
            dispatchRecipeUpdate { it.copy(optics = it.optics.copy(halation = v)) }
        }
        groupContainers.add(group2)
        contentHolder.addView(group2)

        scroll.addView(contentHolder)
        val maxScrollH = (context.resources.displayMetrics.heightPixels * 0.30f).roundToInt()
        root.addView(scroll, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            // Bounded height prevents workbench from covering viewport on small screens
            height = LinearLayout.LayoutParams.WRAP_CONTENT
        })
        scroll.viewTreeObserver.addOnGlobalLayoutListener(object : ViewTreeObserver.OnGlobalLayoutListener {
            override fun onGlobalLayout() {
                if (scroll.viewTreeObserver.isAlive) {
                    scroll.viewTreeObserver.removeOnGlobalLayoutListener(this)
                }
                if (scroll.height > maxScrollH) {
                    scroll.layoutParams = scroll.layoutParams.apply { height = maxScrollH }
                }
            }
        })
        container.addView(root)
    }

    private fun addSliderRow(
        context: Context,
        parent: LinearLayout,
        labelRes: Int,
        min: Float,
        max: Float,
        labelColor: Int,
        valueColor: Int,
        format: (Float) -> String,
        onChanged: (Float) -> Unit
    ): SliderBinding {
        val density = context.resources.displayMetrics.density
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = (2 * density).roundToInt()
            }
        }
        val labelLine = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            setPadding((4 * density).roundToInt(), 0, (4 * density).roundToInt(), 0)
        }
        val labelView = TextView(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            text = context.getString(labelRes)
            textSize = 12f
            setTextColor(labelColor)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        val valueView = TextView(context).apply {
            textSize = 12f
            setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
            setTextColor(valueColor)
            text = format(0f.coerceIn(min, max))
        }
        labelLine.addView(labelView)
        labelLine.addView(valueView)
        row.addView(labelLine)

        val slider = Slider(context).apply {
            valueFrom = min
            valueTo = max
            value = 0f.coerceIn(min, max)
            addOnChangeListener { _, value, fromUser ->
                valueView.text = format(value)
                if (fromUser) onChanged(value)
            }
        }
        row.addView(slider)
        parent.addView(row)
        return SliderBinding(valueView, slider, format)
    }

    private fun updateGroupTabs(context: Context, selectedIndex: Int) {
        val density = context.resources.displayMetrics.density
        val colorPrimaryContainer = MaterialColors.getColor(context, com.google.android.material.R.attr.colorPrimaryContainer, Color.DKGRAY)
        val colorOnPrimaryContainer = MaterialColors.getColor(context, com.google.android.material.R.attr.colorOnPrimaryContainer, Color.WHITE)
        val colorSurface = MaterialColors.getColor(context, com.google.android.material.R.attr.colorSurface, Color.DKGRAY)
        val colorOnSurface = MaterialColors.getColor(context, com.google.android.material.R.attr.colorOnSurface, Color.WHITE)
        val colorPrimary = MaterialColors.getColor(context, androidx.appcompat.R.attr.colorPrimary, Color.WHITE)

        groupTabs.forEachIndexed { idx, btn ->
            val selected = idx == selectedIndex
            if (selected) {
                btn.backgroundTintList = ColorStateList.valueOf(colorPrimaryContainer)
                btn.setTextColor(colorOnPrimaryContainer)
                btn.strokeColor = ColorStateList.valueOf(colorPrimary)
                btn.strokeWidth = (1.5f * density).roundToInt()
                btn.cornerRadius = (10 * density).roundToInt()
            } else {
                btn.backgroundTintList = ColorStateList.valueOf(colorSurface)
                btn.setTextColor(colorOnSurface)
                btn.strokeWidth = 0
                btn.strokeColor = ColorStateList.valueOf(Color.TRANSPARENT)
                btn.cornerRadius = (14 * density).roundToInt()
            }
        }
    }

    private fun updateTileSelection(
        context: Context,
        buttons: List<Pair<String, MaterialButton>>,
        activeId: String
    ) {
        val density = context.resources.displayMetrics.density
        val colorPrimaryContainer = MaterialColors.getColor(context, com.google.android.material.R.attr.colorPrimaryContainer, Color.DKGRAY)
        val colorOnPrimaryContainer = MaterialColors.getColor(context, com.google.android.material.R.attr.colorOnPrimaryContainer, Color.WHITE)
        val colorSurface = MaterialColors.getColor(context, com.google.android.material.R.attr.colorSurface, Color.DKGRAY)
        val colorOnSurface = MaterialColors.getColor(context, com.google.android.material.R.attr.colorOnSurface, Color.WHITE)
        val colorPrimary = MaterialColors.getColor(context, androidx.appcompat.R.attr.colorPrimary, Color.WHITE)

        buttons.forEach { (id, btn) ->
            val selected = id == activeId
            if (selected) {
                btn.backgroundTintList = ColorStateList.valueOf(colorPrimaryContainer)
                btn.setTextColor(colorOnPrimaryContainer)
                btn.strokeColor = ColorStateList.valueOf(colorPrimary)
                btn.strokeWidth = (1.5f * density).roundToInt()
                btn.cornerRadius = (10 * density).roundToInt()
            } else {
                btn.backgroundTintList = ColorStateList.valueOf(colorSurface)
                btn.setTextColor(colorOnSurface)
                btn.strokeWidth = 0
                btn.strokeColor = ColorStateList.valueOf(Color.TRANSPARENT)
                btn.cornerRadius = (14 * density).roundToInt()
            }
        }
    }

    private fun showSaveRecipeDialog(context: Context) {
        val input = TextInputEditText(context).apply {
            hint = context.getString(R.string.film_save_recipe_hint)
            val stockName = context.getString(DigitalEmulsionCatalog.findById(currentRecipe.emulsionId).nameResId)
            setText(stockName)
            setSelection(text?.length ?: 0)
        }
        val wrapper = FrameLayout(context).apply {
            val pad = (20 * context.resources.displayMetrics.density).roundToInt()
            setPadding(pad, pad / 2, pad, 0)
            addView(input)
        }
        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.film_save_recipe)
            .setView(wrapper)
            .setPositiveButton(R.string.film_save_recipe) { _, _ ->
                val name = input.text?.toString()?.trim().orEmpty()
                DigitalFilmRecipeRepository.getInstance(context).save(name, currentRecipe)
                DarkbagFeedback.showSnackbar(context, R.string.film_recipe_saved_toast)
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }
}
