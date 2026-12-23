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
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import top.maary.darkbag.R
import top.maary.darkbag.models.PresetApplyScope
import top.maary.darkbag.models.ScenePreset
import top.maary.darkbag.models.ScenePresetCategory
import top.maary.darkbag.preset.ScenePresetResolver
import top.maary.darkbag.repository.ScenePresetRepository
import top.maary.darkbag.utils.LensType
import kotlin.math.roundToInt

/**
 * Material 3 Expressive Bento Modal BottomSheet for selecting photography Scene Presets
 * (Cheat Sheet) in Camera mode and one-tap Edit Move recipes in Darkroom mode.
 */
object ScenePresetBottomSheet {

    private class MaxHeightRecyclerView(context: Context) : RecyclerView(context) {
        var maxHeightPx: Int = (context.resources.displayMetrics.heightPixels * 0.50).toInt()

        override fun onMeasure(widthSpec: Int, heightSpec: Int) {
            val customHeightSpec = if (maxHeightPx > 0) {
                MeasureSpec.makeMeasureSpec(maxHeightPx, MeasureSpec.AT_MOST)
            } else {
                heightSpec
            }
            super.onMeasure(widthSpec, customHeightSpec)
        }
    }

    fun show(
        context: Context,
        presetRepository: ScenePresetRepository,
        activePresetId: String?,
        isDarkroomMode: Boolean = false,
        onPresetSelected: (preset: ScenePreset, explicitLensType: LensType?) -> Unit,
        onPresetCleared: () -> Unit = {},
        onSaveCurrentRequested: (() -> ScenePreset?)? = null,
        onManagePresetsRequested: (() -> Unit)? = null,
        onEditPresetRequested: ((ScenePreset) -> Unit)? = null
    ): BottomSheetDialog {
        val dialog = BottomSheetDialog(context)
        val density = context.resources.displayMetrics.density

        var currentActiveId = activePresetId
        var currentCategory = ScenePresetCategory.ALL
        var currentScope = presetRepository.getApplyScope()
        var displayedPresets: List<ScenePreset> = emptyList()

        val colorSurfaceContainerLow = MaterialColors.getColor(
            context, com.google.android.material.R.attr.colorSurfaceContainerLow, Color.DKGRAY
        )
        val colorSurface = MaterialColors.getColor(
            context, com.google.android.material.R.attr.colorSurface, Color.WHITE
        )
        val colorSurfaceContainerHigh = MaterialColors.getColor(
            context, com.google.android.material.R.attr.colorSurfaceContainerHigh, Color.GRAY
        )
        val colorSurfaceContainerHighest = MaterialColors.getColor(
            context, com.google.android.material.R.attr.colorSurfaceContainerHighest, Color.LTGRAY
        )
        val colorPrimaryContainer = MaterialColors.getColor(
            context, com.google.android.material.R.attr.colorPrimaryContainer, Color.DKGRAY
        )
        val colorOnPrimaryContainer = MaterialColors.getColor(
            context, com.google.android.material.R.attr.colorOnPrimaryContainer, Color.WHITE
        )
        val colorSecondaryContainer = MaterialColors.getColor(
            context, com.google.android.material.R.attr.colorSecondaryContainer, Color.DKGRAY
        )
        val colorOnSecondaryContainer = MaterialColors.getColor(
            context, com.google.android.material.R.attr.colorOnSecondaryContainer, Color.WHITE
        )
        val colorPrimary = MaterialColors.getColor(
            context, android.R.attr.colorPrimary, Color.WHITE
        )
        val colorOnSurface = MaterialColors.getColor(
            context, com.google.android.material.R.attr.colorOnSurface, Color.BLACK
        )
        val colorOnSurfaceVariant = MaterialColors.getColor(
            context, com.google.android.material.R.attr.colorOnSurfaceVariant, Color.GRAY
        )
        val colorOutlineVariant = MaterialColors.getColor(
            context, com.google.android.material.R.attr.colorOutlineVariant, Color.GRAY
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
                (12 * density).roundToInt() + navBars.bottom
            )
            insets
        }

        // Drag Handle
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
            setPadding((16 * density).roundToInt(), (4 * density).roundToInt(), (16 * density).roundToInt(), (6 * density).roundToInt())
        }

        val titleView = TextView(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            text = context.getString(if (isDarkroomMode) R.string.darkroom_presets_title else R.string.scene_presets_title)
            textSize = 16f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(colorOnSurface)
        }
        headerLayout.addView(titleView)

        val offButton = MaterialButton(
            context, null, com.google.android.material.R.attr.materialButtonTonalStyle
        ).apply {
            text = context.getString(R.string.preset_action_off)
            textSize = 12f
            isAllCaps = false
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(colorOnSurface)
            backgroundTintList = ColorStateList.valueOf(colorSurfaceContainerHighest)
            cornerRadius = (14 * density).roundToInt()
            insetTop = 0
            insetBottom = 0
            minHeight = (32 * density).roundToInt()
            minimumHeight = (32 * density).roundToInt()
            setPadding((12 * density).roundToInt(), 0, (12 * density).roundToInt(), 0)
            visibility = if (!isDarkroomMode && currentActiveId != null) View.VISIBLE else View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                (32 * density).roundToInt()
            ).apply {
                marginEnd = (6 * density).roundToInt()
            }
        }
        headerLayout.addView(offButton)

        val manageButton = MaterialButton(
            context, null, com.google.android.material.R.attr.materialButtonTonalStyle
        ).apply {
            setIconResource(R.drawable.ic_edit)
            iconSize = (16 * density).roundToInt()
            iconGravity = MaterialButton.ICON_GRAVITY_TEXT_START
            iconPadding = 0
            iconTint = ColorStateList.valueOf(colorOnSurface)
            backgroundTintList = ColorStateList.valueOf(colorSurfaceContainerHighest)
            cornerRadius = (14 * density).roundToInt()
            insetTop = 0
            insetBottom = 0
            insetLeft = 0
            insetRight = 0
            setPadding(0, 0, 0, 0)
            minWidth = (32 * density).roundToInt()
            minimumWidth = (32 * density).roundToInt()
            minHeight = (32 * density).roundToInt()
            minimumHeight = (32 * density).roundToInt()
            contentDescription = context.getString(R.string.preset_action_manage)
            visibility = if (!isDarkroomMode && onManagePresetsRequested != null) View.VISIBLE else View.GONE
            layoutParams = LinearLayout.LayoutParams(
                (32 * density).roundToInt(),
                (32 * density).roundToInt()
            ).apply {
                marginEnd = (6 * density).roundToInt()
            }
            setOnClickListener {
                dialog.dismiss()
                onManagePresetsRequested?.invoke()
            }
        }
        headerLayout.addView(manageButton)

        val saveButton = MaterialButton(
            context, null, com.google.android.material.R.attr.materialButtonTonalStyle
        ).apply {
            text = context.getString(R.string.preset_action_save)
            textSize = 12f
            isAllCaps = false
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(colorOnPrimaryContainer)
            backgroundTintList = ColorStateList.valueOf(colorPrimaryContainer)
            cornerRadius = (14 * density).roundToInt()
            insetTop = 0
            insetBottom = 0
            minHeight = (32 * density).roundToInt()
            minimumHeight = (32 * density).roundToInt()
            setPadding((12 * density).roundToInt(), 0, (12 * density).roundToInt(), 0)
            visibility = if (!isDarkroomMode && onSaveCurrentRequested != null) View.VISIBLE else View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                (32 * density).roundToInt()
            )
        }
        headerLayout.addView(saveButton)
        rootLayout.addView(headerLayout)

        // Category Filter Row
        val categoryScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            clipToPadding = false
            setPadding((12 * density).roundToInt(), (4 * density).roundToInt(), (12 * density).roundToInt(), (6 * density).roundToInt())
        }
        val categoryContainer = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        categoryScroll.addView(categoryContainer)
        rootLayout.addView(categoryScroll)

        // Preset Grid
        val recyclerView = MaxHeightRecyclerView(context).apply {
            layoutManager = GridLayoutManager(context, 2)
            clipToPadding = false
            setPadding((12 * density).roundToInt(), (2 * density).roundToInt(), (12 * density).roundToInt(), (8 * density).roundToInt())
        }
        rootLayout.addView(recyclerView)

        val emptyView = TextView(context).apply {
            text = context.getString(R.string.preset_empty_custom)
            textSize = 12f
            setTextColor(colorOnSurfaceVariant)
            gravity = Gravity.CENTER
            setPadding((24 * density).roundToInt(), (24 * density).roundToInt(), (24 * density).roundToInt(), (24 * density).roundToInt())
            visibility = View.GONE
        }
        rootLayout.addView(emptyView)

        // Apply Scope Footer (Camera mode only)
        val scopeBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((16 * density).roundToInt(), (8 * density).roundToInt(), (16 * density).roundToInt(), (4 * density).roundToInt())
            visibility = if (isDarkroomMode) View.GONE else View.VISIBLE
        }
        val scopeLabel = TextView(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            text = context.getString(R.string.preset_scope_label)
            textSize = 12f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(colorOnSurfaceVariant)
        }
        scopeBar.addView(scopeLabel)

        fun buildScopePill(label: String): MaterialButton = MaterialButton(
            context, null, com.google.android.material.R.attr.materialButtonTonalStyle
        ).apply {
            text = label
            textSize = 11.5f
            isAllCaps = false
            setTypeface(typeface, Typeface.BOLD)
            insetTop = 0
            insetBottom = 0
            minWidth = 0
            minimumWidth = 0
            minHeight = (30 * density).roundToInt()
            minimumHeight = (30 * density).roundToInt()
            setPadding((10 * density).roundToInt(), 0, (10 * density).roundToInt(), 0)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                (30 * density).roundToInt()
            ).apply {
                marginStart = (6 * density).roundToInt()
            }
        }

        val scopeLensBtn = buildScopePill(context.getString(R.string.preset_scope_lens))
        val scopeExposureBtn = buildScopePill(context.getString(R.string.preset_scope_exposure))
        val scopeColorBtn = buildScopePill(context.getString(R.string.preset_scope_color))
        val scopeCompositionBtn = buildScopePill(context.getString(R.string.preset_scope_composition))
        scopeBar.addView(scopeLensBtn)
        scopeBar.addView(scopeExposureBtn)
        scopeBar.addView(scopeColorBtn)
        scopeBar.addView(scopeCompositionBtn)
        if (!isDarkroomMode) {
            rootLayout.addView(scopeBar)
        }

        fun styleTogglePill(btn: MaterialButton, active: Boolean) {
            if (active) {
                btn.backgroundTintList = ColorStateList.valueOf(colorPrimaryContainer)
                btn.setTextColor(colorOnPrimaryContainer)
                btn.cornerRadius = (10 * density).roundToInt()
            } else {
                btn.backgroundTintList = ColorStateList.valueOf(colorSurfaceContainerHigh)
                btn.setTextColor(colorOnSurfaceVariant)
                btn.cornerRadius = (15 * density).roundToInt()
            }
        }

        fun refreshScopeUi() {
            styleTogglePill(scopeLensBtn, currentScope.applyLens)
            styleTogglePill(scopeExposureBtn, currentScope.applyExposureAndRaw)
            styleTogglePill(scopeColorBtn, currentScope.applyColor)
            styleTogglePill(scopeCompositionBtn, currentScope.applyComposition)
        }

        fun reloadData() {
            val all = presetRepository.getAllPresets()
            displayedPresets = if (currentCategory == ScenePresetCategory.ALL) {
                all
            } else {
                all.filter { it.category == currentCategory }
            }
            emptyView.visibility = if (displayedPresets.isEmpty()) View.VISIBLE else View.GONE
            recyclerView.visibility = if (displayedPresets.isEmpty()) View.GONE else View.VISIBLE
            offButton.visibility = if (!isDarkroomMode && currentActiveId != null) View.VISIBLE else View.GONE
        }

        lateinit var adapter: RecyclerView.Adapter<*>

        fun updateCategoryChipsUi() {
            for (i in 0 until categoryContainer.childCount) {
                val btn = categoryContainer.getChildAt(i) as? MaterialButton ?: continue
                val cat = btn.tag as? ScenePresetCategory ?: continue
                styleTogglePill(btn, cat == currentCategory)
            }
        }

        val categories = listOf(
            ScenePresetCategory.ALL to R.string.preset_cat_all,
            ScenePresetCategory.NATURAL_LIGHT to R.string.preset_cat_natural,
            ScenePresetCategory.NIGHT_NEON to R.string.preset_cat_night,
            ScenePresetCategory.PORTRAIT_DAILY to R.string.preset_cat_daily,
            ScenePresetCategory.CUSTOM to R.string.preset_cat_custom
        )

        categories.forEach { (cat, labelRes) ->
            val chip = MaterialButton(
                context, null, com.google.android.material.R.attr.materialButtonTonalStyle
            ).apply {
                text = context.getString(labelRes)
                tag = cat
                textSize = 12f
                isAllCaps = false
                setTypeface(typeface, Typeface.BOLD)
                insetTop = 0
                insetBottom = 0
                minWidth = 0
                minimumWidth = 0
                minHeight = (32 * density).roundToInt()
                minimumHeight = (32 * density).roundToInt()
                setPadding((12 * density).roundToInt(), 0, (12 * density).roundToInt(), 0)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    (32 * density).roundToInt()
                ).apply {
                    setMargins((4 * density).roundToInt(), 0, (4 * density).roundToInt(), 0)
                }
                setOnClickListener {
                    currentCategory = cat
                    updateCategoryChipsUi()
                    reloadData()
                    adapter.notifyDataSetChanged()
                }
            }
            categoryContainer.addView(chip)
        }

        class PresetViewHolder(
            val card: MaterialCardView,
            val nameView: TextView,
            val badgesRow: LinearLayout,
            val tipView: TextView
        ) : RecyclerView.ViewHolder(card)

        fun lensShortLabel(type: LensType): String = when (type) {
            LensType.ULTRA_WIDE -> "0.5x"
            LensType.WIDE -> "1x"
            LensType.TELE -> "3x"
            LensType.UNKNOWN -> "1x"
        }

        fun createMetaBadge(text: String, accent: Boolean = false): TextView = TextView(context).apply {
            this.text = text
            textSize = 10.5f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(if (accent) colorOnPrimaryContainer else colorOnSurfaceVariant)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 6f * density
                setColor(if (accent) colorPrimaryContainer else colorSurfaceContainerHigh)
            }
            setPadding((6 * density).roundToInt(), (2 * density).roundToInt(), (6 * density).roundToInt(), (2 * density).roundToInt())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                marginEnd = (4 * density).roundToInt()
            }
        }

        adapter = object : RecyclerView.Adapter<PresetViewHolder>() {
            override fun getItemCount(): Int = displayedPresets.size

            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PresetViewHolder {
                val card = MaterialCardView(parent.context).apply {
                    val margin = (4 * density).roundToInt()
                    layoutParams = RecyclerView.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply {
                        setMargins(margin, margin, margin, margin)
                    }
                    cardElevation = 0f
                    isClickable = true
                    isFocusable = true
                }
                val content = LinearLayout(parent.context).apply {
                    orientation = LinearLayout.VERTICAL
                    val p = (10 * density).roundToInt()
                    setPadding(p, p, p, p)
                }
                val nameView = TextView(parent.context).apply {
                    textSize = 13.5f
                    setTypeface(typeface, Typeface.BOLD)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setTextColor(colorOnSurface)
                }
                val badgesRow = LinearLayout(parent.context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply {
                        topMargin = (5 * density).roundToInt()
                        bottomMargin = (5 * density).roundToInt()
                    }
                }
                val tipView = TextView(parent.context).apply {
                    textSize = 11.5f
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                    setTextColor(colorOnSurfaceVariant)
                }
                content.addView(nameView)
                content.addView(badgesRow)
                content.addView(tipView)
                card.addView(content)
                return PresetViewHolder(card, nameView, badgesRow, tipView)
            }

            override fun onBindViewHolder(holder: PresetViewHolder, position: Int) {
                val preset = displayedPresets[position]
                val isSelected = preset.id == currentActiveId

                holder.nameView.text = preset.resolveName(context)
                holder.tipView.text = preset.resolveTip(context)

                if (isSelected) {
                    holder.card.setCardBackgroundColor(colorSecondaryContainer)
                    holder.card.radius = 10f * density
                    holder.card.strokeColor = colorPrimary
                    holder.card.strokeWidth = (1.5f * density).roundToInt()
                    holder.nameView.setTextColor(colorOnSecondaryContainer)
                } else {
                    holder.card.setCardBackgroundColor(colorSurface)
                    holder.card.radius = 14f * density
                    holder.card.strokeWidth = 0
                    holder.nameView.setTextColor(colorOnSurface)
                }

                holder.badgesRow.removeAllViews()
                if (isDarkroomMode) {
                    holder.badgesRow.visibility = View.GONE
                } else {
                    holder.badgesRow.visibility = View.VISIBLE
                    preset.captureConfig.preferredLensTypes.forEach { lensType ->
                        val lensBadge = createMetaBadge(lensShortLabel(lensType), accent = isSelected)
                        lensBadge.setOnClickListener {
                            currentActiveId = preset.id
                            onPresetSelected(preset, lensType)
                            reloadData()
                            adapter.notifyDataSetChanged()
                            dialog.dismiss()
                        }
                        holder.badgesRow.addView(lensBadge)
                    }
                    val evStr = "${ScenePresetResolver.formatEvStops(preset.captureConfig.evStops)} EV"
                    holder.badgesRow.addView(createMetaBadge(evStr))
                    val rawStr = context.getString(
                        if (preset.captureConfig.saveRaw == true) R.string.preset_raw_required else R.string.preset_raw_optional
                    )
                    holder.badgesRow.addView(createMetaBadge(rawStr))
                    if (!preset.compositionTemplateId.isNullOrBlank()) {
                        holder.badgesRow.addView(createMetaBadge(context.getString(R.string.preset_badge_has_guide), accent = isSelected))
                    }
                }

                holder.card.setOnClickListener {
                    currentActiveId = preset.id
                    onPresetSelected(preset, null)
                    reloadData()
                    adapter.notifyDataSetChanged()
                    dialog.dismiss()
                }

                holder.card.setOnLongClickListener {
                    val name = preset.resolveName(context)
                    if (onEditPresetRequested != null) {
                        if (preset.isBuiltIn) {
                            MaterialAlertDialogBuilder(context)
                                .setTitle(name)
                                .setItems(arrayOf(context.getString(R.string.preset_action_duplicate))) { _, _ ->
                                    dialog.dismiss()
                                    onEditPresetRequested(preset)
                                }
                                .setNegativeButton(android.R.string.cancel, null)
                                .show()
                        } else {
                            MaterialAlertDialogBuilder(context)
                                .setTitle(name)
                                .setItems(
                                    arrayOf(
                                        context.getString(R.string.preset_action_edit),
                                        context.getString(R.string.btn_delete)
                                    )
                                ) { _, which ->
                                    if (which == 0) {
                                        dialog.dismiss()
                                        onEditPresetRequested(preset)
                                    } else {
                                        MaterialAlertDialogBuilder(context)
                                            .setTitle(R.string.preset_delete_confirm_title)
                                            .setMessage(context.getString(R.string.preset_delete_confirm_msg, name))
                                            .setPositiveButton(android.R.string.ok) { _, _ ->
                                                val wasActive = currentActiveId == preset.id
                                                presetRepository.deleteCustomPreset(preset.id)
                                                if (wasActive) {
                                                    currentActiveId = null
                                                    onPresetCleared()
                                                }
                                                reloadData()
                                                adapter.notifyDataSetChanged()
                                            }
                                            .setNegativeButton(android.R.string.cancel, null)
                                            .show()
                                    }
                                }
                                .setNegativeButton(android.R.string.cancel, null)
                                .show()
                        }
                        return@setOnLongClickListener true
                    }

                    if (preset.isBuiltIn) return@setOnLongClickListener false
                    MaterialAlertDialogBuilder(context)
                        .setTitle(R.string.preset_delete_confirm_title)
                        .setMessage(context.getString(R.string.preset_delete_confirm_msg, name))
                        .setPositiveButton(android.R.string.ok) { _, _ ->
                            val wasActive = currentActiveId == preset.id
                            presetRepository.deleteCustomPreset(preset.id)
                            if (wasActive) {
                                currentActiveId = null
                                onPresetCleared()
                            }
                            reloadData()
                            adapter.notifyDataSetChanged()
                        }
                        .setNegativeButton(android.R.string.cancel, null)
                        .show()
                    true
                }
            }
        }
        recyclerView.adapter = adapter

        offButton.setOnClickListener {
            currentActiveId = null
            onPresetCleared()
            reloadData()
            adapter.notifyDataSetChanged()
            dialog.dismiss()
        }

        saveButton.setOnClickListener {
            val saved = onSaveCurrentRequested?.invoke()
            if (saved != null) {
                currentActiveId = saved.id
                currentCategory = ScenePresetCategory.CUSTOM
                updateCategoryChipsUi()
                reloadData()
                adapter.notifyDataSetChanged()
            }
        }

        fun toggleScope(transform: (PresetApplyScope) -> PresetApplyScope) {
            currentScope = transform(currentScope)
            presetRepository.setApplyScope(currentScope)
            refreshScopeUi()
            currentActiveId?.let { id ->
                presetRepository.getPresetById(id)?.let { active ->
                    onPresetSelected(active, null)
                }
            }
        }

        scopeLensBtn.setOnClickListener { toggleScope { it.copy(applyLens = !it.applyLens) } }
        scopeExposureBtn.setOnClickListener { toggleScope { it.copy(applyExposureAndRaw = !it.applyExposureAndRaw) } }
        scopeColorBtn.setOnClickListener { toggleScope { it.copy(applyColor = !it.applyColor) } }
        scopeCompositionBtn.setOnClickListener { toggleScope { it.copy(applyComposition = !it.applyComposition) } }

        updateCategoryChipsUi()
        refreshScopeUi()
        reloadData()

        dialog.setContentView(rootLayout)
        dialog.window?.let { window ->
            window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            WindowCompat.setDecorFitsSystemWindows(window, false)
        }
        dialog.setOnShowListener {
            val sheet = dialog.findViewById<FrameLayout>(com.google.android.material.R.id.design_bottom_sheet)
            if (sheet != null) {
                val behavior = BottomSheetBehavior.from(sheet)
                behavior.skipCollapsed = true
                behavior.state = BottomSheetBehavior.STATE_EXPANDED
            }
        }
        dialog.show()
        return dialog
    }
}
