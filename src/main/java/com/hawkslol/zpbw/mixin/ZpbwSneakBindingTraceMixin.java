package com.hawkslol.zpbw.mixin;

import com.hawkslol.zpbw.ZpbwRuntime;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(KeyMapping.class)
abstract class ZpbwSneakBindingTraceMixin {
    @Inject(method = "setDown(Z)V", at = @At("RETURN"), require = 1, allow = 1)
    private void zpbw$recordSneakBinding(boolean down, CallbackInfo ci) {
        Minecraft client = Minecraft.getInstance();
        if (client != null && client.options != null && (Object)this == client.options.keyShift && client.isSameThread()) {
            ZpbwRuntime.traceSneakBinding(down);
        }
    }
}
