package com.hawkslol.zpbw

import net.minecraft.core.Holder
import net.minecraft.core.HolderSet
import net.minecraft.core.component.DataComponentMap
import net.minecraft.core.component.DataComponents
import net.minecraft.network.chat.Component
import net.minecraft.world.entity.EquipmentSlotGroup
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.enchantment.Enchantment
import net.minecraft.world.item.enchantment.ItemEnchantments
import kotlin.test.*

class RetainedBowEnchantedContextTest {
    companion object { init { NativeTestRegistry.initialize() } }
    private fun enchantedBow(damage: Int): ItemStack {
        val definition=Enchantment.definition(HolderSet.direct(Items.BOW.builtInRegistryHolder()),1,1,
            Enchantment.constantCost(1),Enchantment.constantCost(1),1,EquipmentSlotGroup.MAINHAND)
        val enchantment=Enchantment(Component.literal("private test enchantment"),definition,
            HolderSet.direct<Enchantment>(),DataComponentMap.EMPTY)
        val enchantments=ItemEnchantments.Mutable(ItemEnchantments.EMPTY).apply {
            set(Holder.direct(enchantment),1)
        }.toImmutable()
        assertFalse(enchantments.isEmpty)
        return ItemStack(Items.BOW).apply { damageValue=damage; set(DataComponents.ENCHANTMENTS,enchantments) }
    }
    @Test fun actualNonemptyNativeEnchantmentRejectsDamageFallback() {
        val anchor=enchantedBow(0); val live=anchor.copy().apply { damageValue=1 }
        assertFalse(ItemStack.isSameItemSameComponents(anchor,live))
        val context=RetainedBowItemContext().apply { repeat(8) { releaseCompleted() } }
        assertFalse(context.matches(anchor,anchor,live))
        assertTrue(context.matches(anchor,anchor,anchor.copy())) // Existing exact path is retained.
    }
    @Test fun actualEnchantmentRejectsReleaseContextDamageFallbackToo() {
        val before=enchantedBow(0);val current=before.copy().apply { damageValue=1 }
        val context=RetainedBowItemContext()
        assertFalse(context.releaseItemMatches(before,current))
        assertTrue(context.releaseItemMatches(before,before.copy()))
    }
}
