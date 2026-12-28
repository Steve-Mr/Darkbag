package top.maary.darkbag.ui

import top.maary.darkbag.models.toColorLook
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import com.google.android.material.R as MaterialR
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.MaterialColors
import top.maary.darkbag.R
import top.maary.darkbag.databinding.CameraUiContainerBinding
import top.maary.darkbag.modes.CaptureMode
import top.maary.darkbag.repository.DarkbagPreferences
import top.maary.darkbag.viewmodel.CameraUiTier
import kotlin.math.roundToInt

typealias DeckVisibilitySpec = CameraBentoDeckView.DeckVisibilitySpec
typealias VisibilitySpec = CameraBentoDeckView.DeckVisibilitySpec

/**
 * Visibility resolution, tier binding, recipe-row binding, and WYSIWYG customizer preview
 * binder for [CameraBentoDeckView].
 */
object BentoDeckPreviewBinder {

    @JvmStatic
    fun resolveVisibilitySpec(prefs: DarkbagPreferences, tier: CameraUiTier): DeckVisibilitySpec {
        return when (tier) {
            CameraUiTier.POINT_AND_SHOOT -> presetSpec(tier)
            CameraUiTier.FILM -> presetSpec(tier).let {
                it.copy(showPlaygroundButton = it.showPlaygroundButton && prefs.enablePlayground)
            }
            CameraUiTier.PRO -> presetSpec(tier).let {
                it.copy(showPlaygroundButton = it.showPlaygroundButton && prefs.enablePlayground)
            }
            CameraUiTier.CUSTOM -> DeckVisibilitySpec(
                tier = tier,
                showProModule = prefs.enableManualControls,
                showLogAndLut = prefs.showLutSwitcher,
                showHdrPlusPill = prefs.showHdrPlusSwitch,
                showUnderexposure = prefs.showHdrUnderexposureButton,
                showMotionPhoto = prefs.showMotionPhotoButton,
                showModeSwitch = prefs.showModeSwitchButton,
                showLensControls = prefs.showLensControls,
                showCameraSwitch = prefs.showCameraSwitchButton,
                showSettingsButton = prefs.showSettingsButton,
                showPlaygroundButton = prefs.showPlaygroundButton && prefs.enablePlayground,
                enableFocusPeaking = prefs.expFocusPeaking,
                showPresetBadge = prefs.showPresetBadge,
                showCompositionBadge = prefs.showCompositionBadge
            )
        }
    }

    private fun presetSpec(tier: CameraUiTier): DeckVisibilitySpec = when (tier) {
        CameraUiTier.POINT_AND_SHOOT -> DeckVisibilitySpec(
            tier = tier, showProModule = false, showLogAndLut = false,
            showHdrPlusPill = false, showUnderexposure = false, showMotionPhoto = false,
            showModeSwitch = true, showLensControls = true, showCameraSwitch = true,
            showSettingsButton = true, showPlaygroundButton = false, enableFocusPeaking = false,
            showPresetBadge = true, showCompositionBadge = true
        )
        CameraUiTier.FILM -> DeckVisibilitySpec(
            tier = tier, showProModule = false, showLogAndLut = true,
            showHdrPlusPill = true, showUnderexposure = true, showMotionPhoto = true,
            showModeSwitch = true, showLensControls = true, showCameraSwitch = true,
            showSettingsButton = true, showPlaygroundButton = true, enableFocusPeaking = false,
            showPresetBadge = true, showCompositionBadge = true
        )
        CameraUiTier.PRO -> DeckVisibilitySpec(
            tier = tier, showProModule = true, showLogAndLut = true,
            showHdrPlusPill = true, showUnderexposure = true, showMotionPhoto = true,
            showModeSwitch = true, showLensControls = true, showCameraSwitch = true,
            showSettingsButton = true, showPlaygroundButton = true, enableFocusPeaking = true,
            showPresetBadge = true, showCompositionBadge = true
        )
        CameraUiTier.CUSTOM -> DeckVisibilitySpec(tier = tier)
    }

    @JvmStatic
    @JvmOverloads
    fun bindTierState(
        binding: CameraUiContainerBinding,
        tier: CameraUiTier,
        isAnyManual: Boolean = false,
        hasActiveManualTab: Boolean = false,
        showLutSwitcherPref: Boolean = true,
        showManualControlsPref: Boolean = false,
        visibilitySpec: DeckVisibilitySpec? = null
    ) {
        val root = binding.bentoDeckView ?: binding.bottomIslandCard
        val density = root.resources.displayMetrics.density

        val spec = visibilitySpec ?: if (tier == CameraUiTier.CUSTOM) {
            DeckVisibilitySpec(
                tier = tier,
                showProModule = showManualControlsPref,
                showLogAndLut = showLutSwitcherPref,
                showHdrPlusPill = true,
                showUnderexposure = true,
                showMotionPhoto = true,
                showModeSwitch = true,
                showLensControls = true,
                showCameraSwitch = true,
                showSettingsButton = true,
                showPlaygroundButton = true,
                enableFocusPeaking = false
            )
        } else {
            presetSpec(tier)
        }

        val colorPrimary = MaterialColors.getColor(root, android.R.attr.colorPrimary, Color.WHITE)
        val colorPrimaryContainer = MaterialColors.getColor(root, MaterialR.attr.colorPrimaryContainer, Color.DKGRAY)
        val colorOnPrimaryContainer = MaterialColors.getColor(root, MaterialR.attr.colorOnPrimaryContainer, Color.WHITE)
        val colorSecondaryContainer = MaterialColors.getColor(root, MaterialR.attr.colorSecondaryContainer, Color.DKGRAY)
        val colorOnSecondaryContainer = MaterialColors.getColor(root, MaterialR.attr.colorOnSecondaryContainer, Color.WHITE)
        val colorSurfaceContainerHighest = MaterialColors.getColor(root, MaterialR.attr.colorSurfaceContainerHighest, Color.GRAY)
        val colorOnSurface = MaterialColors.getColor(root, MaterialR.attr.colorOnSurface, Color.WHITE)

        binding.btnBentoTier?.let { btn ->
            btn.text = tier.displayLabel
            val isActiveTier = tier != CameraUiTier.POINT_AND_SHOOT
            top.maary.darkbag.ui.bento.M3ExpressiveMotion.applyBentoButtonShape(btn, isActive = isActiveTier)
            when (tier) {
                CameraUiTier.POINT_AND_SHOOT -> {
                    btn.backgroundTintList = ColorStateList.valueOf(colorSurfaceContainerHighest)
                    btn.setTextColor(colorOnSurface)
                }
                CameraUiTier.FILM -> {
                    btn.backgroundTintList = ColorStateList.valueOf(colorSecondaryContainer)
                    btn.setTextColor(colorOnSecondaryContainer)
                }
                CameraUiTier.PRO, CameraUiTier.CUSTOM -> {
                    btn.backgroundTintList = ColorStateList.valueOf(colorPrimaryContainer)
                    btn.setTextColor(colorOnPrimaryContainer)
                }
            }
            if (isAnyManual) {
                btn.strokeWidth = (1.5f * density).roundToInt()
                btn.strokeColor = ColorStateList.valueOf(colorPrimary)
            } else {
                btn.strokeWidth = 0
            }
        }

        val showFilmRow = spec.showFilmRow && !hasActiveManualTab
        binding.bentoFilmRow?.visibility = if (showFilmRow) View.VISIBLE else View.GONE
        binding.lutSwitcherButton.visibility = if (showFilmRow && spec.showLogAndLut) View.VISIBLE else View.GONE
        binding.hdrPlusPill.visibility = if (showFilmRow && spec.showHdrPlusPill) View.VISIBLE else View.GONE

        // 3-tier Layout Personality: distinct heights & right-stack density for P&S / FILM / PRO
        applyTierRowHeights(binding, tier, tier == CameraUiTier.FILM && showFilmRow && spec.showLogAndLut)
        binding.btnBentoPlayground?.let { pgBtn ->
            pgBtn.visibility = if (spec.showPlaygroundButton) View.VISIBLE else View.GONE
        }

        val showPro = spec.showProModule || isAnyManual
        binding.bentoProModule?.visibility = if (showPro) View.VISIBLE else View.GONE
        binding.proInfoBarCard.visibility = if (showPro) View.VISIBLE else View.GONE
        binding.manualControlsRoot.visibility = if (showPro && hasActiveManualTab) View.VISIBLE else View.GONE
    }

    @JvmStatic
    fun applyTierRowHeights(
        binding: CameraUiContainerBinding,
        tier: CameraUiTier,
        isFilmHero: Boolean = tier == CameraUiTier.FILM
    ) {
        val root = binding.bentoDeckView ?: binding.bottomIslandCard
        if (root.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE) {
            return
        }
        val density = root.resources.displayMetrics.density
        val dims = BentoDeckDimensions.getBentoDimensions(root.resources)
        val screenTier = BentoDeckDimensions.resolveScreenTier(root.resources)

        val proBarHeightDp = when (tier) {
            CameraUiTier.PRO -> dims.proBarDp + when (screenTier) {
                CameraBentoDeckView.BentoScreenTier.COMPACT -> 4
                CameraBentoDeckView.BentoScreenTier.STANDARD -> 8
                CameraBentoDeckView.BentoScreenTier.TALL -> 10
            }
            CameraUiTier.CUSTOM -> dims.proBarDp + when (screenTier) {
                CameraBentoDeckView.BentoScreenTier.COMPACT -> 2
                CameraBentoDeckView.BentoScreenTier.STANDARD -> 6
                CameraBentoDeckView.BentoScreenTier.TALL -> 8
            }
            else -> dims.proBarDp
        }
        binding.proInfoBarCard.let { bar ->
            val targetH = (proBarHeightDp * density).roundToInt()
            val lp = bar.layoutParams
            if (lp != null && lp.height != targetH) {
                lp.height = targetH
                bar.layoutParams = lp
            }
        }

        val filmHeightDp = if (isFilmHero) {
            dims.recipeRowDp + when (screenTier) {
                CameraBentoDeckView.BentoScreenTier.COMPACT -> 16
                CameraBentoDeckView.BentoScreenTier.STANDARD -> 22
                CameraBentoDeckView.BentoScreenTier.TALL -> 26
            }
        } else {
            dims.recipeRowDp
        }
        binding.bentoFilmRow?.let { row ->
            val targetH = (filmHeightDp * density).roundToInt()
            val lp = row.layoutParams
            if (lp != null && lp.height != targetH) {
                lp.height = targetH
                row.layoutParams = lp
            }
        }
        binding.cameraLookSwatch?.let { swatch ->
            val wDp = if (isFilmHero) 44f else 32f
            val hDp = if (isFilmHero) 34f else 24f
            val w = (wDp * density).roundToInt()
            val h = (hDp * density).roundToInt()
            val lp = swatch.layoutParams
            if (lp != null && (lp.width != w || lp.height != h)) {
                lp.width = w
                lp.height = h
                swatch.layoutParams = lp
            }
        }
        binding.cameraLookName?.setTextSize(
            android.util.TypedValue.COMPLEX_UNIT_SP,
            if (isFilmHero) 16.5f else 13.5f
        )

        val lensHeightDp = when (tier) {
            CameraUiTier.POINT_AND_SHOOT -> dims.lensRowDp + if (screenTier == CameraBentoDeckView.BentoScreenTier.COMPACT) 4 else 8
            CameraUiTier.FILM -> dims.lensRowDp + if (screenTier == CameraBentoDeckView.BentoScreenTier.COMPACT) 0 else 4
            CameraUiTier.PRO, CameraUiTier.CUSTOM -> dims.lensRowDp
        }
        binding.lensControlRow.let { row ->
            val targetH = (lensHeightDp * density).roundToInt()
            val lp = row.layoutParams
            if (lp != null && lp.height != targetH) {
                lp.height = targetH
                row.layoutParams = lp
            }
        }

        val shutterHeightDp = when (tier) {
            CameraUiTier.POINT_AND_SHOOT -> dims.shutterRowDp + when (screenTier) {
                CameraBentoDeckView.BentoScreenTier.COMPACT -> 12
                CameraBentoDeckView.BentoScreenTier.STANDARD -> 22
                CameraBentoDeckView.BentoScreenTier.TALL -> 26
            }
            CameraUiTier.FILM -> dims.shutterRowDp + when (screenTier) {
                CameraBentoDeckView.BentoScreenTier.COMPACT -> 4
                CameraBentoDeckView.BentoScreenTier.STANDARD -> 8
                CameraBentoDeckView.BentoScreenTier.TALL -> 10
            }
            CameraUiTier.PRO, CameraUiTier.CUSTOM -> dims.shutterRowDp
        }
        binding.bentoShutterRow?.let { row ->
            val targetH = (shutterHeightDp * density).roundToInt()
            val lp = row.layoutParams
            if (lp != null && lp.height != targetH) {
                lp.height = targetH
                row.layoutParams = lp
            }
        }
    }

    @JvmStatic
    @JvmOverloads
    fun applyVisibilitySpec(
        binding: CameraUiContainerBinding,
        spec: DeckVisibilitySpec,
        hasMultipleLenses: Boolean = true,
        isAnyManual: Boolean = false,
        hasActiveManualTab: Boolean = false,
        supportsMotionPhoto: Boolean = true,
        isFlashOrUnderexposureAvailable: Boolean = true
    ) {
        val root = binding.bentoDeckView ?: binding.bottomIslandCard
        val density = root.resources.displayMetrics.density

        bindTierState(
            binding = binding,
            tier = spec.tier,
            isAnyManual = isAnyManual,
            hasActiveManualTab = hasActiveManualTab,
            showLutSwitcherPref = spec.showLogAndLut,
            showManualControlsPref = spec.showProModule,
            visibilitySpec = spec
        )

        // Row B: Film Recipe & Quick Switches + Dynamic Weight Balancing
        val showUnderexposureTile = spec.showUnderexposure && isFlashOrUnderexposureAvailable
        val showMotionCandidate = spec.showMotionPhoto && supportsMotionPhoto
        val showFilmRow = (spec.showLogAndLut || spec.showHdrPlusPill || showUnderexposureTile || showMotionCandidate) && !hasActiveManualTab
        binding.bentoFilmRow?.visibility = if (showFilmRow) View.VISIBLE else View.GONE
        binding.lutSwitcherButton.visibility = if (showFilmRow && spec.showLogAndLut) View.VISIBLE else View.GONE
        binding.hdrPlusPill.visibility = if (showFilmRow && spec.showHdrPlusPill) View.VISIBLE else View.GONE
        binding.flashButton.visibility = if (showFilmRow && showUnderexposureTile) View.VISIBLE else View.GONE
        val showMotionTile = showFilmRow && showMotionCandidate
        binding.motionPhotoButton?.visibility = if (showMotionTile) View.VISIBLE else View.GONE

        val expandFilmPills = !spec.showLogAndLut
        val hdrWidthPx = (50f * density).roundToInt()
        val iconWidthPx = (44f * density).roundToInt()
        val gap5dp = (5f * density).roundToInt()

        BentoDeckDimensions.updateRowBWeight(binding.hdrPlusPill, hdrWidthPx, expandFilmPills)
        BentoDeckDimensions.updateRowBWeight(binding.flashButton, iconWidthPx, expandFilmPills)
        BentoDeckDimensions.updateRowBWeight(binding.motionPhotoButton, iconWidthPx, expandFilmPills)

        val rowBVisible = listOfNotNull(
            binding.lutSwitcherButton,
            binding.hdrPlusPill,
            binding.flashButton,
            binding.motionPhotoButton
        ).filter { it.visibility == View.VISIBLE }
        rowBVisible.forEachIndexed { idx, v ->
            val lp = v.layoutParams as? ViewGroup.MarginLayoutParams ?: return@forEachIndexed
            val targetMarginEnd = if (idx < rowBVisible.lastIndex) gap5dp else 0
            if (lp.marginEnd != targetMarginEnd) {
                lp.marginEnd = targetMarginEnd
                v.layoutParams = lp
            }
        }

        // Row C: In-place morphing dial folds BOTH film row and lens row when active
        val showLensStrip = spec.showLensControls && hasMultipleLenses
        val showLensRow = (spec.showModeSwitch || showLensStrip || spec.showCameraSwitch) && !hasActiveManualTab
        binding.lensControlRow.visibility = if (showLensRow) View.VISIBLE else View.GONE
        val isModeSwitchVisible = showLensRow && spec.showModeSwitch
        val isLensControlsVisible = showLensRow && showLensStrip
        val isCameraSwitchVisible = showLensRow && spec.showCameraSwitch

        binding.modeSwitchButton.visibility = if (isModeSwitchVisible) View.VISIBLE else View.GONE
        binding.lensControlsCard.visibility = if (isLensControlsVisible) View.VISIBLE else View.GONE
        binding.cameraSwitchButtonAlt.visibility = if (isCameraSwitchVisible) View.VISIBLE else View.GONE

        val expandLensSideButtons = !showLensStrip
        val sideBtnWidthPx = (48f * density).roundToInt()
        val gap6dp = (6f * density).roundToInt()
        val sideSlotPx = sideBtnWidthPx + gap6dp

        BentoDeckDimensions.updateRowCWeight(binding.modeSwitchButton, sideBtnWidthPx, expandLensSideButtons)
        BentoDeckDimensions.updateRowCWeight(binding.cameraSwitchButtonAlt, sideBtnWidthPx, expandLensSideButtons)

        binding.lensControlsCard.let { card ->
            val lp = card.layoutParams as? ViewGroup.MarginLayoutParams ?: return@let
            val targetStart = if (!isModeSwitchVisible && isCameraSwitchVisible) sideSlotPx else 0
            val targetEnd = if (isModeSwitchVisible && !isCameraSwitchVisible) sideSlotPx else (if (isCameraSwitchVisible) gap6dp else 0)
            if (lp.marginStart != targetStart || lp.marginEnd != targetEnd) {
                lp.marginStart = targetStart
                lp.marginEnd = targetEnd
                card.layoutParams = lp
            }
        }
        binding.modeSwitchButton.let { btn ->
            val lp = btn.layoutParams as? ViewGroup.MarginLayoutParams ?: return@let
            val targetEnd = if (isLensControlsVisible || isCameraSwitchVisible) gap6dp else 0
            if (lp.marginEnd != targetEnd) {
                lp.marginEnd = targetEnd
                btn.layoutParams = lp
            }
        }

        // Row D: Shutter & Right Dual-Layer Stack
        val showPlaygroundTile = spec.showPlaygroundButton
        val showSettingsTile = spec.showSettingsButton
        val showRightBottomRow = showPlaygroundTile || showSettingsTile
        binding.btnBentoPlayground?.visibility = if (showPlaygroundTile) View.VISIBLE else View.GONE
        binding.settingsButton.visibility = if (showSettingsTile) View.VISIBLE else View.GONE
        binding.bentoRightBottomRow?.visibility = if (showRightBottomRow) View.VISIBLE else View.GONE
        (binding.btnBentoTier?.layoutParams as? ViewGroup.MarginLayoutParams)?.let { lp ->
            val targetBottom = if (showRightBottomRow) (4f * density).roundToInt() else 0
            if (lp.bottomMargin != targetBottom) {
                lp.bottomMargin = targetBottom
                binding.btnBentoTier.layoutParams = lp
            }
        }
        (binding.btnBentoPlayground?.layoutParams as? ViewGroup.MarginLayoutParams)?.let { lp ->
            val targetEnd = if (showSettingsTile) (4f * density).roundToInt() else 0
            if (lp.marginEnd != targetEnd) {
                lp.marginEnd = targetEnd
                binding.btnBentoPlayground.layoutParams = lp
            }
        }

        binding.btnFocusPeakingBadge?.visibility = if (spec.enableFocusPeaking) View.VISIBLE else View.GONE
        binding.presetPillGroup.visibility = if (spec.showPresetBadge) View.VISIBLE else View.GONE
        binding.compositionPillGroup.visibility = if (spec.showCompositionBadge) View.VISIBLE else View.GONE
    }

    @JvmStatic
    fun bindAuthenticPreview(
        binding: CameraUiContainerBinding,
        context: Context,
        prefs: DarkbagPreferences,
        spec: DeckVisibilitySpec
    ) {
        val density = context.resources.displayMetrics.density

        binding.touchOverlay.visibility = View.GONE
        binding.topRightControls.visibility = View.GONE
        binding.btnProMode.visibility = View.GONE
        binding.presetPillGroup.visibility = View.GONE
        binding.tvPresetTipToast.visibility = View.GONE
        binding.compositionPillGroup.visibility = View.GONE
        binding.tvCompositionTipToast.visibility = View.GONE
        binding.compositionAdjustBar.visibility = View.GONE
        binding.lutListContainer.visibility = View.GONE
        binding.manualControlsRoot.visibility = View.GONE

        (binding.bottomIslandCard.layoutParams as? ViewGroup.MarginLayoutParams)?.let { lp ->
            lp.setMargins(0, 0, 0, 0)
            binding.bottomIslandCard.layoutParams = lp
        }

        val rowMarginPx = (4f * density).roundToInt()
        binding.photoViewCard?.layoutParams = binding.photoViewCard.layoutParams?.apply { width = (64f * density).roundToInt() }
        binding.bentoRightStack?.layoutParams = binding.bentoRightStack.layoutParams?.apply { width = (92f * density).roundToInt() }
        val padPx = (7f * density).roundToInt()
        (binding.bottomIslandCard as? MaterialCardView)?.setContentPadding(padPx, padPx, padPx, padPx)

        val activeMode = CaptureMode.fromKey(prefs.activeCaptureMode) ?: CaptureMode.NORMAL
        binding.bottomIslandCard.let { BentoDeckStylingEngine.styleDeckCard(it, activeMode) }

        bindPreviewProPill(binding.pillFocus, "AF", "AUTO", context)
        bindPreviewProPill(binding.pillIso, "ISO", "100", context)
        bindPreviewProPill(binding.pillShutter, "SEC", "1/125s", context)
        bindPreviewProPill(binding.pillWb, "WB", "AUTO", context)
        bindPreviewProPill(binding.pillEv, "EV", "0.0", context)
        binding.btnProLink.visibility = if (activeMode == CaptureMode.MULTI_CAMERA) View.VISIBLE else View.GONE
        binding.btnProLink.let { BentoDeckStylingEngine.styleBentoProLink(it, isLinked = true) }

        bindRecipeRow(binding, prefs.toColorLook())
        BentoDeckStylingEngine.styleHdrPlusTile(binding, prefs.hdrPlusEnabled)

        val underexposureMode = prefs.hdrUnderexposureMode
        binding.flashButton.let { btn ->
            btn.text = null
            val iconRes = when {
                underexposureMode.contains("Dynamic") -> R.drawable.ic_hdr_dynamic
                underexposureMode == "Off" -> R.drawable.ic_exposure_off
                underexposureMode == "-1 EV" -> R.drawable.ic_exposure_neg_1
                underexposureMode == "-2 EV" -> R.drawable.ic_exposure_neg_2
                else -> R.drawable.ic_hdr_dynamic
            }
            btn.setIconResource(iconRes)
            BentoDeckStylingEngine.styleBentoToggleTile(btn, isActive = underexposureMode != "Off", isTertiaryAccent = false)
        }

        val isMotionPhoto = prefs.motionPhotoEnabled
        binding.motionPhotoButton?.let { btn ->
            btn.setIconResource(if (isMotionPhoto) R.drawable.ic_motion_photo_on else R.drawable.ic_motion_photo_off)
            BentoDeckStylingEngine.styleBentoToggleTile(btn, isActive = isMotionPhoto, isTertiaryAccent = false)
        }

        binding.modeSwitchButton.let { btn ->
            val iconRes = when (activeMode) {
                CaptureMode.MULTI_CAMERA -> R.drawable.ic_mode_multi_camera
                CaptureMode.HALF_FRAME_SBS -> R.drawable.ic_mode_half_side
                CaptureMode.HALF_FRAME_TB -> R.drawable.ic_mode_half_top
                CaptureMode.NORMAL -> R.drawable.ic_mode_normal
            }
            btn.setIconResource(iconRes)
            BentoDeckStylingEngine.styleModeSwitchButton(btn, activeMode)
        }

        populatePreviewLenses(binding.lensControlsContainer, context, density)

        binding.photoViewButton.let { iv ->
            iv.visibility = View.VISIBLE
            iv.setImageResource(R.drawable.ic_photo)
            val pad = (16f * density).roundToInt()
            iv.setPadding(pad, pad, pad, pad)
            iv.imageTintList = ColorStateList.valueOf(
                MaterialColors.getColor(iv, MaterialR.attr.colorOnSurfaceVariant, Color.GRAY)
            )
        }
        binding.cameraCaptureButton.setHalfFrameState(activeMode.isHalfFrame, 0)

        applyVisibilitySpec(
            binding = binding,
            spec = spec,
            hasMultipleLenses = true,
            isAnyManual = false,
            hasActiveManualTab = false,
            supportsMotionPhoto = activeMode.supportsMotionPhoto,
            isFlashOrUnderexposureAvailable = true
        )

        setPreviewRowMetrics(binding.proInfoBarCard, (40f * density).roundToInt(), rowMarginPx)
        setPreviewRowMetrics(binding.bentoFilmRow, (40f * density).roundToInt(), rowMarginPx)
        setPreviewRowMetrics(binding.lensControlRow, (42f * density).roundToInt(), rowMarginPx)
        binding.bentoShutterRow?.layoutParams = binding.bentoShutterRow.layoutParams?.apply { height = (68f * density).roundToInt() }

        binding.btnFocusPeakingBadge?.visibility = View.GONE
        binding.presetPillGroup.visibility = View.GONE
        binding.compositionPillGroup.visibility = View.GONE
        binding.tvCompositionTipToast.visibility = View.GONE
        binding.compositionAdjustBar.visibility = View.GONE
        disableInteractivityForPreview(binding.root)
    }

    @JvmStatic
    fun bindPreviewPresetBadge(
        badge: android.widget.TextView?,
        context: Context,
        visible: Boolean
    ) {
        badge ?: return
        badge.visibility = if (visible) View.VISIBLE else View.GONE
        if (!visible) return
        val activePreset = top.maary.darkbag.repository.ScenePresetRepository.getInstance(context).getActivePreset()
        if (activePreset != null) {
            badge.text = activePreset.resolveName(context)
            badge.setBackgroundResource(R.drawable.bg_bento_badge_primary)
            badge.setTextColor(MaterialColors.getColor(badge, MaterialR.attr.colorOnPrimaryContainer, Color.WHITE))
        } else {
            badge.text = context.getString(R.string.preset_badge_off)
            badge.setBackgroundResource(R.drawable.bg_bento_badge_secondary)
            badge.setTextColor(MaterialColors.getColor(badge, MaterialR.attr.colorOnSecondaryContainer, Color.WHITE))
        }
    }

    @JvmStatic
    fun bindPreviewCompositionBadge(
        badge: android.widget.TextView?,
        context: Context,
        visible: Boolean
    ) {
        badge ?: return
        badge.visibility = if (visible) View.VISIBLE else View.GONE
        if (!visible) return
        val activeTemplate = top.maary.darkbag.repository.CompositionTemplateRepository.getInstance(context).getActiveTemplate()
        if (activeTemplate != null) {
            badge.text = activeTemplate.resolveName(context)
            badge.setBackgroundResource(R.drawable.bg_bento_badge_primary)
            badge.setTextColor(MaterialColors.getColor(badge, MaterialR.attr.colorOnPrimaryContainer, Color.WHITE))
        } else {
            badge.text = context.getString(R.string.composition_badge_off)
            badge.setBackgroundResource(R.drawable.bg_bento_badge_secondary)
            badge.setTextColor(MaterialColors.getColor(badge, MaterialR.attr.colorOnSecondaryContainer, Color.WHITE))
        }
    }

    @JvmStatic
    fun bindRecipeRow(
        binding: CameraUiContainerBinding,
        look: top.maary.darkbag.models.ColorLook
    ) {
        val ctx = binding.root.context
        val badge = look.toBentoBadge(ctx)
        val useBothSlots = look is top.maary.darkbag.models.ColorLook.Standard ||
            (look is top.maary.darkbag.models.ColorLook.LogLut && badge.isPrimaryActive == badge.isSecondaryActive)
        val category = if (useBothSlots) badge.primarySlotText else badge.compactHeader
        val name = if (useBothSlots) badge.secondarySlotText else badge.compactValue
        binding.cameraLookCategory?.text = category
        binding.cameraLookName?.text = name
        binding.cameraLookSwatch?.bind(look, badge.isSecondaryActive)
        binding.lutSwitcherButton.contentDescription = "$category, $name"
        binding.lutSwitcherButton.setTag(R.id.tag_camera_look, look)
        val role = binding.bottomIslandCard.containerRole
        val activeMode = when (role) {
            top.maary.darkbag.ui.bento.BentoContainerRole.TERTIARY_CONTAINER -> CaptureMode.HALF_FRAME_SBS
            top.maary.darkbag.ui.bento.BentoContainerRole.SECONDARY_CONTAINER -> CaptureMode.MULTI_CAMERA
            else -> CaptureMode.NORMAL
        }
        BentoDeckStylingEngine.styleLookTileCard(binding.lutSwitcherButton, look, activeMode)
    }

    @JvmStatic
    @JvmOverloads
    fun bindRecipeRow(
        binding: CameraUiContainerBinding,
        targetLogName: String?,
        activeLutName: String?,
        filmRecipe: top.maary.darkbag.models.FilmRecipe? = null
    ) {
        bindRecipeRow(
            binding,
            top.maary.darkbag.models.ColorLook.fromLegacy(targetLogName, activeLutName, filmRecipe)
        )
    }

    @JvmStatic
    fun disableInteractivityForPreview(view: View?) {
        if (view == null) return
        view.isClickable = false
        view.isLongClickable = false
        view.isFocusable = false
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                disableInteractivityForPreview(view.getChildAt(i))
            }
        }
    }

    private fun populatePreviewLenses(container: LinearLayout?, context: Context, density: Float) {
        if (container == null) return
        val existingLensButtons = (0 until container.childCount).count {
            container.getChildAt(it).tag != com.google.android.material.button.MaterialButtonGroup.OVERFLOW_BUTTON_TAG
        }
        if (existingLensButtons > 0) return
        val previewLenses = listOf(
            Triple("0.6x", false, false),
            Triple("1.0x", true, false),
            Triple("28mm", false, true),
            Triple("35mm", false, true),
            Triple("3.0x", false, false)
        )
        val marginPx = if (container is com.google.android.material.button.MaterialButtonGroup) {
            0
        } else {
            (2.5f * density).roundToInt()
        }
        for ((label, isActive, isDigitalCrop) in previewLenses) {
            val btn = MaterialButton(context).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.0f).apply {
                    marginStart = marginPx
                    marginEnd = marginPx
                }
                text = label
                textSize = 10.5f
                isSingleLine = true
                maxLines = 1
                gravity = Gravity.CENTER
                textAlignment = View.TEXT_ALIGNMENT_CENTER
                includeFontPadding = false
                setPadding(0, 0, 0, 0)
                insetTop = 0
                insetBottom = 0
                minWidth = 0
                minimumWidth = 0
                minHeight = 0
                minimumHeight = 0
                iconPadding = 0
            }
            BentoDeckStylingEngine.styleBentoLensButton(btn, isActive = isActive, isDigitalCrop = isDigitalCrop)
            container.addView(btn)
        }
    }

    private fun setPreviewRowMetrics(view: View?, heightPx: Int, bottomMarginPx: Int) {
        (view?.layoutParams as? ViewGroup.MarginLayoutParams)?.let { lp ->
            lp.height = heightPx
            lp.bottomMargin = bottomMarginPx
            view.layoutParams = lp
        }
    }

    private fun bindPreviewProPill(pill: MaterialButton?, label: String, value: String, context: Context) {
        pill ?: return
        BentoDeckStylingEngine.styleBentoProPill(pill, isTabActive = false, isValueManual = false)
        pill.text = BentoDeckStylingEngine.formatProTelemetry(label, value, false, false, context)
    }
}
