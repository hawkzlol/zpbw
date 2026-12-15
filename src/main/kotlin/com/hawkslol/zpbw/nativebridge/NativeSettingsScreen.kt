package com.hawkslol.zpbw.nativebridge

import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.font.TextFieldHelper
import net.minecraft.client.gui.screens.Screen
import net.minecraft.network.chat.Component

internal abstract class NativeSettingsScreen(title: Component) : Screen(title) {
    protected abstract fun drawSettings(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int)

    final override fun extractRenderState(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, delta: Float) =
        drawSettings(graphics, mouseX, mouseY)
}

internal fun createMenuEditor(client: Minecraft, read: () -> String, write: (String) -> Unit,
                             valid: (String) -> Boolean) =
    TextFieldHelper(read, write, TextFieldHelper.createClipboardGetter(client),
        TextFieldHelper.createClipboardSetter(client), valid)
