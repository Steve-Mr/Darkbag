package top.maary.darkbag.pipeline.composer

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import top.maary.darkbag.pipeline.model.DigitalEmulsionCatalog
import top.maary.darkbag.pipeline.model.DigitalFilmRecipe
import top.maary.darkbag.repository.SettingsRepository
import top.maary.darkbag.utils.HalfFrameSessionStore

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HalfFrameNegativeStripTest {

    private lateinit var app: Application

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        SettingsRepository.resetForTest(app)
        SettingsRepository.getInstance(app).awaitHydratedBlocking()
    }

    @Test
    fun negativeBaseDividerColorMatchesColorOrangeMaskAndMonoNeutralGray() {
        val colorDivider = HalfFrameComposer.resolveNegativeBaseDividerColor(
            DigitalFilmRecipe.forEmulsion(DigitalEmulsionCatalog.ID_DEFAULT)
        )
        val r = Color.red(colorDivider)
        val g = Color.green(colorDivider)
        val b = Color.blue(colorDivider)
        assertTrue("Color C-41 base must have R > G > B, got ($r, $g, $b)", r > g && g > b)

        val monoDivider = HalfFrameComposer.resolveNegativeBaseDividerColor(
            DigitalFilmRecipe.forEmulsion(DigitalEmulsionCatalog.ID_SILVER_MONO)
        )
        assertEquals(Color.red(monoDivider), Color.green(monoDivider))
        assertEquals(Color.green(monoDivider), Color.blue(monoDivider))
        assertTrue("Mono base must be translucent gray > 120", Color.red(monoDivider) > 120)
    }

    @Test
    fun halfFrameComposerFillsDividerWithNegativeBaseColor() {
        val f1 = Bitmap.createBitmap(40, 60, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }
        val f2 = Bitmap.createBitmap(40, 60, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLUE) }
        val baseColor = HalfFrameComposer.resolveNegativeBaseDividerColor(
            DigitalFilmRecipe.forEmulsion(DigitalEmulsionCatalog.ID_AMBER)
        )
        val composite = HalfFrameComposer.compose(
            frame1 = f1,
            frame2 = f2,
            layout = "SBS",
            showTimestamp = false,
            flareType = -1,
            dividerColor = baseColor
        )
        try {
            assertTrue(composite != null)
            val c = composite!!
            // Center divider pixel (x = 40 + divider/2)
            val dividerPixel = c.getPixel(c.width / 2, c.height / 2)
            assertEquals(baseColor, dividerPixel)
        } finally {
            f1.recycle()
            f2.recycle()
            composite?.recycle()
        }
    }

    @Test
    fun halfFrameSessionStorePersistsAndClearsRollRecipeJson() {
        val store = HalfFrameSessionStore(app)
        val profile = HalfFrameSessionStore.PROFILE_HALF_SIDE
        val recipeJson = DigitalFilmRecipe.forEmulsion(DigitalEmulsionCatalog.ID_NOCTURNE).toJson().toString()

        store.clearProfile(profile)
        Thread.sleep(100)
        store.markStep(1, captureTimeMillis = System.currentTimeMillis(), profile = profile, digitalFilmRecipeJson = recipeJson)
        Thread.sleep(200)

        val session1 = store.readSession(profile = profile)
        assertEquals(recipeJson, session1.digitalFilmRecipeJson)

        // Subsequent markStep(1, ...) without digitalFilmRecipeJson must preserve the locked roll recipe
        store.markStep(1, captureTimeMillis = System.currentTimeMillis(), profile = profile, digitalGain = 1.5f)
        Thread.sleep(200)
        val session1After = store.readSession(profile = profile)
        assertEquals(recipeJson, session1After.digitalFilmRecipeJson)

        store.markStep(0, profile = profile)
        Thread.sleep(200)
        val session0 = store.readSession(profile = profile)
        assertNull(session0.digitalFilmRecipeJson)
    }
}
