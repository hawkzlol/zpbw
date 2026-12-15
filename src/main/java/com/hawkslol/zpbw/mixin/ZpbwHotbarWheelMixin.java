package com.hawkslol.zpbw.mixin;

import com.hawkslol.zpbw.ZpbwRuntime;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.MouseHandler;
import net.minecraft.world.entity.player.Inventory;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(MouseHandler.class)
abstract class ZpbwHotbarWheelMixin {
    @WrapOperation(method = "onScroll(JDD)V", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/entity/player/Inventory;setSelectedSlot(I)V"), require = 1, allow = 1)
    private void zpbw$orderWheel(Inventory inventory, int slot, Operation<Void> original) {
        if (!ZpbwRuntime.deferWheelSelection(inventory, slot)) original.call(inventory, slot);
    }
}
