package top.maary.darkbag.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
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
import top.maary.darkbag.R
import top.maary.darkbag.models.FilmLensCharacter
import top.maary.darkbag.models.FilmPaper
import top.maary.darkbag.models.FilmRecipe
import top.maary.darkbag.models.FilmStock
import top.maary.darkbag.repository.PreferenceKeys
import top.maary.darkbag.repository.SettingsRepository
import top.maary.darkbag.utils.LutManager
import kotlin.math.roundToInt

/**
 * Material 3 modal BottomSheet helper for Darkbag's Modular Darkroom Bento Matrix.
 * Allows photographers to preview and select Log curves and 3D LUT recipes without
 * camera preview layout shifts or jumps.
 */
object ColorRecipeBottomSheet {

    internal data class LutEntry(
        val displayName: String,
        val fileName: String?,
        val associatedLog: String? = null,
        val isUniversal: Boolean = false
    )

    /**
     * Pure state machine managing Log + LUT selection within a recipe session.
     * Ensures that if a user starts from a baseline Log curve (e.g. `F-Log2` with a Universal LUT A),
     * temporarily previews a Log-specific LUT B (e.g. `Rec.709` -> auto-switches `currentLog` to `"None"`),
     * and then re-selects Universal LUT A, `currentLog` is faithfully restored to `baselineLog` unless
     * the user explicitly clicked a Log curve button.
     */
    internal class RecipeSelectionSession(
        initialLog: String,
        initialLut: String?,
        val baselineLog: String = initialLog,
        initialUserExplicitlySelectedLog: Boolean = false,
        private val lutManager: LutManager
    ) {
        var currentLog: String = initialLog
            private set
        var currentLut: String? = initialLut?.takeIf { it != "None" }
            private set
        var userExplicitlySelectedLog: Boolean = initialUserExplicitlySelectedLog
            private set

        /**
         * Handles clicking a LUT entry.
         * @return true if `currentLog` was automatically changed as a side effect.
         */
        fun selectLut(entry: LutEntry): Boolean {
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
            currentLog = logName
            userExplicitlySelectedLog = true
            if (currentLut != null && !lutManager.isLutCompatibleWithLog(currentLut, currentLog)) {
                currentLut = null
                return true
            }
            return false
        }

        fun reset() {
            currentLog = "None"
            currentLut = null
            userExplicitlySelectedLog = true
        }
    }

    /**
     * Custom RecyclerView that caps its measured height to a percentage of the display height,
     * preventing oversized sheets on large LUT collections while hugging content when small.
     */
    private class MaxHeightRecyclerView(context: Context) : RecyclerView(context) {
        var maxHeightPx: Int = (context.resources.displayMetrics.heightPixels * 0.48).toInt()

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
     *
     * @param context Host Android context.
     * @param lutManager Darkbag LUT manager providing available `.cube` files.
     * @param initialLog Optional initial Log curve override (e.g. from image EditConfig in darkroom viewer).
     * @param initialLut Optional initial LUT filename override (e.g. from image EditConfig in darkroom viewer).
     * @param baselineLog Optional baseline Log curve of the photo for restoring after Log-specific LUT detours.
     * @param userExplicitlySelectedLog Whether the user has already manually overridden the Log curve in the current edit session.
     * @param persistToPrefs Whether selections should be persisted to global camera SharedPreferences.
     * @param onLogExplicitlyChanged Optional callback invoked when the user manually taps a Log curve button or Reset.
     * @param onRecipeSelected Callback triggered whenever the log curve or LUT selection changes.
     */
    fun show(
        context: Context,
        lutManager: LutManager,
        initialLog: String? = null,
        initialLut: String? = null,
        baselineLog: String? = null,
        userExplicitlySelectedLog: Boolean = false,
        persistToPrefs: Boolean = true,
        onLogExplicitlyChanged: ((Boolean) -> Unit)? = null,
        initialFilmMode: Boolean = false,
        initialFilmRecipe: FilmRecipe? = null,
        onFilmRecipeSelected: ((FilmRecipe?) -> Unit)? = null,
        onRecipeSelected: (logName: String, lutFileName: String?) -> Unit
    ): BottomSheetDialog {
        val dialog = BottomSheetDialog(context)
        val density = context.resources.displayMetrics.density

        val settingsRepository = SettingsRepository.getInstance(context)
        val snapshot = settingsRepository.current()
        val startLog = initialLog ?: snapshot.targetLog
        val startLut = if (initialLog != null || initialLut != null) {
            initialLut?.takeIf { it != "None" }
        } else {
            snapshot.activeLut.takeIf { it != "None" }
        }
        val session = RecipeSelectionSession(
            initialLog = startLog,
            initialLut = startLut,
            baselineLog = baselineLog ?: startLog,
            initialUserExplicitlySelectedLog = userExplicitlySelectedLog,
            lutManager = lutManager
        )
        var currentFilmRecipe: FilmRecipe = initialFilmRecipe ?: snapshot.toFilmRecipe()
        // 0 = Standard, 1 = Film, 2 = Log & 3D LUT
        var activeRecipeMode = when {
            initialFilmMode || (initialLog == null && initialLut == null && snapshot.filmModeEnabled && startLog == "None" && startLut == null) -> 1
            startLog != "None" || startLut != null -> 2
            else -> 0
        }

        // Dynamic Material 3 colors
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
        val colorSurface = MaterialColors.getColor(
            context,
            com.google.android.material.R.attr.colorSurface,
            Color.WHITE
        )
        val colorTertiaryContainer = MaterialColors.getColor(
            context,
            com.google.android.material.R.attr.colorTertiaryContainer,
            colorSecondaryContainer
        )
        val colorOnTertiaryContainer = MaterialColors.getColor(
            context,
            com.google.android.material.R.attr.colorOnTertiaryContainer,
            colorOnSecondaryContainer
        )
        val colorTertiary = MaterialColors.getColor(
            context,
            com.google.android.material.R.attr.colorTertiary,
            colorPrimary
        )

        // Root container with M3 rounded top corners
        val rootLayout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val topRadius = 28f * density
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadii = floatArrayOf(
                    topRadius, topRadius,
                    topRadius, topRadius,
                    0f, 0f,
                    0f, 0f
                )
                setColor(colorSurfaceContainerLow)
            }
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        // Apply Edge-to-Edge window insets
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

        // 1. Top Drag Handle (36dp x 4dp pill)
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

        // Header Row: Title & Reset Button
        val headerLayout = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                val hPad = (16 * density).roundToInt()
                val vPad = (4 * density).roundToInt()
                setPadding(hPad, vPad, hPad, vPad)
            }
        }

        val titleView = TextView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                1.0f
            )
            text = context.getString(R.string.recipe_sheet_title)
            textSize = 15f
            setTypeface(typeface, Typeface.BOLD)
            letterSpacing = 0.08f
            setTextColor(colorOnSurface)
        }
        headerLayout.addView(titleView)

        val resetButton = MaterialButton(
            context,
            null,
            com.google.android.material.R.attr.materialButtonTonalStyle
        ).apply {
            text = context.getString(R.string.recipe_reset)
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

        // 1b. 3-Mode Bento Switcher: Standard | Film | Log & 3D LUT
        val modeRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (42 * density).roundToInt()
            ).apply {
                val hPad = (16 * density).roundToInt()
                setMargins(hPad, (6 * density).roundToInt(), hPad, (4 * density).roundToInt())
            }
        }
        val modeButtons = ArrayList<MaterialButton>(3)
        listOf(
            0 to context.getString(R.string.recipe_mode_standard),
            1 to context.getString(R.string.recipe_mode_film),
            2 to context.getString(R.string.recipe_mode_log_lut)
        ).forEachIndexed { idx, (modeId, label) ->
            val btn = MaterialButton(
                context,
                null,
                com.google.android.material.R.attr.materialButtonTonalStyle
            ).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
                    if (idx < 2) marginEnd = (6 * density).roundToInt()
                }
                text = label
                tag = modeId
                isAllCaps = false
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                textSize = 12f
                setTypeface(typeface, Typeface.BOLD)
                insetTop = 0
                insetBottom = 0
                setPadding((6 * density).roundToInt(), 0, (6 * density).roundToInt(), 0)
            }
            modeButtons.add(btn)
            modeRow.addView(btn)
        }
        rootLayout.addView(modeRow)

        // Standard Panel (concise info; uses Settings' Standard Engine 0..3)
        val standardPanel = TextView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                val hPad = (20 * density).roundToInt()
                val vPad = (20 * density).roundToInt()
                setPadding(hPad, vPad, hPad, vPad)
            }
            text = context.getString(R.string.recipe_standard_hint)
            textSize = 13f
            setTextColor(colorOnSurfaceVariant)
            gravity = Gravity.CENTER
        }
        rootLayout.addView(standardPanel)

        // Film Panel (8 Stocks + 4 Papers + 4 Lens Characters in M3 Bento Porcelain Tiles)
        val filmContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        fun makeSectionLabel(textRes: Int): TextView = TextView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                setPadding((16 * density).roundToInt(), (10 * density).roundToInt(), (16 * density).roundToInt(), (4 * density).roundToInt())
            }
            text = context.getString(textRes)
            textSize = 11f
            setTypeface(typeface, Typeface.BOLD)
            letterSpacing = 0.08f
            setTextColor(colorOnSurfaceVariant)
        }
        fun styleBentoPorcelainTile(btn: MaterialButton, selected: Boolean, tertiary: Boolean = false) {
            if (selected) {
                btn.backgroundTintList = ColorStateList.valueOf(if (tertiary) colorTertiaryContainer else colorPrimaryContainer)
                btn.setTextColor(if (tertiary) colorOnTertiaryContainer else colorOnPrimaryContainer)
                btn.strokeColor = ColorStateList.valueOf(if (tertiary) colorTertiary else colorPrimary)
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

        filmContainer.addView(makeSectionLabel(R.string.recipe_section_film_stock))
        val stockButtons = ArrayList<MaterialButton>()
        val stockRows = FilmStock.entries.chunked(2)
        stockRows.forEach { pair ->
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    (46 * density).roundToInt()
                ).apply {
                    setMargins((16 * density).roundToInt(), 0, (16 * density).roundToInt(), (6 * density).roundToInt())
                }
            }
            pair.forEachIndexed { idx, stock ->
                val btn = MaterialButton(context, null, com.google.android.material.R.attr.materialButtonTonalStyle).apply {
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
                        if (idx == 0) marginEnd = (6 * density).roundToInt()
                    }
                    text = context.getString(stock.labelResId())
                    tag = stock
                    isAllCaps = false
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    textSize = 12.5f
                    setTypeface(typeface, Typeface.BOLD)
                    insetTop = 0
                    insetBottom = 0
                }
                stockButtons.add(btn)
                row.addView(btn)
            }
            filmContainer.addView(row)
        }

        val paperSectionLabel = makeSectionLabel(R.string.recipe_section_film_paper)
        filmContainer.addView(paperSectionLabel)
        val paperRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (44 * density).roundToInt()
            ).apply {
                setMargins((16 * density).roundToInt(), 0, (16 * density).roundToInt(), (4 * density).roundToInt())
            }
        }
        val paperButtons = ArrayList<MaterialButton>()
        FilmPaper.entries.forEachIndexed { idx, paper ->
            val btn = MaterialButton(context, null, com.google.android.material.R.attr.materialButtonTonalStyle).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
                    if (idx < FilmPaper.entries.lastIndex) marginEnd = (4 * density).roundToInt()
                }
                text = context.getString(paper.labelResId())
                tag = paper
                isAllCaps = false
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                textSize = 10.5f
                setTypeface(typeface, Typeface.BOLD)
                insetTop = 0
                insetBottom = 0
                setPadding((4 * density).roundToInt(), 0, (4 * density).roundToInt(), 0)
            }
            paperButtons.add(btn)
            paperRow.addView(btn)
        }
        filmContainer.addView(paperRow)

        filmContainer.addView(makeSectionLabel(R.string.recipe_section_lens_character))
        val lensRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (40 * density).roundToInt()
            ).apply {
                setMargins((16 * density).roundToInt(), 0, (16 * density).roundToInt(), (8 * density).roundToInt())
            }
        }
        val lensButtons = ArrayList<MaterialButton>()
        FilmLensCharacter.entries.forEachIndexed { idx, lens ->
            val btn = MaterialButton(context, null, com.google.android.material.R.attr.materialButtonTonalStyle).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
                    if (idx < FilmLensCharacter.entries.lastIndex) marginEnd = (4 * density).roundToInt()
                }
                text = context.getString(lens.labelResId())
                tag = lens
                isAllCaps = false
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                textSize = 11f
                setTypeface(typeface, Typeface.BOLD)
                insetTop = 0
                insetBottom = 0
                setPadding((4 * density).roundToInt(), 0, (4 * density).roundToInt(), 0)
            }
            lensButtons.add(btn)
            lensRow.addView(btn)
        }
        filmContainer.addView(lensRow)
        rootLayout.addView(filmContainer)

        // Log & 3D LUT Panel
        val logLutContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        rootLayout.addView(logLutContainer)

        // 2. Section: BASE LOG CURVE
        val logSectionTitle = TextView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                val hPad = (16 * density).roundToInt()
                val topPad = (10 * density).roundToInt()
                val btmPad = (6 * density).roundToInt()
                setPadding(hPad, topPad, hPad, btmPad)
            }
            text = context.getString(R.string.recipe_section_log_curve)
            textSize = 11f
            setTypeface(typeface, Typeface.BOLD)
            letterSpacing = 0.08f
            setTextColor(colorOnSurfaceVariant)
        }
        logLutContainer.addView(logSectionTitle)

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
        logLutContainer.addView(logScrollView)

        // 3. Section: 3D LUT (.CUBE)
        val lutSectionTitle = TextView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                val hPad = (16 * density).roundToInt()
                val topPad = (14 * density).roundToInt()
                val btmPad = (6 * density).roundToInt()
                setPadding(hPad, topPad, hPad, btmPad)
            }
            text = context.getString(R.string.recipe_section_lut)
            textSize = 11f
            setTypeface(typeface, Typeface.BOLD)
            letterSpacing = 0.08f
            setTextColor(colorOnSurfaceVariant)
        }
        logLutContainer.addView(lutSectionTitle)

        // 2-Column RecyclerView for Bento LUT tiles
        val lutRecyclerView = MaxHeightRecyclerView(context).apply {
            layoutManager = GridLayoutManager(context, 2)
            clipToPadding = false
            setPadding((16 * density).roundToInt(), (4 * density).roundToInt(), (16 * density).roundToInt(), (12 * density).roundToInt())
        }
        logLutContainer.addView(lutRecyclerView)

        // Empty hint view when no LUTs are available for selected Log
        val emptyHintView = TextView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                val hPad = (20 * density).roundToInt()
                val vPad = (8 * density).roundToInt()
                setPadding(hPad, 0, hPad, vPad)
            }
            textSize = 12f
            setTextColor(colorOnSurfaceVariant)
            gravity = Gravity.CENTER_HORIZONTAL
            visibility = View.GONE
        }
        logLutContainer.addView(emptyHintView)

        fun updateModeAndFilmUi() {
            modeButtons.forEach { btn ->
                val modeId = btn.tag as? Int ?: 0
                styleBentoPorcelainTile(btn, selected = (modeId == activeRecipeMode), tertiary = (modeId == 1))
            }
            standardPanel.visibility = if (activeRecipeMode == 0) View.VISIBLE else View.GONE
            filmContainer.visibility = if (activeRecipeMode == 1) View.VISIBLE else View.GONE
            logLutContainer.visibility = if (activeRecipeMode == 2) View.VISIBLE else View.GONE

            val isSlide = currentFilmRecipe.stock.isSlide
            paperSectionLabel.visibility = if (isSlide) View.GONE else View.VISIBLE
            paperRow.visibility = if (isSlide) View.GONE else View.VISIBLE

            stockButtons.forEach { btn ->
                val st = btn.tag as? FilmStock ?: return@forEach
                styleBentoPorcelainTile(btn, selected = (st == currentFilmRecipe.stock), tertiary = true)
            }
            paperButtons.forEach { btn ->
                val pp = btn.tag as? FilmPaper ?: return@forEach
                styleBentoPorcelainTile(btn, selected = (pp == currentFilmRecipe.paper), tertiary = true)
            }
            lensButtons.forEach { btn ->
                val lc = btn.tag as? FilmLensCharacter ?: return@forEach
                styleBentoPorcelainTile(btn, selected = (lc == currentFilmRecipe.lensCharacter), tertiary = true)
            }
        }

        fun applyFilmSelection(recipe: FilmRecipe) {
            currentFilmRecipe = recipe
            activeRecipeMode = 1
            if (persistToPrefs) {
                settingsRepository.setFilmMode(true, recipe)
                settingsRepository.edit {
                    this[PreferenceKeys.TARGET_LOG] = "None"
                    remove(PreferenceKeys.ACTIVE_LUT)
                }
            }
            onFilmRecipeSelected?.invoke(recipe)
            updateModeAndFilmUi()
        }

        stockButtons.forEach { btn ->
            btn.setOnClickListener {
                val stock = btn.tag as? FilmStock ?: return@setOnClickListener
                applyFilmSelection(currentFilmRecipe.copy(stock = stock))
            }
        }
        paperButtons.forEach { btn ->
            btn.setOnClickListener {
                val paper = btn.tag as? FilmPaper ?: return@setOnClickListener
                applyFilmSelection(currentFilmRecipe.copy(paper = paper))
            }
        }
        lensButtons.forEach { btn ->
            btn.setOnClickListener {
                val lens = btn.tag as? FilmLensCharacter ?: return@setOnClickListener
                applyFilmSelection(currentFilmRecipe.copy(lensCharacter = lens))
            }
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

        // Helper to check if an entry matches current active LUT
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

        // Adapter for LUT Grid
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
                    // Bento active tile: 10dp corner radius squircle morph, colorSecondaryContainer fill, colorPrimary stroke 1.5dp
                    btn.backgroundTintList = ColorStateList.valueOf(colorSecondaryContainer)
                    btn.setTextColor(colorOnSecondaryContainer)
                    btn.strokeColor = ColorStateList.valueOf(colorPrimary)
                    btn.strokeWidth = (1.5f * density).roundToInt()
                    btn.cornerRadius = (10 * density).roundToInt()
                } else {
                    // Bento inactive tile: 12dp corner radius, colorSurfaceContainerHigh fill, 0 stroke
                    btn.backgroundTintList = ColorStateList.valueOf(colorSurfaceContainerHigh)
                    btn.setTextColor(colorOnSurfaceVariant)
                    btn.strokeWidth = 0
                    btn.strokeColor = ColorStateList.valueOf(Color.TRANSPARENT)
                    btn.cornerRadius = (12 * density).roundToInt()
                }

                btn.setOnClickListener {
                    val logChanged = session.selectLut(entry)
                    if (persistToPrefs) {
                        settingsRepository.setFilmMode(false)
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
                    onFilmRecipeSelected?.invoke(null)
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
                    if (persistToPrefs) {
                        settingsRepository.setFilmMode(false)
                        settingsRepository.edit {
                            this[PreferenceKeys.TARGET_LOG] = session.currentLog
                            if (lutReset) {
                                remove(PreferenceKeys.ACTIVE_LUT)
                            }
                        }
                    }
                    if (lutReset) {
                        // Incompatible LUT automatically reset when switching Log curve
                    }

                    reloadLutEntries()
                    onFilmRecipeSelected?.invoke(null)
                    onRecipeSelected(session.currentLog, session.currentLut)
                    updateLogButtonsUi()
                    lutAdapter.notifyDataSetChanged()
                }
            }
            logButtonsContainer.addView(logBtn)
        }
        updateLogButtonsUi()

        modeButtons.forEach { btn ->
            btn.setOnClickListener {
                val modeId = btn.tag as? Int ?: return@setOnClickListener
                activeRecipeMode = modeId
                when (modeId) {
                    0 -> {
                        session.reset()
                        onLogExplicitlyChanged?.invoke(true)
                        if (persistToPrefs) {
                            settingsRepository.setFilmMode(false)
                            settingsRepository.edit {
                                this[PreferenceKeys.TARGET_LOG] = "None"
                                remove(PreferenceKeys.ACTIVE_LUT)
                            }
                        }
                        onFilmRecipeSelected?.invoke(null)
                        onRecipeSelected("None", null)
                        updateLogButtonsUi()
                        lutAdapter.notifyDataSetChanged()
                    }
                    1 -> {
                        applyFilmSelection(currentFilmRecipe)
                    }
                    2 -> {
                        if (persistToPrefs) {
                            settingsRepository.setFilmMode(false)
                        }
                        onFilmRecipeSelected?.invoke(null)
                    }
                }
                updateModeAndFilmUi()
            }
        }
        updateModeAndFilmUi()

        // Reset button action
        resetButton.setOnClickListener {
            activeRecipeMode = 0
            session.reset()
            onLogExplicitlyChanged?.invoke(true)
            if (persistToPrefs) {
                settingsRepository.setFilmMode(false)
                settingsRepository.edit {
                    this[PreferenceKeys.TARGET_LOG] = "None"
                    remove(PreferenceKeys.ACTIVE_LUT)
                }
            }
            reloadLutEntries()
            onFilmRecipeSelected?.invoke(null)
            onRecipeSelected("None", null)
            updateLogButtonsUi()
            lutAdapter.notifyDataSetChanged()
            updateModeAndFilmUi()
        }

        // Configure Dialog Window and Behavior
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
