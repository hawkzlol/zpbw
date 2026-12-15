package com.hawkslol.zpbw

import kotlin.test.*

class RetainedBowIntervalTest {
    private fun sample(q: QueuedBowQuickTap, step: Long, down: Boolean) =
        q.observeFollowingInput(20 + step, 99 + step, 100 + step, down, down, down)

    @Test fun ordinaryHistoryStillRejectsTwentyOneWithoutRevival() {
        val q = QueuedBowQuickTap(10, 20, false, 100)
        for (step in 1L..20L) assertFalse(sample(q, step, true))
        assertFalse(sample(q, 21, false))
        assertFalse(q.admitRetainedHistory(Any()))
        assertFalse(q.sealByLaterPress(11, 50, 200))
        assertFalse(q.releaseRecorded)
    }

    @Test fun validEarlyRetentionContinuesTheSameOriginalPrefixToThirtyTwo() {
        val q = QueuedBowQuickTap(10, 20, false, 100)
        for (step in 1L..10L) assertFalse(sample(q, step, true))
        val session = Any()
        assertTrue(q.admitRetainedHistory(session))
        for (step in 11L..31L) assertFalse(sample(q, step, true))
        assertTrue(sample(q, 32, false))
        assertTrue(q.sealByLaterPress(11, 60, 200))
        assertEquals(32L, q.releaseAfterNativeTicks)
        assertTrue(q.retainedHistoryMatches(session))
    }

    @Test fun aGapBeforeOrAfterRetentionCannotBeReconstructed() {
        for (early in listOf(false, true)) {
            val q = QueuedBowQuickTap(10, 20, false, 100)
            val session = Any()
            if (early) assertTrue(q.admitRetainedHistory(session))
            assertFalse(sample(q, 1, true))
            assertFalse(sample(q, 3, false))
            assertFalse(q.admitRetainedHistory(session))
            assertFalse(sample(q, 2, false))
            assertFalse(q.sealByLaterPress(11, 50, 200))
        }
    }

    @Test fun anotherRetainedSessionCannotTakeAnAdmittedEpisode() {
        val q = QueuedBowQuickTap(10, 20, false, 100)
        val first = Any(); val replacement = Any()
        assertTrue(q.admitRetainedHistory(first))
        assertFalse(q.admitRetainedHistory(replacement))
        assertTrue(q.retainedHistoryMatches(first))
        assertFalse(q.retainedHistoryMatches(replacement))
        assertFalse(q.retainedHistoryMatches(null))
    }

    @Test fun aSealedDefaultEpisodeKeepsItsOriginalBound() {
        val q = QueuedBowQuickTap(10, 20, false, 100)
        assertTrue(sample(q, 1, false))
        assertTrue(q.sealByLaterPress(11, 30, 200))
        assertFalse(q.admitRetainedHistory(Any()))
        assertFalse(q.usesRetainedHistoryBound)
        assertEquals(1L, q.releaseAfterNativeTicks)
    }

    @Test fun aSealedRetainedEpisodeKeepsItsOriginalOwnerAndDuration() {
        val q = QueuedBowQuickTap(10, 20, false, 100)
        val owner = Any(); assertTrue(q.admitRetainedHistory(owner))
        for (step in 1L..31L) assertFalse(sample(q, step, true))
        assertTrue(sample(q, 32, false)); assertTrue(q.sealByLaterPress(11, 60, 200))
        assertFalse(q.admitRetainedHistory(owner))
        assertFalse(q.admitRetainedHistory(Any()))
        assertTrue(q.retainedHistoryMatches(owner))
        assertEquals(32L, q.releaseAfterNativeTicks)
    }

    @Test fun retainedSixtyFourIsFiniteAndSixtyFiveIsNotClamped() {
        for (duration in listOf(64L, 65L)) {
            val q = QueuedBowQuickTap(10, 20, false, 100)
            assertTrue(q.admitRetainedHistory(Any()))
            for (step in 1L until duration) assertFalse(sample(q, step, true))
            assertEquals(duration == 64L, sample(q, duration, false))
            assertEquals(duration == 64L, q.sealByLaterPress(11, 100, 200))
            if (duration == 64L) assertEquals(64L, q.releaseAfterNativeTicks)
            else assertFalse(q.releaseRecorded)
        }
    }

    @Test fun defaultNativeDrawDoesNotInheritTheLargerMaximum() {
        val gate = RetainedBowUseGate<Any>()
        assertFailsWith<IllegalArgumentException> { gate.drawStarted(Any(), true, 21) }
        assertFailsWith<IllegalArgumentException> { gate.drawStarted(Any(), true, 65, true) }
        assertFalse(gate.drawing)
    }

    @Test fun extendedNativeDrawRequiresAllItsOwnDistinctFollowingEnds() {
        val player = Any(); val gate = RetainedBowUseGate<Any>()
        gate.drawStarted(player, true, 64, true)
        assertTrue(gate.beginRecordedClosedHold(player, false))
        for (step in 1L..64L) {
            gate.tickEndSent(Any(), step)
            gate.tickEndSent(player, step)
            gate.tickEndSent(player, step)
            gate.tickEndSent(player, step - 1)
            gate.inputStarted(player, true)
            assertEquals(step < 64, gate.releaseKeyDown(player, false))
        }
    }

    @Test fun interruptionRetiresContinuationWithoutInventingRelease() {
        for (kind in listOf("gap", "activation", "clear", "context")) {
            val player = Any(); val gate = RetainedBowUseGate<Any>()
            gate.drawStarted(player, true, 32, true)
            assertTrue(gate.beginRecordedClosedHold(player, false))
            gate.tickEndSent(player, 10)
            when (kind) {
                "gap" -> gate.inputGap()
                "activation" -> gate.activationChanged(player, true)
                "clear" -> gate.clear()
                else -> gate.cancelRecordedClosedHold()
            }
            gate.inputStarted(player, true)
            assertFalse(gate.replayingClosedHold)
            assertFalse(gate.releaseKeyDown(player, false))
            assertFalse(gate.consumedUse(player, true, true))
        }
    }

    @Test fun anotherDrawCannotBorrowExtendedAdmissionOrCompletedEnds() {
        val player = Any(); val gate = RetainedBowUseGate<Any>()
        gate.drawStarted(player, true, 32, true); gate.tickEndSent(player, 50)
        gate.clear()
        assertFailsWith<IllegalArgumentException> { gate.drawStarted(player, true, 32) }
        gate.drawStarted(player, true, 4)
        assertTrue(gate.beginRecordedClosedHold(player, false))
        gate.inputStarted(player, true)
        assertTrue(gate.releaseKeyDown(player, false))
    }

    @Test fun productionCarriesCapturedSessionAdmissionThroughNativeDispatch() {
        val runtime = java.nio.file.Files.readString(EffectiveSources.path("src/main/kotlin/com/hawkslol/zpbw/ZpbwRuntime.kt"))
        assertContains(runtime, "admitRetainedBowHistory(waitingInputs.last())")
        assertContains(runtime, "waitingInputs.forEach(::admitRetainedBowHistory)")
        assertContains(runtime, "next.quickTap.retainedHistoryMatches(retainedBowOwner)")
        assertContains(runtime, "cancelWaitingInputs(\"retained_bow_history_owner_changed\")")
        assertContains(runtime, "next.quickTap.releaseAfterNativeTicks, stillOwnedHistory)")
        val admission = runtime.substringAfter("private fun admitRetainedBowHistory(").substringBefore("private fun queuedBowOwnsCurrentInput")
        assertContains(admission, "input.airBow")
        assertContains(admission, "instantAirBow(input.player, input.item, input.offhand)")
        assertContains(admission, "RetainedBowHistoryOrigin.matches(input.position, owner.target, ownedRollback)")
    }
}
