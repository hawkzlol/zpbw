package com.hawkslol.zpbw

import net.minecraft.core.component.DataComponents
import net.minecraft.world.item.ItemStack

/** The latest sent attack bounds possible delayed wear. A send alone does not prove damage. */
internal class MeleeAttackHistory {
    private class Sent(val slot: Int, val item: ItemStack, val tick: Long, val cost: Int)
    private var last: Sent? = null

    fun clear() { last = null }

    fun sent(slot: Int, item: ItemStack, tick: Long?) {
        val cost = item.get(DataComponents.WEAPON)?.itemDamagePerAttack() ?: 0
        last = if (tick != null && cost > 0 && item.count == 1 && item.isDamageableItem)
            Sent(slot, item.copy(), tick, cost) else null
    }

    fun capture(slot: Int, item: ItemStack, tick: Long?, timeoutTicks: Int): QueuedMeleeWeapon {
        val prior = last
        val cost = if (prior != null && tick != null && slot == prior.slot &&
            tick >= prior.tick && tick - prior.tick <= timeoutTicks &&
            ItemStack.matches(prior.item, item)) prior.cost else 0
        return QueuedMeleeWeapon(slot, item.copy(), cost)
    }
}

/** Frozen for one click. The server may refresh the stack, so compare its complete component
 * values (including custom identities) rather than requiring the same client object. */
internal class QueuedMeleeWeapon(val slot: Int, private val item: ItemStack, private val cost: Int) {
    fun matches(selected: Int, current: ItemStack): Boolean {
        if (slot != selected || item.count != current.count) return false
        if (ItemStack.isSameItemSameComponents(item, current)) return true
        return cost > 0 && current.damageValue.toLong() - item.damageValue <= cost &&
            increasedWearOnly(item, current)
    }
}
