package com.hawkslol.zpbw.nativebridge

import net.minecraft.client.gui.GuiGraphicsExtractor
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

    fun upload() = texture.upload()

    fun blit(graphics: GuiGraphicsExtractor, displayWidth: Int, displayHeight: Int) {
        graphics.blit(RenderPipelines.GUI_TEXTURED, id, 0, 0, 0f, 0f,
            displayWidth, displayHeight, width, height, width, height)
    }

    override fun close() = manager.release(id)
}
