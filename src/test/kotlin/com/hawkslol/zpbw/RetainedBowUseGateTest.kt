package com.hawkslol.zpbw

import kotlin.test.*

class RetainedBowUseGateTest {
    private val player = Any()
    @Test fun unfinishedInputRetiresRecordedReleaseButPreservesActualTickEndFence() {
        val gate=RetainedBowUseGate<Any>();gate.drawStarted(player,true);gate.inputStarted(player,true)
        gate.inputGap();assertTrue(gate.drawing);assertFalse(gate.canRelease(player))
        gate.tickEndSent(player,1);gate.inputStarted(player,true)
        assertTrue(gate.releaseKeyDown(player,true));assertFalse(gate.consumedUse(player,true,true))
    }
    @Test fun newActivationAfterACompletedReleaseRetiresItsSamePassCreditOwnership() {
        val gate=RetainedBowUseGate<Any>();gate.drawStarted(player,true);gate.tickEndSent(player,1)
        gate.inputStarted(player,true);gate.releaseStarted(player);gate.activationChanged(player,false)
        gate.releaseFinished(player,true);assertTrue(gate.consumedUse(player,true,true))
        gate.activationChanged(player,true);assertFalse(gate.consumedUse(player,true,true))
    }

    @Test fun unrelatedStopRestartRetiresReleaseAndCreditOwnershipWithoutAFalseInputSample() {
        val gate=RetainedBowUseGate<Any>();gate.drawStarted(player,true);gate.tickEndSent(player,1)
        gate.inputStarted(player,true);gate.inputFinished()
        gate.activationChanged(player,false);gate.activationChanged(player,true)
        gate.inputStarted(player,true);gate.released(player)
        assertFalse(gate.drawing);assertFalse(gate.consumedUse(player,true,true))
    }
    @Test fun startInsideAnOriginalReleaseCannotInheritOldDrawCredit() {
        val gate=RetainedBowUseGate<Any>();gate.drawStarted(player,true);gate.tickEndSent(player,1)
        gate.inputStarted(player,true);gate.releaseStarted(player)
        gate.activationChanged(player,false);gate.activationChanged(player,true)
        gate.releaseFinished(player,true)
        assertFalse(gate.consumedUse(player,true,true));assertFalse(gate.drawing)
    }
    @Test fun failedNativeReleaseDoesNotGrantCreditOrRetainStaleOwnership() {
        val gate=RetainedBowUseGate<Any>();gate.drawStarted(player,true);gate.tickEndSent(player,1)
        gate.inputStarted(player,true);gate.releaseStarted(player);gate.activationChanged(player,false)
        gate.releaseFinished(player,false)
        assertFalse(gate.drawing);assertFalse(gate.consumedUse(player,true,true))
    }
    @Test fun unrelatedActivationDoesNotEraseAnIndependentRealConsumedPress() {
        val gate=RetainedBowUseGate<Any>();gate.drawStarted(player,true);gate.tickEndSent(player,1)
        gate.inputStarted(player,true);gate.observeNativeUseCredit(true,true)
        gate.activationChanged(player,false)
        assertTrue(gate.takeNativeUseCredit());assertFalse(gate.takeNativeUseCredit())
        assertFalse(gate.consumedUse(player,true,true))
    }
    @Test fun scopedNativeReleaseDoesNotBypassItsActualTickEnd() {
        val gate=RetainedBowUseGate<Any>();gate.drawStarted(player,true);gate.inputStarted(player,true)
        gate.releaseStarted(player);gate.activationChanged(player,false);gate.releaseFinished(player,true)
        assertFalse(gate.consumedUse(player,true,true))
    }

    @Test fun stopAndRestartBetweenInputsCannotInheritCapturedRelease() {
        val gate=RetainedBowUseGate<Any>();gate.drawStarted(player,true);gate.tickEndSent(player,1)
        gate.inputStarted(player,true);gate.inputFinished()
        gate.activationChanged(player);gate.activationChanged(player)
        gate.inputStarted(player,true) // No false sample ever reached an input HEAD.
        assertTrue(gate.releaseKeyDown(player,true))
    }
    @Test fun foreignActivationCannotClearTheOwnedCapturedRelease() {
        val gate=RetainedBowUseGate<Any>();gate.drawStarted(player,true);gate.tickEndSent(player,1)
        gate.activationChanged(Any());gate.inputStarted(player,true)
        assertFalse(gate.releaseKeyDown(player,true))
    }
    @Test fun nativeStopInvalidatesTapWithoutInventingOrErasingARealReleaseCredit() {
        val gate=RetainedBowUseGate<Any>();gate.drawStarted(player,true);gate.tickEndSent(player,1)
        gate.inputStarted(player,true);gate.releaseStarted(player);gate.activationChanged(player, false)
        assertTrue(gate.releaseKeyDown(player,true));assertFalse(gate.consumedUse(player,true,true))
        gate.releaseFinished(player,true);assertTrue(gate.consumedUse(player,true,true))
    }

    @Test fun capturedQuickTapRequiresActualDrawTickEndAndItsSelectedInput() {
        val gate=RetainedBowUseGate<Any>();gate.drawStarted(player,true)
        gate.inputStarted(player,true);assertTrue(gate.releaseKeyDown(player,true))
        gate.inputFinished();gate.tickEndSent(player,1)
        assertTrue(gate.releaseKeyDown(player,true))
        gate.inputStarted(player,true);assertFalse(gate.releaseKeyDown(player,true))
    }
    @Test fun aReleaseQueryDoesNotConsumeTheCapturedTapBeforeActualRelease() {
        val gate=RetainedBowUseGate<Any>();gate.drawStarted(player,true);gate.tickEndSent(player,1)
        gate.inputStarted(player,true)
        repeat(2) { assertFalse(gate.releaseKeyDown(player,true)) }
        gate.released(player);assertTrue(gate.releaseKeyDown(player,true))
    }
    @Test fun originalPhysicalKeyUpRemainsFalseWithoutAnyOwnedTap() {
        val gate=RetainedBowUseGate<Any>()
        assertFalse(gate.releaseKeyDown(player,false));assertTrue(gate.releaseKeyDown(player,true))
    }
    @Test fun laterInputPassStillOwnsTheSameUnreleasedQuickTap() {
        val gate=RetainedBowUseGate<Any>();gate.drawStarted(player,true);gate.tickEndSent(player,1)
        gate.inputStarted(player,true);gate.inputFinished();gate.inputStarted(player,true)
        assertFalse(gate.releaseKeyDown(player,true))
    }
    @Test fun metadataStoppedDrawCannotTransferItsTapToAnotherActivation() {
        val gate=RetainedBowUseGate<Any>();gate.drawStarted(player,true);gate.tickEndSent(player,1)
        gate.inputStarted(player,false);gate.inputFinished();gate.inputStarted(player,true)
        assertTrue(gate.releaseKeyDown(player,true))
    }
    @Test fun aNewDrawOnTheSamePlayerRequiresItsOwnCapturedRelease() {
        val gate=RetainedBowUseGate<Any>();gate.drawStarted(player,true);gate.tickEndSent(player,1)
        gate.inputStarted(player,true);assertFalse(gate.releaseKeyDown(player,true))
        gate.drawStarted(player,false);gate.tickEndSent(player,1);gate.inputStarted(player,true)
        assertTrue(gate.releaseKeyDown(player,true))
    }
    @Test fun foreignInputAndCancellationCannotClaimACapturedTap() {
        val gate=RetainedBowUseGate<Any>();gate.drawStarted(player,true);gate.tickEndSent(player,1)
        val foreign=Any();gate.inputStarted(foreign,true)
        assertTrue(gate.releaseKeyDown(foreign,true));assertTrue(gate.releaseKeyDown(player,true))
        gate.clear();gate.inputStarted(player,true);assertTrue(gate.releaseKeyDown(player,true))
    }
    @Test fun capturedTapDoesNotInventAConsumedPress() {
        val gate=RetainedBowUseGate<Any>();gate.drawStarted(player,true);gate.tickEndSent(player,1)
        gate.inputStarted(player,true);assertFalse(gate.releaseKeyDown(player,true))
        assertFalse(gate.consumedUse(player,true,true))
        gate.released(player);assertFalse(gate.consumedUse(player,true,false))
        assertTrue(gate.consumedUse(player,true,true))
    }

    @Test fun releaseRequiresTheDrawsActuallySentNativeTickEnd() {
        val gate=RetainedBowUseGate<Any>();gate.drawStarted(player)
        assertFalse(gate.canRelease(player));gate.tickEndSent(Any(),1);assertFalse(gate.canRelease(player))
        gate.tickEndSent(player,1);assertTrue(gate.canRelease(player))
    }
    @Test fun onlyAnActualConsumedUseInTheOwnedInputPassIsRetained() {
        val gate=RetainedBowUseGate<Any>();gate.drawStarted(player);gate.inputStarted(player,true)
        assertFalse(gate.consumedUse(player,true,false));assertFalse(gate.consumedUse(player,false,true))
        assertFalse(gate.consumedUse(Any(),true,true));assertFalse(gate.consumedUse(player,true,true))
        gate.tickEndSent(player,1);gate.released(player);assertTrue(gate.consumedUse(player,true,true))
    }
    @Test fun nativeReleaseDoesNotEraseLaterConsumedCreditsInThatOriginalBranch() {
        val gate=RetainedBowUseGate<Any>();gate.drawStarted(player);gate.tickEndSent(player,1)
        gate.inputStarted(player,true);gate.released(player)
        assertFalse(gate.drawing);assertTrue(gate.consumedUse(player,true,true))
        gate.inputFinished();assertFalse(gate.consumedUse(player,true,true))
    }
    @Test fun anAlreadyStoppedNativeDrawDoesNotClaimAnOrdinaryPress() {
        val gate=RetainedBowUseGate<Any>();gate.drawStarted(player);gate.inputStarted(player,false)
        assertFalse(gate.drawing);assertFalse(gate.consumedUse(player,true,true));assertTrue(gate.canRelease(player))
    }
    @Test fun foreignPlayerNeverInheritsDrawOrInputOwnership() {
        val gate=RetainedBowUseGate<Any>();val other=Any();gate.drawStarted(player)
        gate.inputStarted(other,true);assertTrue(gate.canRelease(other));assertFalse(gate.consumedUse(other,true,true))
        gate.released(other);assertFalse(gate.canRelease(player))
    }
    @Test fun cancellationRemovesAllDrawAndCreditOwnership() {
        val gate=RetainedBowUseGate<Any>();gate.drawStarted(player);gate.inputStarted(player,true);gate.clear()
        assertFalse(gate.drawing);assertFalse(gate.consumedUse(player,true,true));assertTrue(gate.canRelease(player))
    }
    @Test fun eachNewDrawNeedsItsOwnCompletedNativeTickEnd() {
        val gate=RetainedBowUseGate<Any>();gate.drawStarted(player);gate.tickEndSent(player,1)
        assertTrue(gate.canRelease(player));gate.drawStarted(player);assertFalse(gate.canRelease(player))
    }
    @Test fun delayedBowBowSwapKeepsItsOriginalSixTickIntentIntervals() {
        val cadence=RecoveryUseCadence();cadence.begin();cadence.dispatched(22,48)
        for(tick in 49L..53L)assertFalse(cadence.ready(28,tick))
        assertTrue(cadence.ready(28,54));cadence.dispatched(28,54)
        for(tick in 55L..59L)assertFalse(cadence.ready(34,tick))
        assertTrue(cadence.ready(34,60))
    }
    @Test fun continuingHeldDrawKeepsVanillasDiscardedCreditDiscarded() {
        val gate=RetainedBowUseGate<Any>();gate.drawStarted(player);gate.tickEndSent(player,1)
        gate.inputStarted(player,true)
        assertFalse(gate.consumedUse(player,true,true))
        gate.inputFinished();gate.inputStarted(player,true)
        assertFalse(gate.consumedUse(player,true,true))
    }
    @Test fun releaseWithheldBeforeActualTickEndCannotRetainCredit() {
        val gate=RetainedBowUseGate<Any>();gate.drawStarted(player);gate.inputStarted(player,true)
        assertFalse(gate.canRelease(player));assertFalse(gate.consumedUse(player,true,true))
        gate.inputFinished();gate.tickEndSent(player,1);gate.inputStarted(player,true)
        assertTrue(gate.canRelease(player));assertFalse(gate.consumedUse(player,true,true))
        gate.released(player);assertTrue(gate.consumedUse(player,true,true))
    }
    @Test fun aReleaseOutsideItsOriginalOwnedInputCannotGrantCredit() {
        val gate=RetainedBowUseGate<Any>();gate.drawStarted(player);gate.tickEndSent(player,1)
        gate.released(player);gate.inputStarted(player,false)
        assertFalse(gate.consumedUse(player,true,true))
    }

    @Test fun aRealNativePressIsClaimedOnceWithoutNeedingAnOlderDraw() {
        val gate=RetainedBowUseGate<Any>();gate.inputStarted(player,false)
        gate.observeNativeUseCredit(true,true)
        assertTrue(gate.takeNativeUseCredit());assertFalse(gate.takeNativeUseCredit())
    }
    @Test fun otherKeysAndEmptyNativeConsumeCannotBecomeFreshUseIntent() {
        val gate=RetainedBowUseGate<Any>();gate.inputStarted(player,false)
        gate.observeNativeUseCredit(false,true);gate.observeNativeUseCredit(true,false)
        assertFalse(gate.takeNativeUseCredit())
    }
    @Test fun unusedNativeCreditCannotEscapeItsOriginalInputPass() {
        val gate=RetainedBowUseGate<Any>();gate.inputStarted(player,false)
        gate.observeNativeUseCredit(true,true);gate.inputFinished()
        assertFalse(gate.takeNativeUseCredit());gate.observeNativeUseCredit(true,true)
        gate.inputStarted(player,false);assertFalse(gate.takeNativeUseCredit())
    }

}
