package com.hawkslol.zpbw

import java.nio.file.Files
import net.minecraft.core.component.DataComponents
import net.minecraft.nbt.CompoundTag
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.component.CustomData
import kotlin.test.*

class QueuedBlockToolContextTest {
    companion object { init { NativeTestRegistry.initialize() } }
    private fun tool(damage: Int = 0) = ItemStack(Items.GOLDEN_PICKAXE).apply { damageValue = damage }
    @Test fun recordedZeroToTwoWearKeepsBothNativeStacksUnchanged() {
        val captured = tool(); val live = tool(2)
        val beforeCaptured = captured.copy(); val beforeLive = live.copy()
        assertFalse(ItemStack.isSameItemSameComponents(captured, live))
        assertTrue(QueuedBlockToolContext.matches(true, captured, live))
        assertTrue(ItemStack.isSameItemSameComponents(beforeCaptured, captured))
        assertTrue(ItemStack.isSameItemSameComponents(beforeLive, live))
        assertEquals(0, captured.damageValue); assertEquals(2, live.damageValue)
    }
    @Test fun optOutKeepsExistingExactComponentPolicy() {
        assertFalse(QueuedBlockToolContext.matches(false, tool(), tool(2)))
        assertTrue(QueuedBlockToolContext.matches(false, tool(2), tool(2)))
    }
    @Test fun unchangedNativeStackRefreshesKeepBothPolicies() {
        val captured = tool(8); val refreshed = captured.copy()
        assertNotSame(captured, refreshed)
        for (enabled in listOf(false, true)) assertTrue(QueuedBlockToolContext.matches(enabled, captured, refreshed))
    }
    @Test fun accumulatedWearRemainsIncreasingAndBelowBreakage() {
        assertTrue(QueuedBlockToolContext.matches(true, tool(), tool(8)))
        assertTrue(QueuedBlockToolContext.matches(true, tool(2), tool(31)))
        assertFalse(QueuedBlockToolContext.matches(true, tool(8), tool(2)))
        assertFalse(QueuedBlockToolContext.matches(true, tool(), tool().apply { set(DataComponents.DAMAGE, maxDamage) }))
    }
    @Test fun brokenEmptyDifferentToolAndCountChangesReject() {
        assertFalse(QueuedBlockToolContext.matches(true, tool(), ItemStack.EMPTY))
        assertFalse(QueuedBlockToolContext.matches(true, ItemStack.EMPTY, tool(2)))
        assertFalse(QueuedBlockToolContext.matches(true, tool(), ItemStack(Items.IRON_PICKAXE).apply { damageValue = 2 }))
        assertFalse(QueuedBlockToolContext.matches(true, tool(), tool(2).apply { count = 2 }))
    }
    @Test fun customIdentityAndCapacityStayExact() {
        val captured = tool().apply { set(DataComponents.CUSTOM_DATA, CustomData.of(CompoundTag().apply { putString("id", "ORIGINAL_TOOL") })) }
        val live = captured.copy().apply { damageValue = 2; set(DataComponents.CUSTOM_DATA, CustomData.of(CompoundTag().apply { putString("id", "CHANGED_TOOL") })) }
        assertFalse(QueuedBlockToolContext.matches(true, captured, live))
        assertFalse(QueuedBlockToolContext.matches(true, tool(), tool(2).apply { set(DataComponents.MAX_DAMAGE, 500) }))
    }
    @Test fun nonDamageableItemsDoNotGainWearContinuity() {
        val captured = ItemStack(Items.STONE); val changed = captured.copy().apply { set(DataComponents.DAMAGE, 2) }
        assertFalse(QueuedBlockToolContext.matches(true, captured, changed))
        assertTrue(QueuedBlockToolContext.matches(true, captured, captured.copy()))
    }
    @Test fun nativeComparisonWithoutWearStillKeepsItsExistingCountSemantics() {
        val captured = tool(2); val current = captured.copy().apply { count = 2 }
        assertEquals(ItemStack.isSameItemSameComponents(captured, current), QueuedBlockToolContext.matches(false, captured, current))
    }
    @Test fun differentToolInstancesWithOtherwiseIdenticalComponentsAreIndistinguishable() {
        val captured = tool(); val replacement = tool(2)
        assertNotSame(captured, replacement)
        // This is component/capability continuity, not proof of physical original-tool identity.
        assertTrue(QueuedBlockToolContext.matches(true, captured, replacement))
        assertFalse(QueuedBlockToolContext.matches(false, captured, replacement))
    }
    @Test fun optInIsCapturedOnlyForOrdinaryBlockUseAndSharedByBothGuards() {
        val runtime = Files.readString(EffectiveSources.path("src/main/kotlin/com/hawkslol/zpbw/ZpbwRuntime.kt"))
        assertContains(runtime, "val allowBlockToolWear = !warpClick && block != null")
        assertContains(runtime, """deferAction(if (warpClick) "warp_click" else "use_click", allowBlockToolWear, airBow)""")
        assertContains(runtime, "QueuedBlockToolContext.matches(allowBlockToolWear, main, player.mainHandItem)")
        assertContains(runtime, "QueuedBlockToolContext.matches(next.allowBlockToolWear, next.item, player.inventory.getItem(next.slot))")
        assertContains(runtime, """allowBlockToolWear = allowBlockToolWear && !warp && name == "use_click"""")
        assertContains(runtime, "deferAction(name, false, action)")
        assertContains(runtime, "queueInput(name, warp, false, action)")
        assertContains(runtime, "!ItemStack.isSameItemSameComponents(next.offhand, player.offhandItem)")
        assertContains(runtime, "!ItemStack.isSameItemSameComponents(off, player.offhandItem)")
    }
}
