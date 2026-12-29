package top.maary.darkbag.ui

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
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
import com.google.android.material.slider.Slider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.maary.darkbag.R
import top.maary.darkbag.composition.CompositionOrientationResolver
import top.maary.darkbag.models.CompositionCategory
import top.maary.darkbag.models.CompositionOrientationPolicy
import top.maary.darkbag.models.CompositionOverlayMode
import top.maary.darkbag.models.CompositionTemplate
import top.maary.darkbag.repository.CompositionTemplateRepository
import top.maary.darkbag.utils.LensType
import java.io.File
import kotlin.math.roundToInt

/**
 * Material 3 Expressive Bento Modal BottomSheet for selecting photography Composition Templates
 * (geometric grids, portrait posing guides, still-life placement guides, and reference overlays).
 */
object CompositionTemplateBottomSheet {

    private class MaxHeightRecyclerView(context: Context) : RecyclerView(context) {
        var maxHeightPx: Int = (context.resources.displayMetrics.heightPixels * 0.46).toInt()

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
        repository: CompositionTemplateRepository,
        activeTemplateId: String?,
        initialOpacity: Float,
        initialMirrored: Boolean,
        onTemplateSelected: (CompositionTemplate) -> Unit,
        onTemplateCleared: () -> Unit,
        onOpacityChanged: (Float) -> Unit,
        onMirrorToggled: (Boolean) -> Unit,
        onToggleEdgeTrace: (CompositionTemplate, Boolean) -> Unit,
        onAdjustReferenceRequested: (CompositionTemplate) -> Unit,
        onImportReferenceRequested: () -> Unit,
        onTemplateDeleted: (String) -> Unit
    ): BottomSheetDialog {
        val dialog = BottomSheetDialog(context)
        val density = context.resources.displayMetrics.density

        var currentActiveId = activeTemplateId
        var currentCategory = CompositionCategory.ALL
        var currentOpacity = initialOpacity.coerceIn(0.15f, 0.90f)
        var currentMirrored = initialMirrored
        var displayedTemplates: List<CompositionTemplate> = emptyList()
        val thumbCache = HashMap<String, Bitmap>()
        val sheetScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        var isDismissed = false
        val pendingEdgeOverrides = HashMap<String, Boolean>()
        val deletedIds = HashSet<String>()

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
            text = context.getString(R.string.composition_sheet_title)
            textSize = 16f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(colorOnSurface)
        }
        headerLayout.addView(titleView)

        val offButton = MaterialButton(
            context, null, com.google.android.material.R.attr.materialButtonTonalStyle
        ).apply {
            text = context.getString(R.string.composition_action_off)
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
            visibility = if (currentActiveId != null) View.VISIBLE else View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                (32 * density).roundToInt()
            ).apply {
                marginEnd = (6 * density).roundToInt()
            }
        }
        headerLayout.addView(offButton)

        val importButton = MaterialButton(
            context, null, com.google.android.material.R.attr.materialButtonTonalStyle
        ).apply {
            text = context.getString(R.string.composition_action_import)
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
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                (32 * density).roundToInt()
            )
            setOnClickListener {
                dialog.dismiss()
                onImportReferenceRequested()
            }
        }
        headerLayout.addView(importButton)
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

        // Grid
        val recyclerView = MaxHeightRecyclerView(context).apply {
            layoutManager = GridLayoutManager(context, 2)
            clipToPadding = false
            setPadding((12 * density).roundToInt(), (2 * density).roundToInt(), (12 * density).roundToInt(), (8 * density).roundToInt())
        }
        rootLayout.addView(recyclerView)

        val emptyView = TextView(context).apply {
            text = context.getString(R.string.composition_empty_reference)
            textSize = 12f
            setTextColor(colorOnSurfaceVariant)
            gravity = Gravity.CENTER
            setPadding((24 * density).roundToInt(), (24 * density).roundToInt(), (24 * density).roundToInt(), (24 * density).roundToInt())
            visibility = View.GONE
        }
        rootLayout.addView(emptyView)

        // Active Controls Footer
        val footerContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((16 * density).roundToInt(), (6 * density).roundToInt(), (16 * density).roundToInt(), (4 * density).roundToInt())
            visibility = if (currentActiveId != null) View.VISIBLE else View.GONE
        }

        val opacityRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val opacityLabel = TextView(context).apply {
            text = context.getString(R.string.composition_opacity_label)
            textSize = 12f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(colorOnSurfaceVariant)
        }
        val opacitySlider = Slider(context).apply {
            valueFrom = 0.15f
            valueTo = 0.90f
            stepSize = 0.05f
            value = currentOpacity
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = (10 * density).roundToInt()
            }
            addOnChangeListener { _, value, fromUser ->
                if (fromUser) {
                    currentOpacity = value
                    onOpacityChanged(value)
                }
            }
        }
        opacityRow.addView(opacityLabel)
        opacityRow.addView(opacitySlider)
        footerContainer.addView(opacityRow)

        val actionChipsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = (4 * density).roundToInt()
            }
        }

        fun buildActionChip(label: String): MaterialButton = MaterialButton(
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
            minHeight = (32 * density).roundToInt()
            minimumHeight = (32 * density).roundToInt()
            setPadding((12 * density).roundToInt(), 0, (12 * density).roundToInt(), 0)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                (32 * density).roundToInt()
            ).apply {
                marginEnd = (6 * density).roundToInt()
            }
        }

        val mirrorBtn = buildActionChip(context.getString(R.string.composition_action_mirror))
        val edgeToggleBtn = buildActionChip(context.getString(R.string.composition_action_edge))
        val adjustBtn = buildActionChip(context.getString(R.string.composition_action_adjust))
        actionChipsRow.addView(mirrorBtn)
        actionChipsRow.addView(edgeToggleBtn)
        actionChipsRow.addView(adjustBtn)
        footerContainer.addView(actionChipsRow)
        rootLayout.addView(footerContainer)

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

        fun resolveWithLocalState(tpl: CompositionTemplate): CompositionTemplate {
            val overrideEdge = pendingEdgeOverrides[tpl.id]
            val cfg = tpl.referenceConfig
            return if (overrideEdge != null && cfg != null && cfg.edgeTraceEnabled != overrideEdge) {
                tpl.copy(referenceConfig = cfg.copy(edgeTraceEnabled = overrideEdge))
            } else {
                tpl
            }
        }

        fun refreshFooterUi() {
            val active = repository.getTemplateById(currentActiveId)?.takeUnless { it.id in deletedIds }
                ?.let(::resolveWithLocalState)
            footerContainer.visibility = if (active != null) View.VISIBLE else View.GONE
            offButton.visibility = if (active != null) View.VISIBLE else View.GONE
            if (active == null) return

            mirrorBtn.visibility = if (active.supportsMirror) View.VISIBLE else View.GONE
            styleTogglePill(mirrorBtn, currentMirrored)

            val isRef = active.overlayMode == CompositionOverlayMode.REFERENCE_IMAGE
            edgeToggleBtn.visibility = if (isRef) View.VISIBLE else View.GONE
            adjustBtn.visibility = if (isRef) View.VISIBLE else View.GONE
            if (isRef) {
                val edgeOn = active.referenceConfig?.edgeTraceEnabled == true
                edgeToggleBtn.text = context.getString(
                    if (edgeOn) R.string.composition_action_edge else R.string.composition_action_photo
                )
                styleTogglePill(edgeToggleBtn, edgeOn)
                styleTogglePill(adjustBtn, false)
            }
        }

        fun bindThumbAsync(thumbView: CompositionThumbnailView, tpl: CompositionTemplate) {
            if (tpl.overlayMode != CompositionOverlayMode.REFERENCE_IMAGE) {
                thumbView.tag = null
                thumbView.previewBitmap = null
                return
            }
            val path = tpl.referenceConfig?.let {
                if (it.edgeTraceEnabled && !it.edgeTracePath.isNullOrBlank()) it.edgeTracePath else it.imagePath
            }
            if (path.isNullOrBlank()) {
                thumbView.tag = null
                thumbView.previewBitmap = null
                return
            }
            val key = "${tpl.id}:$path"
            thumbView.tag = key
            val cached = thumbCache[key]
            if (cached != null && !cached.isRecycled) {
                thumbView.previewBitmap = cached
                return
            }
            thumbView.previewBitmap = null
            sheetScope.launch {
                val decoded = withContext(Dispatchers.IO) {
                    val file = File(path)
                    if (!file.exists()) return@withContext null
                    runCatching {
                        val opts = BitmapFactory.Options().apply { inSampleSize = 4 }
                        BitmapFactory.decodeFile(file.absolutePath, opts)
                    }.getOrNull()
                }
                if (isDismissed || tpl.id in deletedIds) {
                    decoded?.let { if (!it.isRecycled) it.recycle() }
                    return@launch
                }
                if (decoded != null) {
                    val old = thumbCache.put(key, decoded)
                    if (old != null && old !== decoded && !old.isRecycled) {
                        old.recycle()
                    }
                    if (thumbView.tag == key) {
                        thumbView.previewBitmap = decoded
                    }
                }
            }
        }

        fun evictThumbsForTemplate(templateId: String) {
            val prefix = "$templateId:"
            val it = thumbCache.entries.iterator()
            while (it.hasNext()) {
                val entry = it.next()
                if (entry.key.startsWith(prefix)) {
                    if (!entry.value.isRecycled) entry.value.recycle()
                    it.remove()
                }
            }
        }

        fun reloadData() {
            val all = repository.getAllTemplates()
                .filterNot { it.id in deletedIds }
                .map(::resolveWithLocalState)
            displayedTemplates = if (currentCategory == CompositionCategory.ALL) {
                all
            } else {
                all.filter { it.category == currentCategory }
            }
            emptyView.visibility = if (displayedTemplates.isEmpty()) View.VISIBLE else View.GONE
            recyclerView.visibility = if (displayedTemplates.isEmpty()) View.GONE else View.VISIBLE
            refreshFooterUi()
        }

        lateinit var adapter: RecyclerView.Adapter<*>

        fun updateCategoryChipsUi() {
            for (i in 0 until categoryContainer.childCount) {
                val btn = categoryContainer.getChildAt(i) as? MaterialButton ?: continue
                val cat = btn.tag as? CompositionCategory ?: continue
                styleTogglePill(btn, cat == currentCategory)
            }
        }

        val categories = listOf(
            CompositionCategory.ALL to R.string.composition_cat_all,
            CompositionCategory.GEOMETRY to R.string.composition_cat_geometry,
            CompositionCategory.PORTRAIT to R.string.composition_cat_portrait,
            CompositionCategory.STILL_LIFE to R.string.composition_cat_still_life,
            CompositionCategory.ARCHITECTURE to R.string.composition_cat_architecture,
            CompositionCategory.REFERENCE to R.string.composition_cat_reference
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

        class TemplateViewHolder(
            val card: MaterialCardView,
            val thumbView: CompositionThumbnailView,
            val nameView: TextView,
            val badgesRow: com.google.android.material.chip.ChipGroup,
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
            textSize = 10f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(if (accent) colorOnPrimaryContainer else colorOnSurfaceVariant)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 6f * density
                setColor(if (accent) colorPrimaryContainer else colorSurfaceContainerHigh)
            }
            setPadding((5 * density).roundToInt(), (1.5f * density).roundToInt(), (5 * density).roundToInt(), (1.5f * density).roundToInt())
            layoutParams = ViewGroup.MarginLayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        adapter = object : RecyclerView.Adapter<TemplateViewHolder>() {
            override fun getItemCount(): Int = displayedTemplates.size

            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): TemplateViewHolder {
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
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    val p = (8 * density).roundToInt()
                    setPadding(p, p, p, p)
                }
                val thumbView = CompositionThumbnailView(parent.context).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        (44 * density).roundToInt(),
                        (58 * density).roundToInt()
                    ).apply {
                        marginEnd = (8 * density).roundToInt()
                    }
                }
                val textCol = LinearLayout(parent.context).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                }
                val nameView = TextView(parent.context).apply {
                    textSize = 12.5f
                    setTypeface(typeface, Typeface.BOLD)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setTextColor(colorOnSurface)
                }
                val badgesRow = com.google.android.material.chip.ChipGroup(parent.context).apply {
                    isSingleLine = false
                    chipSpacingHorizontal = (4 * density).roundToInt()
                    chipSpacingVertical = (3 * density).roundToInt()
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply {
                        topMargin = (3 * density).roundToInt()
                        bottomMargin = (3 * density).roundToInt()
                    }
                }
                val tipView = TextView(parent.context).apply {
                    textSize = 10.5f
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                    setTextColor(colorOnSurfaceVariant)
                }
                textCol.addView(nameView)
                textCol.addView(badgesRow)
                textCol.addView(tipView)
                content.addView(thumbView)
                content.addView(textCol)
                card.addView(content)
                return TemplateViewHolder(card, thumbView, nameView, badgesRow, tipView)
            }

            override fun onBindViewHolder(holder: TemplateViewHolder, position: Int) {
                val tpl = displayedTemplates[position]
                val isSelected = tpl.id == currentActiveId

                holder.thumbView.template = tpl
                bindThumbAsync(holder.thumbView, tpl)
                holder.nameView.text = tpl.resolveName(context)
                holder.tipView.text = tpl.resolveTip(context)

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
                val effectivePolicy = CompositionOrientationResolver.resolveEffectivePolicy(
                    tpl.orientationPolicy,
                    tpl.referenceConfig?.aspectRatio
                )
                val orientationLabel = when (effectivePolicy) {
                    CompositionOrientationPolicy.PORTRAIT_ONLY ->
                        context.getString(R.string.composition_orient_portrait)
                    CompositionOrientationPolicy.LANDSCAPE_ONLY ->
                        context.getString(R.string.composition_orient_landscape)
                    CompositionOrientationPolicy.AUTO_ROTATE,
                    CompositionOrientationPolicy.MATCH_REFERENCE_ASPECT ->
                        context.getString(R.string.composition_orient_auto)
                }
                holder.badgesRow.addView(createMetaBadge(orientationLabel))
                tpl.angleGuidance?.let { ang ->
                    val label = "${ang.targetPitchDeg.roundToInt()}°"
                    holder.badgesRow.addView(createMetaBadge(label, accent = isSelected))
                }
                tpl.recommendedLensTypes.firstOrNull()?.let { lens ->
                    holder.badgesRow.addView(createMetaBadge(lensShortLabel(lens)))
                }
                if (tpl.overlayMode == CompositionOverlayMode.REFERENCE_IMAGE) {
                    val modeRes = if (tpl.referenceConfig?.edgeTraceEnabled == true) {
                        R.string.composition_action_edge
                    } else {
                        R.string.composition_action_photo
                    }
                    holder.badgesRow.addView(createMetaBadge(context.getString(modeRes), accent = isSelected))
                }
                holder.badgesRow.visibility = if (holder.badgesRow.childCount > 0) View.VISIBLE else View.GONE

                holder.card.setOnClickListener {
                    currentActiveId = tpl.id
                    onTemplateSelected(tpl)
                    reloadData()
                    adapter.notifyDataSetChanged()
                }

                holder.card.setOnLongClickListener {
                    if (tpl.isBuiltIn) return@setOnLongClickListener false
                    val name = tpl.resolveName(context)
                    MaterialAlertDialogBuilder(context)
                        .setTitle(R.string.composition_delete_confirm_title)
                        .setMessage(context.getString(R.string.composition_delete_confirm_msg, name))
                        .setPositiveButton(R.string.btn_delete) { _, _ ->
                            val wasActive = currentActiveId == tpl.id
                            deletedIds.add(tpl.id)
                            evictThumbsForTemplate(tpl.id)
                            if (wasActive) {
                                currentActiveId = null
                                onTemplateCleared()
                            }
                            onTemplateDeleted(tpl.id)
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
            onTemplateCleared()
            reloadData()
            adapter.notifyDataSetChanged()
            dialog.dismiss()
        }

        mirrorBtn.setOnClickListener {
            currentMirrored = !currentMirrored
            onMirrorToggled(currentMirrored)
            refreshFooterUi()
        }

        edgeToggleBtn.setOnClickListener {
            val active = repository.getTemplateById(currentActiveId)?.takeUnless { it.id in deletedIds }
                ?.let(::resolveWithLocalState) ?: return@setOnClickListener
            val nextEdge = !(active.referenceConfig?.edgeTraceEnabled ?: true)
            pendingEdgeOverrides[active.id] = nextEdge
            onToggleEdgeTrace(active, nextEdge)
            reloadData()
            adapter.notifyDataSetChanged()
        }

        adjustBtn.setOnClickListener {
            val active = repository.getTemplateById(currentActiveId)?.takeUnless { it.id in deletedIds }
                ?.let(::resolveWithLocalState) ?: return@setOnClickListener
            dialog.dismiss()
            onAdjustReferenceRequested(active)
        }

        updateCategoryChipsUi()
        reloadData()

        dialog.setOnDismissListener {
            isDismissed = true
            sheetScope.cancel()
            thumbCache.values.forEach { if (!it.isRecycled) it.recycle() }
            thumbCache.clear()
        }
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
