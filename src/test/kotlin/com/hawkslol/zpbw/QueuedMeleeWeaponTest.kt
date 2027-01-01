package com.hawkslol.zpbw

import java.nio.file.Files
import net.minecraft.core.component.DataComponents
import net.minecraft.nbt.CompoundTag
import net.minecraft.network.chat.Component
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.component.CustomData
import net.minecraft.world.item.component.Weapon
import kotlin.test.*

class QueuedMeleeWeaponTest {
    companion object { init { NativeTestRegistry.initialize() } }

    private fun sword(wear: Int = 0) = ItemStack(Items.IRON_SWORD).apply { damageValue = wear }
    private fun capture(item: ItemStack) = MeleeAttackHistory().run {
        sent(3, item, 5)
        capture(3, item, 10, 20)
    }

    @Test fun delayedSingleSwordHitSurvivesBothChecks() {
        val captured = sword()
        val click = capture(captured)
        val live = sword(1)
        assertTrue(click.matches(3, live))
        assertTrue(click.matches(3, live.copy()))
        assertEquals(0, captured.damageValue)
        assertEquals(1, live.damageValue)
        assertFalse(click.matches(3, sword(2)))
    }

    @Test fun aRefreshNeedsNoPriorHitAndNewWearDoes() {
        val click = MeleeAttackHistory().capture(3, sword(3), 10, 20)
        assertTrue(click.matches(3, sword(3)))
        assertFalse(click.matches(3, sword(4)))
    }

    @Test fun aDifferentSelectedSlotCancelsEvenForIdenticalSwords() {
        val click = capture(sword())
        assertFalse(click.matches(8, sword()))
        assertFalse(click.matches(8, sword(1)))
    }

    @Test fun otherItemsBrokenStacksAndCountChangesCancel() {
        val click = capture(sword())
        assertFalse(click.matches(3, ItemStack.EMPTY))
        assertFalse(click.matches(3, ItemStack(Items.DIAMOND_SWORD).apply { damageValue = 1 }))
        assertFalse(click.matches(3, sword().apply { count = 2 }))
        assertFalse(click.matches(3, sword(1).apply { count = 2 }))
        val almostBroken = sword(sword().maxDamage - 1)
        assertFalse(capture(almostBroken).matches(3, sword(almostBroken.maxDamage)))
    }

    @Test fun repairedOrAlteredWeaponsAreNotWear() {
        val click = capture(sword(3))
        assertFalse(click.matches(3, sword(2)))
        assertFalse(click.matches(3, sword(4).apply { set(DataComponents.CUSTOM_NAME, Component.literal("Other")) }))
        assertFalse(click.matches(3, sword(4).apply { set(DataComponents.MAX_DAMAGE, 500) }))
        assertFalse(click.matches(3, sword(4).apply { set(DataComponents.WEAPON, Weapon(2)) }))
    }

    @Test fun distinguishCustomWeaponIdentitiesEvenWhenTheVanillaItemMatches() {
        fun tagged(id: String, damage: Int) = sword(damage).apply {
            set(DataComponents.CUSTOM_DATA, CustomData.of(CompoundTag().apply { putString("uuid", id) }))
        }
        val click = capture(tagged("A", 0))
        assertTrue(click.matches(3, tagged("A", 1)))
        assertFalse(click.matches(3, tagged("B", 1)))
        assertFalse(click.matches(3, tagged("B", 0)))
    }

    @Test fun budgetComesFromTheActualWeaponComponent() {
        fun heavy(wear: Int) = sword(wear).apply { set(DataComponents.WEAPON, Weapon(2)) }
        val click = capture(heavy(1))
        assertTrue(click.matches(3, heavy(3)))
        assertFalse(click.matches(3, heavy(4)))
        assertFalse(capture(sword().apply { remove(DataComponents.WEAPON) }).matches(3,
            sword(1).apply { remove(DataComponents.WEAPON) }))
    }

    @Test fun pastAttacksCannotAuthorizeAnotherWeaponOrSlot() {
        val history = MeleeAttackHistory()
        history.sent(3, sword(), 5)
        assertFalse(history.capture(8, sword(), 10, 20).matches(8, sword(1)))
        assertFalse(history.capture(3, sword(1), 10, 20).matches(3, sword(2)))
        history.sent(8, sword(), 9)
        assertFalse(history.capture(3, sword(), 10, 20).matches(3, sword(1)))
    }

    @Test fun oldUnknownOrResetAttackCannotAuthorizeWear() {
        val history = MeleeAttackHistory()
        history.sent(3, sword(), 5)
        for (clock in listOf(null, 4L, 26L)) assertFalse(history.capture(3, sword(), clock, 20).matches(3, sword(1)))
        history.clear()
        assertFalse(history.capture(3, sword(), 6, 20).matches(3, sword(1)))
        history.sent(3, sword(), null)
        assertFalse(history.capture(3, sword(), 6, 20).matches(3, sword(1)))
    }

    @Test fun newerHitsCannotExtendAnOlderClicksAllowance() {
        val history = MeleeAttackHistory()
        val item = sword()
        history.sent(3, item, 5)
        val click = history.capture(3, item, 6, 20)
        item.damageValue = 1
        history.sent(3, item, 7)
        assertTrue(click.matches(3, item))
        assertFalse(click.matches(3, sword(2)))
    }

    @Test fun scheduledAndHeldAttacksUseTheCapturedWeaponBeforeRestoringAnySlot() {
        val runtime = Files.readString(EffectiveSources.path("src/main/kotlin/com/hawkslol/zpbw/ZpbwRuntime.kt"))
        assertContains(runtime, "meleeWeapon = (action as? MeleeClick)?.weapon")
        assertContains(runtime, "next.meleeWeapon.matches(player.inventory.selectedSlot, player.mainHandItem)")
        assertContains(runtime, "weapon.matches(player.inventory.selectedSlot, player.mainHandItem)")
        val body = runtime.substringAfter("val heldAction = Held.Action(name, Runnable {")
        assertTrue(body.indexOf("player.inventory.selectedSlot != action.weapon.slot") in
            0 until body.indexOf("player.inventory.setSelectedSlot(slot)"))
        assertContains(runtime, "else deferAction(\"entity_use_click\", click)")
    }
}
