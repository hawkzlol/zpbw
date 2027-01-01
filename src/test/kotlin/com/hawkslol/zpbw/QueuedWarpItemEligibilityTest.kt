package com.hawkslol.zpbw

import com.hawkslol.zpbw.geometry.EtherwarpPredictor
import java.nio.file.Files
import net.minecraft.SharedConstants
import net.minecraft.server.Bootstrap
import net.minecraft.core.component.DataComponents
import net.minecraft.nbt.CompoundTag
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.component.CustomData
import kotlin.test.*

class QueuedWarpItemEligibilityTest {
    companion object { init { NativeTestRegistry.initialize() } }
    private fun item(id: String, merged: Boolean = false, tuned: Int = 0, nested: Boolean = false): ItemStack {
        val tag=CompoundTag().apply { putString("id",id); putInt("ethermerge",if (merged) 1 else 0); putInt("tuned_transmission",tuned) }
        val data=if (nested) CompoundTag().apply { put("ExtraAttributes",tag) } else tag
        return ItemStack(Items.DIAMOND_SHOVEL).apply { set(DataComponents.CUSTOM_DATA,CustomData.of(data)) }
    }
    @Test fun leftClickOnlyClaimsAnEligibleEtherwarpItem() {
        for (nested in listOf(false, true)) {
            for (id in listOf("ASPECT_OF_THE_END", "ASPECT_OF_THE_VOID")) {
                assertNull(EtherwarpPredictor.sneakRequired(item(id, nested = nested)))
                assertEquals(true, EtherwarpPredictor.sneakRequired(item(id, true, 4, nested)))
                assertNull(EtherwarpPredictor.sneakRequired(item(id, true, 5, nested)))
            }
            assertEquals(false, EtherwarpPredictor.sneakRequired(item("ETHERWARP_CONDUIT", nested = nested)))
            assertNull(EtherwarpPredictor.sneakRequired(item("OTHER", true, nested = nested)))
        }
        assertNull(EtherwarpPredictor.sneakRequired(ItemStack.EMPTY))
        assertNull(EtherwarpPredictor.sneakRequired(ItemStack(Items.DIAMOND_SHOVEL)))
    }
    @Test fun conduitKeepsItsExistingUnsneakedEligibility() {
        for (nested in listOf(false,true)) for (sneak in listOf(false,true))
            assertTrue(EtherwarpPredictor.qualifiesForBlockUse(item("ETHERWARP_CONDUIT",nested=nested),sneak))
    }
    @Test fun mergedTransmissionItemsStillRequireSneak() {
        for (id in listOf("ASPECT_OF_THE_END","ASPECT_OF_THE_VOID")) for (nested in listOf(false,true)) {
            assertFalse(EtherwarpPredictor.qualifiesForBlockUse(item(id,true,nested=nested),false))
            assertTrue(EtherwarpPredictor.qualifiesForBlockUse(item(id,true,nested=nested),true))
            assertFalse(EtherwarpPredictor.qualifiesForBlockUse(item(id,false,nested=nested),true))
        }
    }
    @Test fun invalidItemAndRangeRemainRejected() {
        for (sneak in listOf(false,true)) {
            assertFalse(EtherwarpPredictor.qualifiesForBlockUse(item("ETHERWARP_CONDUIT",tuned=5),sneak))
            assertFalse(EtherwarpPredictor.qualifiesForBlockUse(item("ETHERWARP_CONDUIT",tuned=-1),sneak))
            assertFalse(EtherwarpPredictor.qualifiesForBlockUse(item("OTHER",true),sneak))
        }
    }
    @Test fun queuedWarpUsesTheExistingItemQualifierOnTheCapturedSlot() {
        val runtime=Files.readString(EffectiveSources.path("src/main/kotlin/com/hawkslol/zpbw/ZpbwRuntime.kt"))
        val dispatch=runtime.substringAfter("fun dispatchWaitingInput()").substringBefore("fun finishInputDispatchTick")
        assertContains(dispatch,"!EtherwarpPredictor.qualifiesForBlockUse(player.inventory.getItem(next.slot),")
        assertFalse(dispatch.contains("!(NoSneakDelay.sneakForPrediction() ?: player.isShiftKeyDown)"))
        assertContains(dispatch,"!QueuedBlockToolContext.matches(next.allowBlockToolWear, next.item, player.inventory.getItem(next.slot))")
        assertContains(dispatch,"!ItemStack.isSameItemSameComponents(next.offhand, player.offhandItem)")
        assertContains(dispatch,"player.cooldowns.isOnCooldown(player.inventory.getItem(next.slot))")
    }
}
