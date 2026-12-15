package com.hawkslol.zpbw

import org.objectweb.asm.ClassReader
import org.objectweb.asm.Opcodes
import org.objectweb.asm.tree.ClassNode
import org.objectweb.asm.tree.MethodInsnNode
import kotlin.test.*

class FinalMotionContractTest {
    @Test fun finalNativeMiningKeepsTheExistingDestroyDelay() {
        val method = node("net/minecraft/client/multiplayer/MultiPlayerGameMode").methods.single {
            it.name == "startDestroyBlock"
        }
        val code=method.instructions.toArray().filter { it.opcode>=0 }
        val writes=code.withIndex().filter { (_,insn) -> insn is org.objectweb.asm.tree.FieldInsnNode &&
            insn.opcode==Opcodes.PUTFIELD && insn.name=="destroyDelay" }
        assertEquals(1,writes.size,"Final removes the old survival-path zero reset")
        assertEquals(Opcodes.ICONST_5,code[writes.single().index-1].opcode,"Only the original creative delay assignment remains")
    }
    private fun node(name: String) = ClassNode().also { result ->
        javaClass.classLoader.getResourceAsStream("$name.class").use {
            ClassReader(assertNotNull(it, name)).accept(result, 0)
        }
    }

    @Test fun additiveReadAndWriteFollowNativeThreadGuard() {
        val method = node("net/minecraft/client/multiplayer/ClientPacketListener").methods.single {
            it.name == "handleAddEntityMotion"
        }
        val calls = method.instructions.toArray().filterIsInstance<MethodInsnNode>()
        val guard = calls.indexOfFirst { it.name == "ensureRunningOnSameThread" }
        val read = calls.indexOfFirst { it.owner == "net/minecraft/world/entity/Entity" && it.name == "getDeltaMovement" }
        val add = calls.indexOfFirst { it.owner == "net/minecraft/world/phys/Vec3" && it.name == "add" }
        val write = calls.indexOfFirst { it.owner == "net/minecraft/world/entity/Entity" && it.name == "lerpMotion" }
        assertTrue(guard >= 0 && read > guard && add > read && write > add)
        assertEquals(1, calls.count { it.name == "getDeltaMovement" })
        assertEquals(1, calls.count { it.name == "lerpMotion" })
    }

    @Test fun explosionIsAudiovisualAndTheProductHasNoExplosionInterceptor() {
        val native = node("net/minecraft/client/multiplayer/ClientPacketListener")
            .methods.single { it.name == "handleExplosion" }
            .instructions.toArray().filterIsInstance<MethodInsnNode>()
        assertTrue(native.any { it.name == "explosionSound" })
        assertTrue(native.any { it.name == "explosionParticle" })
        assertFalse(native.any { it.name in listOf("getDeltaMovement", "lerpMotion", "playerKnockback") })
        val mixin = node("com/hawkslol/zpbw/mixin/ZpbwAuthoritativeMotionMixin")
        assertEquals(setOf("<init>", "zpbw\$nativeVelocity", "zpbw\$additiveBase", "zpbw\$nativeAdditiveVelocity"),
            mixin.methods.map { it.name }.toSet())
        for (name in listOf("zpbw\$nativeVelocity", "zpbw\$nativeAdditiveVelocity")) {
            val method = mixin.methods.single { it.name == name }
            val calls = method.instructions.toArray().filterIsInstance<MethodInsnNode>()
            assertEquals(1, calls.count { it.owner.endsWith("/Operation") && it.name == "call" })
            assertTrue(method.tryCatchBlocks.any { it.type == null })
        }
    }

    @Test fun serverKeepsNativeCombinedAcceptanceFlags() {
        val method = node("net/minecraft/server/network/ServerGamePacketListenerImpl").methods.single {
            it.name == "handleAcceptTeleportPacket"
        }
        val code = method.instructions.toArray().filter { it.opcode >= 0 }
        val call = code.indexOfFirst { it is MethodInsnNode && it.name == "handlePlayerPositionChange" }
        assertTrue(call >= 2)
        assertEquals(Opcodes.ICONST_0, code[call - 1].opcode)
        assertEquals(Opcodes.ICONST_0, code[call - 2].opcode)
    }
}
