package com.hawkslol.zpbw.nativebridge

import com.hawkslol.zpbw.gui.GuiRect
import java.nio.ByteBuffer
import net.minecraft.client.gui.GuiGraphicsExtractor
import com.mojang.blaze3d.systems.RenderSystem
import net.minecraft.client.renderer.RenderPipelines
import net.minecraft.client.renderer.texture.DynamicTexture
import net.minecraft.client.renderer.texture.TextureManager
import net.minecraft.resources.Identifier

internal class NativeGuiTexture(private val manager: TextureManager, private val id: Identifier,
                                private val width: Int, private val height: Int) : AutoCloseable {
    private val texture = DynamicTexture("ZPBW menu", width, height, true)
    val pixels get() = checkNotNull(texture.pixels)

    init {
        try {
            manager.register(id, texture)
        } catch (failure: Throwable) {
            texture.close()
            throw failure
        }
    }

    fun upload(rect: GuiRect, data: ByteBuffer) {
        if (rect.width == width && rect.height == height) texture.upload()
        else RenderSystem.getDevice().createCommandEncoder().writeToTexture(
            texture.texture, data, 0, 0, rect.x, rect.y, rect.width, rect.height)
    }

    fun blit(graphics: GuiGraphicsExtractor, displayWidth: Int, displayHeight: Int) {
        graphics.blit(RenderPipelines.GUI_TEXTURED, id, 0, 0, 0f, 0f,
            displayWidth, displayHeight, width, height, width, height)
    }

    override fun close() = manager.release(id)
}
