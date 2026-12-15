package com.hawkslol.zpbw

import org.objectweb.asm.Opcodes
import org.objectweb.asm.tree.MethodInsnNode
import kotlin.test.*

class Released263ServerContractTest {
    @Test fun released263ServerDerivesFalseFlagsWhenConsumingCombinedAcceptance() {
        assertEquals(NativeTestTarget.MC26_3, NativeTestTarget.configured())
        val method = nativeContractClass("net/minecraft/server/network/ServerGamePacketListenerImpl").methods.single { it.name == "handleAcceptTeleportPacket" }
        val code = method.instructions.toArray().filter { it.opcode >= 0 }
        val consumer = code.indexOfFirst { it is MethodInsnNode && it.name == "handlePlayerPositionChange" }
        assertTrue(consumer >= 2)
        assertEquals(Opcodes.ICONST_0, code[consumer - 1].opcode)
        assertEquals(Opcodes.ICONST_0, code[consumer - 2].opcode)
        assertEquals("(DDDFFZZ)V", (code[consumer] as MethodInsnNode).desc)
    }
}
