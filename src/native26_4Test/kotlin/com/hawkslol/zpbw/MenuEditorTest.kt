package com.hawkslol.zpbw

import com.hawkslol.zpbw.nativebridge.MenuEditor
import com.mojang.blaze3d.platform.InputConstants
import net.minecraft.client.input.CharacterEvent
import net.minecraft.client.input.InputQuirks
import net.minecraft.client.input.KeyEvent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MenuEditorTest {
    @Test fun filteringAndReplacingASelectionKeepTheMenuValueAndCursorTogether() {
        var value = "00FF"
        val editor = MenuEditor({ value }, { value = it.uppercase() }, { it.matches(Regex("[a-fA-F0-9]{0,8}")) },
            { "BAD-PASTE" }, {})
        editor.selectAll()
        editor.keyPressed(shortcut('v'))
        assertEquals("00FF", value)
        editor.charTyped(CharacterEvent('a'.code))
        assertEquals("A", value)
        assertEquals(1, editor.cursorPos)
        assertEquals(1, editor.selectionPos)
    }

    @Test fun shortcutsUseLogicalKeysAndSelectionUsesPhysicalArrowKeys() {
        var value = "note block"
        var clipboard = ""
        val editor = MenuEditor({ value }, { value = it }, { true }, { clipboard }, { clipboard = it })
        editor.keyPressed(KeyEvent(InputConstants.KEY_HOME, InputConstants.KEYCODE_HOME, 0, false))
        assertEquals(0, editor.cursorPos)
        editor.keyPressed(KeyEvent(InputConstants.KEY_RIGHT, InputConstants.KEYCODE_RIGHT, 1, false))
        editor.keyPressed(shortcut('x'))
        assertEquals("n", clipboard)
        assertEquals("ote block", value)
        editor.keyPressed(shortcut('v'))
        assertEquals("note block", value)
        editor.keyPressed(KeyEvent(InputConstants.KEY_DELETE, InputConstants.KEYCODE_DELETE, 0, false))
        assertEquals("nte block", value)
        editor.keyPressed(KeyEvent(InputConstants.KEY_END, InputConstants.KEYCODE_END, 0, false))
        editor.keyPressed(KeyEvent(InputConstants.KEY_BACKSPACE, InputConstants.KEYCODE_BACKSPACE,
            InputQuirks.EDIT_SHORTCUT_KEY_MODIFIER, false))
        assertEquals("nte ", value)
        assertTrue(editor.keyPressed(shortcut('a')))
        editor.keyPressed(shortcut('c'))
        assertEquals(value, clipboard)
    }

    private fun shortcut(character: Char) = KeyEvent(0, character.code, InputQuirks.EDIT_SHORTCUT_KEY_MODIFIER, false)
}
