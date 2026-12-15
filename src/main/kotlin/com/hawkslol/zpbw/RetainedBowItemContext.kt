package com.hawkslol.zpbw

import net.minecraft.core.component.DataComponents
import net.minecraft.world.item.BowItem
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.enchantment.ItemEnchantments

/** Value continuity for an existing retained unenchanted bow session.
 * A completed original release is an upper bound on possible one-arrow wear, not proof of a shot.
 * This cannot distinguish an otherwise identical more-worn replacement bow. */
internal class RetainedBowItemContext {
    private var completedReleases = 0L

    fun releaseCompleted() { if (completedReleases < Int.MAX_VALUE.toLong()) completedReleases++ }
    fun clear() { completedReleases = 0 }

    fun matches(anchor: ItemStack, captured: ItemStack, current: ItemStack) =
        matchesWithBudget(anchor, captured, current, completedReleases)

    fun releaseItemMatches(before: ItemStack, current: ItemStack) =
        matchesWithBudget(before, before, current, 1)

    private fun matchesWithBudget(anchor: ItemStack, captured: ItemStack, current: ItemStack, budget: Long): Boolean {
        if (ItemStack.isSameItemSameComponents(captured, current)) return true
        if (budget == 0L || listOf(anchor, captured, current).any {
                it.isEmpty || it.count != 1 || it.item.javaClass != BowItem::class.java ||
                    !it.isDamageableItem || it.damageValue < 0 || it.damageValue >= it.maxDamage ||
                    !it.getOrDefault(DataComponents.ENCHANTMENTS, ItemEnchantments.EMPTY).isEmpty
            }) return false
        val first = anchor.damageValue.toLong()
        val before = captured.damageValue.toLong()
        val after = current.damageValue.toLong()
        if (before < first || after <= before || after - first > budget) return false
        val original = anchor.copy().apply { remove(DataComponents.DAMAGE) }
        val expected = captured.copy().apply { remove(DataComponents.DAMAGE) }
        val live = current.copy().apply { remove(DataComponents.DAMAGE) }
        return ItemStack.isSameItemSameComponents(original, expected) &&
            ItemStack.isSameItemSameComponents(expected, live)
    }
}
