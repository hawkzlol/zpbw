package com.hawkslol.zpbw

import com.hawkslol.zpbw.geometry.EtherwarpPredictor
import com.hawkslol.zpbw.mixin.ZpbwKeyMappingAccessor
import com.hawkslol.zpbw.mixin.ZpbwMinecraftAccessor
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.player.ClientInput
import net.minecraft.client.player.KeyboardInput
import net.minecraft.client.player.LocalPlayer
import net.minecraft.network.Connection
import net.minecraft.network.protocol.game.ServerboundPlayerInputPacket
import net.minecraft.world.entity.player.Input
import net.minecraft.world.item.ItemStack

/** Keep a delayed shortcut from bunching two uses closer together than the actual presses.
 * Only the exact outstanding generation started by our previous click can delay another. */
internal class LeftClickCadence {
    private val spacing = RecoveryUseCadence()
    private var owner: Long? = null

    fun ready(generation: Long?, press: Long, now: Long) =
        generation == null || generation != owner || spacing.ready(press, now)

    fun completed(before: Long?, after: Long?, press: Long, now: Long) {
        clear()
        if (after == null || after == before || press >= now) return
        owner = after
        spacing.begin()
        spacing.dispatched(press, now)
    }

    fun clear() {
        owner = null
        spacing.reset()
    }
}

/** One physical attack can own one native use. Never write a binding or synthesize a packet. */
object LeftClickEtherwarp {
    private val mc get() = Minecraft.getInstance()
    private class Attempt(val player: LocalPlayer, val level: ClientLevel, val connection: Connection,
                          val slot: Int, val stack: ItemStack, val sneak: Boolean, val started: Long, val press: Long)
    private class InputSend(val connection: Connection, val packet: ServerboundPlayerInputPacket) {
        @Volatile var admitted = false
    }
    @Volatile private var latest: InputSend? = null
    private val cadence = LeftClickCadence()
    private var pending: Attempt? = null
    private var suppressHeld = false
    internal val busy get() = pending != null

    internal fun reset() {
        pending = null
        cadence.clear()
        latest = null
        suppressHeld = false
    }

    internal fun cancel() { pending = null }

    internal fun sending(connection: Connection, packet: ServerboundPlayerInputPacket) {
        latest = if (packet.input.shift()) InputSend(connection, packet) else null
    }

    /** Netty can acknowledge only the exact uncancelled input chosen on the client thread. */
    internal fun admitted(connection: Connection, packet: ServerboundPlayerInputPacket) {
        val send = latest ?: return
        if (send.connection === connection && send.packet === packet) send.admitted = true
    }

    internal fun withSneak(input: Input) = if (input.shift()) input else Input(input.forward(), input.backward(),
        input.left(), input.right(), input.jump(), true, input.sprint())

    private fun valid(player: LocalPlayer): Boolean {
        val game = mc.gameMode ?: return false
        // A temporary sneak while mounted would also ask Minecraft to dismount.
        return ZpbwRuntime.leftClickEtherwarp && mc.gui.screen() == null && mc.gui.overlay() == null &&
            mc.isWindowActive && player.isAlive && !player.isSpectator && !player.isPassenger &&
            player.input is KeyboardInput &&
            !player.isUsingItem && !player.isHandsBusy && !game.isDestroying &&
            player.connection.hasClientLoaded() && player.connection.connection.isConnected &&
            !ZpbwRuntime.externalPredictionActive()
    }

    private fun conflictingUse(): Boolean {
        val use = mc.options.keyUse
        return use.isDown || (use as ZpbwKeyMappingAccessor).`zpbw$getClickCount`() != 0
    }

    private fun current(): Attempt? {
        val a = pending ?: return null
        val p = a.player
        if (mc.player !== p || mc.level !== a.level || mc.connection?.connection !== a.connection ||
            System.nanoTime() - a.started >= 1_000_000_000L || !valid(p) || conflictingUse() ||
            p.inventory.selectedSlot != a.slot || p.mainHandItem.count != a.stack.count ||
            !ItemStack.isSameItemSameComponents(p.mainHandItem, a.stack)) {
            cancel()
            return null
        }
        return a
    }

    internal fun tick() { current() }

    @JvmStatic fun attack(): Boolean {
        if (!ZpbwRuntime.leftClickEtherwarp) return false
        val p = mc.player ?: return false
        val level = mc.level ?: return false
        if (!valid(p)) return false
        val sneak = EtherwarpPredictor.sneakRequired(p.mainHandItem) ?: return false
        val press = ZpbwRuntime.leftClickTick(p.connection.connection) ?: return false
        suppressHeld = true
        if (current() == null && !conflictingUse() && !p.cooldowns.isOnCooldown(p.mainHandItem)) {
            pending = Attempt(p, level, p.connection.connection, p.inventory.selectedSlot, p.mainHandItem.copy(),
                sneak, System.nanoTime(), press)
        }
        return true
    }

    @JvmStatic fun continued(held: Boolean): Boolean {
        if (!held) suppressHeld = false
        return held && !suppressHeld
    }

    /** An NSD commitment already sent for this tick has priority over the temporary override. */
    @JvmStatic fun sample(input: ClientInput) {
        val a = current() ?: return
        if (a.sneak && input === a.player.input && !NoSneakDelay.hasCommitment())
            input.keyPresses = withSneak(input.keyPresses)
    }

    @JvmStatic fun usePhase() {
        val a = current() ?: return
        if (a.sneak) {
            val send = latest ?: return
            if (!send.admitted || send.connection !== a.connection ||
                !(NoSneakDelay.sneakForPrediction() ?: a.player.isShiftKeyDown)) return
        }
        if (!ZpbwRuntime.canDispatchLeftClick(a.player)) return
        val tick = ZpbwRuntime.leftClickTick(a.connection) ?: return
        val before = ZpbwRuntime.latestWarpGeneration
        if (!cadence.ready(before, a.press, tick)) return
        // Retire before calling vanilla. Cancellation or an exception cannot replay the click.
        // KeyboardInput will sample the user's real sneak state on its next normal pass.
        cancel()
        if (!a.player.cooldowns.isOnCooldown(a.player.mainHandItem)) {
            (mc as ZpbwMinecraftAccessor).`zpbw$startUseItem`()
            cadence.completed(before, ZpbwRuntime.latestWarpGeneration, a.press, tick)
        }
    }
}
