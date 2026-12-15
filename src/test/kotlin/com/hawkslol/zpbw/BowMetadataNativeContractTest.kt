package com.hawkslol.zpbw

import java.nio.file.Files
import org.objectweb.asm.ClassReader
import org.objectweb.asm.Opcodes
import org.objectweb.asm.tree.ClassNode
import org.objectweb.asm.tree.FieldInsnNode
import org.objectweb.asm.tree.MethodInsnNode
import kotlin.test.*

class BowMetadataNativeContractTest {
    private fun node(path: String) = ClassNode().also { result ->
        javaClass.classLoader.getResourceAsStream(path).use {
            assertNotNull(it)
            ClassReader(it).accept(result, 0)
        }
    }

    @Test fun nativeUsingItemReadsTheAccessorFieldAndUsesBitOne() {
        val entity = node("net/minecraft/world/entity/LivingEntity.class")
        assertEquals("Lnet/minecraft/network/syncher/EntityDataAccessor;",
            entity.fields.single { it.name == "DATA_LIVING_ENTITY_FLAGS" }.desc)
        val instructions = entity.methods.single { it.name == "isUsingItem" }.instructions.toArray()
        assertEquals(1, instructions.filterIsInstance<FieldInsnNode>().count {
            it.opcode == Opcodes.GETSTATIC && it.name == "DATA_LIVING_ENTITY_FLAGS"
        })
        val mask = instructions.indexOfFirst { it.opcode == Opcodes.IAND }
        assertTrue(mask > 0)
        assertEquals(Opcodes.ICONST_1, instructions[mask - 1].opcode)
        val accessor = Files.readString(EffectiveSources.path("src/main/java/com/hawkslol/zpbw/mixin/ZpbwLivingEntityAccessor.java"))
        assertContains(accessor, "@Accessor(\"DATA_LIVING_ENTITY_FLAGS\")")
        assertContains(Files.readString(EffectiveSources.path("src/main/resources/zpbw.mixins.json")), "ZpbwLivingEntityAccessor")
    }

    @Test fun actualMetadataHandlerResolvesOriginalEntityAndAppliesPackedValuesAfterThreadGuard() {
        val handler = node("net/minecraft/client/multiplayer/ClientPacketListener.class")
            .methods.single { it.name == "handleSetEntityData" }
        assertEquals("(Lnet/minecraft/network/protocol/game/ClientboundSetEntityDataPacket;)V", handler.desc)
        val calls = handler.instructions.toArray().filterIsInstance<MethodInsnNode>()
        val guard = calls.indexOfFirst { it.name == "ensureRunningOnSameThread" }
        val entity = calls.indexOfFirst { it.name == "getEntity" }
        val values = calls.indexOfFirst { it.name == "packedItems" }
        val assign = calls.indexOfFirst { it.name == "assignValues" }
        assertTrue(guard >= 0 && entity > guard && values > entity && assign > values)
        assertEquals(1, calls.count { it.name == "assignValues" })
    }

    @Test fun compiledMetadataWrapperCallsOriginalOnceAndAlwaysClosesItsScope() {
        val wrapper = node("com/hawkslol/zpbw/mixin/ZpbwTeleportMixin.class")
            .methods.single { it.name == "zpbw\$bowMetadata" }
        val calls = wrapper.instructions.toArray().filterIsInstance<MethodInsnNode>()
        val begin = calls.indexOfFirst { it.name == "beforeBowMetadata" }
        val original = calls.indexOfFirst { it.owner == "com/llamalad7/mixinextras/injector/wrapoperation/Operation" && it.name == "call" }
        assertTrue(begin >= 0 && original > begin)
        assertEquals(1, calls.count { it.owner == "com/llamalad7/mixinextras/injector/wrapoperation/Operation" && it.name == "call" })
        assertTrue(calls.any { it.name == "afterBowMetadata" })
        assertTrue(wrapper.tryCatchBlocks.any { it.type == null })
        assertFalse(calls.any { it.name in listOf("send", "startUsingItem", "stopUsingItem", "tick", "aiStep") })
    }

    @Test fun metadataPauseKeepsBothExistingRecoveryFencesAndUsesAnIndependentFreshBoundary() {
        val runtime = Files.readString(EffectiveSources.path("src/main/kotlin/com/hawkslol/zpbw/ZpbwRuntime.kt"))
        val dispatch = runtime.substringAfter("fun dispatchWaitingInput()").substringBefore("private fun instantAirBow")
        assertContains(dispatch, "recoveryBarrier != null || recoveryResumePending || recoveryFence.isSuspended(connected)")
        assertContains(dispatch, "retainedBowMetadataFence.pending")
        val metadata = runtime.substringAfter("fun beforeBowMetadata(").substringBefore("private fun originalBowMetadataRelease(")
        assertContains(metadata, "mc.level?.getEntity(packet.id()) !== owner.player")
        assertContains(metadata, "fields.isEmpty()")
        assertContains(metadata, "retainedBowMetadataHandling !== current")
        assertContains(metadata, "authoritativeStopCompleted(owner)")
        assertFalse(metadata.contains("pending && retainedBowMetadataFence.authoritativeStopCompleted"))
        val activation = runtime.substringAfter("fun retainedBowActivationChanged(").substringBefore("private fun bowMetadataContext(")
        assertContains(activation, "else if (!retainedBowMetadataFence.pending)")
        assertContains(activation, "retainedBowMetadataFence.activationBoundary()")
        assertContains(activation, "retainedBowMetadataDeadline = null")
        assertFalse(metadata.contains("recoveryResume.reset"))
        assertFalse(metadata.contains("action.run"))
        assertFalse(metadata.contains(".send("))
        val validation = runtime.substringAfter("private fun validateBowMetadataFence()").substringBefore("fun beforeBowMetadata(")
        assertContains(validation, "warpTimeouts.deadlineReached(owner.stream, stamp, retainedBowMetadataTicks) != false")
        assertContains(validation, "invalidateBowMetadataFence")
    }
}
