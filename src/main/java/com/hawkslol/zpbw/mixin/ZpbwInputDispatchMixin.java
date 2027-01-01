package com.hawkslol.zpbw.mixin;

import com.hawkslol.zpbw.ZpbwRuntime;
import com.hawkslol.zpbw.LeftClickEtherwarp;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.world.entity.player.Player;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.Slice;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Minecraft.class)
public abstract class ZpbwInputDispatchMixin {
    @WrapOperation(method = "handleKeybinds", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/Minecraft;startAttack()Z"), require = 1, allow = 1)
    private boolean zpbw$leftClick(Minecraft client, Operation<Boolean> original) {
        return !LeftClickEtherwarp.attack() && original.call(client);
    }

    // After the attack loop, before the normal use loop. No key state or click count is written.
    @Inject(method = "handleKeybinds", at = @At(value = "FIELD",
            target = "Lnet/minecraft/client/Options;keyUse:Lnet/minecraft/client/KeyMapping;", ordinal = 2),
            require = 1, allow = 1)
    private void zpbw$leftClickUse(CallbackInfo ci) { LeftClickEtherwarp.usePhase(); }

    @ModifyArg(method = "handleKeybinds", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/Minecraft;continueAttack(Z)V"), index = 0, require = 1, allow = 1)
    private boolean zpbw$heldAttack(boolean held) { return LeftClickEtherwarp.continued(held); }

    @Inject(method = "handleKeybinds", at = @At("HEAD"))
    private void zpbw$queuedNativeInput(CallbackInfo ci) {
        ZpbwRuntime.beginNativeInputPass();
        try { ZpbwRuntime.dispatchWaitingInput(); }
        finally { ZpbwRuntime.finishWheelSelection(); }
    }
    @Inject(method = "handleKeybinds", at = @At("TAIL"))
    private void zpbw$retainedBowTail(CallbackInfo ci) { ZpbwRuntime.dispatchRetainedInputAfterKeybinds(); }

    @WrapOperation(method = "handleKeybinds", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/KeyMapping;consumeClick()Z"), require = 1)
    private boolean zpbw$retainedUseCredit(KeyMapping key, Operation<Boolean> original) {
        boolean consumed = original.call(key);
        ZpbwRuntime.retainedUseCredit(key, consumed);
        return consumed;
    }

    @WrapOperation(method = "handleKeybinds", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/KeyMapping;isDown()Z"),
            slice = @Slice(from = @At(value = "INVOKE", target = "Lnet/minecraft/client/player/LocalPlayer;isUsingItem()Z", ordinal = 0),
                    to = @At(value = "INVOKE", target = "Lnet/minecraft/client/multiplayer/MultiPlayerGameMode;releaseUsingItem(Lnet/minecraft/world/entity/player/Player;)V")),
            require = 1, allow = 1)
    private boolean zpbw$capturedTapRelease(KeyMapping key, Operation<Boolean> original) {
        return ZpbwRuntime.retainedDrawReleaseKeyDown(key, original.call(key));
    }

    @WrapOperation(method = "handleKeybinds", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/KeyMapping;isDown()Z"),
            slice = @Slice(from = @At(value = "INVOKE", target = "Lnet/minecraft/client/multiplayer/MultiPlayerGameMode;releaseUsingItem(Lnet/minecraft/world/entity/player/Player;)V", shift = At.Shift.AFTER),
                    to = @At(value = "INVOKE", target = "Lnet/minecraft/client/player/LocalPlayer;isUsingItem()Z", ordinal = 1)),
            require = 1, allow = 1)
    private boolean zpbw$observeQueuedBowFallback(KeyMapping key, Operation<Boolean> original) {
        boolean down = original.call(key);
        ZpbwRuntime.observeQueuedBowUseQuery(key, down);
        return down;
    }

    @WrapOperation(method = "handleKeybinds", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/multiplayer/MultiPlayerGameMode;releaseUsingItem(Lnet/minecraft/world/entity/player/Player;)V"), require = 1, allow = 1)
    private void zpbw$retainedDrawRelease(MultiPlayerGameMode game, Player player, Operation<Void> original) {
        if (ZpbwRuntime.waitForRetainedDraw(player)) return;
        ZpbwRuntime.retainedDrawReleaseStarted(player);
        boolean completed = false;
        try { original.call(game, player); completed = true; }
        finally { ZpbwRuntime.retainedDrawReleaseFinished(player, completed); }
    }

    @WrapOperation(method = "handleKeybinds", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/multiplayer/ClientPacketListener;send(Lnet/minecraft/network/protocol/Packet;)V"), require = 1, allow = 1)
    private void zpbw$orderedOffhandSwap(ClientPacketListener listener, Packet<?> packet, Operation<Void> original) {
        if (packet instanceof ServerboundPlayerActionPacket action &&
                action.getAction() == ServerboundPlayerActionPacket.Action.SWAP_ITEM_WITH_OFFHAND &&
                ZpbwRuntime.deferOrderedOffhandSwap(() -> original.call(listener, packet))) return;
        original.call(listener, packet);
    }

    @Inject(method = "tick", at = @At("TAIL"))
    private void zpbw$endInputTick(CallbackInfo ci) { ZpbwRuntime.finishInputDispatchTick(); }
}
