package com.hawkslol.zpbw

/** A queued callback can reach vanilla drop code after its original warp has already settled. */
internal class ReplayDropGuard {
    var inProtectedCallback = false
        private set

    fun capture(action: Runnable): Runnable {
        return Runnable {
            val previous = inProtectedCallback
            inProtectedCallback = true
            try { action.run() } finally { inProtectedCallback = previous }
        }
    }
}
