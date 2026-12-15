package com.hawkslol.zpbw

import com.hawkslol.zpbw.nativebridge.NativeIdentity
import net.minecraft.network.protocol.Packet
import net.minecraft.network.protocol.common.ServerboundKeepAlivePacket
import net.minecraft.network.protocol.common.ServerboundPongPacket
import net.minecraft.network.protocol.game.ServerboundChunkBatchReceivedPacket

/** Controls whose native handler owns a response without entering player simulation. */
object NativeThreadControlPolicy {
    fun allows(packet: Packet<*>): Boolean = allows(NativeIdentity.TARGET, packet)

    internal fun allows(target: String, packet: Packet<*>): Boolean =
        packet is ServerboundPongPacket || packet is ServerboundKeepAlivePacket ||
            // 26.4's original chunk-batch handler responds on the network thread. This
            // float-only pacing feedback neither acknowledges a warp nor journals input.
            // The 26.3 behavior remains unchanged.
            ((target == "26.4-rc-1" || target == "26.4") && packet is ServerboundChunkBatchReceivedPacket)
}
