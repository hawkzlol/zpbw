package com.hawkslol.zpbw.mixin;

import com.hawkslol.zpbw.ZpbwRuntime;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** RC1 delivers additive velocity independently of explosion sound and particles. */
@Mixin(ClientPacketListener.class)
public abstract class ZpbwAuthoritativeMotionMixin {
    @WrapOperation(method = "handleSetEntityMotion", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/entity/Entity;lerpMotion(Lnet/minecraft/world/phys/Vec3;)V"), require = 1, allow = 1)
    private void zpbw$nativeVelocity(Entity entity, Vec3 movement, Operation<Void> original) {
        Object token = ZpbwRuntime.beforeAuthoritativeMotion(entity);
        try { original.call(entity, movement); }
        finally { ZpbwRuntime.afterAuthoritativeMotion(entity, token); }
    }

    @WrapOperation(method = "handleAddEntityMotion", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/entity/Entity;getDeltaMovement()Lnet/minecraft/world/phys/Vec3;"), require = 1, allow = 1)
    private Vec3 zpbw$additiveBase(Entity entity, Operation<Vec3> original,
                                   @Share("zpbwMotion") LocalRef<Object> token) {
        token.set(ZpbwRuntime.beforeAuthoritativeMotion(entity));
        return original.call(entity);
    }

    @WrapOperation(method = "handleAddEntityMotion", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/entity/Entity;lerpMotion(Lnet/minecraft/world/phys/Vec3;)V"), require = 1, allow = 1)
    private void zpbw$nativeAdditiveVelocity(Entity entity, Vec3 movement, Operation<Void> original,
                                            @Share("zpbwMotion") LocalRef<Object> token) {
        try { original.call(entity, movement); }
        finally { ZpbwRuntime.afterAuthoritativeMotion(entity, token.get()); }
    }
}
