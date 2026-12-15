package com.hawkslol.zpbw.nativebridge

import net.minecraft.client.resources.sounds.SimpleSoundInstance
import net.minecraft.resources.Identifier
import net.minecraft.sounds.SoundEvent

internal fun createUiSound(id: Identifier, pitch: Float, volume: Float): SimpleSoundInstance =
    SimpleSoundInstance.forUI(SoundEvent.createVariableRangeEvent(id), pitch, volume)
