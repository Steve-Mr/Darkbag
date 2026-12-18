package top.maary.darkbag.models

import android.os.Parcelable
import androidx.annotation.StringRes
import kotlinx.parcelize.Parcelize
import top.maary.darkbag.R

enum class FilmStock(
    val index: Int,
    val id: String,
    val internalPaperIndex: Int,
    val isSlide: Boolean = false,
    val isMono: Boolean = false
) {
    STANDARD(0, "darkbag_standard", internalPaperIndex = 1),
    WARM(1, "darkbag_warm", internalPaperIndex = 1),
    VIVID(2, "darkbag_vivid", internalPaperIndex = 0, isSlide = true),
    NIGHT(3, "darkbag_night", internalPaperIndex = 2),
    SOFT(4, "darkbag_soft", internalPaperIndex = 3),
    MONO(5, "darkbag_mono", internalPaperIndex = 0, isMono = true);

    @StringRes
    fun labelResId(): Int = when (this) {
        STANDARD -> R.string.film_stock_standard
        WARM -> R.string.film_stock_warm
        VIVID -> R.string.film_stock_vivid
        NIGHT -> R.string.film_stock_night
        SOFT -> R.string.film_stock_soft
        MONO -> R.string.film_stock_mono
    }

    companion object {
        fun fromIndex(index: Int): FilmStock =
            entries.getOrElse(index) { STANDARD }
    }
}

enum class FilmViewMode(val index: Int) {
    POSITIVE(0),
    NEGATIVE(1);

    companion object {
        fun fromIndex(index: Int): FilmViewMode =
            if (index == NEGATIVE.index) NEGATIVE else POSITIVE
    }
}

/**
 * Modern Darkbag film recipe matching native `FilmRecipeNative`.
 * Packed into 8 floats for JNI / C++ transport:
 * [stockIndex, internalPaperIndex, viewMode, grainScale, halationScale, 0f, 0f, exposureEv]
 */
@Parcelize
data class FilmRecipe(
    val stock: FilmStock = FilmStock.STANDARD,
    val viewMode: FilmViewMode = FilmViewMode.POSITIVE,
    val grainScale: Float = 1.0f,
    val halationScale: Float = 1.0f,
    val exposureEv: Float = 0.0f
) : Parcelable {

    fun toFloatArray(): FloatArray = floatArrayOf(
        stock.index.toFloat(),
        stock.internalPaperIndex.toFloat(),
        viewMode.index.toFloat(),
        grainScale.coerceIn(0.0f, 2.0f),
        halationScale.coerceIn(0.0f, 2.0f),
        0.0f,
        0.0f,
        exposureEv.coerceIn(-3.0f, 3.0f)
    )

    // The baked point transform includes film exposure but not spatial texture effects.
    fun previewCacheKey(): FilmRecipe = copy(grainScale = 0f, halationScale = 0f)

    companion object {
        fun fromFloatArray(arr: FloatArray?): FilmRecipe {
            if (arr == null || arr.size < 7) return FilmRecipe()
            return FilmRecipe(
                stock = FilmStock.fromIndex(arr[0].toInt()),
                viewMode = FilmViewMode.fromIndex(arr[2].toInt()),
                grainScale = arr[3].coerceIn(0.0f, 2.0f),
                halationScale = arr[4].coerceIn(0.0f, 2.0f),
                exposureEv = if (arr.size >= 8) arr[7].coerceIn(-3.0f, 3.0f) else 0.0f
            )
        }
    }
}
