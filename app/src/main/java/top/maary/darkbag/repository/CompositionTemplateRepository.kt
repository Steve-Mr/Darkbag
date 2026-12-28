package top.maary.darkbag.repository

import android.content.Context
import android.graphics.BitmapFactory
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import top.maary.darkbag.composition.BuiltInCompositionTemplates
import top.maary.darkbag.models.CompositionCategory
import top.maary.darkbag.models.CompositionOrientationPolicy
import top.maary.darkbag.models.CompositionOverlayMode
import top.maary.darkbag.models.CompositionTemplate
import top.maary.darkbag.models.ReferenceOverlayConfig
import java.io.File
import java.util.Collections
import java.util.WeakHashMap

/**
 * Persistence repository for built-in and user-imported reference [CompositionTemplate] entries,
 * active template selection, overlay opacity, and horizontal mirror state.
 */
class CompositionTemplateRepository(
    context: Context,
    private val settingsRepository: SettingsRepository = SettingsRepository.getInstance(context)
) {
    private val compositionDir = File(context.filesDir, "composition")
    private val customTemplatesFile = File(compositionDir, "custom_templates.json")
    private val lock = Any()
    @Volatile private var cachedCustomTemplates: List<CompositionTemplate>? = null

    fun getAllTemplates(): List<CompositionTemplate> {
        return BuiltInCompositionTemplates.ALL + loadCustomTemplates()
    }

    fun getCustomTemplates(): List<CompositionTemplate> = loadCustomTemplates()

    fun getTemplateById(id: String?): CompositionTemplate? {
        if (id.isNullOrBlank()) return null
        return BuiltInCompositionTemplates.findById(id) ?: loadCustomTemplates().firstOrNull { it.id == id }
    }

    fun getActiveTemplate(): CompositionTemplate? {
        return getTemplateById(settingsRepository.current().activeCompositionTemplateId)
    }

    fun setActiveTemplateId(id: String?) {
        settingsRepository.setActiveCompositionTemplateId(id)
    }

    fun getOverlayOpacity(): Float = settingsRepository.current().compositionOpacity.coerceIn(0.15f, 0.90f)

    fun setOverlayOpacity(value: Float) {
        settingsRepository.setCompositionOpacity(value)
    }

    fun isMirrored(): Boolean = settingsRepository.current().compositionMirrored

    fun setMirrored(mirrored: Boolean) {
        settingsRepository.setCompositionMirrored(mirrored)
    }

    fun saveCustomTemplate(template: CompositionTemplate) {
        val normalized = template.copy(
            isBuiltIn = false,
            category = CompositionCategory.REFERENCE,
            overlayMode = CompositionOverlayMode.REFERENCE_IMAGE
        )
        synchronized(lock) {
            val existing = loadCustomTemplatesLocked().toMutableList()
            val idx = existing.indexOfFirst { it.id == normalized.id }
            if (idx >= 0) {
                existing[idx] = normalized
            } else {
                existing.add(normalized)
            }
            writeCustomTemplatesLocked(existing)
        }
    }

    fun updateReferenceConfig(templateId: String, config: ReferenceOverlayConfig): CompositionTemplate? {
        var updated: CompositionTemplate? = null
        synchronized(lock) {
            val existing = loadCustomTemplatesLocked().toMutableList()
            val idx = existing.indexOfFirst { it.id == templateId }
            if (idx >= 0) {
                val target = existing[idx].copy(referenceConfig = config)
                existing[idx] = target
                writeCustomTemplatesLocked(existing)
                updated = target
            }
        }
        return updated
    }

    fun deleteCustomTemplate(id: String): Boolean {
        var removed: CompositionTemplate? = null
        synchronized(lock) {
            val existing = loadCustomTemplatesLocked().toMutableList()
            val idx = existing.indexOfFirst { it.id == id }
            if (idx >= 0) {
                removed = existing.removeAt(idx)
                writeCustomTemplatesLocked(existing)
            }
        }
        removed?.referenceConfig?.let { cfg ->
            runCatching { File(cfg.imagePath).takeIf { it.exists() }?.delete() }
            cfg.edgeTracePath?.let { path ->
                runCatching { File(path).takeIf { it.exists() }?.delete() }
            }
        }
        if (removed != null && settingsRepository.current().activeCompositionTemplateId == id) {
            settingsRepository.setActiveCompositionTemplateId(null)
        }
        return removed != null
    }

    private fun loadCustomTemplates(): List<CompositionTemplate> {
        cachedCustomTemplates?.let { return it }
        return synchronized(lock) {
            cachedCustomTemplates ?: loadCustomTemplatesLocked().also { cachedCustomTemplates = it }
        }
    }

    private fun loadCustomTemplatesLocked(): List<CompositionTemplate> {
        if (!customTemplatesFile.exists()) return emptyList()
        return try {
            val raw = customTemplatesFile.readText()
            if (raw.isBlank()) return emptyList()
            val arr = JSONArray(raw)
            val list = mutableListOf<CompositionTemplate>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                parseTemplate(obj)?.let { list.add(it) }
            }
            list
        } catch (e: Exception) {
            Log.e(TAG, "Failed to load custom composition templates", e)
            emptyList()
        }
    }

    private fun writeCustomTemplatesLocked(templates: List<CompositionTemplate>) {
        try {
            if (!compositionDir.exists()) {
                compositionDir.mkdirs()
            }
            val arr = JSONArray()
            templates.forEach { arr.put(serializeTemplate(it)) }
            customTemplatesFile.writeText(arr.toString())
            cachedCustomTemplates = templates.toList()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to write custom composition templates", e)
        }
    }

    private fun serializeTemplate(template: CompositionTemplate): JSONObject {
        return JSONObject().apply {
            put("id", template.id)
            put("customName", template.customName ?: "")
            put("customTip", template.customTip ?: "")
            template.referenceConfig?.let { cfg ->
                put("referenceConfig", JSONObject().apply {
                    put("imagePath", cfg.imagePath)
                    put("edgeTracePath", cfg.edgeTracePath ?: JSONObject.NULL)
                    put("edgeTraceEnabled", cfg.edgeTraceEnabled)
                    put("opacity", cfg.opacity.toDouble())
                    put("scale", cfg.scale.toDouble())
                    put("offsetX", cfg.offsetX.toDouble())
                    put("offsetY", cfg.offsetY.toDouble())
                    if (cfg.imageWidth > 0) put("imageWidth", cfg.imageWidth)
                    if (cfg.imageHeight > 0) put("imageHeight", cfg.imageHeight)
                })
            }
        }
    }

    private fun parseTemplate(obj: JSONObject): CompositionTemplate? {
        val id = obj.optString("id")
        if (id.isBlank()) return null
        val refObj = obj.optJSONObject("referenceConfig") ?: return null
        val imagePath = refObj.optString("imagePath")
        if (imagePath.isBlank()) return null

        var imageWidth = refObj.optInt("imageWidth", 0)
        var imageHeight = refObj.optInt("imageHeight", 0)
        if (imageWidth <= 0 || imageHeight <= 0) {
            val imgFile = File(imagePath)
            if (imgFile.exists()) {
                runCatching {
                    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(imgFile.absolutePath, opts)
                    if (opts.outWidth > 0 && opts.outHeight > 0) {
                        imageWidth = opts.outWidth
                        imageHeight = opts.outHeight
                    }
                }
            }
        }

        val refConfig = ReferenceOverlayConfig(
            imagePath = imagePath,
            edgeTracePath = refObj.takeIf { it.has("edgeTracePath") && !it.isNull("edgeTracePath") }
                ?.optString("edgeTracePath")
                ?.takeIf { it.isNotBlank() },
            edgeTraceEnabled = refObj.optBoolean("edgeTraceEnabled", true),
            opacity = refObj.optDouble("opacity", 0.45).toFloat().coerceIn(0.15f, 0.90f),
            scale = refObj.optDouble("scale", 1.0).toFloat().coerceIn(0.35f, 3.0f),
            offsetX = refObj.optDouble("offsetX", 0.0).toFloat().coerceIn(-1.0f, 1.0f),
            offsetY = refObj.optDouble("offsetY", 0.0).toFloat().coerceIn(-1.0f, 1.0f),
            imageWidth = imageWidth,
            imageHeight = imageHeight
        )

        return CompositionTemplate(
            id = id,
            isBuiltIn = false,
            customName = obj.optString("customName").takeIf { it.isNotBlank() },
            customTip = obj.optString("customTip").takeIf { it.isNotBlank() },
            category = CompositionCategory.REFERENCE,
            overlayMode = CompositionOverlayMode.REFERENCE_IMAGE,
            referenceConfig = refConfig,
            orientationPolicy = CompositionOrientationPolicy.MATCH_REFERENCE_ASPECT
        )
    }

    companion object {
        private const val TAG = "CompositionTemplateRepo"
        private val instances: MutableMap<Context, CompositionTemplateRepository> =
            Collections.synchronizedMap(WeakHashMap())

        fun getInstance(context: Context): CompositionTemplateRepository {
            val appContext = context.applicationContext ?: context
            return instances[appContext] ?: synchronized(this) {
                instances.getOrPut(appContext) {
                    CompositionTemplateRepository(appContext)
                }
            }
        }
    }
}
