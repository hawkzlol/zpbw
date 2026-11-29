package com.hawkslol.zpbw.mixin;

import com.hawkslol.zpbw.ZpbwRuntime;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.player.LocalPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(MultiPlayerGameMode.class)
public abstract class ZpbwHotbarDropMixin {
    @Inject(method = "dropItem(Lnet/minecraft/client/player/LocalPlayer;Z)V", at = @At("HEAD"),
        cancellable = true, require = 1, allow = 1)
    private void zpbw$protectDrop(LocalPlayer player, boolean wholeStack, CallbackInfo ci) {
        if ((Object)this == Minecraft.getInstance().gameMode && ZpbwRuntime.cancelUnsafeHotbarDrop(player, wholeStack)) ci.cancel();
    }
}
