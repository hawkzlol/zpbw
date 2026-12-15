package com.hawkslol.zpbw

import java.nio.file.Files
import kotlin.test.*

class RetainedBowOrderedSwapTest {
    @Test fun liveOwnedDrawWaitsForOriginalSwapAfterItsActualTickEnd() {
        val p=Any();val g=RetainedBowUseGate<Any>();g.drawStarted(p)
        assertFalse(g.canRelease(p,false));assertFalse(g.canRelease(p,true))
        g.tickEndSent(p,10);assertTrue(g.canRelease(p,false));assertFalse(g.canRelease(p,true))
        assertTrue(g.canRelease(p,false)) // Original F has actually left the FIFO.
    }
    @Test fun queuedSwapDoesNotWithholdUnownedReplacementRelease() {
        val p=Any();val other=Any();val g=RetainedBowUseGate<Any>();g.drawStarted(p)
        assertTrue(g.canRelease(other,true));g.activationChanged(p,true)
        assertTrue(g.canRelease(p,true))
    }
    @Test fun cancellationAndClearDoNotLeaveReleaseBlocked() {
        val p=Any();val g=RetainedBowUseGate<Any>();g.drawStarted(p);g.tickEndSent(p,1)
        assertFalse(g.canRelease(p,true));g.clear();assertTrue(g.canRelease(p,true))
    }
    @Test fun pendingSwapDoesNotManufactureReleaseOrConsumedCredit() {
        val p=Any();val g=RetainedBowUseGate<Any>();g.drawStarted(p);g.tickEndSent(p,1);g.inputStarted(p,true)
        assertFalse(g.canRelease(p,true));assertFalse(g.consumedUse(p,true,true))
        assertFalse(g.releaseKeyDown(p,false)) // Physical input stays original; permission owns ordering.
        assertTrue(g.drawing)
    }
    @Test fun emptyFifoKeepsOriginalFPathAndOnlyCapturedNativeSwapOptsIn() {
        val s=Files.readString(EffectiveSources.path("src/main/kotlin/com/hawkslol/zpbw/ZpbwRuntime.kt"))
        val f=s.substringAfter("fun deferOrderedOffhandSwap(action: Runnable)").substringBefore("private fun resetAirBowCadence")
        assertTrue(f.indexOf("waitingInputs.isEmpty()")<f.indexOf("capturingOrderedBowSwap = true"))
        assertContains(f,"finally { capturingOrderedBowSwap = false }")
        assertContains(s,"orderedBowSwap = capturingOrderedBowSwap && retainedBowOwner != null && !warp")
        assertContains(s,"name == \"offhand_swap_input\" && nativeAirBowInput(player)")
        assertContains(s,"if (next.orderedBowSwap && !orderedBowSwapDispatchable(player)) return")
    }
    @Test fun nativeSwapDoesNotInheritBowRepeatSpacingOrRearmRetiredCadence() {
        val s=Files.readString(EffectiveSources.path("src/main/kotlin/com/hawkslol/zpbw/ZpbwRuntime.kt"))
        assertContains(s,"retained && next.stallBow && !retainedBowCadence.ready")
        assertContains(s,"retained && next.stallBow && !inputDispatchCancelled")
        assertContains(s,"val next = waitingInputs.firstOrNull() ?: return false")
        assertContains(s,"next.orderedBowSwap && next.player === player")
    }
    @Test fun earlierBowAheadOfSwapCannotBlockItsPredecessorRelease() {
        val p=Any();val g=RetainedBowUseGate<Any>();g.drawStarted(p);g.tickEndSent(p,1)
        // Runtime passes false for [olderBow, F], true only for an eligible [F] head.
        assertTrue(g.canRelease(p,false));assertFalse(g.canRelease(p,true))
        val s=Files.readString(EffectiveSources.path("src/main/kotlin/com/hawkslol/zpbw/ZpbwRuntime.kt"))
        val ready=s.substringAfter("private fun orderedBowSwapDispatchable").substringBefore("@JvmStatic fun waitForRetainedDraw")
        assertFalse(ready.contains("waitingInputs.any"))
        for (guard in listOf("recoveryBarrier != null","recoveryResumePending","!chain.canDispatch(false)",
            "!retainedBowUseGate.canRelease(player)","next.stream.isConnected","warpTimeouts.stamp(next.stream) != null",
            "mc.gui.screen() == null","ItemStack.isSameItemSameComponents(next.offhand, player.offhandItem)"))
            assertContains(ready,guard)
    }

}
