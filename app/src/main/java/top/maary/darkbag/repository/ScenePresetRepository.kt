package top.maary.darkbag.repository

import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import top.maary.darkbag.models.BasicAdjustments
import top.maary.darkbag.models.PresetApplyScope
import top.maary.darkbag.models.ScenePreset
import top.maary.darkbag.models.ScenePresetCaptureConfig
import top.maary.darkbag.models.ScenePresetCategory
import top.maary.darkbag.preset.BuiltInScenePresets
import top.maary.darkbag.utils.LensType
import java.io.File
import java.util.Collections
import java.util.UUID
import java.util.WeakHashMap

/**
 * Persistence repository for built-in and user-defined [ScenePreset] entries,
 * active preset selection, and [PresetApplyScope].
 */
class ScenePresetRepository(
    context: Context,
    private val settingsRepository: SettingsRepository = SettingsRepository.getInstance(context)
) {
    private val presetsDir = File(context.filesDir, "presets")
    private val customPresetsFile = File(presetsDir, "custom_presets.json")
    private val lock = Any()

    fun getAllPresets(): List<ScenePreset> {
        return BuiltInScenePresets.ALL + loadCustomPresets()
    }

    fun getCustomPresets(): List<ScenePreset> = loadCustomPresets()

    fun getPresetById(id: String?): ScenePreset? {
        if (id.isNullOrBlank()) return null
        return BuiltInScenePresets.findById(id) ?: loadCustomPresets().firstOrNull { it.id == id }
    }

    fun getActivePreset(): ScenePreset? {
        return getPresetById(settingsRepository.current().activeScenePresetId)
    }

    fun setActivePresetId(id: String?) {
        settingsRepository.setActiveScenePresetId(id)
    }

    fun getApplyScope(): PresetApplyScope {
        val prefs = settingsRepository.current()
        return PresetApplyScope(
            applyLens = prefs.presetApplyLens,
            applyExposureAndRaw = prefs.presetApplyExposure,
            applyColor = prefs.presetApplyColor,
            applyComposition = prefs.presetApplyComposition
        )
    }

    fun setApplyScope(scope: PresetApplyScope) {
        settingsRepository.setPresetApplyScope(
            applyLens = scope.applyLens,
            applyExposure = scope.applyExposureAndRaw,
            applyColor = scope.applyColor,
            applyComposition = scope.applyComposition
        )
    }

    fun saveCustomPreset(preset: ScenePreset) {
        val normalized = preset.copy(
            isBuiltIn = false,
            category = ScenePresetCategory.CUSTOM
        )
        synchronized(lock) {
            val existing = loadCustomPresetsLocked().toMutableList()
            val idx = existing.indexOfFirst { it.id == normalized.id }
            if (idx >= 0) {
                existing[idx] = normalized
            } else {
                existing.add(normalized)
            }
            writeCustomPresetsLocked(existing)
        }
    }

    fun duplicatePreset(
        source: ScenePreset,
        newName: String,
        newTip: String? = null,
        newId: String = "custom_${UUID.randomUUID().toString().take(8)}"
    ): ScenePreset {
        val copy = source.copy(
            id = newId,
            isBuiltIn = false,
            nameResId = 0,
            customName = newName.trim(),
            tipResId = 0,
            customTip = (newTip ?: source.customTip)?.trim()?.takeIf { it.isNotBlank() },
            category = ScenePresetCategory.CUSTOM
        )
        saveCustomPreset(copy)
        return copy
    }

    fun deleteCustomPreset(id: String): Boolean {
        var deleted = false
        synchronized(lock) {
            val existing = loadCustomPresetsLocked().toMutableList()
            deleted = existing.removeAll { it.id == id }
            if (deleted) {
                writeCustomPresetsLocked(existing)
            }
        }
        if (deleted && settingsRepository.current().activeScenePresetId == id) {
            settingsRepository.setActiveScenePresetId(null)
        }
        return deleted
    }

    private fun loadCustomPresets(): List<ScenePreset> = synchronized(lock) {
        loadCustomPresetsLocked()
    }

    private fun loadCustomPresetsLocked(): List<ScenePreset> {
        if (!customPresetsFile.exists()) return emptyList()
        return try {
            val raw = customPresetsFile.readText()
            if (raw.isBlank()) return emptyList()
            val arr = JSONArray(raw)
            val list = mutableListOf<ScenePreset>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                parsePreset(obj)?.let { list.add(it) }
            }
            list
        } catch (e: Exception) {
            Log.e(TAG, "Failed to load custom presets", e)
            emptyList()
        }
    }

    private fun writeCustomPresetsLocked(presets: List<ScenePreset>) {
        try {
            if (!presetsDir.exists()) {
                presetsDir.mkdirs()
            }
            val arr = JSONArray()
            presets.forEach { arr.put(serializePreset(it)) }
            customPresetsFile.writeText(arr.toString())
        } catch (e: Exception) {
            Log.e(TAG, "Failed to write custom presets", e)
        }
    }

    private fun serializePreset(preset: ScenePreset): JSONObject {
        val lensArr = JSONArray()
        preset.captureConfig.preferredLensTypes.forEach { lensArr.put(it.name) }

        val captureJson = JSONObject().apply {
            put("preferredLensTypes", lensArr)
            put("evStops", preset.captureConfig.evStops.toDouble())
            when (val raw = preset.captureConfig.saveRaw) {
                null -> put("saveRaw", JSONObject.NULL)
                else -> put("saveRaw", raw)
            }
            preset.captureConfig.hdrBurstCount?.let { put("hdrBurstCount", it) }
            preset.captureConfig.hdrUnderexposureMode?.let { put("hdrUnderexposureMode", it) }
        }

        val adj = preset.renderAdjustments
        val adjJson = JSONObject().apply {
            put("exposure", adj.exposure.toDouble())
            put("contrast", adj.contrast.toDouble())
            put("saturation", adj.saturation.toDouble())
            put("highlights", adj.highlights.toDouble())
            put("shadows", adj.shadows.toDouble())
            put("whites", adj.whites.toDouble())
            put("blacks", adj.blacks.toDouble())
            put("wbMode", adj.wbMode)
            put("wbTempOffset", adj.wbTempOffset.toDouble())
            put("wbTintOffset", adj.wbTintOffset.toDouble())
            put("wbManualTempK", adj.wbManualTempK.toDouble())
        }

        return JSONObject().apply {
            put("id", preset.id)
            put("customName", preset.customName ?: "")
            put("customTip", preset.customTip ?: "")
            put("captureConfig", captureJson)
            put("renderAdjustments", adjJson)
            preset.colorEngineMode?.let { put("colorEngineMode", it) }
            preset.log?.let { put("log", it) }
            preset.lut?.let { put("lut", it) }
            preset.compositionTemplateId?.let { put("compositionTemplateId", it) }
            preset.filmRecipe?.let { fr ->
                put("filmRecipe", JSONObject().apply {
                    put("stock", fr.stock.index)
                    put("viewMode", fr.viewMode.index)
                    put("grain", fr.grainScale.toDouble())
                    put("halation", fr.halationScale.toDouble())
                    put("exposureEv", fr.exposureEv.toDouble())
                })
            }
        }
    }

    private fun parsePreset(obj: JSONObject): ScenePreset? {
        val id = obj.optString("id")
        if (id.isBlank()) return null

        val captureObj = obj.optJSONObject("captureConfig")
        val lensArr = captureObj?.optJSONArray("preferredLensTypes")
        val lensTypes = mutableListOf<LensType>()
        if (lensArr != null) {
            for (i in 0 until lensArr.length()) {
                val name = lensArr.optString(i)
                runCatching { LensType.valueOf(name) }.getOrNull()?.let { lensTypes.add(it) }
            }
        }
        if (lensTypes.isEmpty()) lensTypes.add(LensType.WIDE)

        val saveRaw: Boolean? = if (captureObj == null || !captureObj.has("saveRaw") || captureObj.isNull("saveRaw")) {
            null
        } else {
            captureObj.optBoolean("saveRaw")
        }

        val captureConfig = ScenePresetCaptureConfig(
            preferredLensTypes = lensTypes,
            evStops = captureObj?.optDouble("evStops", 0.0)?.toFloat() ?: 0f,
            saveRaw = saveRaw,
            hdrBurstCount = captureObj?.takeIf { it.has("hdrBurstCount") && !it.isNull("hdrBurstCount") }?.optInt("hdrBurstCount"),
            hdrUnderexposureMode = captureObj?.takeIf { it.has("hdrUnderexposureMode") && !it.isNull("hdrUnderexposureMode") }
                ?.optString("hdrUnderexposureMode")
                ?.takeIf { it.isNotBlank() }
        )

        val adjObj = obj.optJSONObject("renderAdjustments")
        val adj = BasicAdjustments(
            exposure = adjObj?.optDouble("exposure", 0.0)?.toFloat() ?: 0f,
            contrast = adjObj?.optDouble("contrast", 0.0)?.toFloat() ?: 0f,
            saturation = adjObj?.optDouble("saturation", 0.0)?.toFloat() ?: 0f,
            highlights = adjObj?.optDouble("highlights", 0.0)?.toFloat() ?: 0f,
            shadows = adjObj?.optDouble("shadows", 0.0)?.toFloat() ?: 0f,
            whites = adjObj?.optDouble("whites", 0.0)?.toFloat() ?: 0f,
            blacks = adjObj?.optDouble("blacks", 0.0)?.toFloat() ?: 0f,
            wbMode = adjObj?.optInt("wbMode", 0) ?: 0,
            wbTempOffset = adjObj?.optDouble("wbTempOffset", 0.0)?.toFloat() ?: 0f,
            wbTintOffset = adjObj?.optDouble("wbTintOffset", 0.0)?.toFloat() ?: 0f,
            wbManualTempK = adjObj?.optDouble("wbManualTempK", 5500.0)?.toFloat() ?: 5500f
        )

        return ScenePreset(
            id = id,
            isBuiltIn = false,
            customName = obj.optString("customName").takeIf { it.isNotBlank() },
            customTip = obj.optString("customTip").takeIf { it.isNotBlank() },
            category = ScenePresetCategory.CUSTOM,
            captureConfig = captureConfig,
            renderAdjustments = adj,
            colorEngineMode = obj.takeIf { it.has("colorEngineMode") && !it.isNull("colorEngineMode") }?.optInt("colorEngineMode"),
            log = obj.takeIf { it.has("log") && !it.isNull("log") }?.optString("log")?.takeIf { it.isNotBlank() },
            lut = obj.takeIf { it.has("lut") && !it.isNull("lut") }?.optString("lut")?.takeIf { it.isNotBlank() },
            filmRecipe = obj.optJSONObject("filmRecipe")?.let { fr ->
                top.maary.darkbag.models.FilmRecipe(
                    stock = top.maary.darkbag.models.FilmStock.fromIndex(fr.optInt("stock", 0)),
                    viewMode = top.maary.darkbag.models.FilmViewMode.fromIndex(fr.optInt("viewMode", 0)),
                    grainScale = fr.optDouble("grain", 1.0).toFloat().coerceIn(0.0f, 2.0f),
                    halationScale = fr.optDouble("halation", 1.0).toFloat().coerceIn(0.0f, 2.0f),
                    exposureEv = fr.optDouble("exposureEv", 0.0).toFloat().coerceIn(-3.0f, 3.0f)
                )
            },
            compositionTemplateId = obj.takeIf { it.has("compositionTemplateId") && !it.isNull("compositionTemplateId") }
                ?.optString("compositionTemplateId")
                ?.takeIf { it.isNotBlank() }
        )
    }

    companion object {
        private const val TAG = "ScenePresetRepository"
        private val instances: MutableMap<Context, ScenePresetRepository> =
            Collections.synchronizedMap(WeakHashMap())

        fun getInstance(context: Context): ScenePresetRepository {
            val appContext = context.applicationContext ?: context
            return instances[appContext] ?: synchronized(this) {
                instances.getOrPut(appContext) {
                    ScenePresetRepository(appContext)
                }
            }
        }
    }
}
