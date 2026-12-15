package com.hawkslol.zpbw

/** Owns only a queued native draw's real input/complete-TickEnd boundary.
 * It never writes global keys or constructs a use/release/tick packet. */
internal class RetainedBowUseGate<P : Any> {
    private var drawOwner: P? = null
    private var drawTickEnd = false
    private var recordedQuickTap = false
    private var recordedUseTicks = 1L
    private var recordedMaximumPasses = QueuedBowQuickTap.MAX_RECORDED_PASSES
    private var originalTickEnds = 0L
    private var lastOriginalTick: Long? = null
    private var nativeReleaseOwner: P? = null
    private var inputOwner: P? = null
    private var releasedInInput = false
    private var nativeUseCredit = false
    private var recordedClosedHold = false
    private var physicalUpObserved = false
    private var lastPhysicalDown = true
    private var freshDownInInput = false
    val replayingClosedHold get() = recordedClosedHold && drawOwner != null
    val drawing get() = drawOwner != null

    fun drawStarted(player: P, useRecordedQuickTap: Boolean = false, useTicks: Long = 1L,
                    retainedHistory: Boolean = false) {
        val maximum = if (retainedHistory) QueuedBowQuickTap.MAX_RETAINED_PASSES else QueuedBowQuickTap.MAX_RECORDED_PASSES
        require(useTicks in 1L..maximum)
        drawOwner = player; drawTickEnd = false; releasedInInput = false; nativeReleaseOwner = null
        recordedQuickTap = useRecordedQuickTap
        recordedUseTicks = useTicks; originalTickEnds = 0; lastOriginalTick = null
        recordedMaximumPasses = maximum
        recordedClosedHold = false; physicalUpObserved = false; freshDownInInput = false; lastPhysicalDown = true
    }
    fun inputStarted(player: P, usingItem: Boolean) {
        releasedInInput = false; nativeUseCredit = false; freshDownInInput = false
        inputOwner = player.takeIf { drawOwner === player && usingItem }
        if (drawOwner === player && !usingItem) retireDraw()
    }
    fun tickEndSent(player: P, nativeTick: Long) {
        if (drawOwner !== player || nativeTick < 0) return
        if (lastOriginalTick?.let { nativeTick <= it } == true) return
        lastOriginalTick = nativeTick; drawTickEnd = true
        if (originalTickEnds < recordedUseTicks) originalTickEnds++
    }
    /** Explicit opt-in only after the actual native draw of a completely recorded closed intent. */
    fun beginRecordedClosedHold(player: P, originalPhysicalDown: Boolean): Boolean {
        if (drawOwner !== player || drawTickEnd || !recordedQuickTap || recordedUseTicks !in 2L..recordedMaximumPasses)
            return false
        recordedClosedHold = true
        physicalUpObserved = !originalPhysicalDown
        lastPhysicalDown = originalPhysicalDown
        freshDownInInput = false
        return true
    }
    fun cancelRecordedClosedHold() {
        recordedClosedHold = false; physicalUpObserved = false; freshDownInInput = false; lastPhysicalDown = true; recordedQuickTap = false
        recordedUseTicks = 1L
        recordedMaximumPasses = QueuedBowQuickTap.MAX_RECORDED_PASSES
    }
    fun canRelease(player: P) = drawOwner !== player ||
        (drawTickEnd && (!recordedClosedHold || originalTickEnds >= recordedUseTicks))
    /** An unissued earlier native F delegate must precede this draw's native release. */
    fun canRelease(player: P, orderedSwapPending: Boolean) =
        drawOwner !== player || (canRelease(player) && !orderedSwapPending)
    // Only the original selected using-item branch consults this per-draw recorded state.
    // Querying it does not consume it: the actual native release retires ownership.
    fun releaseKeyDown(player: P, originalDown: Boolean): Boolean {
        if (recordedClosedHold && drawOwner === player && inputOwner === player) {
            if (!originalDown) physicalUpObserved = true
            else if (!lastPhysicalDown && physicalUpObserved) freshDownInInput = true
            lastPhysicalDown = originalDown
            return !canRelease(player)
        }
        return originalDown && !(drawOwner === player && inputOwner === player && drawTickEnd &&
            originalTickEnds >= recordedUseTicks && recordedQuickTap)
    }

    /** One actually consumed new press after observed physical up, never a held repeat. */
    fun consumedRecordedPress(player: P, useKey: Boolean, consumed: Boolean, originalDown: Boolean): Boolean {
        if (!recordedClosedHold || drawOwner !== player || inputOwner !== player || releasedInInput ||
            !physicalUpObserved || !freshDownInInput || !useKey || !consumed || !originalDown) return false
        physicalUpObserved = false; freshDownInInput = false
        return true
    }

    fun releaseStarted(player: P) {
        if (drawOwner === player && inputOwner === player && drawTickEnd) nativeReleaseOwner = player
    }
    /** True only inside the original release delegate for this exact draw activation. */
    fun ownsNativeRelease(player: P) = nativeReleaseOwner === player && drawOwner === player &&
        inputOwner === player && drawTickEnd

    fun releaseFinished(player: P, completed: Boolean) {
        if (completed) released(player)
        else if (drawOwner === player || nativeReleaseOwner === player) retireDraw()
        if (nativeReleaseOwner === player) nativeReleaseOwner = null
    }
    fun released(player: P) {
        if (drawOwner === player) {
            releasedInInput = inputOwner === player && drawTickEnd
            drawOwner = null; drawTickEnd = false; recordedQuickTap = false
            recordedUseTicks = 1L; originalTickEnds = 0; lastOriginalTick = null
            recordedMaximumPasses = QueuedBowQuickTap.MAX_RECORDED_PASSES
            recordedClosedHold = false; physicalUpObserved = false; freshDownInInput = false; lastPhysicalDown = true
        }
        if (nativeReleaseOwner === player) nativeReleaseOwner = null
        // Only the branch that actually released this draw can retain a later credit.
    }
    fun consumedUse(player: P, useKey: Boolean, consumed: Boolean) =
        consumed && useKey && inputOwner === player && releasedInInput
    fun observeNativeUseCredit(useKey: Boolean, consumed: Boolean) {
        if (useKey && consumed) nativeUseCredit = true
    }
    fun takeNativeUseCredit() = nativeUseCredit.also { nativeUseCredit = false }
    fun activationChanged(player: P, started: Boolean = false) {
        if (drawOwner !== player && inputOwner !== player && nativeReleaseOwner !== player) return
        // Only the stop inside our current original release call belongs to this draw.
        // A start always identifies a replacement activation, even inside that call.
        if (!started && nativeReleaseOwner === player) {
            recordedQuickTap = false; recordedClosedHold = false; physicalUpObserved = false; freshDownInInput = false; lastPhysicalDown = true
        }
        else retireDraw()
    }
    fun inputGap() {
        recordedQuickTap = false; inputOwner = null; releasedInInput = false
        recordedClosedHold = false; physicalUpObserved = false; freshDownInInput = false; lastPhysicalDown = true
        recordedUseTicks = 1L
        recordedMaximumPasses = QueuedBowQuickTap.MAX_RECORDED_PASSES
        nativeReleaseOwner = null; nativeUseCredit = false
        // Preserve the actual draw/TickEnd fence until native release or activation retirement.
    }
    private fun retireDraw() {
        drawOwner = null; inputOwner = null; drawTickEnd = false; recordedQuickTap = false
        recordedUseTicks = 1L; originalTickEnds = 0; lastOriginalTick = null
        recordedMaximumPasses = QueuedBowQuickTap.MAX_RECORDED_PASSES
        nativeReleaseOwner = null; releasedInInput = false
        recordedClosedHold = false; physicalUpObserved = false; freshDownInInput = false; lastPhysicalDown = true
        // Independent real consumeClick credit is not old draw ownership.
    }
    fun inputFinished() { freshDownInInput = false; inputOwner = null; releasedInInput = false; nativeUseCredit = false; nativeReleaseOwner = null }
    fun clear() { retireDraw(); nativeUseCredit = false }
}
