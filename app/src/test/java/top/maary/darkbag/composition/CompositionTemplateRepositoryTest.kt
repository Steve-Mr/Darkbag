package top.maary.darkbag.composition

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import top.maary.darkbag.models.CompositionCategory
import top.maary.darkbag.models.CompositionOverlayMode
import top.maary.darkbag.models.CompositionTemplate
import top.maary.darkbag.models.ReferenceOverlayConfig
import top.maary.darkbag.repository.CompositionTemplateRepository
import top.maary.darkbag.repository.SettingsRepository
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE)
class CompositionTemplateRepositoryTest {

    private lateinit var context: Context
    private lateinit var settingsRepo: SettingsRepository
    private lateinit var repo: CompositionTemplateRepository

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        File(context.filesDir, "composition").deleteRecursively()
        File(context.filesDir, "composition_refs").deleteRecursively()
        SettingsRepository.resetForTest(context)
        settingsRepo = SettingsRepository.getInstance(context)
        settingsRepo.awaitHydratedBlocking()
        repo = CompositionTemplateRepository(context, settingsRepo)
    }

    @Test
    fun builtInTemplates_hasSixteenUniqueEntries() {
        assertEquals(16, BuiltInCompositionTemplates.ALL.size)
        assertEquals(16, BuiltInCompositionTemplates.ALL.map { it.id }.toSet().size)
        assertNotNull(BuiltInCompositionTemplates.findById("food_flatlay_90"))
        assertNotNull(BuiltInCompositionTemplates.findById("portrait_half_rule"))
        assertNull(BuiltInCompositionTemplates.findById("does_not_exist"))
    }

    @Test
    fun customReferenceTemplate_roundTripsUpdatesAndDeletesFiles() {
        val refsDir = File(context.filesDir, "composition_refs").apply { mkdirs() }
        val origFile = File(refsDir, "ref_1_orig.jpg").apply { writeText("img") }
        val edgeFile = File(refsDir, "ref_1_edge.png").apply { writeText("edge") }

        val custom = CompositionTemplate(
            id = "ref_1",
            isBuiltIn = false,
            customName = "Coffee Ref",
            customTip = "Match cup angle",
            category = CompositionCategory.REFERENCE,
            overlayMode = CompositionOverlayMode.REFERENCE_IMAGE,
            referenceConfig = ReferenceOverlayConfig(
                imagePath = origFile.absolutePath,
                edgeTracePath = edgeFile.absolutePath,
                edgeTraceEnabled = true,
                opacity = 0.5f,
                scale = 1.2f,
                offsetX = 0.1f,
                offsetY = -0.05f
            )
        )
        repo.saveCustomTemplate(custom)
        repo.setActiveTemplateId("ref_1")

        val reloaded = CompositionTemplateRepository(context, settingsRepo)
        val loaded = reloaded.getTemplateById("ref_1")
        assertNotNull(loaded)
        assertEquals("Coffee Ref", loaded?.customName)
        assertEquals(1.2f, loaded?.referenceConfig?.scale ?: 0f, 0.001f)
        assertEquals(0.1f, loaded?.referenceConfig?.offsetX ?: 0f, 0.001f)

        val updatedCfg = loaded!!.referenceConfig!!.copy(edgeTraceEnabled = false, scale = 1.5f)
        reloaded.updateReferenceConfig("ref_1", updatedCfg)
        assertFalse(reloaded.getTemplateById("ref_1")!!.referenceConfig!!.edgeTraceEnabled)
        assertEquals(1.5f, reloaded.getTemplateById("ref_1")!!.referenceConfig!!.scale, 0.001f)

        assertTrue(reloaded.deleteCustomTemplate("ref_1"))
        assertNull(reloaded.getTemplateById("ref_1"))
        assertFalse(origFile.exists())
        assertFalse(edgeFile.exists())
        assertNull(reloaded.getActiveTemplate())
    }
}
