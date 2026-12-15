package com.hawkslol.zpbw

import kotlin.test.*

class QueuedBowQuickTapTest {
    @Test fun anUnfinishedInputGapCannotKeepOrRecreateTheNewHistory() {
        val tap=QueuedBowQuickTap(10,20,false,100)
        tap.observeFollowingInput(21,100,101,false,false,false);tap.sealByLaterPress(11,30,102)
        assertTrue(tap.releaseRecorded);tap.invalidateObservation()
        assertFalse(tap.releaseRecorded);assertNull(tap.followingInputTick);assertNull(tap.successorCaptureId)
        assertFalse(tap.observeFollowingInput(21,100,101,false,false,false))
        assertFalse(tap.sealByLaterPress(11,30,102))
    }
    @Test fun newHistoryInvalidationDoesNotRewriteThePreviouslyQualifiedReleasedCapture() {
        val tap=QueuedBowQuickTap(10,20,true,100);tap.invalidateObservation()
        assertTrue(tap.releaseRecorded)
    }
    private fun QueuedBowQuickTap.observeFollowingInput(tick: Long, down: Boolean) =
        observeFollowingInput(tick,100,101,down,down,down)
    private fun QueuedBowQuickTap.sealByLaterPress(id: Long, tick: Long) = sealByLaterPress(id,tick,102)

    @Test fun missingOrRepeatedOriginalInputOccurrenceCannotRecordTheRelease() {
        for ((previous,current) in listOf(null to 101L,99L to 101L,100L to null,100L to 100L)) {
            val tap=QueuedBowQuickTap(10,20,false,100)
            assertFalse(tap.observeFollowingInput(21,previous,current,false,false,false))
        }
    }
    @Test fun unknownCaptureInputOccurrenceCannotRecordLaterHistory() {
        assertFalse(QueuedBowQuickTap(10,20,false,null).observeFollowingInput(21,100,101,false,false,false))
    }
    @Test fun tailOnlyFalseDoesNotReplaceTheOriginalNativeQueryOperand() {
        val tap=QueuedBowQuickTap(10,20,false,100)
        assertFalse(tap.observeFollowingInput(21,100,101,false,true,false))
        assertFalse(tap.observeFollowingInput(21,100,101,false,null,false))
        assertFalse(tap.releaseRecorded)
    }
    @Test fun headOrTailChangesDoNotSealAStableOnePassTap() {
        val tap=QueuedBowQuickTap(10,20,false,100)
        assertFalse(tap.observeFollowingInput(21,100,101,true,false,false))
        assertFalse(tap.observeFollowingInput(21,100,101,false,false,true))
    }
    @Test fun successorMustComeFromItsOwnRealOriginalInputOccurrence() {
        val tap=QueuedBowQuickTap(10,20,false,100);tap.observeFollowingInput(21,false)
        for (scope in listOf(null,100L,101L,0L)) assertFalse(tap.sealByLaterPress(11,30,scope))
        assertTrue(tap.sealByLaterPress(11,30,102))
        assertEquals(101L,tap.followingInputOccurrence);assertEquals(102L,tap.successorInputOccurrence)
    }

    @Test fun anAlreadyReleasedCaptureKeepsItsExistingSemantics() {
        val tap=QueuedBowQuickTap(10,20,true,100)
        assertTrue(tap.releaseRecorded);assertFalse(tap.observeFollowingInput(21,false))
        assertFalse(tap.sealByLaterPress(11,30))
    }
    @Test fun actualFollowingKeyUpNeedsALaterDistinctRealPressBeforeItCanReplay() {
        val tap=QueuedBowQuickTap(10,20,false,100)
        assertTrue(tap.observeFollowingInput(21,false));assertFalse(tap.releaseRecorded)
        assertTrue(tap.sealByLaterPress(11,30));assertTrue(tap.releaseRecorded)
        assertEquals(21L,tap.followingInputTick);assertEquals(11L,tap.successorCaptureId)
    }
    @Test fun heldKeyCannotBeReinterpretedAsARelease() {
        val tap=QueuedBowQuickTap(10,20,false,100)
        assertFalse(tap.observeFollowingInput(21,true));assertFalse(tap.sealByLaterPress(11,30))
    }
    @Test fun theCapturePassItselfCannotBeInventedAsTheFollowingRelease() {
        val tap=QueuedBowQuickTap(10,20,false,100)
        assertFalse(tap.observeFollowingInput(20,false));assertFalse(tap.releaseRecorded)
    }
    @Test fun laterHeldDurationIsNotShortenedToOneNativePass() {
        for (tick in listOf(22L,25L,2000L)) {
            val tap=QueuedBowQuickTap(10,20,false,100)
            assertFalse(tap.observeFollowingInput(tick,false));assertFalse(tap.sealByLaterPress(11,3000))
        }
    }
    @Test fun aPressInTheSameReleasePassDoesNotSealUnprovenOrder() {
        val tap=QueuedBowQuickTap(10,20,false,100);tap.observeFollowingInput(21,false)
        assertFalse(tap.sealByLaterPress(11,21));assertFalse(tap.sealByLaterPress(11,20))
    }
    @Test fun theSameCaptureCannotBecomeItsOwnSuccessor() {
        val tap=QueuedBowQuickTap(10,20,false,100);tap.observeFollowingInput(21,false)
        assertFalse(tap.sealByLaterPress(10,30));assertFalse(tap.releaseRecorded)
    }
    @Test fun theFirstObservedReleaseAndSuccessorAreImmutable() {
        val tap=QueuedBowQuickTap(10,20,false,100);tap.observeFollowingInput(21,false)
        assertFalse(tap.observeFollowingInput(22,false));assertTrue(tap.sealByLaterPress(11,30))
        assertFalse(tap.sealByLaterPress(12,40));assertEquals(11L,tap.successorCaptureId)
    }
    @Test fun unknownCaptureIdentityNeverRecordsOrSealsARelease() {
        val tap=QueuedBowQuickTap(0,20,false,100)
        assertFalse(tap.observeFollowingInput(21,false));assertFalse(tap.sealByLaterPress(11,30))
    }
    @Test fun anUnknownSuccessorCannotSealTheRecord() {
        val tap=QueuedBowQuickTap(10,20,false,100);tap.observeFollowingInput(21,false)
        assertFalse(tap.sealByLaterPress(0,30));assertFalse(tap.sealByLaterPress(-1,30))
    }
    @Test fun backwardOrUnknownClocksDoNotCreateAKeyUp() {
        assertFalse(QueuedBowQuickTap(10,-1,false,100).observeFollowingInput(0,false))
        assertFalse(QueuedBowQuickTap(10,20,false,100).observeFollowingInput(19,false))
        assertFalse(QueuedBowQuickTap(10,Long.MAX_VALUE,false,100).observeFollowingInput(Long.MIN_VALUE,false))
    }
    @Test fun aNewIntentCannotInheritAnotherIntentsRecordedRelease() {
        val first=QueuedBowQuickTap(10,20,false,100);first.observeFollowingInput(21,false);first.sealByLaterPress(11,30)
        val second=QueuedBowQuickTap(11,30,false,100)
        assertTrue(first.releaseRecorded);assertFalse(second.releaseRecorded)
    }
    @Test fun runtimeRecordsAfterOriginalInputAndSealsOnlyARealAppendedPress() {
        val runtime=java.nio.file.Files.readString(EffectiveSources.path("src/main/kotlin/com/hawkslol/zpbw/ZpbwRuntime.kt"))
        val tail=runtime.substringAfter("fun dispatchRetainedInputAfterKeybinds()").substringBefore("fun retainedUseCredit(")
        assertTrue(tail.indexOf("observeFollowingQueuedBowInput()")<tail.indexOf("dispatchWaitingInput()"))
        val observer=runtime.substringAfter("private fun observeFollowingQueuedBowInput()").substringBefore("fun dispatchRetainedInputAfterKeybinds()")
        assertContains(observer,"queuedBowOwnsCurrentInput(input)")
        assertContains(observer,"waitingInputs.any { it.name == \"offhand_swap_input\" }")
        val click=runtime.substringAfter("fun deferUseClick()").substringBefore("fun deferredUseInput()")
        assertContains(click,"chargedBow && nativePress")
        assertContains(click,"appended !== releasedPredecessor")
        assertContains(click,"waitingInputs.any { it === releasedPredecessor }")
        assertContains(click,"waitingInputs.elementAt(waitingInputs.size - 2) === releasedPredecessor")
        assertContains(click,"waitingInputs.none { it.name == \"offhand_swap_input\" }")
        assertContains(click,"quickTap.sealByLaterPress(appended.captureId, appended.nativeStartedAt, appended.inputOccurrence)")
        val mixin=java.nio.file.Files.readString(EffectiveSources.path("src/main/java/com/hawkslol/zpbw/mixin/ZpbwInputDispatchMixin.java"))
        val fallback=mixin.substringAfter("boolean zpbw\$observeQueuedBowFallback(").substringBefore("\n    }")
        assertEquals(1,Regex("original\\.call\\(key\\)").findAll(fallback).count())
        assertContains(fallback,"return down;")
        assertContains(mixin,"ZpbwRuntime.beginNativeInputPass();")
        val begin=runtime.substringAfter("fun beginNativeInputPass()").substringBefore("fun observeQueuedBowUseQuery(")
        assertTrue(begin.indexOf("clearNativeInputProvenance()")<begin.indexOf("NativeDispatchScopes.occurrenceId()"))
        assertEquals(3,Regex("clearNativeInputProvenance\\(\\)").findAll(runtime).count()-1)
    }
}
