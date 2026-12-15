package com.hawkslol.zpbw.nativebridge

import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext
import net.minecraft.client.renderer.RenderPipelines
import net.minecraft.client.renderer.rendertype.LayeringTransform
import net.minecraft.client.renderer.rendertype.RenderSetup
import net.minecraft.client.renderer.rendertype.RenderType

internal typealias NativeOverlayContext = LevelRenderContext

internal object NativeOverlayRendering {
    fun renderType(lines: Boolean, depth: Boolean): RenderType {
        val name = "etherwarp_${if (lines) "outline" else "fill"}_${if (depth) "depth" else "visible"}"
        val pipeline = OverlayPipeline.builder(if (lines) RenderPipelines.LINES_SNIPPET else RenderPipelines.DEBUG_FILLED_SNIPPET)
            .withLocation("zpbw/$name")
            .withColorTargetState(OverlayColorTarget(OverlayBlend.TRANSLUCENT))
            .withDepthStencilState(OverlayDepth(if (depth) OverlayDepth.DEFAULT.depthTest() else OverlayCompare.ALWAYS_PASS, false))
            .withCull(false)
            .build()
        val setup = RenderSetup.builder(RenderPipelines.register(pipeline)).setLayeringTransform(LayeringTransform.VIEW_OFFSET_Z_LAYERING)
        if (!lines) setup.sortOnUpload()
        return RenderType.create("zpbw_$name", setup.createRenderSetup())
    }
}
