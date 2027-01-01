package com.hawkslol.zpbw.nativebridge

import com.mojang.blaze3d.platform.NativeImage
import com.mojang.blaze3d.systems.RenderSystem
import com.hawkslol.zpbw.gui.GuiRect
import java.nio.ByteBuffer
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.GuiPipeline
import net.minecraft.client.renderer.texture.ExternalTextureProvider
import net.minecraft.client.renderer.texture.TextureManager
import net.minecraft.client.renderer.texture.TextureResources
import net.minecraft.resources.Identifier

internal class NativeGuiTexture(private val manager: TextureManager, private val id: Identifier,
                                private val width: Int, private val height: Int) : AutoCloseable {
    val pixels = NativeImage(width, height, true)
    private var resources: TextureResources? = null

    fun upload(rect: GuiRect, data: ByteBuffer) {
        val existing = resources
        if (existing != null) {
            RenderSystem.getDevice().createCommandEncoder().writeToTexture(
                existing.texture(), data, 0, 0, rect.x, rect.y, rect.width, rect.height)
            return
        }
        check(rect.width == width && rect.height == height)
        // The factory uploads the first painted frame. Later dirty frames reuse this allocation.
        val created = TextureResources.from2dImage({ "ZPBW menu" }, pixels)
        try {
            manager.registerProvider(id, ExternalTextureProvider(created))
            resources = created
        } catch (failure: Throwable) {
            created.close()
            throw failure
        }
    }

    fun blit(graphics: GuiGraphicsExtractor, displayWidth: Int, displayHeight: Int) {
        graphics.blit(GuiPipeline.TEXTURED, id, 0, 0, 0f, 0f,
            displayWidth, displayHeight, width, height, width, height)
    }

    override fun close() {
        try {
            resources?.let { owned ->
                resources = null
                try {
                    manager.release(id)
                } finally {
                    owned.close()
                }
            }
        } finally {
            pixels.close()
        }
    }
}
