package com.hawkslol.zpbw

import java.nio.file.Files
import net.minecraft.core.component.DataComponents
import net.minecraft.nbt.CompoundTag
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.component.CustomData
import kotlin.test.*

class RetainedBowItemContextTest {
    companion object { init { NativeTestRegistry.initialize() } }
    private fun bow(damage: Int = 0) = ItemStack(Items.BOW).apply { damageValue = damage }
    @Test fun nativeWearNeedsCompletedOwnedReleaseBudget() {
        val c = RetainedBowItemContext(); val anchor = bow()
        assertFalse(c.matches(anchor, bow(), bow(1)))
        c.releaseCompleted(); assertTrue(c.matches(anchor, bow(), bow(1)))
        assertFalse(c.matches(anchor, bow(), bow(2)))
        c.releaseCompleted(); assertTrue(c.matches(anchor, bow(), bow(2)))
    }
    @Test fun refreshAndExactNativeCountSemanticsStayUnchanged() {
        val c = RetainedBowItemContext(); val b = bow(4)
        assertTrue(c.matches(b, b, b.copy()))
        assertEquals(ItemStack.isSameItemSameComponents(b, b.copy().apply { count = 2 }),
            c.matches(b, b, b.copy().apply { count = 2 }))
    }
    @Test fun newlyCapturedWornBowKeepsOriginalSessionAnchorBound() {
        val c = RetainedBowItemContext(); val anchor = bow(5)
        c.releaseCompleted(); assertTrue(c.matches(anchor, bow(5), bow(6)))
        assertFalse(c.matches(anchor, bow(6), bow(7)))
        c.releaseCompleted(); assertTrue(c.matches(anchor, bow(6), bow(7)))
        assertFalse(c.matches(anchor, bow(4), bow(6)))
    }
    @Test fun repairBreakEmptyCountAndOtherItemReject() {
        val c = RetainedBowItemContext().apply { repeat(5) { releaseCompleted() } }
        assertFalse(c.matches(bow(5), bow(5), bow(4)))
        assertFalse(c.matches(bow(380), bow(380), bow(384)))
        assertFalse(c.matches(bow(), bow(), ItemStack.EMPTY))
        assertFalse(c.matches(bow(), bow(), bow(1).apply { count = 2 }))
        assertFalse(c.matches(bow(), bow(), ItemStack(Items.CROSSBOW).apply { damageValue = 1 }))
        assertFalse(c.matches(bow(), ItemStack(Items.STONE), bow(1)))
    }
    @Test fun allOtherComponentsIncludingCapacityAndIdentityStayExact() {
        val c = RetainedBowItemContext().apply { releaseCompleted() }
        assertFalse(c.matches(bow(), bow(), bow(1).apply { set(DataComponents.MAX_DAMAGE, 500) }))
        val changed = bow(1).apply { set(DataComponents.CUSTOM_DATA,
            CustomData.of(CompoundTag().apply { putString("id", "REPLACEMENT") })) }
        assertFalse(c.matches(bow(), bow(), changed))
        assertFalse(c.matches(bow(), changed.copy().apply { damageValue = 0 }, changed))
    }
    @Test fun nativeCopiesAndDamageValuesNeverMutate() {
        val c = RetainedBowItemContext().apply { releaseCompleted() }
        val a = bow(); val b = bow(); val live = bow(1)
        assertTrue(c.matches(a,b,live)); assertEquals(0,a.damageValue)
        assertEquals(0,b.damageValue); assertEquals(1,live.damageValue)
    }
    @Test fun clearRetiresPreviousReleaseBudget() {
        val c = RetainedBowItemContext().apply { releaseCompleted() }
        assertTrue(c.matches(bow(),bow(),bow(1))); c.clear()
        assertFalse(c.matches(bow(),bow(),bow(1)))
    }
    @Test fun identicalMoreWornReplacementIsValueIndistinguishable() {
        val c = RetainedBowItemContext().apply { releaseCompleted() }
        val original = bow(); val replacement = bow(1)
        assertNotSame(original,replacement)
        assertTrue(c.matches(original,original,replacement)) // Not physical identity proof.
    }
    @Test fun releaseBudgetRequiresExactKnownOriginalActivationScope() {
        val p = Any(); val other = Any(); val gate = RetainedBowUseGate<Any>()
        gate.drawStarted(p); gate.tickEndSent(p,1); gate.inputStarted(p,true)
        assertFalse(gate.ownsNativeRelease(p)); gate.releaseStarted(p)
        assertTrue(gate.ownsNativeRelease(p)); assertFalse(gate.ownsNativeRelease(other))
        gate.activationChanged(p,false); assertTrue(gate.ownsNativeRelease(p))
        gate.activationChanged(p,true); assertFalse(gate.ownsNativeRelease(p))
        gate.releaseFinished(p,true); assertFalse(gate.consumedUse(p,true,true))
    }
    @Test fun failedReleaseAndOrdinaryUnownedReleaseCannotGrantBudget() {
        val p=Any(); val gate=RetainedBowUseGate<Any>()
        gate.releaseStarted(p); assertFalse(gate.ownsNativeRelease(p))
        gate.drawStarted(p); gate.tickEndSent(p,1); gate.inputStarted(p,true)
        gate.releaseStarted(p); gate.releaseFinished(p,false)
        assertFalse(gate.ownsNativeRelease(p)); assertFalse(gate.consumedUse(p,true,true))
    }
    @Test fun runtimeUsesSameScopedMatcherAtOwnerOuterInnerAndHeldRetry() {
        val s=Files.readString(EffectiveSources.path("src/main/kotlin/com/hawkslol/zpbw/ZpbwRuntime.kt"))
        assertContains(s,"retainedBowOwnerMatches(player, level, stream, bowWear)")
        assertContains(s,"retainedBowItemMatches(next.item, player.inventory.getItem(next.slot))")
        assertContains(s,"retainedBowItemMatches(main, player.mainHandItem)")
        assertContains(s,"retainedBowItemMatches(it.item, main)")
        assertContains(s,"retainedBowItemMatches(input.item, input.player.mainHandItem)")
        assertContains(s,"completed && owner != null && owner === retainedBowOwner && context != null")
        assertContains(s,"val bowWear = !warp && nativeAirBowInput(player)")
        assertContains(s,"capturingOrderedBowSwap && name == \"offhand_swap_input\"")
        assertContains(s,"retainedBowItemContext.releaseItemMatches(context.item, player.mainHandItem)")
        assertContains(s,"context.slot == player.inventory.selectedSlot")
        assertContains(s,"retainedBowItemContext.clear()")
        assertContains(s,"!ItemStack.isSameItemSameComponents(next.offhand, player.offhandItem)")
    }
    @Test fun releaseContextAllowsOnlyUnchangedOrOneNativeWearUnit() {
        val c=RetainedBowItemContext()
        assertTrue(c.releaseItemMatches(bow(),bow()))
        assertTrue(c.releaseItemMatches(bow(),bow(1)))
        assertFalse(c.releaseItemMatches(bow(),bow(2)))
        assertFalse(c.releaseItemMatches(bow(1),bow()))
        assertFalse(c.releaseItemMatches(bow(),bow(1).apply { count=2 }))
        assertFalse(c.releaseItemMatches(bow(),bow(1).apply { set(DataComponents.MAX_DAMAGE,500) }))
    }
    @Test fun noWearValidationConsumesOrRebasesTheCumulativeBound() {
        val c=RetainedBowItemContext().apply { releaseCompleted() }
        repeat(10) { assertTrue(c.matches(bow(),bow(),bow(1))) }
        assertFalse(c.matches(bow(),bow(1),bow(2)))
    }

}
