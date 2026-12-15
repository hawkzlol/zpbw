package com.hawkslol.zpbw

/** An explicit authoritative using-item interval, not ownership of the retired draw.
 * Only existing uninvoked intents wait here. Native input, handlers and sends keep running. */
internal class RetainedBowMetadataFence<O : Any> {
    private var eligibleOwner: O? = null
    private var owner: O? = null
    private var awaitingStop = false
    private val resume = RecoveryResumeGate()
    private var queryOccurrence: Long? = null
    private var releaseOccurrence: Long? = null
    private var packetAvailable = false
    private var packetObserved = false
    private var capturedPacket: Any? = null

    val tracked get() = eligibleOwner != null || owner != null
    val pending get() = owner != null
    val releasing get() = releaseOccurrence != null

    fun ownedReleaseCompleted(owner: O) {
        if (!pending) eligibleOwner = owner
    }

    fun eligible(owner: O) = eligibleOwner === owner && !pending

    /** Consumes one completed local use/release boundary; it is not remote acceptance. */
    fun begin(owner: O): Boolean {
        if (!eligible(owner)) return false
        eligibleOwner = null
        this.owner = owner
        awaitingStop = true
        return true
    }

    fun releaseQuery(owner: O, occurrence: Long?, originalDown: Boolean) {
        queryOccurrence = occurrence.takeIf { this.owner === owner && awaitingStop && !originalDown }
    }

    fun releaseStarted(owner: O, occurrence: Long?): Boolean {
        if (this.owner !== owner || !awaitingStop || occurrence == null ||
            queryOccurrence != occurrence || releasing) return false
        queryOccurrence = null
        releaseOccurrence = occurrence
        packetAvailable = true
        packetObserved = false
        return true
    }

    /** Called only for the original RELEASE packet inside its original native delegate. */
    fun originalReleasePacket(owner: O, occurrence: Long?, packet: Any): Boolean {
        if (this.owner !== owner || occurrence == null || releaseOccurrence != occurrence || !packetAvailable) return false
        packetAvailable = false
        capturedPacket = packet
        return true
    }

    fun originalReleaseSent(owner: O, occurrence: Long?, packet: Any) {
        if (this.owner === owner && occurrence != null && releaseOccurrence == occurrence && capturedPacket === packet)
            packetObserved = true
    }

    fun releaseFinished(owner: O, occurrence: Long?, completed: Boolean): Boolean {
        val valid = this.owner === owner && occurrence != null && releaseOccurrence == occurrence && completed && packetObserved
        releaseOccurrence = null
        packetAvailable = false
        packetObserved = false
        capturedPacket = null
        return valid
    }

    /** Explicit false may arrive before any native release, or while local state is already false. */
    fun authoritativeStopCompleted(owner: O): Boolean {
        if (!pending) { eligibleOwner = null; return false }
        if (this.owner !== owner || !awaitingStop || releasing) return false
        awaitingStop = false
        queryOccurrence = null
        resume.begin(false)
        return true
    }

    fun inputFinished() { queryOccurrence = null }
    fun inputSampled() { if (pending && !awaitingStop) resume.inputSampled() }
    fun naturalTickEndSent(): Boolean {
        if (!pending || awaitingStop || resume.naturalTickEndSent() == RecoveryResumeGate.Completion.WAITING) return false
        clear()
        return true
    }

    /** A new use cannot inherit the preceding completed use/release boundary. */
    fun newUse() { eligibleOwner = null }

    /** Stops/replacements before the explicit interval retire only the pre-fence token. */
    fun activationBoundary() { if (!pending) eligibleOwner = null }

    fun clear() {
        eligibleOwner = null
        owner = null
        awaitingStop = false
        resume.reset()
        queryOccurrence = null
        releaseOccurrence = null
        packetAvailable = false
        packetObserved = false
        capturedPacket = null
    }
}
