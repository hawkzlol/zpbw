package com.hawkslol.zpbw

/** Captured-input scheduling. Counts original completed native ticks, never wall time
 * or synthetic movement/TickEnds. A delayed native boundary must not compress input. */
internal class RecoveryUseCadence {
    var active = false
        private set
    private var captured: Long? = null
    private var dispatched: Long? = null
    fun begin() { reset(); active = true }
    fun ready(captureTick: Long, nativeTick: Long): Boolean {
        if (!active) return true
        val before = captured ?: return true
        val sent = dispatched ?: return false
        return captureTick >= before && nativeTick >= sent &&
            nativeTick - sent >= maxOf(1L, captureTick - before)
    }
    fun dispatched(captureTick: Long, nativeTick: Long) {
        check(active && ready(captureTick, nativeTick))
        captured = captureTick; dispatched = nativeTick
    }
    /** A released discrete press may have a fresh successor during vanilla's
     * repeat delay. The dispatch frame also completes one native tick: retain
     * through the fourth following input pass, then retire an idle session. */
    fun withinRepeatWindow(nativeTick: Long, repeatTicks: Int): Boolean {
        val sent = dispatched ?: return false
        return active && repeatTicks > 0 && nativeTick >= sent && nativeTick - sent <= repeatTicks
    }
    fun reset() { active = false; captured = null; dispatched = null }
}
