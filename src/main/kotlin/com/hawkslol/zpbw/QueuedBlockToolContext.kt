package com.hawkslol.zpbw

import net.minecraft.core.component.DataComponents
import net.minecraft.world.item.ItemStack

/** Durability-only wear does not invalidate an ordinary captured block interaction.
 * Opt-in belongs to the original non-warp BLOCK use; every other context stays exact. */
internal object QueuedBlockToolContext {
    fun matches(allowBlockToolWear: Boolean, expected: ItemStack, current: ItemStack): Boolean {
        if (ItemStack.isSameItemSameComponents(expected, current)) return true
        if (!allowBlockToolWear || expected.isEmpty || current.isEmpty ||
            expected.count != 1 || current.count != 1 ||
            !expected.isDamageableItem || !current.isDamageableItem ||
            expected.damageValue < 0 || current.damageValue <= expected.damageValue ||
            current.damageValue >= current.maxDamage) return false
        val captured = expected.copy().apply { remove(DataComponents.DAMAGE) }
        val live = current.copy().apply { remove(DataComponents.DAMAGE) }
        return ItemStack.isSameItemSameComponents(captured, live)
    }
}
