package top.maary.darkbag.repository

import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import top.maary.darkbag.pipeline.model.DigitalFilmRecipe
import java.io.File
import java.util.UUID

/**
 * Saved user-authored Digital Film recipe persisted in app-private storage.
 */
data class SavedDigitalFilmRecipe(
    val id: String,
    val name: String,
    val recipe: DigitalFilmRecipe,
    val createdAtMs: Long = System.currentTimeMillis()
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put(KEY_ID, id)
        put(KEY_NAME, name)
        put(KEY_RECIPE, recipe.clamped().toJson())
        put(KEY_CREATED_AT, createdAtMs)
    }

    companion object {
        private const val KEY_ID = "id"
        private const val KEY_NAME = "name"
        private const val KEY_RECIPE = "recipe"
        private const val KEY_CREATED_AT = "created_at_ms"

        fun fromJson(json: JSONObject?): SavedDigitalFilmRecipe? {
            if (json == null) return null
            val id = json.optString(KEY_ID, "").trim()
            val name = json.optString(KEY_NAME, "").trim()
            val recipe = DigitalFilmRecipe.fromJson(json.optJSONObject(KEY_RECIPE)) ?: return null
            if (id.isEmpty() || name.isEmpty()) return null
            val createdAt = json.optLong(KEY_CREATED_AT, 0L)
            return SavedDigitalFilmRecipe(
                id = id,
                name = name,
                recipe = recipe.clamped(),
                createdAtMs = createdAt
            )
        }
    }
}

/**
 * Repository managing user-saved custom Digital Film recipes (`filesDir/digital_film_recipes.json`).
 */
class DigitalFilmRecipeRepository internal constructor(
    private val storageFile: File
) {
    private val lock = Any()

    fun listAll(): List<SavedDigitalFilmRecipe> = synchronized(lock) {
        readListLocked()
    }

    fun findById(id: String): SavedDigitalFilmRecipe? = synchronized(lock) {
        readListLocked().firstOrNull { it.id == id }
    }

    fun save(name: String, recipe: DigitalFilmRecipe): SavedDigitalFilmRecipe = synchronized(lock) {
        val cleanName = name.trim().ifEmpty { recipe.emulsionId }
        val existing = readListLocked().toMutableList()
        val entry = SavedDigitalFilmRecipe(
            id = UUID.randomUUID().toString(),
            name = cleanName,
            recipe = recipe.clamped(),
            createdAtMs = System.currentTimeMillis()
        )
        existing.add(0, entry)
        writeListLocked(existing)
        entry
    }

    fun delete(id: String): Boolean = synchronized(lock) {
        val existing = readListLocked()
        val filtered = existing.filterNot { it.id == id }
        if (filtered.size == existing.size) return@synchronized false
        writeListLocked(filtered)
        true
    }

    private fun readListLocked(): List<SavedDigitalFilmRecipe> {
        if (!storageFile.exists()) return emptyList()
        return try {
            val raw = storageFile.readText()
            if (raw.isBlank()) return emptyList()
            val arr = JSONArray(raw)
            val result = ArrayList<SavedDigitalFilmRecipe>(arr.length())
            for (i in 0 until arr.length()) {
                SavedDigitalFilmRecipe.fromJson(arr.optJSONObject(i))?.let { result.add(it) }
            }
            result
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to read saved digital film recipes; returning empty list", t)
            emptyList()
        }
    }

    private fun writeListLocked(items: List<SavedDigitalFilmRecipe>) {
        try {
            storageFile.parentFile?.mkdirs()
            val arr = JSONArray()
            items.forEach { arr.put(it.toJson()) }
            storageFile.writeText(arr.toString())
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to persist saved digital film recipes", t)
        }
    }

    companion object {
        private const val TAG = "DigitalFilmRecipeRepo"
        private const val FILE_NAME = "digital_film_recipes.json"

        @Volatile
        private var instance: DigitalFilmRecipeRepository? = null

        fun getInstance(context: Context): DigitalFilmRecipeRepository {
            return instance ?: synchronized(this) {
                instance ?: DigitalFilmRecipeRepository(
                    File(context.applicationContext.filesDir, FILE_NAME)
                ).also { instance = it }
            }
        }
    }
}
