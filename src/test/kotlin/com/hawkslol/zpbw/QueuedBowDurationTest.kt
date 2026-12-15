package com.hawkslol.zpbw

import kotlin.test.*

class QueuedBowDurationTest {
    @Test fun realRuntimeCapturePassDoesNotInvalidateTheNewlyAppendedIntent() {
        val q=QueuedBowQuickTap(10,20,false,100)
        // Original HEAD had no tail capture; original native code appends it;
        // its same TAIL must wait, not invent a following sample or invalidate it.
        assertFalse(q.inputCompleted(20,99,100,false,true,0,true,null,true))
        assertFalse(q.inputCompleted(21,100,101,true,true,1,true,true,true))
        assertTrue(q.inputCompleted(22,101,102,true,true,1,false,false,false))
        assertTrue(q.sealByLaterPress(11,30,200))
        assertEquals(2L,q.releaseAfterNativeTicks)
    }
    @Test fun existingCandidateMissingAtHeadStillInvalidatesItsHistory() {
        val q=QueuedBowQuickTap(10,20,false,100)
        assertFalse(q.inputCompleted(21,100,101,false,true,1,false,false,false))
        assertFalse(q.inputCompleted(21,100,101,true,true,1,false,false,false))
        assertFalse(q.sealByLaterPress(11,30,200))
    }
    @Test fun foreignContextAtBirthCannotCreateFutureHistory() {
        val q=QueuedBowQuickTap(10,20,false,100)
        assertFalse(q.inputCompleted(20,99,100,false,false,0,true,null,true))
        assertFalse(q.inputCompleted(21,100,101,true,true,1,false,false,false))
        assertFalse(q.sealByLaterPress(11,30,200))
    }
    @Test fun anotherInputInTheSameClockIsNotThisCapturesBirthPass() {
        val q=QueuedBowQuickTap(10,20,false,100)
        assertFalse(q.inputCompleted(20,99,101,false,true,0,true,null,true))
        assertFalse(q.inputCompleted(21,100,102,true,true,1,false,false,false))
    }
    @Test fun runtimeUsesTheSameProductionInputCompletionAdmission() {
        val runtime=java.nio.file.Files.readString(EffectiveSources.path("src/main/kotlin/com/hawkslol/zpbw/ZpbwRuntime.kt"))
        val observer=runtime.substringAfter("private fun observeFollowingQueuedBowInput()").substringBefore("fun dispatchRetainedInputAfterKeybinds()")
        assertContains(observer,"input.quickTap.inputCompleted(tick, completedInputOccurrence, nativeInputOccurrence,")
        assertContains(observer,"input.captureId == inputHeadCapture,")
        assertContains(observer,"inputUseQueryCount, inputHeadUseDown, inputUseQueryDown, mc.options.keyUse.isDown)")
        assertFalse(observer.substringBefore("input.quickTap.inputCompleted(").contains("input.captureId != inputHeadCapture"))
    }
    @Test fun twoActuallyObservedPassesAreNotShortenedToOne() {
        val q=QueuedBowQuickTap(10,20,false,100)
        assertFalse(q.observeFollowingInput(21,100,101,true,true,true))
        assertTrue(q.observeFollowingInput(22,101,102,false,false,false))
        assertFalse(q.releaseRecorded)
        assertTrue(q.sealByLaterPress(11,30,103))
        assertEquals(2L,q.releaseAfterNativeTicks)
    }
    @Test fun eachSupportedIntervalRequiresEveryOriginalPass() {
        for (duration in listOf(1L,2L,4L,20L)) {
            val q=QueuedBowQuickTap(10,20,false,100)
            for (step in 1L..duration) {
                val down=step<duration
                assertEquals(!down,q.observeFollowingInput(20+step,99+step,100+step,down,down,down))
            }
            assertTrue(q.sealByLaterPress(11,50,200))
            assertEquals(duration,q.releaseAfterNativeTicks)
        }
    }
    @Test fun missingMiddleInputCannotBecomeADuration() {
        val q=QueuedBowQuickTap(10,20,false,100)
        q.observeFollowingInput(21,100,101,true,true,true)
        assertFalse(q.observeFollowingInput(23,101,103,false,false,false))
        assertFalse(q.sealByLaterPress(11,30,104))
        assertFalse(q.observeFollowingInput(22,101,102,false,false,false))
    }
    @Test fun replacedMiddleOccurrenceInvalidatesHistory() {
        val q=QueuedBowQuickTap(10,20,false,100)
        q.observeFollowingInput(21,100,101,true,true,true)
        assertFalse(q.observeFollowingInput(22,999,102,false,false,false))
        assertFalse(q.sealByLaterPress(11,30,103))
    }
    @Test fun unsupportedLongHoldIsRejectedWithoutClamping() {
        val q=QueuedBowQuickTap(10,20,false,100)
        for (step in 1L..20L) assertFalse(q.observeFollowingInput(20+step,99+step,100+step,true,true,true))
        assertFalse(q.observeFollowingInput(41,120,121,false,false,false))
        assertFalse(q.sealByLaterPress(11,50,200));assertFalse(q.releaseRecorded)
    }
    @Test fun falseHeadWithTrueNativeOperandCannotEndTheInterval() {
        val q=QueuedBowQuickTap(10,20,false,100)
        q.observeFollowingInput(21,100,101,true,true,true)
        assertFalse(q.observeFollowingInput(22,101,102,false,true,false))
        assertFalse(q.sealByLaterPress(11,30,103))
    }
    @Test fun heldOriginalKeyOnlyUsesRecordedFalseAfterTwoRealEnds() {
        val p=Any();val gate=RetainedBowUseGate<Any>()
        gate.drawStarted(p,true,2);gate.inputStarted(p,true)
        assertTrue(gate.releaseKeyDown(p,true));assertFalse(gate.canRelease(p))
        gate.tickEndSent(p,50);gate.inputStarted(p,true)
        assertTrue(gate.releaseKeyDown(p,true));assertTrue(gate.canRelease(p))
        gate.tickEndSent(p,51);gate.inputStarted(p,true)
        assertFalse(gate.releaseKeyDown(p,true))
    }
    @Test fun anActualPhysicalKeyUpKeepsNativeReleasePriority() {
        val p=Any();val gate=RetainedBowUseGate<Any>()
        gate.drawStarted(p,true,4);gate.tickEndSent(p,50);gate.inputStarted(p,true)
        assertFalse(gate.releaseKeyDown(p,false));assertTrue(gate.canRelease(p))
        gate.releaseStarted(p);gate.activationChanged(p);gate.releaseFinished(p,true)
        assertTrue(gate.consumedUse(p,true,true))
        assertFalse(gate.drawing)
    }
    @Test fun aContinuingHeldCreditIsStillDiscardedDuringTheInterval() {
        val p=Any();val gate=RetainedBowUseGate<Any>()
        gate.drawStarted(p,true,4);gate.tickEndSent(p,50);gate.inputStarted(p,true)
        assertFalse(gate.consumedUse(p,true,true))
        assertTrue(gate.releaseKeyDown(p,true))
    }
    @Test fun duplicateAndBackwardEndsCannotPayForAnotherFrame() {
        val p=Any();val gate=RetainedBowUseGate<Any>()
        gate.drawStarted(p,true,2);gate.tickEndSent(p,50);gate.inputStarted(p,true)
        gate.tickEndSent(p,50);gate.tickEndSent(p,49);gate.tickEndSent(p,-1)
        assertTrue(gate.releaseKeyDown(p,true))
        gate.tickEndSent(p,51);assertFalse(gate.releaseKeyDown(p,true))
    }
    @Test fun foreignPlayerEndCannotPayForThisDraw() {
        val p=Any();val gate=RetainedBowUseGate<Any>()
        gate.drawStarted(p,true,2);gate.tickEndSent(p,50);gate.tickEndSent(Any(),51);gate.inputStarted(p,true)
        assertTrue(gate.releaseKeyDown(p,true))
    }
    @Test fun aPreviousDrawCannotDonateItsCompletedEnds() {
        val p=Any();val gate=RetainedBowUseGate<Any>()
        gate.drawStarted(p,true,2);gate.tickEndSent(p,50);gate.tickEndSent(p,51)
        gate.activationChanged(p,true);gate.drawStarted(p,true,2);gate.tickEndSent(p,52);gate.inputStarted(p,true)
        assertTrue(gate.releaseKeyDown(p,true))
    }
    @Test fun inputGapDropsTheRecordedOverrideButKeepsRealReleaseFence() {
        val p=Any();val gate=RetainedBowUseGate<Any>()
        gate.drawStarted(p,true,2);gate.tickEndSent(p,50);gate.inputGap();gate.inputStarted(p,true)
        assertTrue(gate.releaseKeyDown(p,true));assertTrue(gate.canRelease(p))
    }
    @Test fun unsupportedDurationCannotStartOwnedBookkeeping() {
        for (ticks in listOf(0L,-1L,21L,Long.MAX_VALUE)) {
            val gate=RetainedBowUseGate<Any>()
            assertFailsWith<IllegalArgumentException> {gate.drawStarted(Any(),true,ticks)}
            assertFalse(gate.drawing)
        }
    }
}
