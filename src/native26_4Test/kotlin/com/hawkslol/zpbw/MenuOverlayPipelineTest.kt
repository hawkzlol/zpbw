package com.hawkslol.zpbw

import com.hawkslol.zpbw.nativebridge.NativeOverlayRendering
import com.mojang.blaze3d.pipeline.RenderPipeline
import com.mojang.blaze3d.vertex.DefaultVertexFormat
import com.mojang.renderpearl.api.pipeline.CompareOp
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology
import net.minecraft.client.renderer.oit.OitStage
import net.minecraft.client.renderer.rendertype.RenderSetup
import net.minecraft.client.renderer.rendertype.RenderType
import java.util.function.Function
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MenuOverlayPipelineTest {
    @Test fun fourRenderTypesHaveMatchingVertexDepthAndTransparencyContracts() {
        val stateField = RenderType::class.java.getDeclaredField("state").apply { isAccessible = true }
        val providerField = RenderSetup::class.java.getDeclaredField("pipelineProvider").apply { isAccessible = true }
        for (lines in listOf(false, true)) for (depth in listOf(false, true)) {
            val type = NativeOverlayRendering.renderType(lines, depth)
            assertTrue(type.hasBlending())
            assertEquals(!lines, type.sortOnUpload())
            assertEquals(if (lines) PrimitiveTopology.LINES else PrimitiveTopology.QUADS, type.primitiveTopology())
            assertEquals(if (lines) DefaultVertexFormat.POSITION_COLOR_NORMAL_LINE_WIDTH else DefaultVertexFormat.POSITION_COLOR,
                type.format())
            @Suppress("UNCHECKED_CAST")
            val provider = providerField.get(stateField.get(type)) as Function<OitStage?, RenderPipeline?>
            val ordinary = assertNotNull(provider.apply(null))
            assertFalse(ordinary.isCull)
            val depthState = assertNotNull(ordinary.depthStencilState)
            assertFalse(depthState.writeDepth())
            assertEquals(if (depth) CompareOp.GREATER_THAN_OR_EQUAL else CompareOp.ALWAYS_PASS, depthState.depthTest())
            for (stage in OitStage.entries) {
                if (depth) assertNotNull(provider.apply(stage)) else assertNull(provider.apply(stage))
            }
        }
    }
}
