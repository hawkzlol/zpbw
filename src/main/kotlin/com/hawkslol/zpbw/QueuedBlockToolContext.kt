package com.hawkslol.zpbw

import net.minecraft.core.component.DataComponents
import net.minecraft.world.item.ItemStack

/** The block-use opt-in belongs only to ordinary, non-warp block interactions. */
internal object QueuedBlockToolContext {
    fun matches(allowBlockToolWear: Boolean, expected: ItemStack, current: ItemStack) =
        ItemStack.isSameItemSameComponents(expected, current) || allowBlockToolWear && increasedWearOnly(expected, current)
}

/** Compare copies so validation never edits the inventory or a captured input. */
internal fun increasedWearOnly(expected: ItemStack, current: ItemStack): Boolean {
    if (expected.isEmpty || current.isEmpty || expected.item !== current.item ||
        expected.count != 1 || current.count != 1 ||
        !expected.isDamageableItem || !current.isDamageableItem ||
        expected.damageValue < 0 || current.damageValue <= expected.damageValue ||
        current.damageValue >= current.maxDamage) return false
    val captured = expected.copy().apply { remove(DataComponents.DAMAGE) }
    val live = current.copy().apply { remove(DataComponents.DAMAGE) }
    return ItemStack.isSameItemSameComponents(captured, live)
}
