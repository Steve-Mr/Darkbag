package top.maary.darkbag.ui

import android.animation.ValueAnimator
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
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
import androidx.core.widget.NestedScrollView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors
import com.google.android.material.tabs.TabLayout
import top.maary.darkbag.R
import top.maary.darkbag.models.ColorLook
import top.maary.darkbag.models.ColorLookCapabilities
import top.maary.darkbag.models.FilmRecipe
import top.maary.darkbag.models.FilmStock
import top.maary.darkbag.models.FilmViewMode
import top.maary.darkbag.models.toColorLook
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
     * Shows the Color Recipe BottomSheet.
     *
     * @param context Host Android context.
     * @param lutManager Darkbag LUT manager providing available `.cube` files.
     * @param initialLook Initial [ColorLook] to display (defaults to current persisted camera preference).
     * @param baselineLog Optional baseline Log curve of the photo for restoring after Log-specific LUT detours.
     * @param userExplicitlySelectedLog Whether the user has already manually overridden the Log curve in the current edit session.
     * @param persistToPrefs Whether selections should be persisted to global camera preferences.
     * @param capabilities Allowed [ColorLook] modes for the host surface.
     * @param onLogExplicitlyChanged Optional callback invoked when the user manually taps a Log curve button or Reset.
     * @param onLookSelected Unified callback triggered whenever the user selects or modifies a [ColorLook].
     */
    fun show(
        context: Context,
        lutManager: LutManager,
        initialLook: ColorLook? = null,
        baselineLog: String? = null,
        userExplicitlySelectedLog: Boolean = false,
        persistToPrefs: Boolean = true,
        capabilities: ColorLookCapabilities = ColorLookCapabilities.ALL,
        onLogExplicitlyChanged: ((Boolean) -> Unit)? = null,
        onLookSelected: (ColorLook) -> Unit
    ): BottomSheetDialog {
        val dialog = BottomSheetDialog(context)
        val density = context.resources.displayMetrics.density

        val settingsRepository = SettingsRepository.getInstance(context)
        val snapshot = settingsRepository.current()
        val startLook = initialLook ?: snapshot.toColorLook()
        val (startLog, startLut) = startLook.toLegacyLogAndLut()
        val session = RecipeSelectionSession(
            initialLog = startLog,
            initialLut = startLut,
            baselineLog = baselineLog ?: startLog,
            initialUserExplicitlySelectedLog = userExplicitlySelectedLog,
            lutManager = lutManager
        )
        // Expanding a section only changes navigation. Until an explicit choice, an
        // older edit stays on its original engine and neither preferences nor the host change.
        var selectedLook = startLook
        var currentFilmRecipe = (startLook as? ColorLook.ModernFilm)?.recipe
            ?: if (persistToPrefs) snapshot.toFilmRecipe() else FilmRecipe()
        val hasLooks = capabilities.allowStandard || capabilities.allowFilm
        var showLog = capabilities.allowLogLut && (startLook is ColorLook.LogLut || !hasLooks)
        var showStyles = startLook is ColorLook.ModernFilm && startLook.recipe.stock != FilmStock.STANDARD
        val gap = (8 * density).roundToInt()
        val trayPadding = (10 * density).roundToInt()
        val sidePadding = (16 * density).roundToInt()
        val matchParent = ViewGroup.LayoutParams.MATCH_PARENT
        val wrapContent = ViewGroup.LayoutParams.WRAP_CONTENT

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
            colorSurfaceContainerHigh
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
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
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
            visibility = if (capabilities.allowStandard) View.VISIBLE else View.GONE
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

        // The category and its body scroll together so the joined edge never separates.
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(sidePadding, gap, sidePadding, 0)
        }
        rootLayout.addView(NestedScrollView(context).apply {
            addView(content, FrameLayout.LayoutParams(matchParent, wrapContent))
        }, LinearLayout.LayoutParams(matchParent, wrapContent))

        fun makeTray(): LinearLayout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(matchParent, wrapContent).apply { bottomMargin = gap }
            setPadding(trayPadding, trayPadding, trayPadding, trayPadding)
            background = GradientDrawable().apply {
                cornerRadius = 26f * density
                setColor(colorSurfaceContainerHigh)
            }
        }

        fun makeRow(parent: LinearLayout) = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(matchParent, wrapContent).apply {
                if (parent.childCount > 0) topMargin = gap
            }
            parent.addView(this)
        }

        fun makeTile(row: LinearLayout, label: Int, value: Any): MaterialButton = MaterialButton(
            context, null, com.google.android.material.R.attr.materialButtonTonalStyle
        ).apply {
            layoutParams = LinearLayout.LayoutParams(0, wrapContent, 1f).apply {
                if (row.childCount > 0) marginStart = gap
                gravity = Gravity.CENTER_VERTICAL
            }
            setText(label)
            tag = value
            isAllCaps = false
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            textSize = 13f
            setTypeface(typeface, Typeface.BOLD)
            insetTop = 0
            insetBottom = 0
            minimumHeight = (48 * density).roundToInt()
            setPadding(gap, gap, gap, gap)
            row.addView(this)
        }

        fun styleTile(button: MaterialButton, selected: Boolean) {
            button.isSelected = selected
            button.backgroundTintList = ColorStateList.valueOf(colorSurface)
            button.setTextColor(colorOnSurface)
            button.strokeColor = ColorStateList.valueOf(colorPrimary)
            button.strokeWidth = if (selected) (1.5f * density).roundToInt() else 0
            button.cornerRadius = ((if (selected) 10 else 14) * density).roundToInt()
        }

        fun sectionLabel(label: Int) = TextView(context).apply {
            setText(label)
            textSize = 11f
            setTypeface(typeface, Typeface.BOLD)
            letterSpacing = 0.08f
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(colorOnSurfaceVariant)
            setPadding(gap, gap, gap, gap)
        }

        val legacyLabel = sectionLabel(R.string.recipe_mode_standard)
        content.addView(legacyLabel)
        val categories = TabLayout(context).apply {
            tabMode = TabLayout.MODE_FIXED
            tabGravity = TabLayout.GRAVITY_FILL
            setBackgroundColor(Color.TRANSPARENT)
            setSelectedTabIndicator(ColorDrawable(Color.TRANSPARENT))
            setTabTextColors(colorOnSurface, colorOnSurface)
            if (hasLooks && capabilities.allowLogLut) {
                addTab(newTab().setText(R.string.recipe_category_looks), !showLog)
                addTab(newTab().setText(R.string.recipe_mode_log_lut), showLog)
            } else {
                visibility = View.GONE
            }
        }
        content.addView(categories, LinearLayout.LayoutParams(matchParent, wrapContent))
        val choiceTray = makeTray()
        content.addView(choiceTray)
        val primaryRow = makeRow(choiceTray)
        val everydayButton = makeTile(primaryRow, R.string.look_everyday, ColorLook.Everyday).apply {
            visibility = if (capabilities.allowStandard) View.VISIBLE else View.GONE
        }
        val standardFilmButton = makeTile(primaryRow, R.string.look_film_standard, FilmStock.STANDARD).apply {
            visibility = if (capabilities.allowFilm) View.VISIBLE else View.GONE
            if (!capabilities.allowStandard) (layoutParams as LinearLayout.LayoutParams).marginStart = 0
        }
        val sectionRow = makeRow(choiceTray)
        val stylesButton = makeTile(sectionRow, R.string.recipe_more_styles, R.string.recipe_more_styles)
        if (!capabilities.allowFilm) sectionRow.visibility = View.GONE

        val styles = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        choiceTray.addView(styles, LinearLayout.LayoutParams(matchParent, wrapContent).apply { topMargin = gap })
        val stockButtons = mutableListOf(standardFilmButton)
        FilmStock.entries.filterNot { it == FilmStock.STANDARD }.chunked(3).forEach { stocks ->
            val row = makeRow(styles)
            stocks.forEach { stock -> stockButtons += makeTile(row, stock.labelResId(), stock) }
        }

        val filmContainer = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        choiceTray.addView(filmContainer, LinearLayout.LayoutParams(matchParent, wrapContent).apply {
            topMargin = gap
        })
        filmContainer.addView(sectionLabel(R.string.film_slider_grain))
        val textureRow = makeRow(filmContainer)
        val grainButtons = listOf(
            makeTile(textureRow, R.string.film_grain_off, 0.0f),
            makeTile(textureRow, R.string.film_grain_subtle, 0.55f),
            makeTile(textureRow, R.string.film_grain_standard, 1.0f)
        )
        val halationRow = makeRow(filmContainer)
        val halationToggleBtn = makeTile(halationRow, R.string.film_slider_halation, R.string.film_slider_halation)

        // Log & 3D LUT Panel
        val logLutContainer = makeTray()
        val logFill = MaterialColors.getColor(
            context, com.google.android.material.R.attr.colorSecondaryContainer, colorSurfaceContainerHigh
        )
        content.addView(logLutContainer)
        logLutContainer.addView(sectionLabel(R.string.recipe_section_log_curve))

        val logScrollView = HorizontalScrollView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            isHorizontalScrollBarEnabled = false
            clipToPadding = false
            setPadding(0, 0, 0, gap)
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

        logLutContainer.addView(sectionLabel(R.string.recipe_section_lut))
        val lutRecyclerView = RecyclerView(context).apply {
            layoutManager = GridLayoutManager(context, 2)
            isNestedScrollingEnabled = false
            layoutParams = LinearLayout.LayoutParams(matchParent, wrapContent)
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

        // Keep TabLayout's selection and accessibility model. Only the surface changes:
        // the active tile shares a square seam and one animated fill with its tray.
        var lastFill: Int? = null
        var fillTransition: ValueAnimator? = null
        fun bindCategorySurface(panel: LinearLayout, fill: Int, ink: Int) {
            val surface = panel.background as GradientDrawable
            if (categories.tabCount == 0) {
                surface.setColor(fill)
                return
            }
            val index = if (showLog) 1 else 0
            val rtl = categories.layoutDirection == View.LAYOUT_DIRECTION_RTL
            val joinsLeft = (index == 0) != rtl
            val outer = 26f * density
            val left = if (joinsLeft) 0f else outer
            val right = if (joinsLeft) outer else 0f
            surface.cornerRadii = floatArrayOf(left, left, right, right, outer, outer, outer, outer)
            val top = 18f * density
            val joined = GradientDrawable().apply {
                cornerRadii = floatArrayOf(top, top, top, top, 0f, 0f, 0f, 0f)
            }
            val idle = GradientDrawable().apply {
                cornerRadius = 14f * density
                setColor(colorSurface)
            }
            val activeTab = requireNotNull(categories.getTabAt(index)).view
            val idleTab = requireNotNull(categories.getTabAt(1 - index)).view
            activeTab.background = joined
            idleTab.background = InsetDrawable(idle, if (joinsLeft) gap else 0, 0, if (joinsLeft) 0 else gap, gap)
            categories.setTabTextColors(colorOnSurface, ink)
            fun paint(color: Int) {
                lastFill = color
                surface.setColor(color)
                joined.setColor(color)
            }
            fillTransition?.cancel()
            val from = lastFill
            if (from == null || from == fill || !categories.isLaidOut) {
                paint(fill)
            } else {
                paint(from)
                fillTransition = ValueAnimator.ofArgb(from, fill).apply {
                    duration = 160L
                    addUpdateListener { paint(it.animatedValue as Int) }
                    start()
                }
            }
        }

        fun updateModeAndFilmUi() {
            val active = selectedLook
            val film = active as? ColorLook.ModernFilm
            if (active is ColorLook.Standard) {
                legacyLabel.text = context.getString(
                    R.string.recipe_current_legacy, ColorLook.Standard.engineDisplayName(active.engineMode)
                )
                legacyLabel.visibility = View.VISIBLE
            } else {
                legacyLabel.visibility = View.GONE
            }
            val (fill, inkAttr) = when {
                showLog -> logFill to com.google.android.material.R.attr.colorOnSecondaryContainer
                film != null -> colorTertiaryContainer to com.google.android.material.R.attr.colorOnTertiaryContainer
                active == ColorLook.Everyday -> colorPrimaryContainer to com.google.android.material.R.attr.colorOnPrimaryContainer
                else -> colorSurfaceContainerHigh to com.google.android.material.R.attr.colorOnSurface
            }
            bindCategorySurface(
                if (showLog) logLutContainer else choiceTray, fill,
                MaterialColors.getColor(context, inkAttr, colorOnSurface)
            )
            styleTile(everydayButton, active == ColorLook.Everyday)
            choiceTray.visibility = if (hasLooks && !showLog) View.VISIBLE else View.GONE
            styleTile(stylesButton, false)
            val stylesExpanded = capabilities.allowFilm && showStyles && !showLog
            styles.visibility = if (stylesExpanded) View.VISIBLE else View.GONE
            logLutContainer.visibility = if (showLog) View.VISIBLE else View.GONE
            filmContainer.visibility = if (capabilities.allowFilm && film != null && !showLog) View.VISIBLE else View.GONE
            val otherStock = film?.recipe?.stock?.takeUnless { it == FilmStock.STANDARD }
            stylesButton.setText(if (stylesExpanded) R.string.recipe_less_styles else otherStock?.labelResId() ?: R.string.recipe_more_styles)
            if (!stylesExpanded && otherStock != null) styleTile(stylesButton, true)
            stockButtons.forEach { styleTile(it, it.tag == film?.recipe?.stock) }
            val grainIndex = when {
                currentFilmRecipe.grainScale <= 0.05f -> 0
                currentFilmRecipe.grainScale <= 0.78f -> 1
                else -> 2
            }
            grainButtons.forEachIndexed { index, button -> styleTile(button, index == grainIndex) }
            halationRow.visibility = if (currentFilmRecipe.stock.isMono) View.GONE else View.VISIBLE
            styleTile(halationToggleBtn, currentFilmRecipe.halationScale > 0.05f)
        }

        fun emitAndPersistLook(look: ColorLook) {
            // An empty Log/LUT has no persisted identity. Never expose a legacy engine via None.
            selectedLook = if (look is ColorLook.LogLut && !look.requiresJpgOutput) ColorLook.Everyday else look
            showLog = look is ColorLook.LogLut
            updateModeAndFilmUi()
            if (persistToPrefs) settingsRepository.setColorLook(selectedLook)
            onLookSelected(selectedLook)
        }

        fun applyFilmSelection(recipe: FilmRecipe) {
            currentFilmRecipe = recipe
            emitAndPersistLook(ColorLook.ModernFilm(recipe))
        }

        if (capabilities.allowFilm) {
            stylesButton.setOnClickListener {
                showStyles = !showStyles
                updateModeAndFilmUi()
            }
            stockButtons.forEach { button ->
                val stock = button.tag as FilmStock
                button.setOnClickListener {
                    showStyles = stock != FilmStock.STANDARD
                    val view = if (stock.isSlide) FilmViewMode.POSITIVE else currentFilmRecipe.viewMode
                    applyFilmSelection(currentFilmRecipe.copy(stock = stock, viewMode = view))
                }
            }
            grainButtons.forEach { button ->
                button.setOnClickListener {
                    applyFilmSelection(currentFilmRecipe.copy(grainScale = button.tag as Float))
                }
            }
            halationToggleBtn.setOnClickListener {
                val nextHalation = if (currentFilmRecipe.halationScale > 0.05f) 0.0f else 1.0f
                applyFilmSelection(currentFilmRecipe.copy(halationScale = nextHalation))
            }
        }

        // Build LUT dataset
        val lutEntries = mutableListOf<LutEntry>()

        fun reloadLutEntries() {
            lutEntries.clear()
            lutEntries.add(LutEntry(displayName = context.getString(R.string.lut_none), fileName = null))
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

        if (showLog) reloadLutEntries()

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
                styleTile(btn, logName == session.currentLog)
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

                styleTile(btn, isEntryActive(entry, session.currentLut))

                btn.setOnClickListener {
                    val logChanged = session.selectLut(entry)
                    if (logChanged) {
                        updateLogButtonsUi()
                        reloadLutEntries()
                    }
                    emitAndPersistLook(ColorLook.LogLut(session.currentLog, session.currentLut))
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
                text = if (logName == "None") context.getString(R.string.lut_none) else logName
                tag = logName
                isAllCaps = false
                textSize = 13f
                insetTop = 0
                insetBottom = 0

                setOnClickListener {
                    session.selectLog(logName)
                    onLogExplicitlyChanged?.invoke(true)
                    reloadLutEntries()
                    emitAndPersistLook(ColorLook.LogLut(session.currentLog, session.currentLut))
                    updateLogButtonsUi()
                    lutAdapter.notifyDataSetChanged()
                }
            }
            logButtonsContainer.addView(logBtn)
        }
        updateLogButtonsUi()

        categories.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab) {
                showLog = tab.position == 1
                if (showLog) {
                    reloadLutEntries()
                    lutAdapter.notifyDataSetChanged()
                }
                updateModeAndFilmUi()
            }

            override fun onTabUnselected(tab: TabLayout.Tab) = Unit
            override fun onTabReselected(tab: TabLayout.Tab) = Unit
        })
        if (capabilities.allowStandard) {
            fun selectEveryday() {
                showStyles = false
                categories.getTabAt(0)?.select()
                session.reset()
                onLogExplicitlyChanged?.invoke(true)
                updateLogButtonsUi()
                emitAndPersistLook(ColorLook.Everyday)
            }
            everydayButton.setOnClickListener { selectEveryday() }
            resetButton.setOnClickListener { selectEveryday() }
        }
        updateModeAndFilmUi()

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
