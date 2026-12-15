package com.hawkslol.zpbw.nativebridge

import com.mojang.blaze3d.platform.InputConstants
import net.minecraft.ChatFormatting
import net.minecraft.client.Minecraft
import net.minecraft.client.StringSplitter
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.CharacterEvent
import net.minecraft.client.input.KeyEvent
import net.minecraft.network.chat.Component
import net.minecraft.util.Util

internal abstract class NativeSettingsScreen(title: Component) : Screen(title) {
    protected abstract fun drawSettings(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int)

    final override fun extractRenderState(graphics: GuiGraphicsExtractor) =
        drawSettings(graphics, graphics.mouseX(), graphics.mouseY())
}

internal fun createMenuEditor(client: Minecraft, read: () -> String, write: (String) -> Unit,
                             valid: (String) -> Boolean) =
    MenuEditor(read, write, valid, { ChatFormatting.stripFormatting(client.keyboardHandler.clipboard.replace("\r", "")).orEmpty() },
        client.keyboardHandler::setClipboard)

/** Single-line editing for the rasterized menu. The menu owns the value, including normalized hex text. */
internal class MenuEditor(private val read: () -> String, private val write: (String) -> Unit,
                          private val valid: (String) -> Boolean, private val paste: () -> String,
                          private val copy: (String) -> Unit) {
    var cursorPos = read().length
        private set
    var selectionPos = cursorPos
        private set

    fun selectAll() {
        cursorPos = read().length
        selectionPos = 0
    }

    fun charTyped(event: CharacterEvent): Boolean {
        if (event.isAllowedChatCharacter) replaceSelection(event.codepointAsString())
        return true
    }

    fun keyPressed(event: KeyEvent): Boolean {
        val text = read()
        cursorPos = cursorPos.coerceIn(0, text.length)
        selectionPos = selectionPos.coerceIn(0, text.length)
        val key = event.shortcutKey()
        fun offset(step: Int) = if (event.hasControlDownWithQuirk())
            StringSplitter.getWordPosition(text, step, cursorPos, true) else Util.offsetByCodepoints(text, cursorPos, step)
        when {
            event.isSelectAll -> selectAll()
            event.isCopy || event.isCut -> {
                copy(text.substring(minOf(cursorPos, selectionPos), maxOf(cursorPos, selectionPos)))
                if (event.isCut) replaceSelection("")
            }
            event.isPaste -> replaceSelection(paste())
            key == InputConstants.KEYCODE_BACKSPACE || key == InputConstants.KEYCODE_DELETE -> {
                if (selectionPos == cursorPos) selectionPos = offset(if (key == InputConstants.KEYCODE_BACKSPACE) -1 else 1)
                replaceSelection("")
            }
            else -> {
                cursorPos = when {
                    event.isLeft -> offset(-1)
                    event.isRight -> offset(1)
                    key == InputConstants.KEYCODE_HOME -> 0
                    key == InputConstants.KEYCODE_END -> text.length
                    else -> return false
                }
                if (!event.hasShiftDown()) selectionPos = cursorPos
            }
        }
        return true
    }

    private fun replaceSelection(insertion: String) {
        val text = read()
        val start = minOf(cursorPos, selectionPos).coerceIn(0, text.length)
        val end = maxOf(cursorPos, selectionPos).coerceIn(start, text.length)
        val candidate = text.replaceRange(start, end, insertion)
        if (valid(candidate)) {
            write(candidate)
            cursorPos = (start + insertion.length).coerceAtMost(read().length)
            selectionPos = cursorPos
        }
    }
}
