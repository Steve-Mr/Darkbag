package top.maary.darkbag.preset

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import top.maary.darkbag.models.BasicAdjustments
import top.maary.darkbag.models.ScenePreset
import top.maary.darkbag.models.ScenePresetCaptureConfig
import top.maary.darkbag.models.ScenePresetCategory
import top.maary.darkbag.utils.LensType

class ScenePresetDraftMapperTest {

    @Test
    fun fromPreset_builtInClonesIntoNewCustomDraft() {
        val builtIn = BuiltInScenePresets.ALL.first { it.id == "blue_hour" }
        val draft = ScenePresetDraftMapper.fromPreset(
            preset = builtIn,
            resolvedName = "Blue Hour",
            resolvedTip = "Cooler white balance",
            copySuffix = "Copy"
        )

        assertNull(draft.editingPresetId)
        assertTrue(draft.isCloningBuiltIn)
        assertEquals("blue_hour", draft.sourceBuiltInId)
        assertEquals("Blue Hour Copy", draft.name)
        assertEquals("Cooler white balance", draft.tip)
        assertEquals(listOf(LensType.WIDE), draft.preferredLensTypes)
        assertEquals(-0.3f, draft.evStops, 0.001f)
        assertEquals(6, draft.hdrBurstCount)
        assertEquals(-0.35f, draft.renderAdjustments.highlights, 0.001f)
    }

    @Test
    fun fromPreset_customEntersDirectEditMode() {
        val custom = ScenePreset(
            id = "custom_abc",
            isBuiltIn = false,
            customName = "My Film",
            customTip = "Soft highlights",
            category = ScenePresetCategory.CUSTOM,
            captureConfig = ScenePresetCaptureConfig(
                preferredLensTypes = listOf(LensType.TELE, LensType.ULTRA_WIDE),
                evStops = -0.7f,
                saveRaw = false
            ),
            renderAdjustments = BasicAdjustments(contrast = 0.2f),
            colorEngineMode = 1,
            log = "F-Log2",
            lut = "Classic.cube"
        )

        val draft = ScenePresetDraftMapper.fromPreset(
            preset = custom,
            resolvedName = "My Film",
            resolvedTip = "Soft highlights",
            copySuffix = "Copy"
        )

        assertEquals("custom_abc", draft.editingPresetId)
        assertFalse(draft.isCloningBuiltIn)
        assertEquals(listOf(LensType.ULTRA_WIDE, LensType.TELE), draft.preferredLensTypes)
        assertEquals(false, draft.saveRaw)
        assertEquals(1, draft.colorEngineMode)
        assertEquals("F-Log2", draft.log)
        assertEquals("Classic.cube", draft.lut)
    }

    @Test
    fun toggleLens_supportsMultiSelectAndPreventsEmpty() {
        var lenses = listOf(LensType.WIDE)
        lenses = ScenePresetDraftMapper.toggleLens(lenses, LensType.TELE)
        assertEquals(listOf(LensType.WIDE, LensType.TELE), lenses)

        lenses = ScenePresetDraftMapper.toggleLens(lenses, LensType.ULTRA_WIDE)
        assertEquals(listOf(LensType.ULTRA_WIDE, LensType.WIDE, LensType.TELE), lenses)

        lenses = ScenePresetDraftMapper.toggleLens(lenses, LensType.WIDE)
        lenses = ScenePresetDraftMapper.toggleLens(lenses, LensType.ULTRA_WIDE)
        assertEquals(listOf(LensType.TELE), lenses)

        // Last remaining lens cannot be deselected
        lenses = ScenePresetDraftMapper.toggleLens(lenses, LensType.TELE)
        assertEquals(listOf(LensType.TELE), lenses)
    }

    @Test
    fun toScenePreset_clampsRangesNormalizesBlankAndManualWb() {
        val draft = ScenePresetDraft(
            editingPresetId = null,
            name = "   ",
            tip = "  ",
            preferredLensTypes = emptyList(),
            evStops = 5.0f,
            saveRaw = null,
            hdrBurstCount = 12,
            hdrUnderexposureMode = "  ",
            renderAdjustments = BasicAdjustments(
                exposure = -4.0f,
                contrast = 2.0f,
                wbMode = 2,
                wbTempOffset = 25f,
                wbTintOffset = -15f,
                wbManualTempK = 15000f
            ),
            colorEngineMode = 9,
            log = "None",
            lut = "  "
        )

        val preset = ScenePresetDraftMapper.toScenePreset(
            draft = draft,
            fallbackName = "Custom 1",
            idGenerator = { "custom_fixed" }
        )

        assertEquals("custom_fixed", preset.id)
        assertFalse(preset.isBuiltIn)
        assertEquals("Custom 1", preset.customName)
        assertNull(preset.customTip)
        assertEquals(listOf(LensType.WIDE), preset.captureConfig.preferredLensTypes)
        assertEquals(2.0f, preset.captureConfig.evStops, 0.001f)
        assertEquals(8, preset.captureConfig.hdrBurstCount)
        assertNull(preset.captureConfig.hdrUnderexposureMode)
        assertEquals(-2.0f, preset.renderAdjustments.exposure, 0.001f)
        assertEquals(1.0f, preset.renderAdjustments.contrast, 0.001f)
        assertEquals(2, preset.renderAdjustments.wbMode)
        assertEquals(0f, preset.renderAdjustments.wbTempOffset, 0.001f)
        assertEquals(0f, preset.renderAdjustments.wbTintOffset, 0.001f)
        assertEquals(10000f, preset.renderAdjustments.wbManualTempK, 0.001f)
        assertEquals(3, preset.colorEngineMode)
        assertNull(preset.log)
        assertNull(preset.lut)
    }

    @Test
    fun hasUnsavedChanges_detectsCleanVsModifiedDrafts() {
        val initial = ScenePresetDraftMapper.createBlank("Custom 1")
        assertFalse(ScenePresetDraftMapper.hasUnsavedChanges(initial, initial.copy()))
        assertFalse(ScenePresetDraftMapper.hasUnsavedChanges(initial, initial.copy(name = " Custom 1 ")))
        assertTrue(ScenePresetDraftMapper.hasUnsavedChanges(initial, initial.copy(evStops = -0.3f)))
        assertTrue(
            ScenePresetDraftMapper.hasUnsavedChanges(
                initial,
                initial.copy(renderAdjustments = initial.renderAdjustments.copy(shadows = 0.2f))
            )
        )
        assertNotNull(ScenePresetDraftMapper.toScenePreset(initial, "Custom 1"))
    }
}
