package top.maary.darkbag.pipeline.model

import androidx.annotation.StringRes
import top.maary.darkbag.R

/**
 * Extensible registry entry for a Digital Film style or user-created emulsion recipe.
 * Milestones 2 and 3 extend this catalog without changing UI container contracts.
 */
data class DigitalFilmStyleItem(
    val id: String,
    @StringRes val nameResId: Int,
    @StringRes val descResId: Int,
    val params: DigitalFilmParams,
    val isBuiltIn: Boolean = true
)

/**
 * Central catalog of built-in Digital Film styles.
 */
object DigitalFilmCatalog {

    private val builtIns: List<DigitalFilmStyleItem> = listOf(
        DigitalFilmStyleItem(
            id = DigitalFilmParams.PRESET_DEFAULT,
            nameResId = R.string.digital_film_style_default,
            descResId = R.string.digital_film_style_default_desc,
            params = DigitalFilmParams.DEFAULT,
            isBuiltIn = true
        ),
        DigitalFilmStyleItem(
            id = DigitalFilmParams.PRESET_NEUTRAL,
            nameResId = R.string.digital_film_style_neutral,
            descResId = R.string.digital_film_style_neutral_desc,
            params = DigitalFilmParams.NEUTRAL,
            isBuiltIn = true
        ),
        DigitalFilmStyleItem(
            id = DigitalFilmParams.PRESET_AIR,
            nameResId = R.string.digital_film_style_air,
            descResId = R.string.digital_film_style_air_desc,
            params = DigitalFilmParams.AIR,
            isBuiltIn = true
        ),
        DigitalFilmStyleItem(
            id = DigitalFilmParams.PRESET_NOCTURNE,
            nameResId = R.string.digital_film_style_nocturne,
            descResId = R.string.digital_film_style_nocturne_desc,
            params = DigitalFilmParams.NOCTURNE,
            isBuiltIn = true
        ),
        DigitalFilmStyleItem(
            id = DigitalFilmParams.PRESET_SILVER_MONO,
            nameResId = R.string.digital_film_style_silver_mono,
            descResId = R.string.digital_film_style_silver_mono_desc,
            params = DigitalFilmParams.SILVER_MONO,
            isBuiltIn = true
        )
    )

    fun builtInStyles(): List<DigitalFilmStyleItem> = builtIns

    fun findById(id: String?): DigitalFilmStyleItem =
        builtIns.firstOrNull { it.id == id } ?: builtIns.first()
}
