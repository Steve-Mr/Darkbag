package top.maary.darkbag.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import top.maary.darkbag.R
import top.maary.darkbag.models.BasicAdjustments
import top.maary.darkbag.models.ScenePreset
import top.maary.darkbag.pipeline.model.DigitalEmulsionCatalog
import top.maary.darkbag.pipeline.model.DigitalPrintCatalog
import top.maary.darkbag.preset.ScenePresetDraft
import top.maary.darkbag.preset.ScenePresetDraftMapper
import top.maary.darkbag.repository.PreferenceKeys
import top.maary.darkbag.repository.ScenePresetRepository
import top.maary.darkbag.utils.LensType
import top.maary.darkbag.utils.LutManager

data class ScenePresetEditorUiState(
    val draft: ScenePresetDraft = ScenePresetDraft(),
    val initialDraft: ScenePresetDraft = ScenePresetDraft(),
    val isLoaded: Boolean = false,
    val isEditingExisting: Boolean = false,
    val isCloningBuiltIn: Boolean = false,
    val hasUnsavedChanges: Boolean = false
)

/**
 * State-driven ViewModel for [top.maary.darkbag.fragments.ScenePresetEditorFragment].
 */
class ScenePresetEditorViewModel(application: Application) : AndroidViewModel(application) {

    private val presetRepository by lazy { ScenePresetRepository.getInstance(getApplication()) }
    private val lutManager by lazy { LutManager(getApplication()) }

    private val _uiState = MutableStateFlow(ScenePresetEditorUiState())
    val uiState: StateFlow<ScenePresetEditorUiState> = _uiState.asStateFlow()

    private var loadedKey: String? = null
    private var hasLoadedOnce: Boolean = false

    fun load(presetId: String?) {
        if (hasLoadedOnce && loadedKey == presetId) return
        loadedKey = presetId
        hasLoadedOnce = true

        val app = getApplication<Application>()
        val existing = presetId?.let { presetRepository.getPresetById(it) }
        val draft = if (existing != null) {
            ScenePresetDraftMapper.fromPreset(
                preset = existing,
                resolvedName = existing.resolveName(app),
                resolvedTip = existing.resolveTip(app),
                copySuffix = app.getString(R.string.preset_copy_suffix)
            )
        } else {
            val nextIndex = presetRepository.getCustomPresets().size + 1
            ScenePresetDraftMapper.createBlank(
                defaultName = app.getString(R.string.preset_custom_default_name, nextIndex)
            )
        }

        _uiState.value = ScenePresetEditorUiState(
            draft = draft,
            initialDraft = draft,
            isLoaded = true,
            isEditingExisting = draft.editingPresetId != null,
            isCloningBuiltIn = draft.isCloningBuiltIn,
            hasUnsavedChanges = draft.isCloningBuiltIn
        )
    }

    private fun updateDraft(transform: (ScenePresetDraft) -> ScenePresetDraft) {
        _uiState.update { state ->
            val updated = transform(state.draft)
            val dirty = state.isCloningBuiltIn ||
                !state.isEditingExisting && state.initialDraft.name != updated.name ||
                ScenePresetDraftMapper.hasUnsavedChanges(state.initialDraft, updated)
            state.copy(draft = updated, hasUnsavedChanges = dirty)
        }
    }

    fun updateName(name: String) = updateDraft { it.copy(name = name) }
    fun updateTip(tip: String) = updateDraft { it.copy(tip = tip) }
    fun toggleLens(lens: LensType) = updateDraft {
        it.copy(preferredLensTypes = ScenePresetDraftMapper.toggleLens(it.preferredLensTypes, lens))
    }

    fun updateEvStops(evStops: Float) = updateDraft {
        it.copy(evStops = evStops.coerceIn(ScenePresetDraftMapper.EV_MIN, ScenePresetDraftMapper.EV_MAX))
    }

    fun updateSaveRaw(saveRaw: Boolean?) = updateDraft { it.copy(saveRaw = saveRaw) }
    fun updateHdrBurstCount(count: Int?) = updateDraft { it.copy(hdrBurstCount = count?.coerceIn(3, 8)) }
    fun updateHdrUnderexposureMode(mode: String?) = updateDraft {
        it.copy(hdrUnderexposureMode = mode?.takeIf { m -> m.isNotBlank() })
    }

    fun updateExposure(value: Float) = updateDraft {
        it.copy(
            renderAdjustments = it.renderAdjustments.copy(
                exposure = value.coerceIn(ScenePresetDraftMapper.RENDER_EXPOSURE_MIN, ScenePresetDraftMapper.RENDER_EXPOSURE_MAX)
            )
        )
    }

    fun updateContrast(value: Float) = updateDraft {
        it.copy(renderAdjustments = it.renderAdjustments.copy(contrast = value.coerceIn(ScenePresetDraftMapper.TONE_MIN, ScenePresetDraftMapper.TONE_MAX)))
    }

    fun updateHighlights(value: Float) = updateDraft {
        it.copy(renderAdjustments = it.renderAdjustments.copy(highlights = value.coerceIn(ScenePresetDraftMapper.TONE_MIN, ScenePresetDraftMapper.TONE_MAX)))
    }

    fun updateShadows(value: Float) = updateDraft {
        it.copy(renderAdjustments = it.renderAdjustments.copy(shadows = value.coerceIn(ScenePresetDraftMapper.TONE_MIN, ScenePresetDraftMapper.TONE_MAX)))
    }

    fun updateWhites(value: Float) = updateDraft {
        it.copy(renderAdjustments = it.renderAdjustments.copy(whites = value.coerceIn(ScenePresetDraftMapper.TONE_MIN, ScenePresetDraftMapper.TONE_MAX)))
    }

    fun updateBlacks(value: Float) = updateDraft {
        it.copy(renderAdjustments = it.renderAdjustments.copy(blacks = value.coerceIn(ScenePresetDraftMapper.TONE_MIN, ScenePresetDraftMapper.TONE_MAX)))
    }

    fun updateSaturation(value: Float) = updateDraft {
        it.copy(renderAdjustments = it.renderAdjustments.copy(saturation = value.coerceIn(ScenePresetDraftMapper.TONE_MIN, ScenePresetDraftMapper.TONE_MAX)))
    }

    fun resetToneAdjustments() = updateDraft {
        val wbMode = it.renderAdjustments.wbMode
        val wbTempOffset = it.renderAdjustments.wbTempOffset
        val wbTintOffset = it.renderAdjustments.wbTintOffset
        val wbManualTempK = it.renderAdjustments.wbManualTempK
        it.copy(
            renderAdjustments = BasicAdjustments(
                wbMode = wbMode,
                wbTempOffset = wbTempOffset,
                wbTintOffset = wbTintOffset,
                wbManualTempK = wbManualTempK
            )
        )
    }

    fun updateWbMode(wbMode: Int) = updateDraft {
        it.copy(renderAdjustments = it.renderAdjustments.copy(wbMode = wbMode.coerceIn(0, 2)))
    }

    fun updateWbTempOffset(value: Float) = updateDraft {
        it.copy(renderAdjustments = it.renderAdjustments.copy(wbTempOffset = value.coerceIn(ScenePresetDraftMapper.WB_TEMP_MIN, ScenePresetDraftMapper.WB_TEMP_MAX)))
    }

    fun updateWbTintOffset(value: Float) = updateDraft {
        it.copy(renderAdjustments = it.renderAdjustments.copy(wbTintOffset = value.coerceIn(ScenePresetDraftMapper.WB_TINT_MIN, ScenePresetDraftMapper.WB_TINT_MAX)))
    }

    fun updateWbManualTempK(value: Float) = updateDraft {
        it.copy(renderAdjustments = it.renderAdjustments.copy(wbManualTempK = value.coerceIn(ScenePresetDraftMapper.WB_KELVIN_MIN, ScenePresetDraftMapper.WB_KELVIN_MAX)))
    }

    fun updateColorEngineMode(mode: Int?) = updateDraft {
        it.copy(colorEngineMode = mode?.coerceIn(0, PreferenceKeys.COLOR_ENGINE_MODES.lastIndex))
    }

    fun updateDigitalFilmEmulsion(emulsionId: String?) = updateDraft {
        if (emulsionId.isNullOrBlank()) {
            it.copy(digitalFilmRecipe = null)
        } else {
            val stock = DigitalEmulsionCatalog.findById(emulsionId)
            val currentPrintId = it.digitalFilmRecipe?.printStyleId ?: stock.defaultPrintStyleId
            val nextRecipe = stock.toRecipe().copy(printStyleId = currentPrintId).clamped()
            it.copy(
                digitalFilmRecipe = nextRecipe,
                log = null,
                lut = null
            )
        }
    }

    fun updateDigitalFilmPrintStyle(printStyleId: String) = updateDraft {
        val current = it.digitalFilmRecipe ?: return@updateDraft it
        val cleanPrint = DigitalPrintCatalog.findById(printStyleId).id
        it.copy(digitalFilmRecipe = current.copy(printStyleId = cleanPrint).clamped())
    }

    /**
     * Updates target Log curve and clears any incompatible LUT.
     * @return true if an active LUT was cleared due to incompatibility.
     */
    fun updateLog(log: String?): Boolean {
        val normalizedLog = log?.takeIf { it.isNotBlank() && !it.equals("None", ignoreCase = true) }
        val currentLut = _uiState.value.draft.lut
        val clearedLut = currentLut != null && !lutManager.isLutCompatibleWithLog(currentLut, normalizedLog ?: "None")
        updateDraft {
            it.copy(
                log = normalizedLog,
                lut = if (clearedLut) null else it.lut,
                digitalFilmRecipe = if (normalizedLog != null) null else it.digitalFilmRecipe
            )
        }
        return clearedLut
    }

    fun updateLut(lutFileName: String?) {
        val normalizedLut = lutFileName?.takeIf { it.isNotBlank() && !it.equals("None", ignoreCase = true) }
        val pairedLog = if (normalizedLut != null) {
            val assoc = lutManager.getAssociatedLog(normalizedLut)
            val targetPref = lutManager.toTargetLogPreference(assoc)
            targetPref.takeIf { it != LutManager.LOG_NONE }
        } else {
            null
        }
        updateDraft {
            it.copy(
                lut = normalizedLut,
                log = pairedLog ?: it.log,
                digitalFilmRecipe = if (normalizedLut != null) null else it.digitalFilmRecipe
            )
        }
    }

    fun save(): ScenePreset {
        val app = getApplication<Application>()
        val nextIndex = presetRepository.getCustomPresets().size + 1
        val fallbackName = app.getString(R.string.preset_custom_default_name, nextIndex)
        val preset = ScenePresetDraftMapper.toScenePreset(_uiState.value.draft, fallbackName)
        presetRepository.saveCustomPreset(preset)
        val savedDraft = ScenePresetDraftMapper.fromPreset(
            preset = preset,
            resolvedName = preset.resolveName(app),
            resolvedTip = preset.resolveTip(app),
            copySuffix = app.getString(R.string.preset_copy_suffix)
        )
        _uiState.value = ScenePresetEditorUiState(
            draft = savedDraft,
            initialDraft = savedDraft,
            isLoaded = true,
            isEditingExisting = true,
            isCloningBuiltIn = false,
            hasUnsavedChanges = false
        )
        return preset
    }

    fun delete(): Boolean {
        val id = _uiState.value.draft.editingPresetId ?: return false
        return presetRepository.deleteCustomPreset(id)
    }
}
