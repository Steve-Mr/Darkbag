package top.maary.darkbag.ui

import android.content.Context
import android.transition.ChangeBounds
import android.transition.Fade
import android.transition.TransitionManager
import android.transition.TransitionSet
import android.view.LayoutInflater
import android.view.View
import com.google.android.material.bottomsheet.BottomSheetDialog
import top.maary.darkbag.databinding.CameraUiContainerBinding
import top.maary.darkbag.databinding.SheetViewfinderCustomizerBinding
import top.maary.darkbag.repository.PreferenceKeys
import top.maary.darkbag.repository.SettingsRepository
import top.maary.darkbag.viewmodel.CameraUiTier

/**
 * Dedicated Material 3 BottomSheet dialog allowing photographers to customize
 * camera viewfinder deck controls with a live WYSIWYG preview widget and base template resets.
 */
object ViewfinderDeckCustomizerSheet {

    fun show(context: Context, onUpdated: () -> Unit) {
        val dialog = BottomSheetDialog(context)
        val inflater = LayoutInflater.from(context)
        val binding = SheetViewfinderCustomizerBinding.inflate(inflater)
        val deckBinding = CameraUiContainerBinding.inflate(inflater, binding.previewDeckHost)
        dialog.setContentView(binding.root)

        val settingsRepository = SettingsRepository.getInstance(context)
        val initialSnapshot = settingsRepository.current()
        val playgroundEnabled = initialSnapshot.enablePlayground
        binding.rowCustomizerPlayground.visibility = if (playgroundEnabled) View.VISIBLE else View.GONE
        var activePreviewTier = CameraUiTier.fromKey(initialSnapshot.uiTier)
        val initialSpec = CameraBentoDeckView.resolveVisibilitySpec(initialSnapshot, activePreviewTier)

        fun buildCurrentSpec(): CameraBentoDeckView.DeckVisibilitySpec {
            return CameraBentoDeckView.DeckVisibilitySpec(
                tier = activePreviewTier,
                showProModule = binding.switchManualControls.isChecked,
                showLogAndLut = binding.switchLutSwitcher.isChecked,
                showHdrPlusPill = binding.switchHdrPlus.isChecked,
                showUnderexposure = binding.switchUnderexposure.isChecked,
                showMotionPhoto = binding.switchMotionPhoto.isChecked,
                showModeSwitch = binding.switchModeSwitch.isChecked,
                showLensControls = binding.switchLensControls.isChecked,
                showCameraSwitch = binding.switchCameraSwitch.isChecked,
                showSettingsButton = binding.switchSettingsButton.isChecked,
                showPlaygroundButton = playgroundEnabled && binding.switchPlaygroundButton.isChecked,
                enableFocusPeaking = binding.switchFocusPeaking.isChecked,
                showPresetBadge = binding.switchPresetBadge.isChecked,
                showCompositionBadge = binding.switchCompositionBadge.isChecked
            )
        }

        fun updatePreview(animate: Boolean) {
            if (animate) {
                val transition = TransitionSet().apply {
                    ordering = TransitionSet.ORDERING_TOGETHER
                    addTransition(ChangeBounds())
                    addTransition(Fade())
                    duration = 180
                }
                TransitionManager.beginDelayedTransition(binding.containerPreviewContent, transition)
            }

            val spec = buildCurrentSpec()
            CameraBentoDeckView.bindAuthenticPreview(
                binding = deckBinding,
                context = context,
                prefs = settingsRepository.current(),
                spec = spec
            )
            binding.previewFocusPeakingBadge.visibility = if (spec.enableFocusPeaking) View.VISIBLE else View.GONE
            BentoDeckPreviewBinder.bindPreviewPresetBadge(binding.previewPresetBadge, context, spec.showPresetBadge)
            BentoDeckPreviewBinder.bindPreviewCompositionBadge(binding.previewCompositionBadge, context, spec.showCompositionBadge)
        }

        fun persistCurrentSwitchesAsCustom() {
            activePreviewTier = CameraUiTier.CUSTOM
            settingsRepository.edit {
                this[PreferenceKeys.SHOW_LENS_CONTROLS] = binding.switchLensControls.isChecked
                this[PreferenceKeys.SHOW_CAMERA_SWITCH_BUTTON] = binding.switchCameraSwitch.isChecked
                this[PreferenceKeys.SHOW_SETTINGS_BUTTON] = binding.switchSettingsButton.isChecked
                if (playgroundEnabled) {
                    this[PreferenceKeys.SHOW_PLAYGROUND_BUTTON] = binding.switchPlaygroundButton.isChecked
                }
                this[PreferenceKeys.SHOW_LUT_SWITCHER] = binding.switchLutSwitcher.isChecked
                this[PreferenceKeys.SHOW_HDR_PLUS_SWITCH] = binding.switchHdrPlus.isChecked
                this[PreferenceKeys.SHOW_HDR_UNDEREXPOSURE_BUTTON] = binding.switchUnderexposure.isChecked
                this[PreferenceKeys.SHOW_MOTION_PHOTO_BUTTON] = binding.switchMotionPhoto.isChecked
                this[PreferenceKeys.SHOW_MODE_SWITCH_BUTTON] = binding.switchModeSwitch.isChecked
                this[PreferenceKeys.MANUAL_CONTROLS] = binding.switchManualControls.isChecked
                this[PreferenceKeys.EXP_FOCUS_PEAKING] = binding.switchFocusPeaking.isChecked
                this[PreferenceKeys.SHOW_PRESET_BADGE] = binding.switchPresetBadge.isChecked
                this[PreferenceKeys.SHOW_COMPOSITION_BADGE] = binding.switchCompositionBadge.isChecked
                this[PreferenceKeys.UI_TIER] = CameraUiTier.CUSTOM.key
            }
            updatePreview(animate = true)
            onUpdated()
        }

        // Initialize switch states from the user's current active tier spec
        binding.switchLensControls.isChecked = initialSpec.showLensControls
        binding.switchCameraSwitch.isChecked = initialSpec.showCameraSwitch
        binding.switchSettingsButton.isChecked = initialSpec.showSettingsButton
        binding.switchPlaygroundButton.isChecked = initialSpec.showPlaygroundButton
        binding.switchLutSwitcher.isChecked = initialSpec.showLogAndLut
        binding.switchHdrPlus.isChecked = initialSpec.showHdrPlusPill
        binding.switchUnderexposure.isChecked = initialSpec.showUnderexposure
        binding.switchMotionPhoto.isChecked = initialSpec.showMotionPhoto
        binding.switchModeSwitch.isChecked = initialSpec.showModeSwitch
        binding.switchManualControls.isChecked = initialSpec.showProModule
        binding.switchFocusPeaking.isChecked = initialSpec.enableFocusPeaking
        binding.switchPresetBadge.isChecked = initialSpec.showPresetBadge
        binding.switchCompositionBadge.isChecked = initialSpec.showCompositionBadge

        updatePreview(animate = false)

        var isBulkUpdating = false
        fun wireSwitch(switchTile: top.maary.darkbag.ui.bento.BentoSwitchTile) {
            switchTile.setOnCheckedChangeListener { _, _ ->
                if (!isBulkUpdating) {
                    persistCurrentSwitchesAsCustom()
                }
            }
        }

        wireSwitch(binding.switchLensControls)
        wireSwitch(binding.switchCameraSwitch)
        wireSwitch(binding.switchSettingsButton)
        wireSwitch(binding.switchPlaygroundButton)
        wireSwitch(binding.switchLutSwitcher)
        wireSwitch(binding.switchHdrPlus)
        wireSwitch(binding.switchUnderexposure)
        wireSwitch(binding.switchMotionPhoto)
        wireSwitch(binding.switchModeSwitch)
        wireSwitch(binding.switchManualControls)
        wireSwitch(binding.switchFocusPeaking)
        wireSwitch(binding.switchPresetBadge)
        wireSwitch(binding.switchCompositionBadge)

        // Template Resets (canonical preset definitions)
        fun applyTemplateFromTier(templateTier: CameraUiTier) {
            isBulkUpdating = true
            try {
                val templateSpec = CameraBentoDeckView.resolveVisibilitySpec(settingsRepository.current(), templateTier)
                binding.switchLensControls.isChecked = templateSpec.showLensControls
                binding.switchCameraSwitch.isChecked = templateSpec.showCameraSwitch
                binding.switchSettingsButton.isChecked = templateSpec.showSettingsButton
                binding.switchPlaygroundButton.isChecked = templateSpec.showPlaygroundButton
                binding.switchLutSwitcher.isChecked = templateSpec.showLogAndLut
                binding.switchHdrPlus.isChecked = templateSpec.showHdrPlusPill
                binding.switchUnderexposure.isChecked = templateSpec.showUnderexposure
                binding.switchMotionPhoto.isChecked = templateSpec.showMotionPhoto
                binding.switchModeSwitch.isChecked = templateSpec.showModeSwitch
                binding.switchManualControls.isChecked = templateSpec.showProModule
                binding.switchFocusPeaking.isChecked = templateSpec.enableFocusPeaking
                binding.switchPresetBadge.isChecked = templateSpec.showPresetBadge
                binding.switchCompositionBadge.isChecked = templateSpec.showCompositionBadge
            } finally {
                isBulkUpdating = false
            }

            persistCurrentSwitchesAsCustom()
        }

        binding.btnTemplatePs.setOnClickListener {
            applyTemplateFromTier(CameraUiTier.POINT_AND_SHOOT)
        }

        binding.btnTemplateFilm.setOnClickListener {
            applyTemplateFromTier(CameraUiTier.FILM)
        }

        binding.btnTemplatePro.setOnClickListener {
            applyTemplateFromTier(CameraUiTier.PRO)
        }

        binding.btnCloseCustomizer.setOnClickListener {
            dialog.dismiss()
        }

        BottomSheetEdgeToEdge.configureWindow(dialog)
        BottomSheetEdgeToEdge.applyScrollableBottomInsets(binding.customizerScrollView)
        BottomSheetEdgeToEdge.configureBehavior(dialog, expandByDefault = true)
        dialog.show()
    }
}
