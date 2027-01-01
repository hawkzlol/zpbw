package com.hawkslol.zpbw

import com.hawkslol.zpbw.gui.*
import net.minecraft.world.entity.player.Input
import org.objectweb.asm.ClassReader
import org.objectweb.asm.tree.*
import java.nio.file.Files
import kotlin.test.*

class LeftClickEtherwarpTest {
    @Test fun delayedUseCannotCompressTheNextPhysicalInterval() {
        val timing = LeftClickCadence()
        timing.completed(null, 24, 306, 309)
        assertFalse(timing.ready(24, 314, 314))
        assertFalse(timing.ready(24, 314, 316))
        assertTrue(timing.ready(24, 314, 317))
        timing.completed(24, 25, 314, 317)
        assertFalse(timing.ready(25, 322, 324))
        assertTrue(timing.ready(25, 322, 325))
    }

    @Test fun settlementUnrelatedGenerationsAndResetReleaseTheDelay() {
        val timing = LeftClickCadence()
        timing.completed(5, 6, 40, 45)
        assertTrue(timing.ready(null, 48, 48))
        assertTrue(timing.ready(7, 48, 48))
        timing.clear()
        assertTrue(timing.ready(6, 48, 48))
    }

    @Test fun shortIntervalsStillOverlapAndOnlyNewDelayedGenerationsOwnSpacing() {
        val timing = LeftClickCadence()
        timing.completed(null, 4, 80, 81)
        assertTrue(timing.ready(4, 82, 83))
        timing.completed(4, 4, 82, 85)
        assertTrue(timing.ready(4, 87, 87))
        timing.completed(4, 5, 87, 87)
        assertTrue(timing.ready(5, 88, 88))
    }

    @Test fun overrideOnlyAddsSneak() {
        for (bits in 0..127) {
            fun pressed(bit: Int) = bits and (1 shl bit) != 0
            val sample = Input(pressed(0), pressed(1), pressed(2), pressed(3), pressed(4), pressed(5), pressed(6))
            val changed = LeftClickEtherwarp.withSneak(sample)
            assertEquals(Input(pressed(0), pressed(1), pressed(2), pressed(3), pressed(4), true, pressed(6)), changed)
            if (pressed(5)) assertSame(sample, changed)
        }
    }

    @Test fun olderConfigsStayOffAndSavingOnlyChangesTheChosenOption() {
        val dir = Files.createTempDirectory("zpbw-lcew")
        val store = ZpbwSettingsStore(dir)
        assertFalse(store.load().leftClickEtherwarp)
        Files.writeString(store.path, """{"future":27,"chainMax":2,"enabled":false}""")
        val previous = store.load()
        assertFalse(previous.leftClickEtherwarp)
        store.saveStrict(previous.copy(leftClickEtherwarp = true))
        assertEquals(previous.copy(leftClickEtherwarp = true), ZpbwSettingsStore(dir).load())
        assertContains(Files.readString(store.path), "future")
        store.saveStrict(previous)
        assertFalse(store.load().leftClickEtherwarp)
    }

    @Test fun sidebarAndSwitchAreReachable() {
        for (enabled in listOf(false, true)) {
            val values = ClickGuiValues(enabled = false, noSneakDelay = false, chainMax = 4, timeoutTicks = 20,
                leftClickEtherwarp = enabled)
            assertTrue(GuiAction.LCEW.bounds.y >= GuiAction.BLOCKS.bounds.bottom)
            assertEquals(GuiAction.LCEW, actionAt(GuiPage.BLOCKS, values, 40.0, 246.0))
            assertEquals(GuiAction.TOGGLE, actionAt(GuiPage.LCEW, values, 600.0, 113.0))
        }
    }

    @Test fun nativeAttackUseAndMiningRemainInTheExpectedOrder() {
        val game = "net/minecraft/client/Minecraft"
        val node = ClassNode()
        javaClass.getResourceAsStream("/$game.class")!!.use { ClassReader(it).accept(node, 0) }
        val code = node.methods.single { it.name == "handleKeybinds" && it.desc == "()V" }.instructions.toArray().toList()
        fun call(name: String, desc: String) = code.indexOf(code.filterIsInstance<MethodInsnNode>().single {
            it.owner == game && it.name == name && it.desc == desc
        })
        val attack = call("startAttack", "()Z")
        val mine = call("continueAttack", "(Z)V")
        val keys = code.filterIsInstance<FieldInsnNode>().filter {
            it.owner == "net/minecraft/client/Options" && it.name == "keyUse" && it.desc == "Lnet/minecraft/client/KeyMapping;"
        }.map { code.indexOf(it) }
        assertEquals(4, keys.size)
        assertTrue(keys[1] < attack && attack < keys[2] && keys[3] < mine)
        assertTrue(code.subList(keys[2], keys[3]).filterIsInstance<MethodInsnNode>().any {
            it.owner == game && it.name == "startUseItem" && it.desc == "()V"
        })
    }
}
