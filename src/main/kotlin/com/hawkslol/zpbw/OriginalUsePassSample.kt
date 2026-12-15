package com.hawkslol.zpbw

/** One actual native input invocation's physical HEAD -> fallback query -> TAIL.
 * This sample is independent of whether the FIFO tail is a bow, F, or absent.
 * It neither qualifies queued source history nor changes the query result. */
internal class OriginalUsePassSample {
    private var occurrence: Long? = null
    private var headDown = false
    private var queryDown: Boolean? = null
    private var queries = 0

    fun begin(occurrence: Long?, down: Boolean) {
        clear()
        this.occurrence = occurrence?.takeIf { it > 0 }
        headDown = down
    }

    fun observe(occurrence: Long?, down: Boolean) {
        if (occurrence == null || this.occurrence != occurrence) { clear(); return }
        queries++
        queryDown = down
    }

    fun matchesTail(occurrence: Long?, down: Boolean) =
        occurrence != null && this.occurrence == occurrence && queries == 1 &&
            queryDown == headDown && down == headDown

    fun clear() { occurrence = null; queryDown = null; queries = 0; headDown = false }
}
