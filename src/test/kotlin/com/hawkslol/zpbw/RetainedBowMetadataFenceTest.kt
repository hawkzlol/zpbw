package com.hawkslol.zpbw

import kotlin.test.*

class RetainedBowMetadataFenceTest {
    private val owner = Any()
    private val packet = Any()
    private fun active() = RetainedBowMetadataFence<Any>().also {
        it.ownedReleaseCompleted(owner)
        assertTrue(it.begin(owner))
    }

    @Test fun metadataCannotInventAnOwnedLocalReleaseOrTransferItsSession() {
        val gate = RetainedBowMetadataFence<Any>()
        assertFalse(gate.begin(owner))
        gate.ownedReleaseCompleted(owner)
        assertFalse(gate.begin(Any()))
        assertTrue(gate.begin(owner))
        assertFalse(gate.begin(owner))
    }

    @Test fun falseBeforeNativeReleaseStillRequiresPostHandlerSampleAndActualEnd() {
        val gate = active()
        gate.inputSampled()
        assertFalse(gate.naturalTickEndSent())
        assertTrue(gate.authoritativeStopCompleted(owner))
        assertFalse(gate.naturalTickEndSent())
        gate.inputSampled()
        assertTrue(gate.pending)
        assertTrue(gate.naturalTickEndSent())
        assertFalse(gate.tracked)
    }

    @Test fun localReleaseDoesNotReplaceTheExplicitAuthoritativeStop() {
        val gate = active()
        gate.releaseQuery(owner, 70, false)
        assertTrue(gate.releaseStarted(owner, 70))
        assertTrue(gate.originalReleasePacket(owner, 70, packet))
        gate.originalReleaseSent(owner, 70, packet)
        assertTrue(gate.releaseFinished(owner, 70, true))
        repeat(5) { gate.inputSampled(); assertFalse(gate.naturalTickEndSent()) }
        assertTrue(gate.authoritativeStopCompleted(owner))
        gate.inputSampled()
        assertTrue(gate.naturalTickEndSent())
    }

    @Test fun unknownPacketOrUnrelatedInputCannotUseTheReleaseScope() {
        val gate = active()
        assertFalse(gate.originalReleasePacket(owner, 70, packet))
        assertFalse(gate.releaseStarted(owner, 70))
        gate.releaseQuery(owner, 70, true)
        assertFalse(gate.releaseStarted(owner, 70))
        gate.releaseQuery(owner, 70, false)
        assertFalse(gate.releaseStarted(owner, 71))
        assertTrue(gate.releaseStarted(owner, 70))
        assertFalse(gate.originalReleasePacket(Any(), 70, packet))
        assertFalse(gate.originalReleasePacket(owner, 71, packet))
        assertTrue(gate.originalReleasePacket(owner, 70, packet))
        assertFalse(gate.originalReleasePacket(owner, 70, packet))
    }

    @Test fun failedOrPacketlessDelegateDoesNotCompleteTheScopedRelease() {
        for (packet in listOf(false, true)) {
            val gate = active()
            gate.releaseQuery(owner, 70, false)
            assertTrue(gate.releaseStarted(owner, 70))
            if (packet) assertTrue(gate.originalReleasePacket(owner, 70, this.packet))
            assertFalse(gate.releaseFinished(owner, 70, !packet))
            assertFalse(gate.releasing)
        }
    }


    @Test fun onlyTheSameActualSentPacketCanCompleteTheReleaseScope() {
        val gate = active()
        gate.releaseQuery(owner, 70, false)
        assertTrue(gate.releaseStarted(owner, 70))
        assertTrue(gate.originalReleasePacket(owner, 70, packet))
        gate.originalReleaseSent(owner, 70, Any())
        assertFalse(gate.releaseFinished(owner, 70, true))
    }

    @Test fun inputTailAndCancellationInvalidateTheOriginalReleaseOperand() {
        val gate = active()
        gate.releaseQuery(owner, 70, false)
        gate.inputFinished()
        assertFalse(gate.releaseStarted(owner, 70))
        gate.clear()
        assertFalse(gate.authoritativeStopCompleted(owner))
        assertFalse(gate.pending)
    }

    @Test fun repeatedFalseCannotRestartTheFreshBoundary() {
        val gate = active()
        assertTrue(gate.authoritativeStopCompleted(owner))
        gate.inputSampled()
        assertFalse(gate.authoritativeStopCompleted(owner))
        assertTrue(gate.naturalTickEndSent())
        assertFalse(gate.naturalTickEndSent())
    }

    @Test fun newUseAndResetRetireTheOldCompletedBoundary() {
        val gate = RetainedBowMetadataFence<Any>()
        gate.ownedReleaseCompleted(owner)
        gate.newUse()
        assertFalse(gate.begin(owner))
        gate.ownedReleaseCompleted(owner)
        gate.clear()
        assertFalse(gate.begin(owner))
    }

    @Test fun unrelatedActivationStopRetiresOnlyEligibilityWithoutRevivingOldOwner() {
        val gate = RetainedBowMetadataFence<Any>()
        gate.ownedReleaseCompleted(owner)
        gate.activationBoundary()
        assertFalse(gate.tracked)
        assertFalse(gate.begin(owner))
        gate.ownedReleaseCompleted(owner)
        assertTrue(gate.begin(owner))
    }

    @Test fun explicitFalseBeforeTheIntervalCannotAuthorizeALaterTrue() {
        val gate = RetainedBowMetadataFence<Any>()
        gate.ownedReleaseCompleted(owner)
        assertFalse(gate.authoritativeStopCompleted(owner))
        assertFalse(gate.tracked)
        assertFalse(gate.begin(owner))
        assertFalse(gate.pending)
    }

    @Test fun stopDuringNativeReleaseDoesNotCreateReentrantResume() {
        val gate = active()
        gate.releaseQuery(owner, 70, false)
        assertTrue(gate.releaseStarted(owner, 70))
        assertFalse(gate.authoritativeStopCompleted(owner))
        gate.inputSampled()
        assertFalse(gate.naturalTickEndSent())
    }
}
