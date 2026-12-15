package com.hawkslol.zpbw

import kotlin.test.*

class OriginalUsePassSampleTest {
    @Test fun originalPhysicalSampleIsIndependentOfFifoTailKind() {
        for (tail in listOf("bow", "F", "none")) {
            val sample = OriginalUsePassSample()
            sample.begin(10, false)
            sample.observe(10, false)
            assertTrue(sample.matchesTail(10, false), tail)
        }
    }

    @Test fun actualQueryAndStableHeadTailAreBothRequired() {
        val sample = OriginalUsePassSample()
        sample.begin(10, false)
        assertFalse(sample.matchesTail(10, false))
        sample.observe(10, false)
        assertFalse(sample.matchesTail(10, true))
        assertTrue(sample.matchesTail(10, false))
    }

    @Test fun truePhysicalOperandCanAlsoBeObservedWithoutChangingIt() {
        val sample = OriginalUsePassSample()
        sample.begin(10, true)
        sample.observe(10, true)
        assertTrue(sample.matchesTail(10, true))
        assertFalse(sample.matchesTail(10, false))
    }

    @Test fun duplicateQueryCannotMasqueradeAsTheSingleNativeBranch() {
        val sample = OriginalUsePassSample()
        sample.begin(10, false)
        sample.observe(10, false)
        sample.observe(10, false)
        assertFalse(sample.matchesTail(10, false))
    }

    @Test fun foreignInvocationPermanentlyInvalidatesThisPass() {
        val sample = OriginalUsePassSample()
        sample.begin(10, false)
        sample.observe(11, false)
        sample.observe(10, false)
        assertFalse(sample.matchesTail(10, false))
    }

    @Test fun newHeadOrCompletedTailCannotInheritAnEarlierQuery() {
        val sample = OriginalUsePassSample()
        sample.begin(10, false)
        sample.observe(10, false)
        sample.begin(11, false)
        assertFalse(sample.matchesTail(11, false))
        sample.observe(11, false)
        sample.clear()
        assertFalse(sample.matchesTail(11, false))
    }

    @Test fun unknownInvocationOrMismatchedQueryIsNeverStable() {
        val sample = OriginalUsePassSample()
        sample.begin(null, false)
        sample.observe(null, false)
        assertFalse(sample.matchesTail(null, false))
        sample.begin(10, false)
        sample.observe(10, true)
        assertFalse(sample.matchesTail(10, false))
    }
}
