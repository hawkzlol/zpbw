package com.hawkslol.zpbw

import kotlin.test.*

class RecoveryUseCadenceTest {
    @Test fun outageDoesNotTurnSixTickPressSpacingIntoOneTickBurst() {
        val c=RecoveryUseCadence();c.begin()
        assertTrue(c.ready(10,100));c.dispatched(10,100)
        assertFalse(c.ready(16,101));assertFalse(c.ready(16,105))
        assertTrue(c.ready(16,106));c.dispatched(16,106)
        assertFalse(c.ready(22,111));assertTrue(c.ready(22,112))
    }
    @Test fun simultaneousOriginalPressesStillUseSeparateNaturalInputs() {
        val c=RecoveryUseCadence();c.begin();c.dispatched(10,100)
        assertFalse(c.ready(10,100));assertTrue(c.ready(10,101))
    }
    @Test fun laterPressAfterTheOutageCannotOvertakeTheRetainedPrefix() {
        val c=RecoveryUseCadence();c.begin();c.dispatched(10,100)
        assertFalse(c.ready(40,129));assertTrue(c.ready(40,130))
        c.dispatched(40,130);assertFalse(c.ready(39,200))
    }
    @Test fun releasedPressRetainsOnlyItsNativeRepeatWindow() {
        val c=RecoveryUseCadence();c.begin()
        assertFalse(c.withinRepeatWindow(100,4))
        c.dispatched(10,100)
        assertFalse(c.withinRepeatWindow(99,4))
        assertTrue(c.withinRepeatWindow(100,4));assertTrue(c.withinRepeatWindow(103,4))
        assertTrue(c.withinRepeatWindow(104,4));assertFalse(c.withinRepeatWindow(105,4));assertFalse(c.withinRepeatWindow(1000,4))
        assertFalse(c.withinRepeatWindow(100,0));assertFalse(c.withinRepeatWindow(100,-1))
    }
    @Test fun freshSuccessorDuringRepeatWindowCannotOvertakeDelayedPress() {
        val c=RecoveryUseCadence();c.begin();c.dispatched(10,14)
        assertTrue(c.withinRepeatWindow(16,4));assertFalse(c.ready(16,16))
        assertFalse(c.ready(16,19));assertTrue(c.ready(16,20));c.dispatched(16,20)
        assertTrue(c.withinRepeatWindow(23,4));assertTrue(c.withinRepeatWindow(24,4));assertFalse(c.withinRepeatWindow(25,4))
        c.reset();assertFalse(c.withinRepeatWindow(20,4));assertTrue(c.ready(30,30))
    }
    @Test fun longIdleHasNoRetainedCadenceAfterRepeatWindowEnds() {
        val c=RecoveryUseCadence();c.begin();c.dispatched(10,100)
        if (!c.withinRepeatWindow(105,4)) c.reset()
        assertFalse(c.active);assertTrue(c.ready(105,105))
    }
    @Test fun fourthInputPassRetainsSixTickSuccessorAfterTwoTickDeferral() {
        val c=RecoveryUseCadence();c.begin();c.dispatched(10,12)
        for (tick in 13L..16L) assertTrue(c.withinRepeatWindow(tick,4))
        assertFalse(c.ready(16,16));assertFalse(c.ready(16,17))
        assertTrue(c.ready(16,18));c.dispatched(16,18)
        assertFalse(c.withinRepeatWindow(23,4))
    }
    @Test fun fourthPassRetentionDoesNotBoundCapturedSpacingDebt() {
        val c=RecoveryUseCadence();c.begin();c.dispatched(10,100)
        assertTrue(c.withinRepeatWindow(102,4));assertFalse(c.ready(102,104))
        assertFalse(c.ready(102,191));assertTrue(c.ready(102,192))
        assertFalse(c.withinRepeatWindow(105,4))
    }
    @Test fun sessionResetRemovesOldClockAndCadence() {
        val c=RecoveryUseCadence();c.begin();c.dispatched(100,1000);c.reset()
        assertFalse(c.active);assertTrue(c.ready(0,0))
        c.begin();assertTrue(c.ready(0,0));c.dispatched(0,0)
    }
}
