package com.hawkslol.zpbw.mixin;

import com.hawkslol.zpbw.ZpbwRuntime;
import net.minecraft.client.player.LocalPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(LocalPlayer.class)
public abstract class ZpbwHotbarDropMixin {
    @Inject(method = "drop(Z)Z", at = @At("HEAD"), cancellable = true, require = 1, allow = 1)
    private void zpbw$protectDrop(boolean wholeStack, CallbackInfoReturnable<Boolean> ci) {
        if (ZpbwRuntime.cancelUnsafeHotbarDrop((LocalPlayer)(Object)this, wholeStack)) ci.setReturnValue(false);
    }
}
