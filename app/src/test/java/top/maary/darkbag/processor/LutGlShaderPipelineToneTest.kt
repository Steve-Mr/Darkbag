package top.maary.darkbag.processor

import org.junit.Assert.assertTrue
import org.junit.Test

class LutGlShaderPipelineToneTest {

    @Test
    fun previewAndRawShaders_includeToneAdjustmentUniformsAndHelper() {
        val uniforms = listOf("uContrast", "uSaturation", "uHighlights", "uShadows", "uWhites", "uBlacks")
        for (u in uniforms) {
            assertTrue("Preview shader missing $u", LutGlShaderPipeline.PREVIEW_FRAGMENT_SHADER_SRC.contains(u))
            assertTrue("RAW shader missing $u", LutGlShaderPipeline.RAW_FRAGMENT_SHADER_SRC.contains(u))
        }
        assertTrue(LutGlShaderPipeline.PREVIEW_FRAGMENT_SHADER_SRC.contains("applyToneAdjustments("))
        assertTrue(LutGlShaderPipeline.RAW_FRAGMENT_SHADER_SRC.contains("applyToneAdjustments("))
    }
}
