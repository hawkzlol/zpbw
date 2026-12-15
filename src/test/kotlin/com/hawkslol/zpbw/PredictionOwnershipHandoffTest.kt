package com.hawkslol.zpbw

import com.hawkslol.zpbw.nativebridge.NativeResponseStep

import kotlin.test.*

class PredictionOwnershipHandoffTest {
    private fun bound() = PredictionOwnership().apply { bind(Any(), Any(), Any()) }

    @Test fun actualChainAndInputCommitmentMustFinishBeforeOwnershipTransfers() {
        val lease = bound(); val owner = Any(); val chain = ChainLedger<String, String>(responseContract = TestResponseContracts.PAIR); val latch = TickInputLatch<String>()
        fun acquire() = lease.tryAcquire(owner, true, PredictionOwnership.DrainState(
            pending = chain.count, retained = chain.size, actions = chain.hasActions,
            handling = chain.handling, inputCommitted = latch.value != null))
        chain.add(1, "warp"); chain.cut(1); chain.retain("click", action = true)
        assertFalse(acquire()); chain.genuine(1, 42); assertFalse(acquire())
        chain.response(42, NativeResponseStep.ACCEPT_ID); assertFalse(acquire()); chain.response(42, NativeResponseStep.POSITION_ROTATION)
        assertEquals(listOf("click"), chain.settle(1, 42))
        latch.commit("sneak"); assertFalse(acquire())
        latch.sample("unsneak"); assertFalse(acquire())
        latch.finishTick()
        assertTrue(acquire()); assertTrue(lease.release(owner, true))
        assertEquals("current", latch.sample("current"), "Ownership handoff must not leave an old deferred input")
        // The same ledger can predict normally again; handoff never toggles or retires it.
        chain.add(2, "manual"); chain.cut(2); assertEquals(1, chain.count)
        assertFalse(acquire())
    }
}
