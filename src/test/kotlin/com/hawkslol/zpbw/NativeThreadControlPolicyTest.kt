package com.hawkslol.zpbw

import net.minecraft.network.protocol.common.ServerboundKeepAlivePacket
import net.minecraft.network.protocol.common.ServerboundPongPacket
import net.minecraft.network.protocol.game.ServerboundChunkBatchReceivedPacket
import org.objectweb.asm.Opcodes
import org.objectweb.asm.tree.FieldInsnNode
import org.objectweb.asm.tree.MethodInsnNode
import kotlin.test.*

class NativeThreadControlPolicyTest {
    @Test fun chunkFeedbackExceptionBelongsOnlyToInspected264Natives() {
        val feedback = ServerboundChunkBatchReceivedPacket(4f)
        for (target in listOf("26.2", "26.3", "26.4-pre-2", "26.4-rc-1", "unknown", "26.4"))
            assertEquals(target in setOf("26.4-rc-1", "26.4"), NativeThreadControlPolicy.allows(target, feedback), target)
        assertEquals(NativeTestTarget.configured() in setOf(NativeTestTarget.RC1, NativeTestTarget.MC26_4), NativeThreadControlPolicy.allows(feedback))
    }

    @Test fun heartbeatControlsRemainNativeAndGenuineTeleportDoesNotBecomeControl() {
        for (target in NativeTestTarget.entries) {
            assertTrue(NativeThreadControlPolicy.allows(target.gameId, ServerboundPongPacket(17)))
            assertTrue(NativeThreadControlPolicy.allows(target.gameId, ServerboundKeepAlivePacket(19)))
            assertFalse(NativeThreadControlPolicy.allows(target.gameId, NativeTestPackets.accept(23)))
            assertFalse(NativeThreadControlPolicy.allows(target.gameId, NativeTestPackets.swing()))
        }
    }

    @Test fun actualNativeChunkHandlerOnlyCalculatesAndSendsPacingFeedback() {
        val method = nativeContractClass("net/minecraft/client/multiplayer/ClientPacketListener").methods
            .single { it.name == "handleChunkBatchFinished" }
        val calls = method.instructions.toArray().filterIsInstance<MethodInsnNode>()
        assertEquals(listOf("batchSize", "onBatchFinished", "getDesiredChunksPerTick", "<init>", "send"), calls.map { it.name })
        assertEquals("net/minecraft/network/protocol/game/ServerboundChunkBatchReceivedPacket", calls[3].owner)
        assertEquals("(F)V", calls[3].desc)
        assertTrue(method.instructions.toArray().filterIsInstance<FieldInsnNode>().all {
            it.opcode == Opcodes.GETFIELD && it.name == "chunkBatchSizeCalculator"
        })
        val packet = nativeContractClass(calls[3].owner)
        assertEquals(listOf("F"), packet.fields.filter { it.access and Opcodes.ACC_STATIC == 0 }.map { it.desc })
    }
}
