package top.maary.darkbag.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors
import com.google.android.material.materialswitch.MaterialSwitch
import top.maary.darkbag.R
import top.maary.darkbag.pipeline.model.DigitalEmulsionCatalog
import top.maary.darkbag.pipeline.model.DigitalFilmRecipe
import top.maary.darkbag.pipeline.model.DigitalPrintCatalog
import top.maary.darkbag.repository.DigitalFilmRecipeRepository
import top.maary.darkbag.repository.PreferenceKeys
import top.maary.darkbag.repository.SettingsRepository
import top.maary.darkbag.utils.LutManager
import kotlin.math.roundToInt

/**
 * Material 3 modal BottomSheet helper for Darkbag's Modular Darkroom Bento Matrix.
 * Provides an extensible two-mode selector distinguishing Digital Film (builtin
 * physical emulsion) from Log & 3D LUT workflows, plus explicit LUT Optical Finish control.
 */
object ColorRecipeBottomSheet {

    internal const val TAG_TAB_DIGITAL_FILM = "recipe_tab_digital_film"
    internal const val TAG_TAB_LOG_LUT = "recipe_tab_log_lut"
    internal const val TAG_PANEL_DIGITAL_FILM = "recipe_panel_digital_film"
    internal const val TAG_PANEL_LOG_LUT = "recipe_panel_log_lut"
    internal const val TAG_LOG_LUT_STATUS = "recipe_log_lut_status"
    internal const val TAG_OPTICAL_FINISH_SWITCH = "recipe_optical_finish_switch"

    enum class RecipeMode {
        DIGITAL_FILM,
        LOG_LUT
    }

    internal data class LutEntry(
        val displayName: String,
        val fileName: String?,
        val associatedLog: String? = null,
        val isUniversal: Boolean = false
    )

    /**
     * Pure state machine managing Digital Film vs. Log + LUT selection within a recipe session.
     */
    internal class RecipeSelectionSession(
        initialLog: String,
        initialLut: String?,
        val baselineLog: String = initialLog,
        initialUserExplicitlySelectedLog: Boolean = false,
        private val lutManager: LutManager,
        initialFilmPresetId: String = DigitalEmulsionCatalog.ID_DEFAULT,
        initialLutOpticalFinish: Boolean = true,
        initialFilmRecipe: DigitalFilmRecipe? = null
    ) {
        var currentLog: String = initialLog
            private set
        var currentLut: String? = initialLut?.takeIf { it != "None" }
            private set
        var userExplicitlySelectedLog: Boolean = initialUserExplicitlySelectedLog
            private set
        var currentFilmRecipe: DigitalFilmRecipe = (initialFilmRecipe
            ?: DigitalEmulsionCatalog.findById(initialFilmPresetId).toRecipe()).clamped()
            private set
        val currentFilmPresetId: String
            get() = currentFilmRecipe.emulsionId
        val currentPrintStyleId: String
            get() = currentFilmRecipe.printStyleId
        var lutOpticalFinishEnabled: Boolean = initialLutOpticalFinish
            private set
        var activeMode: RecipeMode = if (
            (currentLog.isBlank() || currentLog.equals("None", ignoreCase = true)) &&
            currentLut == null
        ) {
            RecipeMode.DIGITAL_FILM
        } else {
            RecipeMode.LOG_LUT
        }
            private set

        fun isFlatLog(): Boolean =
            !currentLog.isBlank() &&
                !currentLog.equals("None", ignoreCase = true) &&
                currentLut == null

        fun selectDigitalFilm(presetId: String): Boolean {
            val stock = DigitalEmulsionCatalog.findById(presetId)
            val nextRecipe = stock.toRecipe()
            val changed = currentLog != "None" ||
                currentLut != null ||
                currentFilmRecipe != nextRecipe ||
                activeMode != RecipeMode.DIGITAL_FILM
            activeMode = RecipeMode.DIGITAL_FILM
            currentFilmRecipe = nextRecipe
            currentLog = "None"
            currentLut = null
            userExplicitlySelectedLog = true
            return changed
        }

        fun selectPrintStyle(printStyleId: String): Boolean {
            val cleanPrintId = DigitalPrintCatalog.findById(printStyleId).id
            val nextRecipe = currentFilmRecipe.copy(printStyleId = cleanPrintId).clamped()
            val changed = currentLog != "None" ||
                currentLut != null ||
                currentFilmRecipe != nextRecipe ||
                activeMode != RecipeMode.DIGITAL_FILM
            activeMode = RecipeMode.DIGITAL_FILM
            currentFilmRecipe = nextRecipe
            currentLog = "None"
            currentLut = null
            userExplicitlySelectedLog = true
            return changed
        }

        fun selectCustomRecipe(recipe: DigitalFilmRecipe): Boolean {
            val nextRecipe = recipe.clamped()
            val changed = currentLog != "None" ||
                currentLut != null ||
                currentFilmRecipe != nextRecipe ||
                activeMode != RecipeMode.DIGITAL_FILM
            activeMode = RecipeMode.DIGITAL_FILM
            currentFilmRecipe = nextRecipe
            currentLog = "None"
            currentLut = null
            userExplicitlySelectedLog = true
            return changed
        }

        /**
         * Switches the visible mode tab. Switching to DIGITAL_FILM clears any active
         * Log/LUT and returns true if the active Log/LUT state changed.
         */
        fun switchMode(mode: RecipeMode): Boolean {
            activeMode = mode
            if (mode == RecipeMode.DIGITAL_FILM && (currentLog != "None" || currentLut != null)) {
                currentLog = "None"
                currentLut = null
                userExplicitlySelectedLog = true
                return true
            }
            return false
        }

        fun setLutOpticalFinish(enabled: Boolean) {
            lutOpticalFinishEnabled = enabled
        }

        /**
         * Handles clicking a LUT entry.
         * @return true if `currentLog` was automatically changed as a side effect.
         */
        fun selectLut(entry: LutEntry): Boolean {
            activeMode = RecipeMode.LOG_LUT
            val prevLog = currentLog
            if (entry.fileName == null) {
                currentLut = null
                if (!userExplicitlySelectedLog && currentLog != baselineLog) {
                    currentLog = baselineLog
                }
            } else {
                currentLut = entry.fileName
                val assocLog = entry.associatedLog
                if (!entry.isUniversal && !assocLog.isNullOrEmpty()) {
                    val targetPrefLog = lutManager.toTargetLogPreference(assocLog)
                    if (targetPrefLog != currentLog) {
                        currentLog = targetPrefLog
                    }
                } else if (entry.isUniversal && !userExplicitlySelectedLog && currentLog != baselineLog) {
                    currentLog = baselineLog
                }
            }
            return currentLog != prevLog
        }

        /**
         * Handles explicitly clicking a Log curve button.
         * @return true if the previously active LUT was incompatible and reset to null.
         */
        fun selectLog(logName: String): Boolean {
            activeMode = RecipeMode.LOG_LUT
            currentLog = logName
            userExplicitlySelectedLog = true
            if (currentLut != null && !lutManager.isLutCompatibleWithLog(currentLut, currentLog)) {
                currentLut = null
                return true
            }
            return false
        }

        fun reset() {
            activeMode = RecipeMode.DIGITAL_FILM
            currentFilmRecipe = DigitalFilmRecipe.DEFAULT
            currentLog = "None"
            currentLut = null
            userExplicitlySelectedLog = true
        }
    }

    private class MaxHeightRecyclerView(context: Context) : RecyclerView(context) {
        var maxHeightPx: Int = (context.resources.displayMetrics.heightPixels * 0.42).toInt()

        override fun onMeasure(widthSpec: Int, heightSpec: Int) {
            val customHeightSpec = if (maxHeightPx > 0) {
                MeasureSpec.makeMeasureSpec(maxHeightPx, MeasureSpec.AT_MOST)
            } else {
                heightSpec
            }
            super.onMeasure(widthSpec, customHeightSpec)
        }
    }

    /**
     * Shows the Color Recipe BottomSheet.
     */
    fun show(
        context: Context,
        lutManager: LutManager,
        initialLog: String? = null,
        initialLut: String? = null,
        baselineLog: String? = null,
        userExplicitlySelectedLog: Boolean = false,
        persistToPrefs: Boolean = true,
        initialLutOpticalFinish: Boolean? = null,
        initialFilmPresetId: String = DigitalEmulsionCatalog.ID_DEFAULT,
        initialFilmRecipe: DigitalFilmRecipe? = null,
        onLogExplicitlyChanged: ((Boolean) -> Unit)? = null,
        onLutOpticalFinishChanged: ((Boolean) -> Unit)? = null,
        onFilmRecipeSelected: ((DigitalFilmRecipe) -> Unit)? = null,
        onOpenFilmEditor: (() -> Unit)? = null,
        onConfirm: ((logName: String, lutFileName: String?, filmRecipe: DigitalFilmRecipe, lutOpticalFinish: Boolean) -> Unit)? = null,
        onRecipeSelected: (logName: String, lutFileName: String?) -> Unit
    ): BottomSheetDialog {
        val dialog = BottomSheetDialog(context)
        val density = context.resources.displayMetrics.density

        val settingsRepository = if (persistToPrefs) SettingsRepository.getInstance(context) else null
        val snapshot = settingsRepository?.current()
        val startLog = initialLog ?: snapshot?.targetLog ?: "None"
        val startLut = if (initialLog != null || initialLut != null) {
            initialLut?.takeIf { it != "None" }
        } else {
            snapshot?.activeLut?.takeIf { it != "None" }
        }
        val startOpticalFinish = initialLutOpticalFinish ?: snapshot?.lutOpticalFinishEnabled ?: true
        val startFilmRecipe = initialFilmRecipe ?: snapshot?.resolveDigitalFilmRecipe()

        val session = RecipeSelectionSession(
            initialLog = startLog,
            initialLut = startLut,
            baselineLog = baselineLog ?: startLog,
            initialUserExplicitlySelectedLog = userExplicitlySelectedLog,
            lutManager = lutManager,
            initialFilmPresetId = initialFilmPresetId,
            initialLutOpticalFinish = startOpticalFinish,
            initialFilmRecipe = startFilmRecipe
        )

        val colorSurface = MaterialColors.getColor(
            context,
            com.google.android.material.R.attr.colorSurface,
            Color.BLACK
        )
        val colorSurfaceContainerLow = MaterialColors.getColor(
            context,
            com.google.android.material.R.attr.colorSurfaceContainerLow,
            Color.DKGRAY
        )
        val colorSurfaceContainerHigh = MaterialColors.getColor(
            context,
            com.google.android.material.R.attr.colorSurfaceContainerHigh,
            Color.GRAY
        )
        val colorSurfaceContainerHighest = MaterialColors.getColor(
            context,
            com.google.android.material.R.attr.colorSurfaceContainerHighest,
            Color.LTGRAY
        )
        val colorPrimaryContainer = MaterialColors.getColor(
            context,
            com.google.android.material.R.attr.colorPrimaryContainer,
            Color.DKGRAY
        )
        val colorOnPrimaryContainer = MaterialColors.getColor(
            context,
            com.google.android.material.R.attr.colorOnPrimaryContainer,
            Color.WHITE
        )
        val colorSecondaryContainer = MaterialColors.getColor(
            context,
            com.google.android.material.R.attr.colorSecondaryContainer,
            Color.DKGRAY
        )
        val colorOnSecondaryContainer = MaterialColors.getColor(
            context,
            com.google.android.material.R.attr.colorOnSecondaryContainer,
            Color.WHITE
        )
        val colorTertiaryContainer = MaterialColors.getColor(
            context,
            com.google.android.material.R.attr.colorTertiaryContainer,
            Color.DKGRAY
        )
        val colorOnTertiaryContainer = MaterialColors.getColor(
            context,
            com.google.android.material.R.attr.colorOnTertiaryContainer,
            Color.WHITE
        )
        val colorPrimary = MaterialColors.getColor(
            context,
            android.R.attr.colorPrimary,
            Color.WHITE
        )
        val colorOnSurface = MaterialColors.getColor(
            context,
            com.google.android.material.R.attr.colorOnSurface,
            Color.WHITE
        )
        val colorOnSurfaceVariant = MaterialColors.getColor(
            context,
            com.google.android.material.R.attr.colorOnSurfaceVariant,
            Color.LTGRAY
        )
        val colorOutlineVariant = MaterialColors.getColor(
            context,
            com.google.android.material.R.attr.colorOutlineVariant,
            Color.GRAY
        )

        val rootLayout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val topRadius = 28f * density
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadii = floatArrayOf(topRadius, topRadius, topRadius, topRadius, 0f, 0f, 0f, 0f)
                setColor(colorSurfaceContainerLow)
            }
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        ViewCompat.setOnApplyWindowInsetsListener(rootLayout) { v, insets ->
            val navBars = insets.getInsets(WindowInsetsCompat.Type.navigationBars())
            v.setPadding(
                v.paddingLeft,
                v.paddingTop,
                v.paddingRight,
                (12 * density).toInt() + navBars.bottom
            )
            insets
        }

        // 1. Top Drag Handle
        val dragHandle = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                (36 * density).roundToInt(),
                (4 * density).roundToInt()
            ).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = (12 * density).roundToInt()
                bottomMargin = (8 * density).roundToInt()
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 2f * density
                setColor(colorOutlineVariant)
            }
        }
        rootLayout.addView(dragHandle)

        // Header Row
        val headerLayout = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            val hPad = (16 * density).roundToInt()
            val vPad = (4 * density).roundToInt()
            setPadding(hPad, vPad, hPad, vPad)
        }

        val titleView = TextView(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.0f)
            text = context.getString(R.string.color_recipe_title)
            textSize = 15f
            setTypeface(typeface, Typeface.BOLD)
            letterSpacing = 0.04f
            setTextColor(colorOnSurface)
        }
        headerLayout.addView(titleView)

        val resetButton = MaterialButton(
            context,
            null,
            com.google.android.material.R.attr.materialButtonTonalStyle
        ).apply {
            text = context.getString(R.string.color_recipe_reset)
            textSize = 12f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(colorOnSurface)
            backgroundTintList = ColorStateList.valueOf(colorSurfaceContainerHighest)
            cornerRadius = (14 * density).roundToInt()
            insetTop = 0
            insetBottom = 0
            minHeight = (32 * density).roundToInt()
            minimumHeight = (32 * density).roundToInt()
            val hPad = (12 * density).roundToInt()
            val vPad = (4 * density).roundToInt()
            setPadding(hPad, vPad, hPad, vPad)
        }
        headerLayout.addView(resetButton)
        rootLayout.addView(headerLayout)

        // 1.5 Two-Mode Segmented Selector (Digital Film | Log & LUT)
        val modeRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                val h = (16 * density).roundToInt()
                val v = (8 * density).roundToInt()
                setMargins(h, v, h, v)
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 16f * density
                setColor(colorSurfaceContainerHigh)
            }
            val p = (4 * density).roundToInt()
            setPadding(p, p, p, p)
        }

        fun createModeTabButton(labelRes: Int, tagValue: String): MaterialButton =
            MaterialButton(context, null, com.google.android.material.R.attr.materialButtonStyle).apply {
                layoutParams = LinearLayout.LayoutParams(0, (38 * density).roundToInt(), 1f)
                text = context.getString(labelRes)
                tag = tagValue
                isAllCaps = false
                textSize = 13f
                setTypeface(typeface, Typeface.BOLD)
                insetTop = 0
                insetBottom = 0
                elevation = 0f
                stateListAnimator = null
                cornerRadius = (12 * density).roundToInt()
            }

        val tabDigitalFilm = createModeTabButton(R.string.color_recipe_tab_digital_film, TAG_TAB_DIGITAL_FILM)
        val tabLogLut = createModeTabButton(R.string.color_recipe_tab_log_lut, TAG_TAB_LOG_LUT)
        modeRow.addView(tabDigitalFilm)
        modeRow.addView(tabLogLut)
        rootLayout.addView(modeRow)

        // 2A. Digital Film Panel (Extensible style grid)
        val digitalFilmPanel = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            tag = TAG_PANEL_DIGITAL_FILM
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            setPadding((16 * density).roundToInt(), (4 * density).roundToInt(), (16 * density).roundToInt(), (12 * density).roundToInt())
        }

        val filmBanner = TextView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = (10 * density).roundToInt()
            }
            text = context.getString(R.string.digital_film_active_hint)
            textSize = 12f
            setTextColor(colorOnTertiaryContainer)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 12f * density
                setColor(colorTertiaryContainer)
            }
            val h = (12 * density).roundToInt()
            val v = (8 * density).roundToInt()
            setPadding(h, v, h, v)
        }
        digitalFilmPanel.addView(filmBanner)

        val filmRecyclerView = MaxHeightRecyclerView(context).apply {
            layoutManager = GridLayoutManager(context, 2)
            clipToPadding = false
        }
        digitalFilmPanel.addView(filmRecyclerView)

        val printSectionLabel = TextView(context).apply {
            text = context.getString(R.string.digital_film_section_print)
            textSize = 11f
            setTypeface(typeface, Typeface.BOLD)
            letterSpacing = 0.08f
            setTextColor(colorOnSurfaceVariant)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = (10 * density).roundToInt()
                bottomMargin = (6 * density).roundToInt()
            }
        }
        digitalFilmPanel.addView(printSectionLabel)

        val printStyles = DigitalPrintCatalog.builtInPrintStyles()
        val printRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        val printButtons = mutableListOf<Pair<String, MaterialButton>>()
        lateinit var refreshDigitalFilmSelectionUi: () -> Unit

        printStyles.forEachIndexed { idx, printStyle ->
            val pBtn = MaterialButton(
                context,
                null,
                com.google.android.material.R.attr.materialButtonStyle
            ).apply {
                layoutParams = LinearLayout.LayoutParams(
                    0,
                    (40 * density).roundToInt(),
                    1f
                ).apply {
                    if (idx < printStyles.lastIndex) {
                        marginEnd = (6 * density).roundToInt()
                    }
                }
                text = context.getString(printStyle.nameResId)
                isAllCaps = false
                textSize = 12f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                insetTop = 0
                insetBottom = 0
                elevation = 0f
                stateListAnimator = null
                setOnClickListener {
                    val clearedLogLut = session.selectPrintStyle(printStyle.id)
                    if (persistToPrefs && settingsRepository != null) {
                        settingsRepository.edit {
                            this[PreferenceKeys.TARGET_LOG] = "None"
                            remove(PreferenceKeys.ACTIVE_LUT)
                        }
                        settingsRepository.setDigitalFilmRecipe(session.currentFilmRecipe)
                    }
                    if (clearedLogLut) {
                        onLogExplicitlyChanged?.invoke(true)
                        onRecipeSelected("None", null)
                    }
                    onFilmRecipeSelected?.invoke(session.currentFilmRecipe)
                    refreshDigitalFilmSelectionUi()
                }
            }
            printButtons.add(printStyle.id to pBtn)
            printRow.addView(pBtn)
        }
        digitalFilmPanel.addView(printRow)

        val recipeRepo = DigitalFilmRecipeRepository.getInstance(context)
        val savedSectionLabel = TextView(context).apply {
            text = context.getString(R.string.digital_film_section_saved)
            textSize = 11f
            setTypeface(typeface, Typeface.BOLD)
            letterSpacing = 0.08f
            setTextColor(colorOnSurfaceVariant)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = (10 * density).roundToInt()
                bottomMargin = (6 * density).roundToInt()
            }
        }
        val savedRecipesScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        val savedRecipesRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        savedRecipesScroll.addView(savedRecipesRow)
        digitalFilmPanel.addView(savedSectionLabel)
        digitalFilmPanel.addView(savedRecipesScroll)

        fun rebuildSavedRecipesRow() {
            val savedItems = recipeRepo.listAll()
            val hasSaved = savedItems.isNotEmpty()
            savedSectionLabel.visibility = if (hasSaved) View.VISIBLE else View.GONE
            savedRecipesScroll.visibility = if (hasSaved) View.VISIBLE else View.GONE
            savedRecipesRow.removeAllViews()
            savedItems.forEachIndexed { idx, item ->
                val chip = MaterialButton(
                    context,
                    null,
                    com.google.android.material.R.attr.materialButtonStyle
                ).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        (36 * density).roundToInt()
                    ).apply {
                        if (idx < savedItems.lastIndex) {
                            marginEnd = (6 * density).roundToInt()
                        }
                    }
                    text = item.name
                    isAllCaps = false
                    textSize = 12f
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    insetTop = 0
                    insetBottom = 0
                    elevation = 0f
                    stateListAnimator = null
                    setPadding((12 * density).roundToInt(), 0, (12 * density).roundToInt(), 0)
                    val isMatched = session.activeMode == RecipeMode.DIGITAL_FILM &&
                        session.currentFilmRecipe == item.recipe
                    if (isMatched) {
                        backgroundTintList = ColorStateList.valueOf(colorPrimaryContainer)
                        setTextColor(colorOnPrimaryContainer)
                        strokeColor = ColorStateList.valueOf(colorPrimary)
                        strokeWidth = (1.5f * density).roundToInt()
                        cornerRadius = (10 * density).roundToInt()
                    } else {
                        backgroundTintList = ColorStateList.valueOf(colorSurface)
                        setTextColor(colorOnSurface)
                        strokeWidth = 0
                        strokeColor = ColorStateList.valueOf(Color.TRANSPARENT)
                        cornerRadius = (14 * density).roundToInt()
                    }
                    setOnClickListener {
                        val clearedLogLut = session.selectCustomRecipe(item.recipe)
                        if (persistToPrefs && settingsRepository != null) {
                            settingsRepository.edit {
                                this[PreferenceKeys.TARGET_LOG] = "None"
                                remove(PreferenceKeys.ACTIVE_LUT)
                            }
                            settingsRepository.setDigitalFilmRecipe(session.currentFilmRecipe)
                        }
                        if (clearedLogLut) {
                            onLogExplicitlyChanged?.invoke(true)
                            onRecipeSelected("None", null)
                        }
                        onFilmRecipeSelected?.invoke(session.currentFilmRecipe)
                        refreshDigitalFilmSelectionUi()
                    }
                    setOnLongClickListener {
                        com.google.android.material.dialog.MaterialAlertDialogBuilder(context)
                            .setTitle(R.string.film_delete_recipe_title)
                            .setMessage(item.name)
                            .setPositiveButton(R.string.delete_button_alt) { _, _ ->
                                recipeRepo.delete(item.id)
                                rebuildSavedRecipesRow()
                            }
                            .setNegativeButton(R.string.cancel, null)
                            .show()
                        true
                    }
                }
                savedRecipesRow.addView(chip)
            }
        }

        val styles = DigitalEmulsionCatalog.builtInEmulsions()
        class FilmStyleViewHolder(val button: MaterialButton) : RecyclerView.ViewHolder(button)
        lateinit var filmAdapter: RecyclerView.Adapter<FilmStyleViewHolder>
        refreshDigitalFilmSelectionUi = {
            filmAdapter.notifyDataSetChanged()
            printButtons.forEach { (id, btn) ->
                val isSelected = session.activeMode == RecipeMode.DIGITAL_FILM &&
                    session.currentPrintStyleId == id
                if (isSelected) {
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
            rebuildSavedRecipesRow()
        }

        filmAdapter = object : RecyclerView.Adapter<FilmStyleViewHolder>() {
            override fun getItemCount(): Int = styles.size

            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): FilmStyleViewHolder {
                val btn = MaterialButton(
                    parent.context,
                    null,
                    com.google.android.material.R.attr.materialButtonStyle
                ).apply {
                    val margin = (4 * density).roundToInt()
                    layoutParams = RecyclerView.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        (64 * density).roundToInt()
                    ).apply {
                        setMargins(margin, margin, margin, margin)
                    }
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                    isAllCaps = false
                    textSize = 12f
                    gravity = Gravity.CENTER
                    insetTop = 0
                    insetBottom = 0
                    setPadding((10 * density).roundToInt(), 0, (10 * density).roundToInt(), 0)
                }
                return FilmStyleViewHolder(btn)
            }

            override fun onBindViewHolder(holder: FilmStyleViewHolder, position: Int) {
                val item = styles[position]
                val btn = holder.button
                val title = context.getString(item.nameResId)
                val desc = context.getString(item.descResId)
                btn.text = "$title\n$desc"
                val isSelected = session.activeMode == RecipeMode.DIGITAL_FILM &&
                    session.currentFilmPresetId == item.id
                if (isSelected) {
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
                btn.setOnClickListener {
                    val clearedLogLut = session.selectDigitalFilm(item.id)
                    if (persistToPrefs && settingsRepository != null) {
                        settingsRepository.edit {
                            this[PreferenceKeys.TARGET_LOG] = "None"
                            remove(PreferenceKeys.ACTIVE_LUT)
                        }
                        settingsRepository.setDigitalFilmRecipe(session.currentFilmRecipe)
                    }
                    if (clearedLogLut) {
                        onLogExplicitlyChanged?.invoke(true)
                        onRecipeSelected("None", null)
                    }
                    onFilmRecipeSelected?.invoke(session.currentFilmRecipe)
                    refreshDigitalFilmSelectionUi()
                }
            }
        }
        filmRecyclerView.adapter = filmAdapter
        refreshDigitalFilmSelectionUi()

        if (onOpenFilmEditor != null) {
            val editRecipeBtn = MaterialButton(
                context,
                null,
                com.google.android.material.R.attr.materialButtonTonalStyle
            ).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    (44 * density).roundToInt()
                ).apply {
                    topMargin = (10 * density).roundToInt()
                }
                text = context.getString(R.string.digital_film_customize)
                isAllCaps = false
                cornerRadius = (14 * density).roundToInt()
                setOnClickListener {
                    dialog.dismiss()
                    onOpenFilmEditor()
                }
            }
            digitalFilmPanel.addView(editRecipeBtn)
        }
        rootLayout.addView(digitalFilmPanel)

        // 2B. Log & LUT Panel
        val logLutPanel = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            tag = TAG_PANEL_LOG_LUT
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        val logLutStatusView = TextView(context).apply {
            tag = TAG_LOG_LUT_STATUS
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                val h = (16 * density).roundToInt()
                setMargins(h, (2 * density).roundToInt(), h, (6 * density).roundToInt())
            }
            textSize = 12f
            val h = (12 * density).roundToInt()
            val v = (8 * density).roundToInt()
            setPadding(h, v, h, v)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 12f * density
                setColor(colorSurfaceContainerHigh)
            }
            setTextColor(colorOnSurfaceVariant)
        }
        logLutPanel.addView(logLutStatusView)

        val logSectionTitle = TextView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            val hPad = (16 * density).roundToInt()
            val topPad = (8 * density).roundToInt()
            val btmPad = (6 * density).roundToInt()
            setPadding(hPad, topPad, hPad, btmPad)
            text = context.getString(R.string.color_recipe_section_log)
            textSize = 11f
            setTypeface(typeface, Typeface.BOLD)
            letterSpacing = 0.04f
            setTextColor(colorOnSurfaceVariant)
        }
        logLutPanel.addView(logSectionTitle)

        val logScrollView = HorizontalScrollView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            isHorizontalScrollBarEnabled = false
            clipToPadding = false
            setPadding((12 * density).roundToInt(), 0, (12 * density).roundToInt(), (4 * density).roundToInt())
        }

        val logButtonsContainer = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            )
        }
        logScrollView.addView(logButtonsContainer)
        logLutPanel.addView(logScrollView)

        val lutSectionTitle = TextView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            val hPad = (16 * density).roundToInt()
            val topPad = (10 * density).roundToInt()
            val btmPad = (6 * density).roundToInt()
            setPadding(hPad, topPad, hPad, btmPad)
            text = context.getString(R.string.color_recipe_section_lut)
            textSize = 11f
            setTypeface(typeface, Typeface.BOLD)
            letterSpacing = 0.04f
            setTextColor(colorOnSurfaceVariant)
        }
        logLutPanel.addView(lutSectionTitle)

        val lutRecyclerView = MaxHeightRecyclerView(context).apply {
            layoutManager = GridLayoutManager(context, 2)
            clipToPadding = false
            setPadding((16 * density).roundToInt(), (4 * density).roundToInt(), (16 * density).roundToInt(), (8 * density).roundToInt())
        }
        logLutPanel.addView(lutRecyclerView)

        val emptyHintView = TextView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            val hPad = (20 * density).roundToInt()
            val vPad = (8 * density).roundToInt()
            setPadding(hPad, 0, hPad, vPad)
            textSize = 12f
            setTextColor(colorOnSurfaceVariant)
            gravity = Gravity.CENTER_HORIZONTAL
            visibility = View.GONE
        }
        logLutPanel.addView(emptyHintView)

        // Explicit 3D LUT Optical Finish Switch Card (Porcelain Tile)
        val opticalFinishCard = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                val h = (16 * density).roundToInt()
                setMargins(h, (6 * density).roundToInt(), h, (8 * density).roundToInt())
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 14f * density
                setColor(colorSurface)
            }
            val hPad = (14 * density).roundToInt()
            val vPad = (10 * density).roundToInt()
            setPadding(hPad, vPad, hPad, vPad)
        }

        val opticalTextCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = (12 * density).roundToInt()
            }
        }
        val opticalTitle = TextView(context).apply {
            text = context.getString(R.string.pref_lut_optical_finish_title)
            textSize = 13f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(colorOnSurface)
        }
        val opticalSub = TextView(context).apply {
            text = context.getString(R.string.pref_lut_optical_finish_sub)
            textSize = 11f
            setTextColor(colorOnSurfaceVariant)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        opticalTextCol.addView(opticalTitle)
        opticalTextCol.addView(opticalSub)
        opticalFinishCard.addView(opticalTextCol)

        var isBindingOpticalSwitch = false
        val opticalSwitch = MaterialSwitch(context).apply {
            tag = TAG_OPTICAL_FINISH_SWITCH
            isChecked = session.lutOpticalFinishEnabled
        }
        opticalFinishCard.addView(opticalSwitch)
        logLutPanel.addView(opticalFinishCard)
        rootLayout.addView(logLutPanel)

        // Update UI helpers
        val updateModeUi = {
            val isFilm = session.activeMode == RecipeMode.DIGITAL_FILM
            digitalFilmPanel.visibility = if (isFilm) View.VISIBLE else View.GONE
            logLutPanel.visibility = if (isFilm) View.GONE else View.VISIBLE

            if (isFilm) {
                tabDigitalFilm.backgroundTintList = ColorStateList.valueOf(colorSurface)
                tabDigitalFilm.setTextColor(colorOnSurface)
                tabLogLut.backgroundTintList = ColorStateList.valueOf(Color.TRANSPARENT)
                tabLogLut.setTextColor(colorOnSurfaceVariant)
            } else {
                tabLogLut.backgroundTintList = ColorStateList.valueOf(colorSurface)
                tabLogLut.setTextColor(colorOnSurface)
                tabDigitalFilm.backgroundTintList = ColorStateList.valueOf(Color.TRANSPARENT)
                tabDigitalFilm.setTextColor(colorOnSurfaceVariant)
            }
        }

        val updateLogLutCompatibilityUi = {
            val hasLut = session.currentLut != null
            val flatLog = session.isFlatLog()

            when {
                flatLog -> {
                    logLutStatusView.text = context.getString(R.string.color_recipe_status_flat_log)
                    (logLutStatusView.background as? GradientDrawable)?.setColor(colorSecondaryContainer)
                    logLutStatusView.setTextColor(colorOnSecondaryContainer)
                }
                hasLut -> {
                    logLutStatusView.text = context.getString(R.string.color_recipe_status_lut_active)
                    (logLutStatusView.background as? GradientDrawable)?.setColor(colorPrimaryContainer)
                    logLutStatusView.setTextColor(colorOnPrimaryContainer)
                }
                else -> {
                    logLutStatusView.text = context.getString(R.string.color_recipe_status_fallback_film)
                    (logLutStatusView.background as? GradientDrawable)?.setColor(colorSurfaceContainerHigh)
                    logLutStatusView.setTextColor(colorOnSurfaceVariant)
                }
            }

            isBindingOpticalSwitch = true
            opticalSwitch.isEnabled = !flatLog
            opticalSwitch.isChecked = if (flatLog) false else session.lutOpticalFinishEnabled
            isBindingOpticalSwitch = false
            opticalFinishCard.alpha = if (flatLog) 0.55f else 1.0f
            opticalSub.text = context.getString(
                if (flatLog) R.string.pref_lut_optical_finish_flat_log_disabled
                else R.string.pref_lut_optical_finish_sub
            )
        }

        opticalSwitch.setOnCheckedChangeListener { _, isChecked ->
            if (isBindingOpticalSwitch) return@setOnCheckedChangeListener
            session.setLutOpticalFinish(isChecked)
            if (persistToPrefs && settingsRepository != null) {
                settingsRepository.setLutOpticalFinishEnabled(isChecked)
            }
            onLutOpticalFinishChanged?.invoke(isChecked)
        }

        // Build LUT dataset
        val lutEntries = mutableListOf<LutEntry>()

        fun reloadLutEntries() {
            lutEntries.clear()
            lutEntries.add(LutEntry(displayName = "None", fileName = null))
            val filteredItems = lutManager.getLutsForLog(session.currentLog)
            filteredItems.forEach { item ->
                val baseDisplay = CameraBentoDeckView.formatRecipeLabel(item.name, item.file.nameWithoutExtension)
                val display = if (item.isUniversal) {
                    "$baseDisplay\n[${context.getString(R.string.lut_badge_universal)}]"
                } else {
                    baseDisplay
                }
                lutEntries.add(
                    LutEntry(
                        displayName = display,
                        fileName = item.name,
                        associatedLog = item.associatedLog,
                        isUniversal = item.isUniversal
                    )
                )
            }

            if (lutEntries.size <= 1 && session.currentLog != "None") {
                emptyHintView.text = "${context.getString(R.string.lut_empty_log_hint, session.currentLog)}\n${context.getString(R.string.lut_empty_import_action, session.currentLog)}"
                emptyHintView.visibility = View.VISIBLE
            } else {
                emptyHintView.visibility = View.GONE
            }
        }

        reloadLutEntries()

        fun isEntryActive(entry: LutEntry, activeLut: String?): Boolean {
            if (entry.fileName == null) {
                return activeLut.isNullOrBlank() || activeLut.equals("None", ignoreCase = true)
            }
            if (activeLut.isNullOrBlank() || activeLut.equals("None", ignoreCase = true)) {
                return false
            }
            return activeLut.equals(entry.fileName, ignoreCase = true) ||
                activeLut.substringBeforeLast(".").equals(entry.fileName.substringBeforeLast("."), ignoreCase = true)
        }

        lateinit var lutAdapter: RecyclerView.Adapter<*>

        val updateLogButtonsUi = {
            for (i in 0 until logButtonsContainer.childCount) {
                val btn = logButtonsContainer.getChildAt(i) as? MaterialButton ?: continue
                val logName = btn.tag as? String ?: continue
                val isActive = logName == session.currentLog
                if (isActive) {
                    btn.backgroundTintList = ColorStateList.valueOf(colorPrimaryContainer)
                    btn.setTextColor(colorOnPrimaryContainer)
                    btn.cornerRadius = (10 * density).roundToInt()
                    btn.strokeWidth = 0
                } else {
                    btn.backgroundTintList = ColorStateList.valueOf(colorSurfaceContainerHigh)
                    btn.setTextColor(colorOnSurfaceVariant)
                    btn.cornerRadius = (20 * density).roundToInt()
                    btn.strokeWidth = 0
                }
            }
        }

        class LutViewHolder(val button: MaterialButton) : RecyclerView.ViewHolder(button)

        lutAdapter = object : RecyclerView.Adapter<LutViewHolder>() {
            override fun getItemCount(): Int = lutEntries.size

            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): LutViewHolder {
                val btn = MaterialButton(
                    parent.context,
                    null,
                    com.google.android.material.R.attr.materialButtonStyle
                ).apply {
                    val margin = (4 * density).roundToInt()
                    layoutParams = RecyclerView.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        (52 * density).roundToInt()
                    ).apply {
                        setMargins(margin, margin, margin, margin)
                    }
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                    isAllCaps = false
                    textSize = 12f
                    setTypeface(typeface, Typeface.BOLD)
                    gravity = Gravity.CENTER
                    insetTop = 0
                    insetBottom = 0
                    setPadding((8 * density).roundToInt(), 0, (8 * density).roundToInt(), 0)
                }
                return LutViewHolder(btn)
            }

            override fun onBindViewHolder(holder: LutViewHolder, position: Int) {
                val entry = lutEntries[position]
                val btn = holder.button
                btn.text = entry.displayName

                val isActive = isEntryActive(entry, session.currentLut)
                if (isActive) {
                    btn.backgroundTintList = ColorStateList.valueOf(colorSecondaryContainer)
                    btn.setTextColor(colorOnSecondaryContainer)
                    btn.strokeColor = ColorStateList.valueOf(colorPrimary)
                    btn.strokeWidth = (1.5f * density).roundToInt()
                    btn.cornerRadius = (10 * density).roundToInt()
                } else {
                    btn.backgroundTintList = ColorStateList.valueOf(colorSurfaceContainerHigh)
                    btn.setTextColor(colorOnSurfaceVariant)
                    btn.strokeWidth = 0
                    btn.strokeColor = ColorStateList.valueOf(Color.TRANSPARENT)
                    btn.cornerRadius = (12 * density).roundToInt()
                }

                btn.setOnClickListener {
                    val logChanged = session.selectLut(entry)
                    if (persistToPrefs && settingsRepository != null) {
                        settingsRepository.edit {
                            if (session.currentLut == null) {
                                remove(PreferenceKeys.ACTIVE_LUT)
                            } else {
                                this[PreferenceKeys.ACTIVE_LUT] = session.currentLut!!
                            }
                            if (logChanged) {
                                this[PreferenceKeys.TARGET_LOG] = session.currentLog
                            }
                        }
                    }
                    if (logChanged) {
                        updateLogButtonsUi()
                        reloadLutEntries()
                    }
                    updateLogLutCompatibilityUi()
                    onRecipeSelected(session.currentLog, session.currentLut)
                    notifyDataSetChanged()
                }
            }
        }
        lutRecyclerView.adapter = lutAdapter

        // Populate BASE LOG CURVE buttons
        PreferenceKeys.LOG_CURVES.forEach { logName ->
            val logBtn = MaterialButton(
                context,
                null,
                com.google.android.material.R.attr.materialButtonStyle
            ).apply {
                val margin = (4 * density).roundToInt()
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    setMargins(margin, 0, margin, 0)
                }
                text = logName
                tag = logName
                isAllCaps = false
                textSize = 13f
                insetTop = 0
                insetBottom = 0

                setOnClickListener {
                    val lutReset = session.selectLog(logName)
                    onLogExplicitlyChanged?.invoke(true)
                    if (persistToPrefs && settingsRepository != null) {
                        settingsRepository.edit {
                            this[PreferenceKeys.TARGET_LOG] = session.currentLog
                            if (lutReset) {
                                remove(PreferenceKeys.ACTIVE_LUT)
                            }
                        }
                    }
                    reloadLutEntries()
                    updateLogLutCompatibilityUi()
                    onRecipeSelected(session.currentLog, session.currentLut)
                    updateLogButtonsUi()
                    lutAdapter.notifyDataSetChanged()
                }
            }
            logButtonsContainer.addView(logBtn)
        }

        tabDigitalFilm.setOnClickListener {
            val changed = session.switchMode(RecipeMode.DIGITAL_FILM)
            if (changed) {
                onLogExplicitlyChanged?.invoke(true)
                if (persistToPrefs && settingsRepository != null) {
                    settingsRepository.edit {
                        this[PreferenceKeys.TARGET_LOG] = "None"
                        remove(PreferenceKeys.ACTIVE_LUT)
                    }
                }
                reloadLutEntries()
                updateLogButtonsUi()
                lutAdapter.notifyDataSetChanged()
                updateLogLutCompatibilityUi()
                onRecipeSelected("None", null)
            }
            filmAdapter.notifyDataSetChanged()
            refreshDigitalFilmSelectionUi()
            updateModeUi()
        }

        tabLogLut.setOnClickListener {
            session.switchMode(RecipeMode.LOG_LUT)
            updateLogLutCompatibilityUi()
            updateModeUi()
        }

        // Reset button action
        resetButton.setOnClickListener {
            session.reset()
            onLogExplicitlyChanged?.invoke(true)
            if (persistToPrefs && settingsRepository != null) {
                settingsRepository.edit {
                    this[PreferenceKeys.TARGET_LOG] = "None"
                    remove(PreferenceKeys.ACTIVE_LUT)
                }
            }
            reloadLutEntries()
            onRecipeSelected("None", null)
            onFilmRecipeSelected?.invoke(DigitalFilmRecipe.DEFAULT)
            updateLogButtonsUi()
            lutAdapter.notifyDataSetChanged()
            updateLogLutCompatibilityUi()
            filmAdapter.notifyDataSetChanged()
            refreshDigitalFilmSelectionUi()
            updateModeUi()
        }

        updateLogButtonsUi()
        updateLogLutCompatibilityUi()
        updateModeUi()

        if (onConfirm != null) {
            val confirmBtn = MaterialButton(
                context,
                null,
                com.google.android.material.R.attr.materialButtonStyle
            ).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    (44 * density).roundToInt()
                ).apply {
                    val h = (16 * density).roundToInt()
                    setMargins(h, (8 * density).roundToInt(), h, (4 * density).roundToInt())
                }
                text = context.getString(R.string.viewer_edit_apply)
                isAllCaps = false
                textSize = 13f
                setTypeface(typeface, Typeface.BOLD)
                cornerRadius = (14 * density).roundToInt()
                setOnClickListener {
                    dialog.dismiss()
                    onConfirm(
                        session.currentLog,
                        session.currentLut,
                        session.currentFilmRecipe,
                        session.lutOpticalFinishEnabled
                    )
                }
            }
            rootLayout.addView(confirmBtn)
        }

        dialog.setContentView(rootLayout)
        dialog.window?.let { window ->
            window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            WindowCompat.setDecorFitsSystemWindows(window, false)
        }

        dialog.setOnShowListener {
            val bottomSheet = dialog.findViewById<FrameLayout>(com.google.android.material.R.id.design_bottom_sheet)
            if (bottomSheet != null) {
                val behavior = BottomSheetBehavior.from(bottomSheet)
                behavior.skipCollapsed = true
                behavior.state = BottomSheetBehavior.STATE_EXPANDED
            }
        }

        dialog.show()
        return dialog
    }
}
