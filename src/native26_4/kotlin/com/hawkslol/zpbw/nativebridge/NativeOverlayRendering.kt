package com.hawkslol.zpbw.nativebridge

import com.mojang.blaze3d.pipeline.RenderPipeline
import com.mojang.blaze3d.vertex.DefaultVertexFormat
import com.mojang.renderpearl.api.pipeline.BlendFunction
import com.mojang.renderpearl.api.pipeline.ColorTargetState
import com.mojang.renderpearl.api.pipeline.CompareOp
import com.mojang.renderpearl.api.pipeline.DepthStencilState
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelSubmitContext
import net.minecraft.client.renderer.BindGroupLayouts
import net.minecraft.client.renderer.pipeline.RenderPipelines
import net.minecraft.client.renderer.pipeline.variant.LineRenderPipelineVariant
import net.minecraft.client.renderer.rendertype.LayeringTransform
import net.minecraft.client.renderer.rendertype.RenderSetup
import net.minecraft.client.renderer.rendertype.RenderType
import net.minecraft.client.renderer.rendertype.RenderTypes
import net.minecraft.resources.Identifier

internal typealias NativeOverlayContext = LevelSubmitContext

internal object NativeOverlayRendering {
    fun renderType(lines: Boolean, depth: Boolean): RenderType {
        if (depth) {
            // Both native types supply stage-aware pipelines, alpha blending and no depth writes.
            return if (lines) RenderTypes.linesTranslucentNoDepthWrite() else RenderTypes.debugFilledBox()
        }

        // executeAlwaysOnTop draws into one color attachment after clearing its depth attachment.
        // Always-pass also preserves visibility over earlier depth-writing annotations in that pass.
        val color = ColorTargetState(BlendFunction.TRANSLUCENT)
        val depthState = DepthStencilState(CompareOp.ALWAYS_PASS, false)
        val name = if (lines) "etherwarp_outline_visible" else "etherwarp_fill_visible"
        val pipeline = if (lines) {
            val variant = LineRenderPipelineVariant("zpbw_$name", color, depthState, false)
            RenderPipelines.lines(RenderPipelines.LinesParameters(variant, null))
        } else {
            RenderPipeline.builder(RenderPipelines.GLOBALS_SNIPPET)
                .withLocation(Identifier.fromNamespaceAndPath("zpbw", name))
                .withBindGroupLayout(BindGroupLayouts.PROJECTION)
                .withBindGroupLayout(BindGroupLayouts.DYNAMIC_TRANSFORMS)
                .withVertexShader("core/position_color")
                .withFragmentShader("core/position_color")
                .withVertexBinding(0, DefaultVertexFormat.POSITION_COLOR)
                .withPrimitiveTopology(PrimitiveTopology.QUADS)
                .withColorTargetState(color)
                .withDepthStencilState(depthState)
                .withCull(false)
                .build()
        }
        val setup = RenderSetup.nonOitBuilder(pipeline).setLayeringTransform(LayeringTransform.VIEW_OFFSET_Z_LAYERING)
        if (!lines) setup.sortOnUpload()
        return RenderType.create("zpbw_$name", setup.createRenderSetup())
    }
}
