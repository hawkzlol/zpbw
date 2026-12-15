package com.hawkslol.zpbw.mixin;

import net.minecraft.client.KeyMapping;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(KeyMapping.class)
public interface ZpbwKeyMappingAccessor {
    @Accessor("clickCount") int zpbw$getClickCount();
}
