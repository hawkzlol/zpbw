package com.hawkslol.zpbw

import net.minecraft.world.item.BowItem
import net.minecraft.world.item.ItemStack

/** Scheduling eligibility only; vanilla still owns the actual item-use result. */
internal object AirBowInput {
    /** Retention is native air-bow intent, independent of instant-use scheduling/ammunition. */
    fun recoverable(main: ItemStack, offhand: ItemStack, infiniteMaterials: Boolean) =
        offhand.isEmpty && !main.isEmpty && main.item.javaClass == BowItem::class.java && !infiniteMaterials

    fun qualifies(main: ItemStack, offhand: ItemStack, infiniteMaterials: Boolean, hasProjectile: Boolean) =
        offhand.isEmpty && !main.isEmpty && main.item.javaClass == BowItem::class.java &&
            !infiniteMaterials && !hasProjectile
}

/** Captured identities, independent of the player's later physical slot selection. */
internal class AirBowInputOwner<P : Any, L : Any, S : Any>(
    val player: P, val level: L, val stream: S, val slot: Int,
    val item: ItemStack, val offhand: ItemStack,
) {
    fun matches(player: P, level: L, stream: S, slot: Int, item: ItemStack, offhand: ItemStack) =
        this.player === player && this.level === level && this.stream === stream && this.slot == slot &&
            ItemStack.isSameItemSameComponents(this.item, item) &&
            ItemStack.isSameItemSameComponents(this.offhand, offhand)
}
