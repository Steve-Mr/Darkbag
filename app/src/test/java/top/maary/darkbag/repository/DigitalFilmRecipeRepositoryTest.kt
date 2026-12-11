package top.maary.darkbag.repository

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import top.maary.darkbag.pipeline.model.DigitalEmulsionCatalog
import top.maary.darkbag.pipeline.model.DigitalFilmRecipe
import top.maary.darkbag.pipeline.model.DigitalPrintCatalog
import top.maary.darkbag.pipeline.model.EmulsionOverrides
import top.maary.darkbag.pipeline.model.PrintAdjustments
import java.io.File

@RunWith(RobolectricTestRunner::class)
class DigitalFilmRecipeRepositoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun saveListFindAndDeletePersistAcrossRepositoryInstances() {
        val file = File(tempFolder.root, "digital_film_recipes.json")
        val repo1 = DigitalFilmRecipeRepository(file)
        assertTrue(repo1.listAll().isEmpty())

        val recipe = DigitalFilmRecipe.forEmulsion(DigitalEmulsionCatalog.ID_AMBER).copy(
            printStyleId = DigitalPrintCatalog.ID_DEEP_PRINT,
            emulsionOverrides = EmulsionOverrides(exposureRatingEv = 0.75f, developmentPush = 0.5f, grainScale = 1.25f),
            printAdjustments = PrintAdjustments(autoMetering = false, densityOffset = -0.10f, printerLightR = 0.04f)
        )
        val saved = repo1.save("Warm Afternoon", recipe)
        assertEquals("Warm Afternoon", saved.name)
        assertEquals(recipe.clamped(), saved.recipe)

        val repo2 = DigitalFilmRecipeRepository(file)
        val listed = repo2.listAll()
        assertEquals(1, listed.size)
        assertEquals(saved.id, listed[0].id)
        assertNotNull(repo2.findById(saved.id))

        assertTrue(repo2.delete(saved.id))
        assertFalse(repo2.delete(saved.id))
        assertNull(repo2.findById(saved.id))
        assertTrue(repo2.listAll().isEmpty())
    }

    @Test
    fun corruptJsonRecoversGracefullyToEmptyList() {
        val file = File(tempFolder.root, "corrupt_recipes.json")
        file.writeText("{not valid json array")
        val repo = DigitalFilmRecipeRepository(file)
        assertTrue(repo.listAll().isEmpty())
    }
}
