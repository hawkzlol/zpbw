package com.hawkslol.zpbw

import kotlin.test.*

class ReplayDropGuardTest {
    @Test fun queuedDropProtectionStartsOnInvocationAndEndsOnReturn() {
        val guard = ReplayDropGuard()
        val action = guard.capture { assertTrue(guard.inProtectedCallback) }
        assertFalse(guard.inProtectedCallback)
        action.run()
        assertFalse(guard.inProtectedCallback)
    }

    @Test fun nestedCallbacksAndExceptionsCannotLoseOrLeakProtection() {
        val guard = ReplayDropGuard()
        val nested = guard.capture { assertTrue(guard.inProtectedCallback); error("interruption") }
        val outer = guard.capture {
            assertTrue(guard.inProtectedCallback)
            assertFailsWith<IllegalStateException> { nested.run() }
            assertTrue(guard.inProtectedCallback)
            error("outer interruption")
        }
        assertFailsWith<IllegalStateException> { outer.run() }
        assertFalse(guard.inProtectedCallback)
    }
}
