package com.hawkslol.zpbw

/** The native cache advances before send; a captured slot did not reach the send delegate. */
class CarriedSlotHistory<C : Any> {
    private var connection: C? = null
    private var sent: Int? = null
    private var nativeSender: Any? = null
    private var captured = false
    private var nativeSelection: Any? = null

    /** Only the packet constructed by vanilla's selected-slot synchronizer owns this call. Client thread only. */
    fun withSelection(packet: Any, send: Runnable) {
        val previous = nativeSelection
        nativeSelection = packet
        try { send.run() } finally { nativeSelection = previous }
    }
    fun takeSelection(packet: Any): Boolean {
        if (nativeSelection !== packet) return false
        nativeSelection = null
        return true
    }
    fun bind(owner: C?) {
        if (connection !== owner) { connection = owner; sent = null; captured = false; invalidateSender() }
    }
    fun sent(slot: Int, sender: Any? = null) { sent = slot; captured = false; nativeSender = sender }
    fun invalidateSender() { nativeSender = null }

    /** Only a definitely unattempted current selection justifies undoing the optimistic native cache. */
    fun interruptedBase(owner: C, sender: Any, selected: Int, cached: Int, failedSlot: Int?,
                        unattemptedSelectedSlot: Boolean): Int? {
        if (connection !== owner || nativeSender !== sender || selected != cached ||
            !unattemptedSelectedSlot || failedSlot == selected) return null
        return sent?.takeIf { it != selected }
    }
    fun captured() { captured = true }
    fun abandon(owner: C): Int? {
        if (connection !== owner || !captured) return null
        captured = false
        return sent
    }
}
