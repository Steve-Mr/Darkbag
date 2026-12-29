package top.maary.darkbag.camera.delegate

import android.content.res.ColorStateList
import android.graphics.Color
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors
import top.maary.darkbag.R
import top.maary.darkbag.repository.SettingsRepository
import top.maary.darkbag.ui.CameraBentoDeckView
import top.maary.darkbag.ui.ProDialWheelView
import top.maary.darkbag.viewmodel.CameraUiTier
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Manages Bento camera tier switching (P&S / FILM / PRO),
 * manual parameter pills, Level 3 dial wheel interactions, and PRO telemetry.
 */
class CameraTierController(
    private val env: CameraEnvironmentHost,
    private val ui: CameraUiHost,
    private val coordinator: CameraCoordinatorHost
) {
    private val settingsRepository by lazy { SettingsRepository.getInstance(env.hostContext) }

    fun stepEvByDelta(delta: Int) {
        if (delta == 0) return
        val state = env.runtimeState
        val range = state.evRange ?: return
        val nextEv = (state.effectiveEvIndex() + delta).coerceIn(range.lower, range.upper)
        state.currentEvIndex = nextEv
        coordinator.applyCameraControls()
        updateProInfoBar()
        if (activeManualTab == "EV") {
            updateDialPanel()
        }
        val evLabel = ProDialItemFactory.formatEvVal(nextEv, state.aeCompensationStep)
        ui.cameraUiContainerBinding?.root?.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        ui.showTransientScrubHud("EV  $evLabel")
    }

    val activeManualTab: String?
        get() = env.runtimeState.activeManualTab

    fun initManualControls() {
        val binding = ui.cameraUiContainerBinding ?: return
        val state = env.runtimeState
        binding.btnProMode.visibility = View.GONE

        // Dismiss touch overlay
        binding.touchOverlay.setOnClickListener {
            dismissFloatingOverlays()
        }

        state.isMultiCameraManualLinked = settingsRepository.current().multiCameraManualLinked

        // Level 2: Pill Click + Scrub-on-Tile Touch Listeners
        binding.pillFocus.setOnClickListener { toggleManualTab("Focus") }
        binding.pillIso.setOnClickListener { toggleManualTab("ISO") }
        binding.pillShutter.setOnClickListener { toggleManualTab("Shutter") }
        binding.pillWb?.setOnClickListener { toggleManualTab("WB") }
        binding.pillEv.setOnClickListener { toggleManualTab("EV") }
        attachScrubListener(binding.pillFocus, "Focus")
        attachScrubListener(binding.pillIso, "ISO")
        attachScrubListener(binding.pillShutter, "Shutter")
        binding.pillWb?.let { attachScrubListener(it, "WB") }
        attachScrubListener(binding.pillEv, "EV")

        // Multi-Camera Sync Link Button
        binding.btnProLink.setOnClickListener { v ->
            state.isMultiCameraManualLinked = !state.isMultiCameraManualLinked
            settingsRepository.setMultiCameraManualLinked(state.isMultiCameraManualLinked)
            v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK, HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING)
            updateProInfoBar()
        }

        // Dial Wheel Item Selection
        binding.dialWheelView.setOnItemSelectedListener { item, _, fromUser ->
            if (fromUser) {
                handleDialSelection(item)
            }
        }

        // Auto Button
        binding.btnDialAuto.setOnClickListener {
            resetCurrentManualParameter()
        }

        // Focus Extras
        binding.btnFocusNear.setOnClickListener {
            state.currentFocusDistance = state.minFocusDistance
            state.isManualFocus = true
            coordinator.applyCameraControls()
            updateDialPanel()
            updateProInfoBar()
        }

        binding.btnFocusFar.setOnClickListener {
            state.currentFocusDistance = 0.0f
            state.isManualFocus = true
            coordinator.applyCameraControls()
            updateDialPanel()
            updateProInfoBar()
        }

        // WB Preset Extras
        binding.btnWbPresetTungsten.setOnClickListener {
            selectWbPreset(3200)
        }
        binding.btnWbPresetDaylight.setOnClickListener {
            selectWbPreset(5500)
        }
        binding.btnWbPresetCloudy.setOnClickListener {
            selectWbPreset(6500)
        }

        updateProInfoBar()
        updateTierUi()
    }

    fun selectWbPreset(kelvin: Int) {
        val state = env.runtimeState
        state.isManualWb = true
        state.manualWbTempK = kelvin
        coordinator.applyCameraControls()
        updateDialPanel()
        updateProInfoBar()
    }

    fun updateTierUi(tier: CameraUiTier = env.cameraViewModel.uiState.value.uiTier) {
        val binding = ui.cameraUiContainerBinding ?: return
        val spec = CameraBentoDeckView.resolveVisibilitySpec(settingsRepository.current(), tier)
        CameraBentoDeckView.bindTierState(
            binding = binding,
            tier = tier,
            isAnyManual = env.runtimeState.hasAnyManualOverride,
            hasActiveManualTab = activeManualTab != null,
            visibilitySpec = spec
        )
        CameraBentoDeckView.applyDynamicRowHeights(binding)
        top.maary.darkbag.ui.BentoDeckPreviewBinder.applyTierRowHeights(binding, tier, tier == CameraUiTier.FILM && spec.showFilmRow && spec.showLogAndLut && activeManualTab == null)
        updateFocusPeakingState()
    }

    fun toggleManualTab(tab: String) {
        val binding = ui.cameraUiContainerBinding ?: return
        val root = ui.rootViewGroup
        if (root != null) {
            top.maary.darkbag.ui.bento.M3ExpressiveMotion.animateVisibilityTransition(root, durationMs = 240L)
        }
        if (activeManualTab == tab) {
            env.runtimeState.activeManualTab = null
            env.cameraViewModel.setActiveManualTab(null)
            binding.manualControlsRoot.visibility = View.GONE
            binding.touchOverlay.visibility = View.GONE
            updateBentoFolding(isDialOpen = false)
            updateFocusPeakingState()
            updateProInfoBar()
        } else {
            env.runtimeState.activeManualTab = tab
            env.cameraViewModel.setActiveManualTab(tab)
            binding.manualControlsRoot.visibility = View.VISIBLE
            binding.dialPanel.visibility = View.VISIBLE
            binding.touchOverlay.visibility = View.VISIBLE
            updateBentoFolding(isDialOpen = true)
            updateDialPanel()
            updateFocusPeakingState()
            updateProInfoBar()
        }
        ui.notifyFloatingOverlayStateChanged()
    }

    fun dismissFloatingOverlays() {
        val binding = ui.cameraUiContainerBinding ?: return
        if (activeManualTab != null) {
            val root = ui.rootViewGroup
            if (root != null) {
                val transition = android.transition.AutoTransition().apply {
                    duration = 200
                    ordering = android.transition.TransitionSet.ORDERING_TOGETHER
                }
                android.transition.TransitionManager.beginDelayedTransition(root, transition)
            }
            env.runtimeState.activeManualTab = null
            env.cameraViewModel.setActiveManualTab(null)
            binding.manualControlsRoot.visibility = View.GONE
            binding.touchOverlay.visibility = View.GONE
            updateBentoFolding(isDialOpen = false)
            updateFocusPeakingState()
            updateProInfoBar()
        }
        if (binding.lutListContainer.visibility == View.VISIBLE) {
            binding.lutListContainer.visibility = View.GONE
            binding.touchOverlay.visibility = View.GONE
        }
        ui.notifyFloatingOverlayStateChanged()
    }

    fun updateFocusPeakingState() {
        val snapshot = settingsRepository.current()
        val currentTier = env.cameraViewModel.uiState.value.uiTier
        val spec = CameraBentoDeckView.resolveVisibilitySpec(snapshot, currentTier)
        val isBadgeVisible = spec.enableFocusPeaking
        val badge = ui.cameraUiContainerBinding?.btnFocusPeakingBadge

        badge?.visibility = if (isBadgeVisible) View.VISIBLE else View.GONE
        if (isBadgeVisible) {
            val isActive = snapshot.focusPeakingActive
            if (badge != null) {
                CameraBentoDeckView.styleFocusPeakingBadge(badge, isActive)
            }
            env.sessionArbiter.lutProcessor?.setFocusPeakingEnabled(isActive)
        } else {
            env.sessionArbiter.lutProcessor?.setFocusPeakingEnabled(false)
        }
    }

    fun handleDialSelection(item: ProDialWheelView.DialItem) {
        val binding = ui.cameraUiContainerBinding
        val state = env.runtimeState
        when (activeManualTab) {
            "Focus" -> {
                state.currentFocusDistance = item.rawValue.toFloat()
                state.isManualFocus = true
                binding?.tvDialTargetValue?.text = formatFocusDist(state.currentFocusDistance)
                updateFocusPeakingState()
            }
            "ISO" -> {
                state.currentIso = item.rawValue.toInt()
                state.isManualIso = true
                binding?.tvDialTargetValue?.text = "${state.currentIso}"
            }
            "Shutter" -> {
                state.currentExposureTime = item.rawValue.toLong()
                state.isManualShutter = true
                binding?.tvDialTargetValue?.text = formatShutterTime(state.currentExposureTime)
            }
            "WB" -> {
                if (item.rawValue == 0.0 || item.id == "AUTO") {
                    state.isManualWb = false
                    binding?.tvDialTargetValue?.text = "AUTO (${state.liveWbTempK}K)"
                } else {
                    state.isManualWb = true
                    state.manualWbTempK = item.rawValue.toInt()
                    val presetName = ProDialItemFactory.getWbPresetName(state.manualWbTempK, binding?.root?.context ?: env.hostContext)
                    binding?.tvDialTargetValue?.text = if (presetName != null) "${state.manualWbTempK}K ($presetName)" else "${state.manualWbTempK}K"
                }
                updateWbPresetChipsStyle()
            }
            "EV" -> {
                state.currentEvIndex = item.rawValue.toInt()
                binding?.tvDialTargetValue?.text = ProDialItemFactory.formatEvVal(state.currentEvIndex, state.aeCompensationStep)
            }
        }
        coordinator.applyCameraControls()
        updateProInfoBar()
    }

    fun resetCurrentManualParameter() {
        val state = env.runtimeState
        when (activeManualTab) {
            "Focus" -> {
                state.isManualFocus = false
                state.focusMeteringRegion = null
                updateFocusPeakingState()
            }
            "ISO" -> {
                state.isManualIso = false
                state.exposureMeteringRegion = null
            }
            "Shutter" -> {
                state.isManualShutter = false
                state.exposureMeteringRegion = null
            }
            "WB" -> {
                state.isManualWb = false
            }
            "EV" -> {
                state.currentEvIndex = 0
                state.exposureMeteringRegion = null
            }
        }
        coordinator.applyCameraControls()
        updateDialPanel()
        updateProInfoBar()
    }

    fun updateDialPanel() {
        val binding = ui.cameraUiContainerBinding ?: return
        val wheel = binding.dialWheelView
        val state = env.runtimeState
        binding.focusExtras.visibility = if (activeManualTab == "Focus") View.VISIBLE else View.GONE
        binding.wbExtras.visibility = if (activeManualTab == "WB") View.VISIBLE else View.GONE

        when (activeManualTab) {
            "Focus" -> {
                binding.tvDialTargetLabel.text = "FOCUS"
                val items = buildFocusDialItems(state.minFocusDistance)
                val targetVal = if (state.isManualFocus) state.currentFocusDistance else 0.0f
                var closestIndex = 0
                var minDiff = Double.MAX_VALUE
                items.forEachIndexed { i, it ->
                    val diff = abs(it.rawValue - targetVal)
                    if (diff < minDiff) {
                        minDiff = diff
                        closestIndex = i
                    }
                }
                wheel.setItems(items, closestIndex)
                binding.tvDialTargetValue.text = if (state.isManualFocus) formatFocusDist(state.currentFocusDistance) else "AUTO (${formatFocusDist(state.liveFocusDistance)})"
            }
            "ISO" -> {
                binding.tvDialTargetLabel.text = "ISO"
                val items = buildIsoDialItems(state.isoRange)
                val targetVal = if (state.isManualIso) state.currentIso else state.liveIso
                var closestIndex = 0
                var minDiff = Double.MAX_VALUE
                items.forEachIndexed { i, it ->
                    val diff = abs(it.rawValue - targetVal)
                    if (diff < minDiff) {
                        minDiff = diff
                        closestIndex = i
                    }
                }
                wheel.setItems(items, closestIndex)
                binding.tvDialTargetValue.text = if (state.isManualIso) "${state.currentIso}" else "AUTO (${state.liveIso})"
            }
            "Shutter" -> {
                binding.tvDialTargetLabel.text = "SHUTTER"
                val items = buildShutterDialItems(state.exposureTimeRange)
                val targetVal = if (state.isManualShutter) state.currentExposureTime else state.liveExposureTime
                var closestIndex = 0
                var minDiff = Double.MAX_VALUE
                items.forEachIndexed { i, it ->
                    val diff = abs(it.rawValue - targetVal)
                    if (diff < minDiff) {
                        minDiff = diff
                        closestIndex = i
                    }
                }
                wheel.setItems(items, closestIndex)
                binding.tvDialTargetValue.text = if (state.isManualShutter) formatShutterTime(state.currentExposureTime) else "AUTO (${formatShutterTime(state.liveExposureTime)})"
            }
            "WB" -> {
                binding.tvDialTargetLabel.text = "WB"
                val items = buildWbDialItems()
                var closestIndex = 0
                if (state.isManualWb) {
                    var minDiff = Double.MAX_VALUE
                    items.forEachIndexed { i, it ->
                        if (it.rawValue > 0.0) {
                            val diff = abs(it.rawValue - state.manualWbTempK.toDouble())
                            if (diff < minDiff) {
                                minDiff = diff
                                closestIndex = i
                            }
                        }
                    }
                } else {
                    closestIndex = 0
                }
                wheel.setItems(items, closestIndex)
                val presetName = ProDialItemFactory.getWbPresetName(state.manualWbTempK, binding.root.context)
                binding.tvDialTargetValue.text = if (state.isManualWb) {
                    if (presetName != null) "${state.manualWbTempK}K ($presetName)" else "${state.manualWbTempK}K"
                } else {
                    "AUTO (${state.liveWbTempK}K)"
                }
                updateWbPresetChipsStyle()
            }
            "EV" -> {
                binding.tvDialTargetLabel.text = "EV"
                val items = buildEvDialItems(state.evRange)
                val targetEv = state.effectiveEvIndex()
                var closestIndex = 0
                var minDiff = Double.MAX_VALUE
                items.forEachIndexed { i, it ->
                    val diff = abs(it.rawValue - targetEv)
                    if (diff < minDiff) {
                        minDiff = diff
                        closestIndex = i
                    }
                }
                wheel.setItems(items, closestIndex)
                binding.tvDialTargetValue.text = ProDialItemFactory.formatEvVal(targetEv, state.aeCompensationStep)
            }
        }
    }

    fun updateWbPresetChipsStyle() {
        val binding = ui.cameraUiContainerBinding ?: return
        val state = env.runtimeState
        val isTungsten = state.isManualWb && state.manualWbTempK == 3200
        val isDaylight = state.isManualWb && state.manualWbTempK == 5500
        val isCloudy = state.isManualWb && state.manualWbTempK == 6500

        stylePresetChip(binding.btnWbPresetTungsten, isTungsten)
        stylePresetChip(binding.btnWbPresetDaylight, isDaylight)
        stylePresetChip(binding.btnWbPresetCloudy, isCloudy)
    }

    private fun stylePresetChip(btn: MaterialButton?, isSelected: Boolean) {
        if (btn == null) return
        val density = btn.resources.displayMetrics.density
        val strokeWidth = if (isSelected) (1.5f * density).roundToInt() else 0
        val strokeColor = if (isSelected) MaterialColors.getColor(btn, android.R.attr.colorPrimary, Color.WHITE) else Color.TRANSPARENT
        val bgColor = if (isSelected) {
            MaterialColors.getColor(btn, com.google.android.material.R.attr.colorPrimaryContainer, Color.DKGRAY)
        } else {
            MaterialColors.getColor(btn, com.google.android.material.R.attr.colorSurfaceContainerHigh, Color.GRAY)
        }
        val textColor = if (isSelected) {
            MaterialColors.getColor(btn, com.google.android.material.R.attr.colorOnPrimaryContainer, Color.WHITE)
        } else {
            MaterialColors.getColor(btn, com.google.android.material.R.attr.colorOnSurfaceVariant, Color.LTGRAY)
        }
        btn.backgroundTintList = ColorStateList.valueOf(bgColor)
        btn.setTextColor(textColor)
        btn.strokeWidth = strokeWidth
        btn.strokeColor = ColorStateList.valueOf(strokeColor)
    }

    private var isUpdatingProInfoBar = false

    fun updateProInfoBar() {
        if (isUpdatingProInfoBar) return
        isUpdatingProInfoBar = true
        try {
            val binding = ui.cameraUiContainerBinding ?: return
            val state = env.runtimeState
            val primaryColor = MaterialColors.getColor(binding.root, android.R.attr.colorPrimary, Color.parseColor("#FFD54F"))
            val onSurfaceColor = MaterialColors.getColor(binding.root, com.google.android.material.R.attr.colorOnSurface, Color.WHITE)
            val onSurfaceVariantColor = MaterialColors.getColor(binding.root, com.google.android.material.R.attr.colorOnSurfaceVariant, Color.LTGRAY)
            val density = env.hostContext.resources.displayMetrics.density

            // Focus
            val isFocusLocked = !state.isManualFocus && state.hasFocusMeteringLock
            val focusLabel = when {
                state.isManualFocus -> "MF"
                isFocusLocked -> "AF-L"
                else -> "AF"
            }
            val isFocusManualOrLocked = state.isManualFocus || isFocusLocked
            val focusVal = if (state.isManualFocus) formatFocusDist(state.currentFocusDistance) else formatFocusDist(state.liveFocusDistance)
            val focusFrac = if (state.minFocusDistance > 0f) {
                (if (state.isManualFocus) state.currentFocusDistance else state.liveFocusDistance) / state.minFocusDistance
            } else null
            binding.pillFocus.let { pill ->
                val isTabActive = activeManualTab == "Focus"
                pill.isAutoState = !isFocusManualOrLocked
                CameraBentoDeckView.styleBentoProPill(pill, isTabActive, isFocusManualOrLocked)
                pill.rangeFraction = focusFrac?.coerceIn(0f, 1f)
                pill.bindDial(if (isTabActive) binding.dialWheelView else null)
                pill.text = CameraBentoDeckView.formatProTelemetry(focusLabel, focusVal, isTabActive, isFocusManualOrLocked, pill.context)
            }

            // ISO
            val isoLabel = "ISO"
            val isoVal = if (state.isManualIso) "${state.currentIso}" else "${state.liveIso}"
            val isoFrac = state.isoRange?.let { r ->
                val span = (r.upper - r.lower).coerceAtLeast(1)
                ((if (state.isManualIso) state.currentIso else state.liveIso) - r.lower).toFloat() / span
            }
            binding.pillIso.let { pill ->
                val isTabActive = activeManualTab == "ISO"
                pill.isAutoState = !state.isManualIso
                CameraBentoDeckView.styleBentoProPill(pill, isTabActive, state.isManualIso)
                pill.rangeFraction = isoFrac?.coerceIn(0f, 1f)
                pill.bindDial(if (isTabActive) binding.dialWheelView else null)
                pill.text = CameraBentoDeckView.formatProTelemetry(isoLabel, isoVal, isTabActive, state.isManualIso, pill.context)
            }

            // Shutter
            val shutterLabel = "SEC"
            val shutterVal = if (state.isManualShutter) formatShutterTime(state.currentExposureTime) else formatShutterTime(state.liveExposureTime)
            val shutterFrac = state.exposureTimeRange?.let { r ->
                val cur = (if (state.isManualShutter) state.currentExposureTime else state.liveExposureTime).coerceIn(r.lower, r.upper)
                val logMin = kotlin.math.ln(r.lower.coerceAtLeast(1L).toDouble())
                val logMax = kotlin.math.ln(r.upper.coerceAtLeast(2L).toDouble())
                if (logMax > logMin) ((kotlin.math.ln(cur.coerceAtLeast(1L).toDouble()) - logMin) / (logMax - logMin)).toFloat() else 0.5f
            }
            binding.pillShutter.let { pill ->
                val isTabActive = activeManualTab == "Shutter"
                pill.isAutoState = !state.isManualShutter
                CameraBentoDeckView.styleBentoProPill(pill, isTabActive, state.isManualShutter)
                pill.rangeFraction = shutterFrac?.coerceIn(0f, 1f)
                pill.bindDial(if (isTabActive) binding.dialWheelView else null)
                pill.text = CameraBentoDeckView.formatProTelemetry(shutterLabel, shutterVal, isTabActive, state.isManualShutter, pill.context)
            }

            // WB
            val wbLabel = "WB"
            val tempOffset = state.effectiveWbTempOffset()
            val isManualOrPresetWb2 = state.effectiveWbMode(0) == 2
            val isWbActive = isManualOrPresetWb2 || kotlin.math.abs(tempOffset) > 1e-3f
            val wbK = if (isManualOrPresetWb2) state.effectiveWbManualTempK().toInt() else state.liveWbTempK
            val wbVal = "${wbK}K"
            val wbFrac = ((wbK - 2500f) / 7500f).coerceIn(0f, 1f)
            binding.pillWb?.let { pill ->
                val isTabActive = activeManualTab == "WB"
                pill.isAutoState = !isWbActive
                CameraBentoDeckView.styleBentoProPill(pill, isTabActive, isWbActive)
                pill.rangeFraction = wbFrac
                pill.bindDial(if (isTabActive) binding.dialWheelView else null)
                pill.text = CameraBentoDeckView.formatProTelemetry(wbLabel, wbVal, isTabActive, isWbActive, pill.context)
            }

            // EV
            val evLabel = "EV"
            val effectiveEv = state.effectiveEvIndex()
            val evVal = top.maary.darkbag.preset.ScenePresetResolver.formatEvStops(state.effectiveEvStops())
            val evFrac = state.evRange?.let { r ->
                val span = (r.upper - r.lower).coerceAtLeast(1)
                (effectiveEv - r.lower).toFloat() / span
            } ?: 0.5f
            binding.pillEv.let { pill ->
                val isTabActive = activeManualTab == "EV"
                val isEvActive = effectiveEv != 0
                pill.isAutoState = !isEvActive
                CameraBentoDeckView.styleBentoProPill(pill, isTabActive, isEvActive)
                pill.rangeFraction = evFrac.coerceIn(0f, 1f)
                pill.bindDial(if (isTabActive) binding.dialWheelView else null)
                pill.text = CameraBentoDeckView.formatProTelemetry(evLabel, evVal, isTabActive, isEvActive, pill.context)
            }

            // Multi-Camera Link Button (Only visible if coordinator supports link or front PiP is active)
            val isMultiCamActive = (coordinator.activeCoordinator?.supportsProLink() == true) ||
                state.isFrontPipActive
            binding.btnProLink.visibility = if (isMultiCamActive) View.VISIBLE else View.GONE
            (binding.pillEv.layoutParams as? ViewGroup.MarginLayoutParams)?.let { lp ->
                val targetMarginEnd = if (isMultiCamActive) (5f * density).roundToInt() else 0
                if (lp.marginEnd != targetMarginEnd) {
                    lp.marginEnd = targetMarginEnd
                    binding.pillEv.layoutParams = lp
                }
            }
            binding.btnProLink.let { linkBtn ->
                CameraBentoDeckView.styleBentoProLink(linkBtn, state.isMultiCameraManualLinked)
            }

            // Sync manual flags to ViewModel & update tier button styling
            env.cameraViewModel.updateManualFlags(
                isManualFocus = state.isManualFocus,
                isManualIso = state.isManualIso,
                isManualShutter = state.isManualShutter,
                isProLinked = state.isMultiCameraManualLinked
            )
            updateTierUi()
            (coordinator as? top.maary.darkbag.camera.CameraControllerHub)?.presetController?.refreshBadgeState()

            // Update Level 3 Merged Dial Tray Theme Colors (onPrimaryContainer ink on primaryContainer fill)
            val onPrimaryContainerColor = MaterialColors.getColor(
                binding.root,
                com.google.android.material.R.attr.colorOnPrimaryContainer,
                onSurfaceColor
            )
            binding.dialWheelView.setThemeColors(
                onPrimaryContainerColor,
                onPrimaryContainerColor,
                androidx.core.graphics.ColorUtils.setAlphaComponent(onPrimaryContainerColor, 140)
            )
            binding.tvDialTargetLabel.setTextColor(onPrimaryContainerColor)
            binding.tvDialTargetValue.setTextColor(onPrimaryContainerColor)
        } finally {
            isUpdatingProInfoBar = false
        }
    }

    @android.annotation.SuppressLint("ClickableViewAccessibility")
    private fun attachScrubListener(view: View, tab: String) {
        val density = env.hostContext.resources.displayMetrics.density
        val touchSlopPx = 14f * density
        val stepPx = 22f * density
        var downX = 0f
        var downY = 0f
        var scrubbing = false
        var startIndex = 0
        var lastIndex = -1
        var scrubItems: List<ProDialWheelView.DialItem> = emptyList()

        view.setOnTouchListener { v, event ->
            val binding = ui.cameraUiContainerBinding ?: return@setOnTouchListener false
            when (event.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    downX = event.x
                    downY = event.y
                    scrubbing = false
                    lastIndex = -1
                    scrubItems = buildItemsForTab(tab)
                    startIndex = resolveCurrentIndexForTab(tab, scrubItems)
                    false
                }
                android.view.MotionEvent.ACTION_MOVE -> {
                    val dx = event.x - downX
                    val dy = event.y - downY
                    if (!scrubbing && abs(dx) > touchSlopPx && abs(dx) > abs(dy) * 1.2f && scrubItems.size > 1) {
                        scrubbing = true
                        ui.cancelTransientScrubHud()
                        v.parent?.requestDisallowInterceptTouchEvent(true)
                        binding.tvProScrubHud.visibility = View.VISIBLE
                    }
                    if (scrubbing && scrubItems.size > 1) {
                        val deltaSteps = (dx / stepPx).roundToInt()
                        val nextIndex = (startIndex + deltaSteps).coerceIn(0, scrubItems.lastIndex)
                        if (nextIndex != lastIndex) {
                            lastIndex = nextIndex
                            val item = scrubItems[nextIndex]
                            val prevTab = env.runtimeState.activeManualTab
                            try {
                                env.runtimeState.activeManualTab = tab
                                handleDialSelection(item)
                            } finally {
                                env.runtimeState.activeManualTab = prevTab
                            }
                            binding.tvProScrubHud.text = "${tab.uppercase(Locale.US)}  ${item.label}"
                            v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        }
                        true
                    } else {
                        false
                    }
                }
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                    val wasScrubbing = scrubbing
                    scrubbing = false
                    ui.cancelTransientScrubHud()
                    binding.tvProScrubHud.visibility = View.GONE
                    wasScrubbing
                }
                else -> false
            }
        }
    }

    private fun buildItemsForTab(tab: String): List<ProDialWheelView.DialItem> {
        val state = env.runtimeState
        return when (tab) {
            "Focus" -> buildFocusDialItems(state.minFocusDistance)
            "ISO" -> buildIsoDialItems(state.isoRange)
            "Shutter" -> buildShutterDialItems(state.exposureTimeRange)
            "WB" -> buildWbDialItems()
            "EV" -> buildEvDialItems(state.evRange)
            else -> emptyList()
        }
    }

    private fun resolveCurrentIndexForTab(tab: String, items: List<ProDialWheelView.DialItem>): Int {
        if (items.isEmpty()) return 0
        val state = env.runtimeState
        val target = when (tab) {
            "Focus" -> (if (state.isManualFocus) state.currentFocusDistance else 0f).toDouble()
            "ISO" -> (if (state.isManualIso) state.currentIso else state.liveIso).toDouble()
            "Shutter" -> (if (state.isManualShutter) state.currentExposureTime else state.liveExposureTime).toDouble()
            "WB" -> if (state.isManualWb) state.manualWbTempK.toDouble() else 0.0
            "EV" -> state.effectiveEvIndex().toDouble()
            else -> return 0
        }
        var closest = 0
        var minDiff = Double.MAX_VALUE
        items.forEachIndexed { i, it ->
            val diff = abs(it.rawValue - target)
            if (diff < minDiff) {
                minDiff = diff
                closest = i
            }
        }
        return closest
    }

    fun updateBentoFolding(isDialOpen: Boolean) {
        val binding = ui.cameraUiContainerBinding ?: return
        val uiTier = env.cameraViewModel.uiState.value.uiTier
        val spec = CameraBentoDeckView.resolveVisibilitySpec(settingsRepository.current(), uiTier)
        if (isDialOpen) {
            // In-place morphing dial folds both lower rows so deck height stays steady
            binding.bentoFilmRow?.visibility = View.GONE
            binding.lensControlRow.visibility = View.GONE
        } else {
            binding.bentoFilmRow?.visibility = if (spec.showFilmRow) View.VISIBLE else View.GONE
            binding.lensControlRow.visibility = if (spec.showModeSwitch || spec.showLensControls || spec.showCameraSwitch) View.VISIBLE else View.GONE
            CameraBentoDeckView.applyDynamicRowHeights(binding)
            top.maary.darkbag.ui.BentoDeckPreviewBinder.applyTierRowHeights(binding, uiTier, uiTier == CameraUiTier.FILM && spec.showFilmRow && spec.showLogAndLut)
        }
    }

    fun formatShutterTime(nanos: Long): String = ProDialItemFactory.formatShutterTime(nanos)

    fun formatFocusDist(dist: Float): String =
        ProDialItemFactory.formatFocusDist(dist, env.runtimeState.minFocusDistance)

    fun formatEvVal(evIndex: Int): String = ProDialItemFactory.formatEvVal(evIndex)

    fun buildShutterDialItems(range: android.util.Range<Long>?): List<ProDialWheelView.DialItem> =
        ProDialItemFactory.buildShutterDialItems(range)

    fun buildIsoDialItems(range: android.util.Range<Int>?): List<ProDialWheelView.DialItem> =
        ProDialItemFactory.buildIsoDialItems(range)

    fun buildFocusDialItems(maxDiopter: Float): List<ProDialWheelView.DialItem> =
        ProDialItemFactory.buildFocusDialItems(maxDiopter)

    fun buildEvDialItems(range: android.util.Range<Int>?): List<ProDialWheelView.DialItem> =
        ProDialItemFactory.buildEvDialItems(range)

    fun buildWbDialItems(): List<ProDialWheelView.DialItem> =
        ProDialItemFactory.buildWbDialItems()

    fun bindTierControls(
        onVisibilityRefresh: () -> Unit,
        onLensRefresh: () -> Unit
    ) {
        val uiBinding = ui.cameraUiContainerBinding ?: return
        uiBinding.btnFocusPeakingBadge?.setOnClickListener { btn ->
            btn.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            val currentState = settingsRepository.current().focusPeakingActive
            settingsRepository.setFocusPeakingActive(!currentState)
            updateFocusPeakingState()
        }

        val savedTier = CameraUiTier.fromKey(settingsRepository.current().uiTier)
        env.cameraViewModel.setUiTier(savedTier)
        updateTierUi(savedTier)

        uiBinding.btnBentoTier?.setOnClickListener { v ->
            v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            val r = ui.rootViewGroup
            if (r != null) {
                val transition = android.transition.AutoTransition().apply {
                    duration = 200
                    ordering = android.transition.TransitionSet.ORDERING_TOGETHER
                }
                android.transition.TransitionManager.beginDelayedTransition(r, transition)
            }
            val nextTier = env.cameraViewModel.uiState.value.uiTier.next()
            settingsRepository.setUiTier(nextTier.key)
            env.cameraViewModel.setUiTier(nextTier)
            updateTierUi(nextTier)
            val nextSpec = CameraBentoDeckView.resolveVisibilitySpec(settingsRepository.current(), nextTier)
            if (!nextSpec.showProModule && activeManualTab != null) {
                env.cameraViewModel.setActiveManualTab(null)
                updateBentoFolding(isDialOpen = false)
                updateFocusPeakingState()
                updateProInfoBar()
            } else if (nextSpec.showProModule) {
                updateProInfoBar()
            }
            onVisibilityRefresh()
            onLensRefresh()
            updateFocusPeakingState()
        }
    }

    fun applyDeckVisibility(
        supportsMotionPhoto: Boolean,
        isHdrPlusEnabled: Boolean,
        beforeApply: () -> Unit
    ) {
        val uiBinding = ui.cameraUiContainerBinding ?: return
        val currentTier = env.cameraViewModel.uiState.value.uiTier
        val spec = CameraBentoDeckView.resolveVisibilitySpec(settingsRepository.current(), currentTier)

        val nonOverflowLensCount = (0 until uiBinding.lensControlsContainer.childCount).count {
            uiBinding.lensControlsContainer.getChildAt(it).tag != com.google.android.material.button.MaterialButtonGroup.OVERFLOW_BUTTON_TAG
        }
        val hasMultipleLenses = nonOverflowLensCount > 1
        val isAnyManual = env.runtimeState.hasAnyManualOverride

        beforeApply()

        val isFlashOrUnderexposureAvailable = isHdrPlusEnabled || (uiBinding.flashButton.visibility == View.VISIBLE)
        CameraBentoDeckView.applyVisibilitySpec(
            binding = uiBinding,
            spec = spec,
            hasMultipleLenses = hasMultipleLenses,
            isAnyManual = isAnyManual,
            hasActiveManualTab = activeManualTab != null,
            supportsMotionPhoto = supportsMotionPhoto,
            isFlashOrUnderexposureAvailable = isFlashOrUnderexposureAvailable
        )
        CameraBentoDeckView.applyDynamicRowHeights(uiBinding)
        top.maary.darkbag.ui.BentoDeckPreviewBinder.applyTierRowHeights(
            uiBinding,
            currentTier,
            currentTier == CameraUiTier.FILM && spec.showFilmRow && spec.showLogAndLut && activeManualTab == null
        )
        uiBinding.lensControlsContainer.let { container ->
            for (i in 0 until container.childCount) {
                container.getChildAt(i)?.requestLayout()
            }
        }
        updateFocusPeakingState()
    }
}
