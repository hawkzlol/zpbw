package com.hawkslol.zpbw.mixin;
import com.hawkslol.zpbw.NoSneakDelay;
import com.hawkslol.zpbw.ZpbwRuntime;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.BlockHitResult;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
/** Programmatic native interactions need the same secondary-action semantics as physical clicks. */
@Mixin(MultiPlayerGameMode.class)
public abstract class ZpbwLatchedGameModeMixin {
    @WrapOperation(method="ensureHasSentCarriedItem()V", at=@At(value="INVOKE",
        target="Lnet/minecraft/client/multiplayer/ClientPacketListener;send(Lnet/minecraft/network/protocol/Packet;)V"),
        require=1, allow=1)
    private void zpbw$nativeSelection(ClientPacketListener listener, Packet<?> packet, Operation<Void> original) {
        ZpbwRuntime.withNativeSelection((MultiPlayerGameMode)(Object)this, packet, () -> original.call(listener, packet));
    }

    @Inject(method="handleContainerInput", at=@At("HEAD"), cancellable=true, require=1)
    private void zpbw$inventorySwap(int menu, int slot, int button, ContainerInput input, Player player, CallbackInfo ci) {
        if (input == ContainerInput.SWAP && ZpbwRuntime.deferInventorySwap((MultiPlayerGameMode)(Object)this, player, menu, slot, button))
            ci.cancel();
    }
    @WrapMethod(method="interact")
    private InteractionResult zpbw$interact(Player actor,Entity entity,EntityHitResult hit,InteractionHand hand,Operation<InteractionResult> original) {
        LocalPlayer p=Minecraft.getInstance().player; Input previous=actor==p ? NoSneakDelay.beginClick() : null;
        try { return original.call(actor,entity,hit,hand); } finally { NoSneakDelay.endClick(p,previous); }
    }
    @WrapMethod(method="useItem")
    private InteractionResult zpbw$use(Player actor,InteractionHand hand,Operation<InteractionResult> original) {
        LocalPlayer p=Minecraft.getInstance().player; Input previous=actor==p ? NoSneakDelay.beginClick() : null;
        try { return original.call(actor,hand); } finally { NoSneakDelay.endClick(p,previous); }
    }
    @WrapMethod(method="useItemOn")
    private InteractionResult zpbw$block(LocalPlayer actor,InteractionHand hand,BlockHitResult hit,Operation<InteractionResult> original) {
        LocalPlayer p=Minecraft.getInstance().player; Input previous=actor==p ? NoSneakDelay.beginClick() : null;
        try { return original.call(actor,hand,hit); } finally { NoSneakDelay.endClick(p,previous); }
    }
}
