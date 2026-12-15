package com.hawkslol.zpbw

import com.hawkslol.zpbw.nativebridge.createUiSound
import net.minecraft.client.resources.sounds.AbstractSoundInstance
import net.minecraft.client.resources.sounds.SoundInstance
import net.minecraft.resources.Identifier
import net.minecraft.sounds.SoundSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MenuSoundTest {
    @Test fun constructionPreservesUserSettingsBeforeAnAudioSampleIsResolved() {
        val id = Identifier.parse("minecraft:block.note_block.pling")
        // Native getters multiply these inputs by a resolved sample's values.
        val pitchField = AbstractSoundInstance::class.java.getDeclaredField("pitch").apply { isAccessible = true }
        val volumeField = AbstractSoundInstance::class.java.getDeclaredField("volume").apply { isAccessible = true }
        for ((pitch, volume) in listOf(0.1f to 0f, 1.25f to 0.4f, 2f to 2f)) {
            val sound = createUiSound(id, pitch, volume)
            assertEquals(id, sound.identifier)
            assertEquals(SoundSource.UI, sound.source)
            assertEquals(pitch, pitchField.getFloat(sound))
            assertEquals(volume, volumeField.getFloat(sound))
            assertEquals(SoundInstance.Attenuation.NONE, sound.attenuation)
            assertTrue(sound.isRelative)
            assertFalse(sound.isLooping)
            assertEquals(0, sound.delay)
        }
    }
}
