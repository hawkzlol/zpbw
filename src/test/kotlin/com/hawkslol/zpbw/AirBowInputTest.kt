package com.hawkslol.zpbw

import java.nio.file.Files
import net.minecraft.core.component.DataComponents
import net.minecraft.network.chat.Component
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import kotlin.test.*

class AirBowInputTest {
    companion object { init { NativeTestRegistry.initialize() } }
    private val player = Any()
    private val level = Any()
    private val stream = Any()
    private fun bow() = ItemStack(Items.BOW)

    @Test fun refreshedSameComponentsKeepTheCapturedOwner() {
        val item = bow()
        val owner = AirBowInputOwner(player, level, stream, 1, item, ItemStack.EMPTY)
        assertTrue(owner.matches(player, level, stream, 1, item.copy(), ItemStack.EMPTY))
    }

    @Test fun differentCapturedSlotStartsANewCadenceWithoutInvalidatingTheOldItem() {
        val item = bow()
        val owner = AirBowInputOwner(player, level, stream, 1, item, ItemStack.EMPTY)
        assertFalse(owner.matches(player, level, stream, 2, item.copy(), ItemStack.EMPTY))
        assertTrue(owner.matches(player, level, stream, 1, item.copy(), ItemStack.EMPTY))
    }

    @Test fun newItemComponentsAndOffhandDoNotInheritTheOldClock() {
        val item = bow()
        val owner = AirBowInputOwner(player, level, stream, 1, item, ItemStack.EMPTY)
        val named = item.copy().apply { set(DataComponents.CUSTOM_NAME, Component.literal("Other bow")) }
        assertFalse(owner.matches(player, level, stream, 1, named, ItemStack.EMPTY))
        assertFalse(owner.matches(player, level, stream, 1, item, ItemStack(Items.ARROW)))
    }

    @Test fun playerWorldAndConnectionIdentitiesCannotShareTimingDebt() {
        val item = bow()
        val owner = AirBowInputOwner(player, level, stream, 1, item, ItemStack.EMPTY)
        assertFalse(owner.matches(Any(), level, stream, 1, item, ItemStack.EMPTY))
        assertFalse(owner.matches(player, Any(), stream, 1, item, ItemStack.EMPTY))
        assertFalse(owner.matches(player, level, Any(), 1, item, ItemStack.EMPTY))
    }

    @Test fun chargingCreativeOffhandAndOtherItemsKeepTheirNativePath() {
        val item = bow()
        assertTrue(AirBowInput.qualifies(item, ItemStack.EMPTY, false, false))
        assertFalse(AirBowInput.qualifies(item, ItemStack.EMPTY, false, true))
        assertFalse(AirBowInput.qualifies(item, ItemStack.EMPTY, true, false))
        assertFalse(AirBowInput.qualifies(item, ItemStack(Items.STONE), false, false))
        assertFalse(AirBowInput.qualifies(ItemStack(Items.CROSSBOW), ItemStack.EMPTY, false, false))
        assertFalse(AirBowInput.qualifies(ItemStack.EMPTY, ItemStack.EMPTY, false, false))
    }

    @Test fun runtimeRequalifiesSchedulingAndComparesTheNextCapturedOwnerBeforeWaiting() {
        val source = Files.readString(EffectiveSources.path("src/main/kotlin/com/hawkslol/zpbw/ZpbwRuntime.kt"))
        val dispatch = source.substringAfter("fun dispatchWaitingInput()").substringBefore("fun deferWheelSelection")
        assertContains(dispatch, "next.airBow && instantAirBow(player, next.item, next.offhand)")
        assertContains(dispatch, "!airBowCadence.active || !airBowOwnerMatches(next)")
        assertTrue(dispatch.indexOf("!airBowOwnerMatches(next)") < dispatch.indexOf("airBowCadence.ready("))
        assertContains(source, "owner.matches(next.player, next.level, next.stream, next.slot, next.item, next.offhand)")
        assertContains(dispatch, "else resetAirBowCadence()")
        assertContains(dispatch, "next.action.run()")
        val cancel = source.substringAfter("private fun cancelWaitingInputs(").substringBefore("private fun cancelInputDispatch(")
        assertContains(cancel, "resetAirBowCadence()")
        val capture = source.substringAfter("fun deferUseClick()").substringBefore("fun deferredUseInput()")
        assertContains(capture, "mc.isSameThread && !bypass && dispatchingInput == null && waitingInputs.isEmpty()")
        assertTrue(capture.indexOf("dispatchingInput == null") < capture.indexOf("resetAirBowCadence()"))
    }
}
