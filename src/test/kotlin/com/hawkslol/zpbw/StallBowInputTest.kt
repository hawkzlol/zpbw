package com.hawkslol.zpbw

import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import kotlin.test.*

class StallBowInputTest {
    companion object { init { NativeTestRegistry.initialize() } }
    @Test fun everyNativeLocalDrawActivationWriteHasAnInvalidationTarget() {
        val node=org.objectweb.asm.tree.ClassNode()
        javaClass.classLoader.getResourceAsStream("net/minecraft/client/player/LocalPlayer.class").use {
            assertNotNull(it);org.objectweb.asm.ClassReader(it).accept(node,0)
        }
        val writes=node.methods.flatMap { method ->
            method.instructions.toArray().filterIsInstance<org.objectweb.asm.tree.FieldInsnNode>().filter {
                it.opcode==org.objectweb.asm.Opcodes.PUTFIELD && it.owner=="net/minecraft/client/player/LocalPlayer" && it.name=="startedUsingItem" && it.desc=="Z"
            }.map { method.name+method.desc }
        }
        assertEquals(listOf("startUsingItem(Lnet/minecraft/world/InteractionHand;)V","stopUsingItem()V"),writes.sorted())
        val metadata=node.methods.single { it.name=="onSyncedDataUpdated" }
        val calls=metadata.instructions.toArray().filterIsInstance<org.objectweb.asm.tree.MethodInsnNode>()
        for(name in listOf("startUsingItem","stopUsingItem"))
            assertTrue(calls.any { it.owner=="net/minecraft/client/player/LocalPlayer" && it.name==name })
    }
    @Test fun realAmmoDoesNotChangeInstantUseEligibilityButCanRetainUninvokedIntent() {
        val bow=ItemStack(Items.BOW)
        assertTrue(AirBowInput.recoverable(bow,ItemStack.EMPTY,false))
        assertFalse(AirBowInput.qualifies(bow,ItemStack.EMPTY,false,true))
        assertTrue(AirBowInput.qualifies(bow,ItemStack.EMPTY,false,false))
    }
    @Test fun otherItemsEmptyOffhandAndCreativeCannotEnterTheNarrowBowPrefix() {
        assertFalse(AirBowInput.recoverable(ItemStack.EMPTY,ItemStack.EMPTY,false))
        assertFalse(AirBowInput.recoverable(ItemStack(Items.CROSSBOW),ItemStack.EMPTY,false))
        assertFalse(AirBowInput.recoverable(ItemStack(Items.BOW),ItemStack(Items.STONE),false))
        assertFalse(AirBowInput.recoverable(ItemStack(Items.BOW),ItemStack.EMPTY,true))
    }
    @Test fun nativeKeybindTargetsExistExactlyOnThisMaintainedMinecraftVersion() {
        val node=org.objectweb.asm.tree.ClassNode()
        javaClass.classLoader.getResourceAsStream("net/minecraft/client/Minecraft.class").use {
            assertNotNull(it);org.objectweb.asm.ClassReader(it).accept(node,0)
        }
        val method=node.methods.single { it.name=="handleKeybinds" && it.desc=="()V" }
        val calls=method.instructions.iterator().asSequence().filterIsInstance<org.objectweb.asm.tree.MethodInsnNode>().toList()
        assertEquals(1,calls.count { it.owner=="net/minecraft/client/multiplayer/ClientPacketListener" && it.name=="send" && it.desc=="(Lnet/minecraft/network/protocol/Packet;)V" })
        assertEquals(1,calls.count { it.owner=="net/minecraft/client/multiplayer/MultiPlayerGameMode" && it.name=="releaseUsingItem" && it.desc=="(Lnet/minecraft/world/entity/player/Player;)V" })
        assertTrue(calls.any { it.owner=="net/minecraft/client/KeyMapping" && it.name=="consumeClick" && it.desc=="()Z" })
    }

    @Test fun nativeReleaseSliceExcludesTheSeparateHeldUseFallbackQuery() {
        val node=org.objectweb.asm.tree.ClassNode()
        javaClass.classLoader.getResourceAsStream("net/minecraft/client/Minecraft.class").use {
            assertNotNull(it);org.objectweb.asm.ClassReader(it).accept(node,0)
        }
        val insns=node.methods.single { it.name=="handleKeybinds" && it.desc=="()V" }.instructions.toArray().toList()
        val usingCalls=insns.withIndex().filter { (_,n) -> n is org.objectweb.asm.tree.MethodInsnNode &&
            n.owner=="net/minecraft/client/player/LocalPlayer" && n.name=="isUsingItem" && n.desc=="()Z" }.map { it.index }
        assertEquals(2,usingCalls.size)
        val using=usingCalls[0]
        val release=insns.withIndex().single { (_,n) -> n is org.objectweb.asm.tree.MethodInsnNode &&
            n.owner=="net/minecraft/client/multiplayer/MultiPlayerGameMode" && n.name=="releaseUsingItem" }.index
        val queries=insns.withIndex().filter { (_,n) ->
            if(n !is org.objectweb.asm.tree.MethodInsnNode || n.owner!="net/minecraft/client/KeyMapping" || n.name!="isDown") false
            else {
                var prior=n.previous
                while(prior!=null && prior.opcode<0) prior=prior.previous
                prior is org.objectweb.asm.tree.FieldInsnNode && prior.owner=="net/minecraft/client/Options" && prior.name=="keyUse"
            }
        }.map { it.index }
        assertEquals(2,queries.size)
        assertTrue(using<queries[0] && queries[0]<release)
        assertTrue(usingCalls[1]>queries[1])
        assertTrue(queries[1]>release,"Held fallback must stay outside the release-only injection slice")
    }
}
