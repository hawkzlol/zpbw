package com.hawkslol.zpbw

/** A bounded, contiguous original input interval, sealed by a later real captured press.
 * Unknown/interrupted intervals and releases sharing an ordered world action are rejected. */
internal class QueuedBowQuickTap(private val captureId: Long, private val capturedTick: Long,
                                 private val releasedAtCapture: Boolean, private val capturedInputOccurrence: Long?) {
    private var invalidated = false
    private var previousTick = capturedTick
    private var previousOccurrence = capturedInputOccurrence
    private var admittedMaximumPasses = MAX_RECORDED_PASSES
    private var retainedHistoryOwner: Any? = null
    val usesRetainedHistoryBound get() = admittedMaximumPasses == MAX_RETAINED_PASSES

    /** Only a still-valid, unsealed episode can receive its original retained session's bound.
     * This cannot restore samples rejected before natural stall retention occurred. */
    fun admitRetainedHistory(owner: Any): Boolean {
        if (invalidated || releasedAtCapture || successorCaptureId != null ||
            (retainedHistoryOwner != null && retainedHistoryOwner !== owner)) return false
        retainedHistoryOwner = owner
        admittedMaximumPasses = MAX_RETAINED_PASSES
        return true
    }

    fun retainedHistoryMatches(owner: Any?): Boolean =
        !invalidated && retainedHistoryOwner != null && retainedHistoryOwner === owner
    var followingInputTick: Long? = null
        private set
    var followingInputOccurrence: Long? = null
        private set
    var successorInputOccurrence: Long? = null
        private set
    var successorCaptureId: Long? = null
        private set
    val releaseRecorded get() = releasedAtCapture || successorCaptureId != null
    val releaseAfterNativeTicks get() = if (releasedAtCapture || successorCaptureId == null) 1L
        else checkNotNull(followingInputTick) - capturedTick

    /** Runtime's actual HEAD→native append→TAIL admission boundary. A new capture
     * did not exist at HEAD and cannot yet supply a following input observation. */
    fun inputCompleted(nativeTick: Long, previousInputOccurrence: Long?, inputOccurrence: Long?,
                       presentAtHead: Boolean, contextValid: Boolean, queryCount: Int,
                       headDown: Boolean, queryDown: Boolean?, tailDown: Boolean): Boolean {
        if (!contextValid) { invalidateObservation(); return false }
        val capturePass = captureId > 0 && capturedTick >= 0 && nativeTick == capturedTick &&
            capturedInputOccurrence != null && capturedInputOccurrence > 0 && inputOccurrence == capturedInputOccurrence
        if (capturePass) return false
        if (!presentAtHead || queryCount != 1) { invalidateObservation(); return false }
        return observeFollowingInput(nativeTick, previousInputOccurrence, inputOccurrence, headDown, queryDown, tailDown)
    }

    fun observeFollowingInput(nativeTick: Long, previousInputOccurrence: Long?, inputOccurrence: Long?,
                              headDown: Boolean, queryDown: Boolean?, tailDown: Boolean): Boolean {
        if (invalidated || releasedAtCapture || followingInputTick != null) return false
        if (captureId <= 0 || capturedTick < 0 || nativeTick <= previousTick ||
            nativeTick - previousTick != 1L || nativeTick - capturedTick > admittedMaximumPasses ||
            previousOccurrence == null || previousOccurrence!! <= 0 || previousInputOccurrence != previousOccurrence ||
            inputOccurrence == null || inputOccurrence <= 0 || inputOccurrence == previousOccurrence ||
            queryDown == null || headDown != queryDown || tailDown != queryDown) {
            invalidateObservation(); return false
        }
        previousTick = nativeTick; previousOccurrence = inputOccurrence
        if (queryDown) return false
        followingInputTick = nativeTick; followingInputOccurrence = inputOccurrence
        return true
    }

    fun invalidateObservation() {
        invalidated = true; followingInputTick = null; followingInputOccurrence = null
        successorCaptureId = null; successorInputOccurrence = null
        retainedHistoryOwner = null; admittedMaximumPasses = MAX_RECORDED_PASSES
    }

    fun sealByLaterPress(laterCaptureId: Long, laterNativeTick: Long, laterInputOccurrence: Long?): Boolean {
        val released = followingInputTick ?: return false
        if (invalidated || releasedAtCapture || successorCaptureId != null || laterCaptureId <= 0 ||
            laterCaptureId == captureId || laterNativeTick <= released ||
            laterInputOccurrence == null || laterInputOccurrence <= 0 ||
            laterInputOccurrence == capturedInputOccurrence || laterInputOccurrence == followingInputOccurrence) return false
        successorCaptureId = laterCaptureId; successorInputOccurrence = laterInputOccurrence
        return true
    }

    companion object {
        // An unsupported long hold is rejected, never shortened to this bound.
        const val MAX_RECORDED_PASSES = 20L
        const val MAX_RETAINED_PASSES = 64L
    }
}
