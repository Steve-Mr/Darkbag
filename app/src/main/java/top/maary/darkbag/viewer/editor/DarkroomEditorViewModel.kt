package top.maary.darkbag.viewer.editor

import android.app.Application
import android.graphics.Bitmap
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.maary.darkbag.models.BasicAdjustments
import top.maary.darkbag.models.EditConfig
import top.maary.darkbag.models.ImageGroup
import top.maary.darkbag.pipeline.darkroom.DarkroomRenderEngine
import top.maary.darkbag.pipeline.darkroom.model.DarkroomRenderSpec
import top.maary.darkbag.pipeline.darkroom.model.RenderOutputFormat
import top.maary.darkbag.pipeline.darkroom.model.normalizedForRender
import top.maary.darkbag.pipeline.darkroom.sink.BitmapPreviewSink
import top.maary.darkbag.pipeline.model.DigitalEmulsionCatalog
import top.maary.darkbag.pipeline.model.DigitalFilmRecipe
import top.maary.darkbag.pipeline.model.DigitalFilmViewMode
import top.maary.darkbag.pipeline.model.EmulsionOverrides
import top.maary.darkbag.pipeline.model.LensOpticsParams
import top.maary.darkbag.repository.ImageRepository
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 图像编辑器响应式 ViewModel (DarkroomEditorViewModel).
 * 统一管理编辑状态、滑块数值换算、半格参数隔离与防抖预览渲染。
 */
class DarkroomEditorViewModel(
    application: Application
) : AndroidViewModel(application) {

    companion object {
        private const val TAG = "DarkroomEditorViewModel"
        const val EXPOSURE_MIN = -3.0f
        const val EXPOSURE_MAX = 3.0f
        const val ADJUSTMENT_MIN = -1.0f
        const val ADJUSTMENT_MAX = 1.0f
        private const val PREVIEW_DEBOUNCE_MS = 150L
    }

    private val repository by lazy { ImageRepository(getApplication()) }

    private val _uiState = MutableStateFlow(DarkroomEditorUiState())
    val uiState: StateFlow<DarkroomEditorUiState> = _uiState.asStateFlow()

    private var activeGroup: ImageGroup? = null
    private var sourceDngBytes1: ByteArray? = null
    private var sourceDngBytes2: ByteArray? = null
    private var cachedBitmap1: Bitmap? = null
    private var cachedBitmap2: Bitmap? = null
    private var cachedNegativeBitmap: Bitmap? = null
    private var lastPreviewConfig: EditConfig? = null
    private var lastNegativeFingerprint: NegativeFingerprint? = null
    private var selectedLensIndex: Int = 0
    private var previewJob: Job? = null

    private data class NegativeFrameAdjustKey(
        val exposure: Float,
        val wbMode: Int,
        val wbTempOffset: Float,
        val wbTintOffset: Float,
        val wbManualTempK: Float
    )

    private data class NegativeFingerprint(
        val baseName: String,
        val emulsionId: String,
        val emulsionOverrides: EmulsionOverrides,
        val optics: LensOpticsParams,
        val exposure: Float,
        val wbMode: Int,
        val wbTempOffset: Float,
        val wbTintOffset: Float,
        val wbManualTempK: Float,
        val selectedHalfFrameIndex: Int,
        val selectedLensIndex: Int,
        val isSwapped: Boolean,
        val halfFrameKeys: List<NegativeFrameAdjustKey>
    )

    private data class RenderedPreviewResult(
        val primaryBitmap: Bitmap?,
        val frame1Bitmap: Bitmap?,
        val frame2Bitmap: Bitmap?,
        val negCopyBitmap: Bitmap?
    )

    private fun buildNegativeFingerprint(group: ImageGroup, config: EditConfig): NegativeFingerprint {
        val recipe = (config.digitalFilmRecipe ?: DigitalFilmRecipe.DEFAULT).clamped()
        val halfFrameKeys = config.adjustments.orEmpty().map { adj ->
            NegativeFrameAdjustKey(
                exposure = adj.exposure,
                wbMode = adj.wbMode,
                wbTempOffset = adj.wbTempOffset,
                wbTintOffset = adj.wbTintOffset,
                wbManualTempK = adj.wbManualTempK
            )
        }
        return NegativeFingerprint(
            baseName = group.baseName,
            emulsionId = recipe.emulsionId,
            emulsionOverrides = recipe.emulsionOverrides,
            optics = recipe.optics,
            exposure = config.exposure,
            wbMode = config.wbMode,
            wbTempOffset = config.wbTempOffset,
            wbTintOffset = config.wbTintOffset,
            wbManualTempK = config.wbManualTempK,
            selectedHalfFrameIndex = _uiState.value.selectedHalfFrameIndex,
            selectedLensIndex = selectedLensIndex,
            isSwapped = config.isSwapped,
            halfFrameKeys = halfFrameKeys
        )
    }

    private fun clearNegativeCache() {
        cachedNegativeBitmap = null
        lastNegativeFingerprint = null
    }

    internal fun computeCanUseDigitalFilmViewModes(group: ImageGroup?, config: EditConfig?): Boolean {
        if (group == null || group.isRawVideo || group.rawVideoUri != null) return false
        val hasDng = group.dngUri != null || group.dngUri1 != null || group.dngUri2 != null || group.multiDngUris.isNotEmpty()
        if (!hasDng) return false
        val logVal = config?.log
        val lutVal = config?.lut
        val logBlank = logVal.isNullOrBlank() || logVal == "None"
        val lutBlank = lutVal.isNullOrBlank() || lutVal == "None"
        return logBlank && lutBlank
    }

    fun processIntent(intent: DarkroomEditorUserIntent) {
        when (intent) {
            is DarkroomEditorUserIntent.SetActiveGroup -> handleSetActiveGroup(intent.group)
            is DarkroomEditorUserIntent.ApplyScenePreset -> handleApplyScenePreset(intent.preset)
            is DarkroomEditorUserIntent.EnterEditMode -> handleEnterEditMode(intent.group, intent.dngBytes1, intent.dngBytes2)
            is DarkroomEditorUserIntent.ExitEditMode -> handleExitEditMode(intent.apply)
            is DarkroomEditorUserIntent.SelectTab -> handleSelectTab(intent.tabIndex)
            is DarkroomEditorUserIntent.SelectHalfFrameIndex -> handleSelectHalfFrameIndex(intent.index)
            is DarkroomEditorUserIntent.UpdateSlider1 -> handleUpdateSlider(1, intent.value)
            is DarkroomEditorUserIntent.UpdateSlider2 -> handleUpdateSlider(2, intent.value)
            is DarkroomEditorUserIntent.SetLut -> handleSetLut(intent.lutFileName)
            is DarkroomEditorUserIntent.SetLog -> handleSetLog(intent.logName)
            is DarkroomEditorUserIntent.SetLutOpticalFinish -> handleSetLutOpticalFinish(intent.enabled)
            is DarkroomEditorUserIntent.SelectDigitalFilm -> handleSelectDigitalFilm(intent.recipe)
            is DarkroomEditorUserIntent.SetFlareType -> handleSetFlareType(intent.flareType)
            DarkroomEditorUserIntent.ToggleTimestamp -> handleToggleTimestamp()
            DarkroomEditorUserIntent.ToggleSwap -> handleToggleSwap()
            DarkroomEditorUserIntent.ResetAdjustments -> handleResetAdjustments()
            is DarkroomEditorUserIntent.SetWbMode -> handleSetWbMode(intent.mode)
            is DarkroomEditorUserIntent.SetDigitalFilmViewMode -> handleSetDigitalFilmViewMode(intent.mode, intent.renderPositiveIfNeeded)
            is DarkroomEditorUserIntent.SelectMultiCameraLens -> handleSelectMultiCameraLens(intent.lensIndex)
            is DarkroomEditorUserIntent.SetFilmWorkbenchOpen -> handleSetFilmWorkbenchOpen(intent.open)
            is DarkroomEditorUserIntent.SelectFilmWorkbenchGroup -> handleSelectFilmWorkbenchGroup(intent.groupIndex)
            is DarkroomEditorUserIntent.UpdateDigitalFilmRecipe -> handleUpdateDigitalFilmRecipe(intent.recipe)
            DarkroomEditorUserIntent.ResetDigitalFilmRecipe -> handleResetDigitalFilmRecipe()
            is DarkroomEditorUserIntent.SetDngBytes -> {
                sourceDngBytes1 = intent.bytes1
                sourceDngBytes2 = intent.bytes2
            }
        }
    }

    private fun handleSetActiveGroup(group: ImageGroup) {
        val isSameGroup = activeGroup?.baseName == group.baseName
        val currentState = _uiState.value
        if (isSameGroup && currentState.isAdjusted) {
            activeGroup = group
            return
        }
        val prevRecipe = currentState.activeConfig?.digitalFilmRecipe
        activeGroup = group
        val isHalfFrame = group.isHalfFrame()
        val baseConfig = (group.editConfig?.copy() ?: EditConfig()).normalizedForRender()
        val sliderState = calculateSliderState(
            tabPos = currentState.selectedTab,
            config = baseConfig,
            isHalfFrame = isHalfFrame,
            selectedHalfFrameIndex = currentState.selectedHalfFrameIndex
        )

        val lutName = if (!baseConfig.lut.isNullOrBlank() && baseConfig.lut != "None") {
            baseConfig.lut.substringBeforeLast(".")
        } else {
            "None"
        }
        val logName = if (!baseConfig.log.isNullOrBlank() && baseConfig.log != "None") baseConfig.log else "None"
        val currentWbMode = if (isHalfFrame) {
            val adjIndex = if (baseConfig.isSwapped) 1 - currentState.selectedHalfFrameIndex else currentState.selectedHalfFrameIndex
            baseConfig.adjustments?.getOrNull(adjIndex)?.wbMode ?: 0
        } else {
            baseConfig.wbMode
        }

        val canFilmView = computeCanUseDigitalFilmViewModes(group, baseConfig)
        val preservedViewMode = if (isSameGroup && canFilmView) currentState.digitalFilmViewMode else DigitalFilmViewMode.POSITIVE
        if (!isSameGroup || !canFilmView) {
            previewJob?.cancel()
            clearNegativeCache()
            if (!isSameGroup) {
                selectedLensIndex = 0
                sourceDngBytes1 = null
                sourceDngBytes2 = null
                cachedBitmap1 = null
                cachedBitmap2 = null
                lastPreviewConfig = null
            }
        }
        _uiState.update { current ->
            current.copy(
                isHalfFrame = isHalfFrame,
                activeConfig = baseConfig,
                originalConfig = baseConfig.copy(),
                isAdjusted = false,
                currentLutName = lutName,
                currentLogName = logName,
                showTimestamp = baseConfig.showTimestamp,
                flareType = baseConfig.flareType,
                isSwapped = baseConfig.isSwapped,
                wbMode = currentWbMode,
                slider1Label = sliderState.label1,
                slider1Min = sliderState.min1,
                slider1Max = sliderState.max1,
                slider1Value = sliderState.value1,
                slider1DisplayValue = sliderState.display1,
                slider2Label = sliderState.label2,
                slider2Min = sliderState.min2,
                slider2Max = sliderState.max2,
                slider2Value = sliderState.value2,
                slider2DisplayValue = sliderState.display2,
                isSlider2Visible = sliderState.isSlider2Visible,
                previewBitmap = if (isSameGroup && preservedViewMode == DigitalFilmViewMode.NEGATIVE) current.previewBitmap else null,
                digitalFilmViewMode = preservedViewMode,
                isFilmWorkbenchOpen = if (isSameGroup && canFilmView) current.isFilmWorkbenchOpen else false,
                canUseDigitalFilmViewModes = canFilmView
            )
        }
        if (isSameGroup && preservedViewMode == DigitalFilmViewMode.NEGATIVE && baseConfig.digitalFilmRecipe != prevRecipe) {
            clearNegativeCache()
            scheduleDebouncedPreview(baseConfig, immediate = true)
        }
    }

    private fun handleEnterEditMode(group: ImageGroup, dngBytes1: ByteArray?, dngBytes2: ByteArray?) {
        activeGroup = group
        if (dngBytes1 != null) sourceDngBytes1 = dngBytes1
        if (dngBytes2 != null) sourceDngBytes2 = dngBytes2

        val isHalfFrame = group.isHalfFrame()
        val baseConfig = (_uiState.value.activeConfig ?: group.editConfig?.copy() ?: EditConfig()).normalizedForRender()
        val sliderState = calculateSliderState(
            tabPos = _uiState.value.selectedTab,
            config = baseConfig,
            isHalfFrame = isHalfFrame,
            selectedHalfFrameIndex = _uiState.value.selectedHalfFrameIndex
        )
        val currentWbMode = if (isHalfFrame) {
            val adjIndex = if (baseConfig.isSwapped) 1 - _uiState.value.selectedHalfFrameIndex else _uiState.value.selectedHalfFrameIndex
            baseConfig.adjustments?.getOrNull(adjIndex)?.wbMode ?: 0
        } else {
            baseConfig.wbMode
        }

        _uiState.update { current ->
            current.copy(
                isEditing = true,
                isHalfFrame = isHalfFrame,
                activeConfig = baseConfig,
                originalConfig = current.originalConfig ?: baseConfig.copy(),
                wbMode = currentWbMode,
                slider1Label = sliderState.label1,
                slider1Min = sliderState.min1,
                slider1Max = sliderState.max1,
                slider1Value = sliderState.value1,
                slider1DisplayValue = sliderState.display1,
                slider2Label = sliderState.label2,
                slider2Min = sliderState.min2,
                slider2Max = sliderState.max2,
                slider2Value = sliderState.value2,
                slider2DisplayValue = sliderState.display2,
                isSlider2Visible = sliderState.isSlider2Visible
            )
        }
    }

    private fun handleExitEditMode(apply: Boolean) {
        if (!apply) {
            val restoredConfig = _uiState.value.originalConfig?.copy()
            val isHalfFrame = _uiState.value.isHalfFrame
            val sliderState = calculateSliderState(
                tabPos = _uiState.value.selectedTab,
                config = restoredConfig ?: EditConfig(),
                isHalfFrame = isHalfFrame,
                selectedHalfFrameIndex = _uiState.value.selectedHalfFrameIndex
            )
            val restoredWbMode = if (isHalfFrame) {
                val adjIndex = if (restoredConfig?.isSwapped == true) 1 - _uiState.value.selectedHalfFrameIndex else _uiState.value.selectedHalfFrameIndex
                restoredConfig?.adjustments?.getOrNull(adjIndex)?.wbMode ?: 0
            } else {
                restoredConfig?.wbMode ?: 0
            }

            _uiState.update { current ->
                current.copy(
                    isEditing = false,
                    isAdjusted = false,
                    activeConfig = restoredConfig,
                    wbMode = restoredWbMode,
                    slider1Value = sliderState.value1,
                    slider1DisplayValue = sliderState.display1,
                    slider2Value = sliderState.value2,
                    slider2DisplayValue = sliderState.display2,
                    previewBitmap = null
                )
            }
            if (restoredConfig != null) {
                scheduleDebouncedPreview(restoredConfig)
            }
        } else {
            _uiState.update { it.copy(isEditing = false) }
        }
    }

    private fun handleSelectTab(tabIndex: Int) {
        val config = _uiState.value.activeConfig ?: EditConfig()
        val sliderState = calculateSliderState(
            tabPos = tabIndex,
            config = config,
            isHalfFrame = _uiState.value.isHalfFrame,
            selectedHalfFrameIndex = _uiState.value.selectedHalfFrameIndex
        )

        _uiState.update { current ->
            current.copy(
                selectedTab = tabIndex,
                slider1Label = sliderState.label1,
                slider1Min = sliderState.min1,
                slider1Max = sliderState.max1,
                slider1Value = sliderState.value1,
                slider1DisplayValue = sliderState.display1,
                slider2Label = sliderState.label2,
                slider2Min = sliderState.min2,
                slider2Max = sliderState.max2,
                slider2Value = sliderState.value2,
                slider2DisplayValue = sliderState.display2,
                isSlider2Visible = sliderState.isSlider2Visible
            )
        }
    }

    private fun handleSelectHalfFrameIndex(index: Int) {
        val config = _uiState.value.activeConfig ?: EditConfig()
        val sliderState = calculateSliderState(
            tabPos = _uiState.value.selectedTab,
            config = config,
            isHalfFrame = _uiState.value.isHalfFrame,
            selectedHalfFrameIndex = index
        )
        val adjIndex = if (config.isSwapped) 1 - index else index
        val targetWbMode = config.adjustments?.getOrNull(adjIndex)?.wbMode ?: 0

        _uiState.update { current ->
            current.copy(
                selectedHalfFrameIndex = index,
                wbMode = targetWbMode,
                slider1Value = sliderState.value1,
                slider1DisplayValue = sliderState.display1,
                slider2Value = sliderState.value2,
                slider2DisplayValue = sliderState.display2
            )
        }
    }

    private fun handleSetWbMode(mode: Int) {
        val currentConfig = _uiState.value.activeConfig ?: EditConfig()
        val isHalfFrame = _uiState.value.isHalfFrame
        val selectedIndex = _uiState.value.selectedHalfFrameIndex
        val updatedConfig = if (isHalfFrame) {
            val adjs = currentConfig.adjustments?.toMutableList() ?: mutableListOf(BasicAdjustments(), BasicAdjustments())
            while (adjs.size < 2) adjs.add(BasicAdjustments())
            val adjIndex = if (currentConfig.isSwapped) 1 - selectedIndex else selectedIndex
            adjs[adjIndex] = adjs[adjIndex].copy(wbMode = mode)
            currentConfig.copy(adjustments = adjs)
        } else {
            currentConfig.copy(wbMode = mode)
        }

        _uiState.update { current ->
            current.copy(
                isAdjusted = true,
                activeConfig = updatedConfig,
                wbMode = mode
            )
        }
        scheduleDebouncedPreview(updatedConfig)
    }

    private fun handleUpdateSlider(sliderId: Int, value: Float) {
        val currentConfig = _uiState.value.activeConfig ?: EditConfig()
        val updatedConfig = applySliderChange(
            sliderId = sliderId,
            value = value,
            tabPos = _uiState.value.selectedTab,
            currentConfig = currentConfig,
            isHalfFrame = _uiState.value.isHalfFrame,
            selectedHalfFrameIndex = _uiState.value.selectedHalfFrameIndex
        )

        val sliderState = calculateSliderState(
            tabPos = _uiState.value.selectedTab,
            config = updatedConfig,
            isHalfFrame = _uiState.value.isHalfFrame,
            selectedHalfFrameIndex = _uiState.value.selectedHalfFrameIndex
        )

        _uiState.update { current ->
            current.copy(
                isAdjusted = true,
                activeConfig = updatedConfig,
                slider1Value = sliderState.value1,
                slider1DisplayValue = sliderState.display1,
                slider2Value = sliderState.value2,
                slider2DisplayValue = sliderState.display2
            )
        }

        scheduleDebouncedPreview(updatedConfig)
    }

    private fun handleSetLut(lutFileName: String?) {
        val currentConfig = _uiState.value.activeConfig ?: EditConfig()
        val updatedConfig = currentConfig.copy(lut = lutFileName ?: "None")
        val lutName = if (!lutFileName.isNullOrBlank() && lutFileName != "None") {
            lutFileName.substringBeforeLast(".")
        } else {
            "None"
        }

        val canFilmView = computeCanUseDigitalFilmViewModes(activeGroup, updatedConfig)
        _uiState.update { current ->
            current.copy(
                isAdjusted = true,
                activeConfig = updatedConfig,
                currentLutName = lutName,
                canUseDigitalFilmViewModes = canFilmView,
                digitalFilmViewMode = if (canFilmView) current.digitalFilmViewMode else DigitalFilmViewMode.POSITIVE,
                isFilmWorkbenchOpen = if (canFilmView) current.isFilmWorkbenchOpen else false
            )
        }
        if (!canFilmView) clearNegativeCache()
        scheduleDebouncedPreview(updatedConfig)
    }

    private fun handleSetLog(logName: String?) {
        val currentConfig = _uiState.value.activeConfig ?: EditConfig()
        val updatedConfig = currentConfig.copy(log = logName ?: "None")
        val cleanLog = if (!logName.isNullOrBlank() && logName != "None") logName else "None"
        val canFilmView = computeCanUseDigitalFilmViewModes(activeGroup, updatedConfig)

        _uiState.update { current ->
            current.copy(
                isAdjusted = true,
                activeConfig = updatedConfig,
                currentLogName = cleanLog,
                canUseDigitalFilmViewModes = canFilmView,
                digitalFilmViewMode = if (canFilmView) current.digitalFilmViewMode else DigitalFilmViewMode.POSITIVE,
                isFilmWorkbenchOpen = if (canFilmView) current.isFilmWorkbenchOpen else false
            )
        }
        if (!canFilmView) clearNegativeCache()
        scheduleDebouncedPreview(updatedConfig)
    }

    private fun handleSetLutOpticalFinish(enabled: Boolean) {
        val currentConfig = _uiState.value.activeConfig ?: EditConfig()
        val nextEngineMode = if (currentConfig.colorEngineMode == 4 || currentConfig.colorEngineMode == 5) {
            top.maary.darkbag.pipeline.model.DigitalFilmRecipe.resolveNativeColorEngineMode(enabled)
        } else {
            currentConfig.colorEngineMode
        }
        val updatedConfig = currentConfig.copy(
            enableLutOpticalFinish = enabled,
            colorEngineMode = nextEngineMode
        )
        _uiState.update { current ->
            current.copy(
                isAdjusted = true,
                activeConfig = updatedConfig
            )
        }
        scheduleDebouncedPreview(updatedConfig)
    }

    private fun handleSelectDigitalFilm(recipe: DigitalFilmRecipe) {
        val currentConfig = _uiState.value.activeConfig ?: EditConfig()
        val cleanRecipe = recipe.clamped()
        val updatedConfig = currentConfig.copy(
            log = "None",
            lut = "None",
            colorEngineMode = DigitalFilmRecipe.resolveNativeColorEngineMode(currentConfig.enableLutOpticalFinish),
            digitalFilmRecipe = cleanRecipe
        )
        val canFilmView = computeCanUseDigitalFilmViewModes(activeGroup, updatedConfig)
        _uiState.update { current ->
            current.copy(
                isAdjusted = true,
                activeConfig = updatedConfig,
                currentLogName = "None",
                currentLutName = "None",
                canUseDigitalFilmViewModes = canFilmView
            )
        }
        scheduleDebouncedPreview(updatedConfig)
    }

    private fun handleSetDigitalFilmViewMode(
        mode: DigitalFilmViewMode,
        renderPositiveIfNeeded: Boolean = true
    ) {
        val state = _uiState.value
        if (!state.canUseDigitalFilmViewModes && mode != DigitalFilmViewMode.POSITIVE) return
        if (state.digitalFilmViewMode == mode) return

        val group = activeGroup
        val cfg = state.activeConfig

        if (mode == DigitalFilmViewMode.POSITIVE) {
            previewJob?.cancel()
            _uiState.update { current ->
                current.copy(
                    digitalFilmViewMode = DigitalFilmViewMode.POSITIVE,
                    isGeneratingPreview = if (current.isAdjusted && renderPositiveIfNeeded && cfg != null) current.isGeneratingPreview else false,
                    previewBitmap = if (!current.isAdjusted || !renderPositiveIfNeeded) null else current.previewBitmap,
                    previewVersion = if (!current.isAdjusted || !renderPositiveIfNeeded) current.previewVersion + 1 else current.previewVersion
                )
            }
            if (state.isAdjusted && renderPositiveIfNeeded && cfg != null) {
                scheduleDebouncedPreview(cfg, immediate = true)
            }
            return
        }

        // mode == DigitalFilmViewMode.NEGATIVE
        if (group != null && cfg != null) {
            val fp = buildNegativeFingerprint(group, cfg)
            val cached = cachedNegativeBitmap
            if (cached != null && !cached.isRecycled && fp == lastNegativeFingerprint) {
                val copyBmp = cached.copy(Bitmap.Config.ARGB_8888, false)
                if (copyBmp != null) {
                    previewJob?.cancel()
                    _uiState.update { current ->
                        current.copy(
                            digitalFilmViewMode = DigitalFilmViewMode.NEGATIVE,
                            isGeneratingPreview = false,
                            previewBitmap = copyBmp,
                            previewVersion = current.previewVersion + 1
                        )
                    }
                    return
                }
            }
        }

        _uiState.update { current ->
            current.copy(digitalFilmViewMode = DigitalFilmViewMode.NEGATIVE)
        }
        if (cfg != null) {
            scheduleDebouncedPreview(cfg, immediate = true)
        }
    }

    private fun handleSelectMultiCameraLens(lensIndex: Int) {
        if (selectedLensIndex == lensIndex) return
        selectedLensIndex = lensIndex
        sourceDngBytes1 = null
        sourceDngBytes2 = null
        clearNegativeCache()
        if (_uiState.value.digitalFilmViewMode == DigitalFilmViewMode.NEGATIVE) {
            previewJob?.cancel()
            _uiState.update { current ->
                current.copy(
                    digitalFilmViewMode = DigitalFilmViewMode.POSITIVE,
                    isGeneratingPreview = false,
                    previewBitmap = null,
                    previewVersion = current.previewVersion + 1
                )
            }
        }
    }

    private fun handleSetFilmWorkbenchOpen(open: Boolean) {
        _uiState.update { current ->
            current.copy(
                isFilmWorkbenchOpen = open,
                isEditing = if (open) false else current.isEditing
            )
        }
    }

    private fun handleSelectFilmWorkbenchGroup(groupIndex: Int) {
        _uiState.update { it.copy(selectedFilmWorkbenchGroup = groupIndex.coerceIn(0, 2)) }
    }

    private fun handleUpdateDigitalFilmRecipe(recipe: DigitalFilmRecipe) {
        handleSelectDigitalFilm(recipe)
    }

    private fun handleResetDigitalFilmRecipe() {
        val currentEmulsion = _uiState.value.activeConfig?.digitalFilmRecipe?.emulsionId
            ?: DigitalEmulsionCatalog.ID_DEFAULT
        val defaultForStock = DigitalEmulsionCatalog.findById(currentEmulsion).toRecipe()
        handleSelectDigitalFilm(defaultForStock)
    }

    private fun handleSetFlareType(flareType: Int) {
        val currentConfig = _uiState.value.activeConfig ?: EditConfig()
        val updatedConfig = currentConfig.copy(flareType = flareType)

        _uiState.update { current ->
            current.copy(
                isAdjusted = true,
                activeConfig = updatedConfig,
                flareType = flareType
            )
        }
        scheduleDebouncedPreview(updatedConfig)
    }

    private fun handleToggleTimestamp() {
        val currentConfig = _uiState.value.activeConfig ?: EditConfig()
        val nextTimestamp = !currentConfig.showTimestamp
        val updatedConfig = currentConfig.copy(showTimestamp = nextTimestamp)

        _uiState.update { current ->
            current.copy(
                isAdjusted = true,
                activeConfig = updatedConfig,
                showTimestamp = nextTimestamp
            )
        }
        scheduleDebouncedPreview(updatedConfig)
    }

    private fun handleToggleSwap() {
        val currentConfig = _uiState.value.activeConfig ?: EditConfig()
        val nextSwap = !currentConfig.isSwapped
        val updatedConfig = currentConfig.copy(isSwapped = nextSwap)

        val sliderState = calculateSliderState(
            tabPos = _uiState.value.selectedTab,
            config = updatedConfig,
            isHalfFrame = _uiState.value.isHalfFrame,
            selectedHalfFrameIndex = _uiState.value.selectedHalfFrameIndex
        )

        _uiState.update { current ->
            current.copy(
                isAdjusted = true,
                activeConfig = updatedConfig,
                isSwapped = nextSwap,
                slider1Value = sliderState.value1,
                slider1DisplayValue = sliderState.display1,
                slider2Value = sliderState.value2,
                slider2DisplayValue = sliderState.display2
            )
        }
        scheduleDebouncedPreview(updatedConfig)
    }

    private fun handleApplyScenePreset(preset: top.maary.darkbag.models.ScenePreset) {
        val currentConfig = _uiState.value.activeConfig ?: EditConfig()
        val isHalfFrame = _uiState.value.isHalfFrame
        val selectedHalfFrameIndex = _uiState.value.selectedHalfFrameIndex
        val adj = preset.renderAdjustments

        val nextOpticalFinish = preset.enableLutOpticalFinish ?: currentConfig.enableLutOpticalFinish
        val applyPresetFilmRecipe = preset.digitalFilmRecipe != null &&
            preset.log.isNullOrBlank() &&
            preset.lut.isNullOrBlank()
        val nextDigitalFilmRecipe = if (applyPresetFilmRecipe) {
            preset.digitalFilmRecipe.clamped()
        } else {
            currentConfig.digitalFilmRecipe
        }
        val nextLog = if (applyPresetFilmRecipe) "None" else (preset.log ?: currentConfig.log)
        val nextLut = if (applyPresetFilmRecipe) "None" else (preset.lut ?: currentConfig.lut)

        val updatedConfig = if (isHalfFrame) {
            val adjs = currentConfig.adjustments?.toMutableList() ?: mutableListOf(BasicAdjustments(), BasicAdjustments())
            while (adjs.size < 2) adjs.add(BasicAdjustments())
            val adjIndex = if (currentConfig.isSwapped) 1 - selectedHalfFrameIndex else selectedHalfFrameIndex
            val old = adjs[adjIndex]
            adjs[adjIndex] = old.copy(
                contrast = adj.contrast,
                saturation = adj.saturation,
                highlights = adj.highlights,
                shadows = adj.shadows,
                whites = adj.whites,
                blacks = adj.blacks,
                wbMode = adj.wbMode,
                wbTempOffset = adj.wbTempOffset,
                wbTintOffset = adj.wbTintOffset,
                wbManualTempK = adj.wbManualTempK
            )
            currentConfig.copy(
                adjustments = adjs,
                colorEngineMode = preset.colorEngineMode ?: currentConfig.colorEngineMode,
                log = nextLog,
                lut = nextLut,
                digitalFilmRecipe = nextDigitalFilmRecipe,
                enableLutOpticalFinish = nextOpticalFinish
            )
        } else {
            currentConfig.copy(
                contrast = adj.contrast,
                saturation = adj.saturation,
                highlights = adj.highlights,
                shadows = adj.shadows,
                whites = adj.whites,
                blacks = adj.blacks,
                wbMode = adj.wbMode,
                wbTempOffset = adj.wbTempOffset,
                wbTintOffset = adj.wbTintOffset,
                wbManualTempK = adj.wbManualTempK,
                colorEngineMode = preset.colorEngineMode ?: currentConfig.colorEngineMode,
                log = nextLog,
                lut = nextLut,
                digitalFilmRecipe = nextDigitalFilmRecipe,
                enableLutOpticalFinish = nextOpticalFinish
            )
        }

        val sliderState = calculateSliderState(
            tabPos = _uiState.value.selectedTab,
            config = updatedConfig,
            isHalfFrame = isHalfFrame,
            selectedHalfFrameIndex = selectedHalfFrameIndex
        )
        val lutName = if (!updatedConfig.lut.isNullOrBlank() && updatedConfig.lut != "None") {
            updatedConfig.lut.substringBeforeLast(".")
        } else {
            "None"
        }
        val logName = if (!updatedConfig.log.isNullOrBlank() && updatedConfig.log != "None") updatedConfig.log else "None"
        val canFilmView = computeCanUseDigitalFilmViewModes(activeGroup, updatedConfig)
        if (!canFilmView) clearNegativeCache()

        _uiState.update { current ->
            current.copy(
                isAdjusted = true,
                activeConfig = updatedConfig,
                wbMode = adj.wbMode,
                currentLutName = lutName,
                currentLogName = logName,
                canUseDigitalFilmViewModes = canFilmView,
                digitalFilmViewMode = if (canFilmView) current.digitalFilmViewMode else DigitalFilmViewMode.POSITIVE,
                isFilmWorkbenchOpen = if (canFilmView) current.isFilmWorkbenchOpen else false,
                slider1Label = sliderState.label1,
                slider1Min = sliderState.min1,
                slider1Max = sliderState.max1,
                slider1Value = sliderState.value1,
                slider1DisplayValue = sliderState.display1,
                slider2Label = sliderState.label2,
                slider2Min = sliderState.min2,
                slider2Max = sliderState.max2,
                slider2Value = sliderState.value2,
                slider2DisplayValue = sliderState.display2,
                isSlider2Visible = sliderState.isSlider2Visible
            )
        }
        scheduleDebouncedPreview(updatedConfig)
    }

    private fun handleResetAdjustments() {
        previewJob?.cancel()
        cachedBitmap1 = null
        cachedBitmap2 = null
        clearNegativeCache()
        lastPreviewConfig = null

        val baseConfig = (activeGroup?.editConfig?.copy() ?: EditConfig()).normalizedForRender()
        val isHalfFrame = activeGroup?.isHalfFrame() == true
        val sliderState = calculateSliderState(
            tabPos = 0,
            config = baseConfig,
            isHalfFrame = isHalfFrame,
            selectedHalfFrameIndex = 0
        )
        val resetWbMode = if (isHalfFrame) {
            baseConfig.adjustments?.getOrNull(0)?.wbMode ?: 0
        } else {
            baseConfig.wbMode
        }

        val lutName = if (!baseConfig.lut.isNullOrBlank() && baseConfig.lut != "None") {
            baseConfig.lut.substringBeforeLast(".")
        } else {
            "None"
        }
        val logName = if (!baseConfig.log.isNullOrBlank() && baseConfig.log != "None") baseConfig.log else "None"

        _uiState.update { current ->
            current.copy(
                isEditing = false,
                isAdjusted = false,
                activeConfig = baseConfig,
                originalConfig = baseConfig.copy(),
                selectedTab = 0,
                selectedHalfFrameIndex = 0,
                wbMode = resetWbMode,
                currentLutName = lutName,
                currentLogName = logName,
                showTimestamp = baseConfig.showTimestamp,
                flareType = baseConfig.flareType,
                isSwapped = baseConfig.isSwapped,
                slider1Label = sliderState.label1,
                slider1Min = sliderState.min1,
                slider1Max = sliderState.max1,
                slider1Value = sliderState.value1,
                slider1DisplayValue = sliderState.display1,
                slider2Label = sliderState.label2,
                slider2Min = sliderState.min2,
                slider2Max = sliderState.max2,
                slider2Value = sliderState.value2,
                slider2DisplayValue = sliderState.display2,
                isSlider2Visible = sliderState.isSlider2Visible,
                previewBitmap = null,
                previewVersion = current.previewVersion + 1
            )
        }
    }

    private fun scheduleDebouncedPreview(config: EditConfig, immediate: Boolean = false) {
        val group = activeGroup ?: return
        if (group.isRawVideo || group.rawVideoUri != null) return

        val viewMode = _uiState.value.digitalFilmViewMode
        val expectedBaseName = group.baseName
        val expectedFingerprint = buildNegativeFingerprint(group, config)
        val expectedLensIndex = selectedLensIndex
        val snapshotLastConfig = lastPreviewConfig
        val snapshotCached1 = cachedBitmap1
        val snapshotCached2 = cachedBitmap2
        val snapshotBytes1 = sourceDngBytes1
        val snapshotBytes2 = sourceDngBytes2

        previewJob?.cancel()
        if (immediate) {
            _uiState.update { it.copy(isGeneratingPreview = true) }
        }
        previewJob = viewModelScope.launch {
            if (!immediate) {
                delay(PREVIEW_DEBOUNCE_MS)
                _uiState.update { it.copy(isGeneratingPreview = true) }
            }

            val rendered = withContext(Dispatchers.IO) {
                try {
                    val context = getApplication<Application>()
                    val forceUpdate1 = snapshotLastConfig == null ||
                            snapshotLastConfig.log != config.log ||
                            snapshotLastConfig.lut != config.lut ||
                            snapshotLastConfig.colorEngineMode != config.colorEngineMode ||
                            snapshotLastConfig.enableLutOpticalFinish != config.enableLutOpticalFinish ||
                            snapshotLastConfig.digitalFilmRecipe != config.digitalFilmRecipe ||
                            snapshotLastConfig.exposure != config.exposure ||
                            snapshotLastConfig.contrast != config.contrast ||
                            snapshotLastConfig.saturation != config.saturation ||
                            snapshotLastConfig.highlights != config.highlights ||
                            snapshotLastConfig.shadows != config.shadows ||
                            snapshotLastConfig.whites != config.whites ||
                            snapshotLastConfig.blacks != config.blacks ||
                            snapshotLastConfig.wbMode != config.wbMode ||
                            snapshotLastConfig.wbTempOffset != config.wbTempOffset ||
                            snapshotLastConfig.wbTintOffset != config.wbTintOffset ||
                            snapshotLastConfig.wbManualTempK != config.wbManualTempK ||
                            snapshotLastConfig.adjustments?.getOrNull(0) != config.adjustments?.getOrNull(0)

                    val forceUpdate2 = snapshotLastConfig == null ||
                            snapshotLastConfig.log != config.log ||
                            snapshotLastConfig.lut != config.lut ||
                            snapshotLastConfig.colorEngineMode != config.colorEngineMode ||
                            snapshotLastConfig.enableLutOpticalFinish != config.enableLutOpticalFinish ||
                            snapshotLastConfig.digitalFilmRecipe != config.digitalFilmRecipe ||
                            snapshotLastConfig.adjustments?.getOrNull(1) != config.adjustments?.getOrNull(1)

                    val primaryMode = if (viewMode == DigitalFilmViewMode.NEGATIVE) {
                        DigitalFilmViewMode.NEGATIVE
                    } else {
                        DigitalFilmViewMode.POSITIVE
                    }
                    val previewSink = BitmapPreviewSink()
                    val spec = DarkroomRenderSpec.fromImageGroup(
                        context = context,
                        group = group,
                        editConfig = config,
                        sink = previewSink,
                        outputFormat = RenderOutputFormat.BITMAP,
                        downsampleFactor = 0,
                        cachedBytes1 = snapshotBytes1,
                        cachedBytes2 = snapshotBytes2,
                        cachedFrame1Bitmap = if (forceUpdate1 || primaryMode == DigitalFilmViewMode.NEGATIVE) null else snapshotCached1,
                        cachedFrame2Bitmap = if (forceUpdate2 || primaryMode == DigitalFilmViewMode.NEGATIVE) null else snapshotCached2,
                        downsampleHalfFrame = false,
                        repository = repository,
                        digitalFilmViewMode = primaryMode,
                        selectedLensIndex = expectedLensIndex
                    )
                    val result = DarkroomRenderEngine.render(context, spec)
                    if (result.success && result.bitmap != null) {
                        val negCopy = if (primaryMode == DigitalFilmViewMode.NEGATIVE) {
                            result.bitmap.copy(Bitmap.Config.ARGB_8888, false)
                        } else {
                            null
                        }
                        RenderedPreviewResult(
                            primaryBitmap = result.bitmap,
                            frame1Bitmap = result.frame1Bitmap,
                            frame2Bitmap = result.frame2Bitmap,
                            negCopyBitmap = negCopy
                        )
                    } else {
                        RenderedPreviewResult(null, null, null, null)
                    }
                } catch (e: Throwable) {
                    Log.e(TAG, "Failed to render debounced preview", e)
                    RenderedPreviewResult(null, null, null, null)
                }
            }

            if (activeGroup?.baseName != expectedBaseName) {
                return@launch
            }
            if (rendered.primaryBitmap != null) {
                if (viewMode == DigitalFilmViewMode.NEGATIVE) {
                    if (rendered.negCopyBitmap != null) {
                        cachedNegativeBitmap = rendered.negCopyBitmap
                        lastNegativeFingerprint = expectedFingerprint
                    }
                } else {
                    if (rendered.frame1Bitmap != null) cachedBitmap1 = rendered.frame1Bitmap
                    if (rendered.frame2Bitmap != null) cachedBitmap2 = rendered.frame2Bitmap
                    lastPreviewConfig = config.copy()
                }
            }

            val primaryBitmap = rendered.primaryBitmap
            _uiState.update { current ->
                current.copy(
                    isGeneratingPreview = false,
                    previewBitmap = primaryBitmap ?: current.previewBitmap,
                    previewVersion = if (primaryBitmap != null) current.previewVersion + 1 else current.previewVersion
                )
            }
        }
    }

    fun getCachedDngBytes(): Pair<ByteArray?, ByteArray?> = Pair(sourceDngBytes1, sourceDngBytes2)

    override fun onCleared() {
        super.onCleared()
        previewJob?.cancel()
        cachedBitmap1 = null
        cachedBitmap2 = null
        clearNegativeCache()
        sourceDngBytes1 = null
        sourceDngBytes2 = null
    }

    private data class SliderState(
        val label1: String,
        val min1: Float,
        val max1: Float,
        val value1: Float,
        val display1: String,
        val label2: String,
        val min2: Float,
        val max2: Float,
        val value2: Float,
        val display2: String,
        val isSlider2Visible: Boolean
    )

    private fun calculateSliderState(
        tabPos: Int,
        config: EditConfig,
        isHalfFrame: Boolean,
        selectedHalfFrameIndex: Int
    ): SliderState {
        val target = if (isHalfFrame) {
            val adjIndex = if (config.isSwapped) 1 - selectedHalfFrameIndex else selectedHalfFrameIndex
            config.adjustments?.getOrNull(adjIndex) ?: BasicAdjustments()
        } else {
            BasicAdjustments(
                exposure = config.exposure,
                contrast = config.contrast,
                saturation = config.saturation,
                highlights = config.highlights,
                shadows = config.shadows,
                whites = config.whites,
                blacks = config.blacks,
                digitalGain = config.digitalGain,
                wbMode = config.wbMode,
                wbTempOffset = config.wbTempOffset,
                wbTintOffset = config.wbTintOffset,
                wbManualTempK = config.wbManualTempK
            )
        }

        return when (tabPos) {
            0 -> SliderState(
                label1 = "Exposure",
                min1 = EXPOSURE_MIN,
                max1 = EXPOSURE_MAX,
                value1 = target.exposure.coerceIn(EXPOSURE_MIN, EXPOSURE_MAX),
                display1 = String.format(Locale.US, "%.2f EV", target.exposure),
                label2 = "Contrast",
                min2 = ADJUSTMENT_MIN,
                max2 = ADJUSTMENT_MAX,
                value2 = target.contrast.coerceIn(ADJUSTMENT_MIN, ADJUSTMENT_MAX),
                display2 = String.format(Locale.US, "%.2f", target.contrast),
                isSlider2Visible = true
            )
            1 -> SliderState(
                label1 = "Highlights",
                min1 = ADJUSTMENT_MIN,
                max1 = ADJUSTMENT_MAX,
                value1 = target.highlights.coerceIn(ADJUSTMENT_MIN, ADJUSTMENT_MAX),
                display1 = String.format(Locale.US, "%.2f", target.highlights),
                label2 = "Shadows",
                min2 = ADJUSTMENT_MIN,
                max2 = ADJUSTMENT_MAX,
                value2 = target.shadows.coerceIn(ADJUSTMENT_MIN, ADJUSTMENT_MAX),
                display2 = String.format(Locale.US, "%.2f", target.shadows),
                isSlider2Visible = true
            )
            2 -> SliderState(
                label1 = "Whites",
                min1 = ADJUSTMENT_MIN,
                max1 = ADJUSTMENT_MAX,
                value1 = target.whites.coerceIn(ADJUSTMENT_MIN, ADJUSTMENT_MAX),
                display1 = String.format(Locale.US, "%.2f", target.whites),
                label2 = "Blacks",
                min2 = ADJUSTMENT_MIN,
                max2 = ADJUSTMENT_MAX,
                value2 = target.blacks.coerceIn(ADJUSTMENT_MIN, ADJUSTMENT_MAX),
                display2 = String.format(Locale.US, "%.2f", target.blacks),
                isSlider2Visible = true
            )
            3 -> SliderState(
                label1 = "Temp",
                min1 = -100.0f,
                max1 = 100.0f,
                value1 = target.wbTempOffset.coerceIn(-100.0f, 100.0f),
                display1 = String.format(Locale.US, "%+d", target.wbTempOffset.roundToInt()),
                label2 = "Tint",
                min2 = -80.0f,
                max2 = 80.0f,
                value2 = target.wbTintOffset.coerceIn(-80.0f, 80.0f),
                display2 = String.format(Locale.US, "%+d", target.wbTintOffset.roundToInt()),
                isSlider2Visible = true
            )
            else -> SliderState(
                label1 = "Saturation",
                min1 = ADJUSTMENT_MIN,
                max1 = ADJUSTMENT_MAX,
                value1 = target.saturation.coerceIn(ADJUSTMENT_MIN, ADJUSTMENT_MAX),
                display1 = String.format(Locale.US, "%.2f", target.saturation),
                label2 = "",
                min2 = ADJUSTMENT_MIN,
                max2 = ADJUSTMENT_MAX,
                value2 = 0f,
                display2 = "",
                isSlider2Visible = false
            )
        }
    }

    private fun applySliderChange(
        sliderId: Int,
        value: Float,
        tabPos: Int,
        currentConfig: EditConfig,
        isHalfFrame: Boolean,
        selectedHalfFrameIndex: Int
    ): EditConfig {
        val updateBasic: (BasicAdjustments) -> BasicAdjustments = { old ->
            when (tabPos) {
                0 -> if (sliderId == 1) old.copy(exposure = value) else old.copy(contrast = value)
                1 -> if (sliderId == 1) old.copy(highlights = value) else old.copy(shadows = value)
                2 -> if (sliderId == 1) old.copy(whites = value) else old.copy(blacks = value)
                3 -> if (sliderId == 1) old.copy(wbTempOffset = value) else old.copy(wbTintOffset = value)
                4 -> if (sliderId == 1) old.copy(saturation = value) else old
                else -> old
            }
        }

        return if (isHalfFrame) {
            val adjs = currentConfig.adjustments?.toMutableList() ?: mutableListOf(BasicAdjustments(), BasicAdjustments())
            while (adjs.size < 2) adjs.add(BasicAdjustments())
            val adjIndex = if (currentConfig.isSwapped) 1 - selectedHalfFrameIndex else selectedHalfFrameIndex
            adjs[adjIndex] = updateBasic(adjs[adjIndex])
            currentConfig.copy(adjustments = adjs)
        } else {
            val basic = updateBasic(
                BasicAdjustments(
                    exposure = currentConfig.exposure,
                    contrast = currentConfig.contrast,
                    saturation = currentConfig.saturation,
                    highlights = currentConfig.highlights,
                    shadows = currentConfig.shadows,
                    whites = currentConfig.whites,
                    blacks = currentConfig.blacks,
                    digitalGain = currentConfig.digitalGain,
                    wbMode = currentConfig.wbMode,
                    wbTempOffset = currentConfig.wbTempOffset,
                    wbTintOffset = currentConfig.wbTintOffset,
                    wbManualTempK = currentConfig.wbManualTempK
                )
            )
            currentConfig.copy(
                exposure = basic.exposure,
                contrast = basic.contrast,
                highlights = basic.highlights,
                shadows = basic.shadows,
                whites = basic.whites,
                blacks = basic.blacks,
                saturation = basic.saturation,
                wbMode = basic.wbMode,
                wbTempOffset = basic.wbTempOffset,
                wbTintOffset = basic.wbTintOffset,
                wbManualTempK = basic.wbManualTempK
            )
        }
    }
}
