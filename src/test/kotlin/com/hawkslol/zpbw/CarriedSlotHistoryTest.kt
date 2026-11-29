package com.hawkslol.zpbw

import kotlin.test.*

class CarriedSlotHistoryTest {
    @Test fun onlyTheNativePacketIsRecognizedAndEvenAThrowRestoresTheCallingScope() {
        val history = CarriedSlotHistory<Any>()
        val first = listOf(1)
        val equalButForeign = listOf(1)
        assertFalse(history.takeSelection(first))
        history.withSelection(first) {
            assertFalse(history.takeSelection(equalButForeign))
            assertFailsWith<IllegalStateException> {
                history.withSelection(equalButForeign) {
                    assertFalse(history.takeSelection(first))
                    assertTrue(history.takeSelection(equalButForeign))
                    assertFalse(history.takeSelection(equalButForeign))
                    error("interrupted delegate")
                }
            }
            assertTrue(history.takeSelection(first))
            assertFalse(history.takeSelection(first))
        }
        assertFalse(history.takeSelection(first))
        assertFailsWith<IllegalStateException> { history.withSelection(first) { error("before capture") } }
        assertFalse(history.takeSelection(first))
    }

    @Test fun interruptedReplayUsesTheLastDelegatedSlotOnlyForAnUnattemptedSelection() {
        val connection = Any()
        val sender = Any()
        val history = CarriedSlotHistory<Any>()
        history.bind(connection)
        fun base(selected: Int = 3, cached: Int = 3, failed: Int? = null, remains: Boolean = true) =
            history.interruptedBase(connection, sender, selected, cached, failed, remains)
        assertNull(base())
        history.sent(1, sender)
        assertEquals(1, base())
        assertEquals(1, base(failed = 2))
        assertNull(base(failed = 3))
        assertNull(base(remains = false))
        assertNull(base(cached = 2))
        assertNull(base(selected = 1, cached = 1))
        assertNull(history.interruptedBase(Any(), sender, 3, 3, null, true))
        assertNull(history.interruptedBase(connection, Any(), 3, 3, null, true))
        history.invalidateSender()
        assertNull(base())
        history.sent(2, sender)
        history.bind(Any())
        assertNull(base())
    }
    @Test fun worldReplacementRestoresOnlyActuallySentSlotOnce() {
        val stream=Any(); val history=CarriedSlotHistory<Any>()
        history.bind(stream);history.sent(1);history.captured()
        history.bind(stream)
        assertEquals(1,history.abandon(stream));assertNull(history.abandon(stream))
    }
    @Test fun successfulReplayLeavesNativeCacheAlone() {
        val stream=Any();val history=CarriedSlotHistory<Any>()
        history.bind(stream);history.sent(1);history.captured();history.sent(6)
        assertNull(history.abandon(stream))
    }
    @Test fun newConnectionCannotInheritOldSlotOrInventZero() {
        val first=Any();val second=Any();val history=CarriedSlotHistory<Any>()
        history.bind(first);history.sent(6);history.captured()
        assertNull(history.abandon(second));history.bind(second);history.captured()
        assertNull(history.abandon(second))
    }
}
