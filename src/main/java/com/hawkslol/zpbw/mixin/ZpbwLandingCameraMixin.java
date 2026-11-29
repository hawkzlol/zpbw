package com.hawkslol.zpbw.mixin;

import com.hawkslol.zpbw.visual.SmoothLandings;
import net.minecraft.client.Camera;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Camera.class)
public abstract class ZpbwLandingCameraMixin {
    @Shadow protected abstract void setPosition(Vec3 position);

    // World extraction and world-space overlays both read this camera after alignment.
    @Inject(method = "alignWithEntity(F)V", at = @At("RETURN"), require = 1, allow = 1)
    private void zpbw$alignLanding(float partialTick, CallbackInfo ci) {
        Camera camera = (Camera)(Object)this;
        Vec3 nativePosition = camera.position();
        Vec3 corrected = SmoothLandings.renderPosition(camera, nativePosition, partialTick);
        if (corrected != nativePosition) setPosition(corrected);
    }
}
