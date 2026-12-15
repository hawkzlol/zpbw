package com.hawkslol.zpbw

import com.google.gson.JsonParser
import org.objectweb.asm.ClassReader
import org.objectweb.asm.Opcodes
import org.objectweb.asm.tree.ClassNode
import org.objectweb.asm.tree.MethodInsnNode
import org.objectweb.asm.tree.MethodNode
import java.net.JarURLConnection
import kotlin.test.*

/** Native API surface, inspected without initializing Minecraft or running a packet handler. */
class NativeGameMethodsTest {
    private fun nativeMethod(owner: String, name: String, descriptor: String): MethodNode {
        val target = NativeTestTarget.configured()
        val resource = assertNotNull(javaClass.classLoader.getResource("$owner.class"))
        val connection = resource.openConnection() as JarURLConnection
        connection.useCaches = false
        connection.jarFile.use { jar ->
            val version = jar.getInputStream(assertNotNull(jar.getJarEntry("version.json"))).bufferedReader().use {
                JsonParser.parseReader(it).asJsonObject["id"].asString
            }
            assertEquals(target.gameId, version, "$owner archive game identity")
            val node = ClassNode()
            jar.getInputStream(jar.getJarEntry("$owner.class")).use {
                ClassReader(it).accept(node, ClassReader.SKIP_DEBUG or ClassReader.SKIP_FRAMES)
            }
            val method = node.methods.single { it.name == name && it.desc == descriptor }
            assertTrue(method.access and Opcodes.ACC_PUBLIC != 0, "$owner.$name")
            assertEquals(0, method.access and (Opcodes.ACC_STATIC or Opcodes.ACC_ABSTRACT), "$owner.$name")
            return method
        }
    }

    @Test fun clientAndServerExposeNativeListenerMethodsForThisExactGame() {
        val client = "net/minecraft/client/multiplayer/ClientPacketListener"
        val packet = "Lnet/minecraft/network/protocol/game/"
        nativeMethod(client, "handleMovePlayer", "(${packet}ClientboundPlayerPositionPacket;)V")
        nativeMethod(client, "handleRotatePlayer", "(${packet}ClientboundPlayerRotationPacket;)V")
        val serverMethod = nativeMethod("net/minecraft/server/network/ServerGamePacketListenerImpl", "handleAcceptTeleportPacket",
            "(${packet}ServerboundAcceptTeleportationPacket;)V")
        val threadCheck = serverMethod.instructions.toArray().filterIsInstance<MethodInsnNode>().single {
            it.owner == "net/minecraft/network/protocol/PacketUtils" && it.name == "ensureRunningOnSameThread"
        }
        assertEquals("(Lnet/minecraft/network/protocol/Packet;Lnet/minecraft/network/PacketListener;" +
            "Lnet/minecraft/server/level/ServerLevel;)V", threadCheck.desc)
    }

    @Test fun nativePositionHandlerUpdatesBlockInteractionForThisExactGame() {
        val client = "net/minecraft/client/multiplayer"
        val method = nativeMethod("$client/ClientPacketListener", "handleMovePlayer",
            "(Lnet/minecraft/network/protocol/game/ClientboundPlayerPositionPacket;)V")
        val calls = method.instructions.toArray().filterIsInstance<MethodInsnNode>()
        fun count(owner: String, name: String) = calls.count { it.owner == owner && it.name == name && it.desc == "()V" }
        assertEquals(1, count("$client/prediction/BlockStatePredictionHandler", "onTeleport"))
        val stopsBlockDestruction = when (NativeTestTarget.configured()) {
            NativeTestTarget.MC26_2 -> 0
            NativeTestTarget.MC26_3, NativeTestTarget.PRE2, NativeTestTarget.RC1, NativeTestTarget.MC26_4 -> 1
        }
        assertEquals(stopsBlockDestruction, count("$client/MultiPlayerGameMode", "stopDestroyBlock"))
    }

    @Test fun screenUsesTheNativeRenderSignatureForThisExactGame() {
        val graphics = "Lnet/minecraft/client/gui/GuiGraphicsExtractor;"
        val descriptor = when (NativeTestTarget.configured()) {
            NativeTestTarget.MC26_2, NativeTestTarget.MC26_3 -> "(${graphics}IIF)V"
            NativeTestTarget.PRE2, NativeTestTarget.RC1, NativeTestTarget.MC26_4 -> "($graphics)V"
        }
        nativeMethod("net/minecraft/client/gui/screens/Screen", "extractRenderState", descriptor)
    }

    @Test fun unknownGamesAndUnqualifiedProductContractsFailClosed() {
        for (id in listOf("26.5", "26.4-pre-3", "26.4-pre.2", "")) {
            assertFailsWith<IllegalStateException> { NativeTestTarget.fromGameId(id) }
        }
        assertFailsWith<IllegalStateException> { NativeTestTarget.PRE2.requireProductContract() }
    }
}
