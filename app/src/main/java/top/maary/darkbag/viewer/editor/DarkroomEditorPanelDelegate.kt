package top.maary.darkbag.viewer.editor

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import top.maary.darkbag.R
import top.maary.darkbag.databinding.FragmentImageViewerBinding
import top.maary.darkbag.models.ColorLook
import top.maary.darkbag.models.ColorLookCapabilities
import top.maary.darkbag.models.EditConfig
import top.maary.darkbag.models.toColorLook
import top.maary.darkbag.models.ImageGroup
import top.maary.darkbag.ui.CameraBentoDeckView
import top.maary.darkbag.ui.ColorRecipeBottomSheet
import top.maary.darkbag.utils.LutManager

/**
 * 暗房调节面板视图委托 (DarkroomEditorPanelDelegate).
 * 封装暗房调节面板、滑块监听、效果按钮遥测同步、半格选区高亮反馈以及 LUT 胶囊弹窗/底部调色盘的交互分发。
 * 遵循 Invariant 4 (零 UI 阻塞与 MVI 架构) 与 Invariant 5 (Bento Matrix & Porcelain 胶囊设计)。
 */
class DarkroomEditorPanelDelegate(
    private val binding: FragmentImageViewerBinding,
    private val viewModel: DarkroomEditorViewModel,
    private val layoutInflater: LayoutInflater,
    private val lifecycleScope: CoroutineScope,
    private val ensureDngBytesLoaded: suspend () -> Unit,
    private val onMarkAdjusted: () -> Unit,
    private val onViewportPaddingRequested: () -> Unit,
    private val onEditStateChanged: (isEditing: Boolean, isAdjusted: Boolean) -> Unit,
    private val onBackPressedCallbackStateChanged: () -> Unit,
    private val onShowRecipeMenu: () -> Unit = {},
    private val onHalfFrameOverlayChanged: (active: Boolean, isTopBottom: Boolean, selectedIndex: Int) -> Unit = { _, _, _ -> },
    private val fragmentManager: androidx.fragment.app.FragmentManager? = null
) {

    private var editorController: DarkroomEditorController? = null
    var userExplicitlyChangedLog: Boolean = false

    fun setup() {
        val controller = DarkroomEditorController(
            binding = binding,
            viewModel = viewModel,
            onViewportPaddingRequested = onViewportPaddingRequested,
            onEditStateChanged = onEditStateChanged,
            onHalfFrameOverlayChanged = onHalfFrameOverlayChanged
        )
        controller.setup()
        editorController = controller

        binding.touchOverlay.setOnClickListener {
            dismissPillPopup()
        }

        binding.btnTimestamp.setOnClickListener {
            lifecycleScope.launch {
                ensureDngBytesLoaded()
                viewModel.processIntent(DarkroomEditorUserIntent.ToggleTimestamp)
                onMarkAdjusted()
            }
        }

        binding.btnFlare.setOnClickListener {
            lifecycleScope.launch {
                ensureDngBytesLoaded()
                val current = viewModel.uiState.value.activeConfig
                val nextFlare = when (current?.flareType) {
                    -1 -> 1
                    1 -> 2
                    2 -> -1
                    else -> 1
                }
                viewModel.processIntent(DarkroomEditorUserIntent.SetFlareType(nextFlare))
                onMarkAdjusted()
            }
        }

        binding.btnSwap.setOnClickListener {
            lifecycleScope.launch {
                ensureDngBytesLoaded()
                viewModel.processIntent(DarkroomEditorUserIntent.ToggleSwap)
                onMarkAdjusted()
            }
        }

        binding.btnEditRecipe.setOnClickListener {
            onShowRecipeMenu()
        }

        binding.btnEditPreset.setOnClickListener {
            showPresetMenu()
        }

        binding.btnFilmStockChip.setOnClickListener {
            val fm = fragmentManager ?: return@setOnClickListener
            val ctx = binding.root.context
            val current = viewModel.uiState.value.activeConfig?.filmRecipe ?: top.maary.darkbag.models.FilmRecipe()
            val options = top.maary.darkbag.models.FilmStock.entries.map { ctx.getString(it.labelResId()) }
            top.maary.darkbag.ui.BentoSelectionBottomSheet.show(
                fragmentManager = fm,
                title = ctx.getString(R.string.recipe_section_film_stock),
                options = options,
                selectedIndex = current.stock.index
            ) { idx ->
                val stock = top.maary.darkbag.models.FilmStock.fromIndex(idx)
                lifecycleScope.launch {
                    ensureDngBytesLoaded()
                    viewModel.processIntent(DarkroomEditorUserIntent.SetFilmRecipe(current.copy(stock = stock)))
                    onMarkAdjusted()
                }
            }
        }
    }

    fun showPresetMenu() {
        val ctx = binding.root.context
        top.maary.darkbag.ui.ScenePresetBottomSheet.show(
            context = ctx,
            presetRepository = top.maary.darkbag.repository.ScenePresetRepository.getInstance(ctx),
            activePresetId = null,
            isDarkroomMode = true,
            onPresetSelected = { preset, _ ->
                lifecycleScope.launch {
                    ensureDngBytesLoaded()
                    viewModel.processIntent(DarkroomEditorUserIntent.ApplyScenePreset(preset))
                    onMarkAdjusted()
                }
            }
        )
    }

    fun render(state: DarkroomEditorUiState) {
        editorController?.render(state)
        updateEditUi(state.activeConfig, state.isAdjusted)
    }

    fun updateEditUi(config: EditConfig?, isAdjusted: Boolean) {
        val ctx = binding.root.context
        val look = config?.toColorLook() ?: ColorLook.Standard()
        val badge = look.toBentoBadge(ctx)

        binding.btn3dLut.text = CameraBentoDeckView.formatProTelemetry(
            label = badge.compactHeader,
            value = badge.compactValue,
            isTabActive = false,
            isValueManual = badge.isActive,
            context = ctx
        )
        binding.btnAdjustTofu.text = CameraBentoDeckView.formatProTelemetry(
            label = ctx.getString(R.string.viewer_bento_adjust),
            value = ctx.getString(if (isAdjusted) R.string.viewer_bento_edited else R.string.viewer_bento_light_color),
            isTabActive = false,
            isValueManual = isAdjusted,
            context = ctx
        )
        binding.btnEditRecipe.text = CameraBentoDeckView.formatProTelemetry(
            label = if (look is ColorLook.ModernFilm) badge.compactHeader else ctx.getString(R.string.color_look_label),
            value = badge.compactValue,
            isTabActive = false,
            isValueManual = badge.isActive,
            context = ctx
        )
        if (look is ColorLook.ModernFilm) {
            binding.btnFilmStockChip.text = badge.compactValue
        }
        binding.btnSeparateDng.text = CameraBentoDeckView.formatProTelemetry(
            label = ctx.getString(R.string.hf_split_label),
            value = ctx.getString(R.string.hf_split_value),
            isTabActive = false,
            isValueManual = false,
            context = ctx
        )

        val activeLayout = config?.hfLayout
        val isTB = activeLayout == "TB" || activeLayout?.contains("top", ignoreCase = true) == true
        if (config != null) {
            updateEffectsButtons(config, isTB)
        }
    }

    fun updateEffectsButtons(config: EditConfig, isTB: Boolean) {
        val ctx = binding.root.context
        val density = ctx.resources.displayMetrics.density
        val restingSurface = com.google.android.material.color.MaterialColors.getColor(
            binding.root, com.google.android.material.R.attr.colorSurface, android.graphics.Color.WHITE
        )
        val restingInk = com.google.android.material.color.MaterialColors.getColor(
            binding.root, com.google.android.material.R.attr.colorOnSurface, android.graphics.Color.BLACK
        )
        val iconRes = when (config.flareType) {
            1 -> R.drawable.ic_flare_side
            2 -> R.drawable.ic_flare_corner
            else -> R.drawable.ic_flare_none
        }

        fun applyEffectTileStyle(
            btn: MaterialButton,
            active: Boolean,
            activeContainerAttr: Int,
            activeOnContainerAttr: Int,
            activeStrokeAttr: Int
        ) {
            btn.isSelected = active
            btn.alpha = 1.0f
            top.maary.darkbag.ui.bento.M3ExpressiveMotion.applyBentoButtonShape(btn, isActive = active)
            if (active) {
                val bg = com.google.android.material.color.MaterialColors.getColor(binding.root, activeContainerAttr, restingSurface)
                val fg = com.google.android.material.color.MaterialColors.getColor(binding.root, activeOnContainerAttr, restingInk)
                val stroke = com.google.android.material.color.MaterialColors.getColor(binding.root, activeStrokeAttr, fg)
                btn.backgroundTintList = android.content.res.ColorStateList.valueOf(bg)
                btn.setTextColor(fg)
                btn.iconTint = android.content.res.ColorStateList.valueOf(fg)
                btn.strokeColor = android.content.res.ColorStateList.valueOf(stroke)
                btn.strokeWidth = (1.5f * density).toInt()
            } else {
                btn.backgroundTintList = android.content.res.ColorStateList.valueOf(restingSurface)
                btn.setTextColor(restingInk)
                btn.iconTint = android.content.res.ColorStateList.valueOf(restingInk)
                btn.strokeWidth = 0
            }
        }

        binding.btnTimestamp.text = CameraBentoDeckView.formatProTelemetry(
            label = ctx.getString(R.string.hf_date_label),
            value = ctx.getString(if (config.showTimestamp) R.string.hf_state_on else R.string.hf_state_off),
            isTabActive = config.showTimestamp,
            isValueManual = config.showTimestamp,
            context = ctx
        )
        applyEffectTileStyle(
            btn = binding.btnTimestamp,
            active = config.showTimestamp,
            activeContainerAttr = com.google.android.material.R.attr.colorTertiaryContainer,
            activeOnContainerAttr = com.google.android.material.R.attr.colorOnTertiaryContainer,
            activeStrokeAttr = com.google.android.material.R.attr.colorTertiary
        )

        val flareActive = config.flareType != -1
        val flareSub = ctx.getString(
            when (config.flareType) {
                1 -> R.string.hf_flare_leak_1
                2 -> R.string.hf_flare_leak_2
                else -> R.string.hf_state_off
            }
        )
        binding.btnFlare.text = CameraBentoDeckView.formatProTelemetry(
            label = ctx.getString(R.string.hf_flare_label),
            value = flareSub,
            isTabActive = flareActive,
            isValueManual = flareActive,
            context = ctx
        )
        binding.btnFlare.setIconResource(iconRes)
        applyEffectTileStyle(
            btn = binding.btnFlare,
            active = flareActive,
            activeContainerAttr = com.google.android.material.R.attr.colorSecondaryContainer,
            activeOnContainerAttr = com.google.android.material.R.attr.colorOnSecondaryContainer,
            activeStrokeAttr = com.google.android.material.R.attr.colorSecondary
        )

        binding.btnSwap.text = CameraBentoDeckView.formatProTelemetry(
            label = ctx.getString(R.string.hf_swap_label),
            value = ctx.getString(if (isTB) R.string.hf_swap_tb else R.string.hf_swap_sbs),
            isTabActive = config.isSwapped,
            isValueManual = config.isSwapped,
            context = ctx
        )
        binding.btnSwap.setIconResource(if (isTB) R.drawable.ic_swap_vert else R.drawable.ic_swap_horiz)
        applyEffectTileStyle(
            btn = binding.btnSwap,
            active = config.isSwapped,
            activeContainerAttr = com.google.android.material.R.attr.colorPrimaryContainer,
            activeOnContainerAttr = com.google.android.material.R.attr.colorOnPrimaryContainer,
            activeStrokeAttr = android.R.attr.colorPrimary
        )
    }

    fun showLutMenu(currentGroup: ImageGroup) {
        val context = binding.root.context
        val lutManager = LutManager(context)
        val activeConfig = viewModel.uiState.value.activeConfig ?: currentGroup.editConfig
        val activeLook = activeConfig?.toColorLook() ?: ColorLook.Standard()
        val baselineLog = currentGroup.editConfig?.log ?: activeLook.toLegacyLogAndLut().first

        ColorRecipeBottomSheet.show(
            context = context,
            lutManager = lutManager,
            initialLook = activeLook,
            baselineLog = baselineLog,
            userExplicitlySelectedLog = userExplicitlyChangedLog,
            persistToPrefs = false,
            capabilities = ColorLookCapabilities(allowFilm = !currentGroup.isRawVideo && currentGroup.rawVideoUri == null),
            onLogExplicitlyChanged = { explicitlyChanged ->
                userExplicitlyChangedLog = explicitlyChanged
            }
        ) { selectedLook ->
            lifecycleScope.launch {
                ensureDngBytesLoaded()
                viewModel.processIntent(DarkroomEditorUserIntent.SetColorLook(selectedLook))
                onMarkAdjusted()
            }
        }
    }

    fun showPillPopup(items: List<Pair<String, Boolean>>, autoDismiss: Boolean = true, onSelected: (String, Int) -> Unit) {
        val container = binding.lutListContainer
        val rv = binding.lutList

        binding.touchOverlay.visibility = View.VISIBLE
        container.visibility = View.VISIBLE
        rv.layoutManager = LinearLayoutManager(binding.root.context)
        rv.adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            inner class PillViewHolder(val btn: MaterialButton) : RecyclerView.ViewHolder(btn)

            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
                val btn = layoutInflater.inflate(R.layout.item_popup_pill, parent, false) as MaterialButton
                return PillViewHolder(btn)
            }

            override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
                val pillHolder = holder as PillViewHolder
                val (title, isEnabled) = items[position]
                pillHolder.btn.text = title
                pillHolder.btn.isEnabled = isEnabled
                pillHolder.btn.alpha = if (isEnabled) 1.0f else 0.5f
                pillHolder.btn.setOnClickListener {
                    onSelected(title, position)
                    if (autoDismiss) {
                        dismissPillPopup()
                    }
                }
            }
            override fun getItemCount() = items.size
        }
    }

    fun dismissPillPopup(): Boolean {
        val container = binding.lutListContainer
        val isVisible = container.visibility == View.VISIBLE
        if (isVisible) {
            container.visibility = View.GONE
            binding.touchOverlay.visibility = View.GONE
            onBackPressedCallbackStateChanged()
            return true
        }
        return false
    }

    fun enterEditMode(group: ImageGroup? = null) {
        lifecycleScope.launch {
            ensureDngBytesLoaded()
            binding.viewerBentoDeck.visibility = View.GONE
            val (b1, b2) = viewModel.getCachedDngBytes()
            val targetGroup = group ?: viewModel.uiState.value.originalConfig?.let {
                // Use active or provided group
                null
            }
            if (group != null) {
                viewModel.processIntent(DarkroomEditorUserIntent.EnterEditMode(group, b1, b2))
            }
        }
    }

    fun enterEditModeWithGroup(group: ImageGroup, bytes1: ByteArray?, bytes2: ByteArray?) {
        binding.viewerBentoDeck.visibility = View.GONE
        viewModel.processIntent(DarkroomEditorUserIntent.EnterEditMode(group, bytes1, bytes2))
    }

    fun exitEditMode(apply: Boolean) {
        viewModel.processIntent(DarkroomEditorUserIntent.ExitEditMode(apply))
    }

    fun selectAdjustmentTab(index: Int) {
        viewModel.processIntent(DarkroomEditorUserIntent.SelectTab(index))
    }

    fun onDestroy() {
        editorController = null
    }
}
