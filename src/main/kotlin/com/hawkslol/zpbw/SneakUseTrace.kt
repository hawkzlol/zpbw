package com.hawkslol.zpbw

/** Passive client-thread observations. Positions count ordinary position reports, not server processing. */
internal class SneakUseTrace(private val record: (String) -> Unit) {
    private var session = 0L
    private var tick = 0L
    private var inTick = false
    private var positions = 0L
    private var binding: Boolean? = null
    private var input: Boolean? = null
    private var pressPosition: Long? = null
    private var pressTime = 0L
    private var clickAction: Long? = null
    private var clickSampled = false
    private var clickKey = false

    data class Click(val key: Boolean, val sampled: Boolean, val positionsSincePress: Long?, val pressAgeUs: Long?)

    fun atUse(action: Long?): Click? {
        if (action == null || action != clickAction || input != true) return null
        val position = pressPosition
        return Click(clickKey, clickSampled, position?.let { positions - it },
            position?.let { (System.nanoTime() - pressTime) / 1000 })
    }

    fun beginTick() { tick++; inTick = true }
    fun endTick() { inTick = false }
    fun position() { positions++ }
    fun reset(epoch: Long) {
        session = epoch
        positions = 0
        binding = null
        input = null
        pressPosition = null
        clickAction = null
    }

    fun binding(down: Boolean) {
        if (binding == down) return
        emit("binding previous=$binding down=$down")
        binding = down
    }

    fun sentInput(down: Boolean, replay: Boolean) {
        if (input == down) return
        emit("input_sent previous=$input down=$down replay=$replay")
        clickAction = null
        pressPosition = if (down && input == false && !replay) positions else null
        if (pressPosition != null) pressTime = System.nanoTime()
        input = down
    }

    fun click(action: Long?, key: Boolean, sampled: Boolean, sent: Boolean, replay: Boolean) {
        clickAction = action.takeIf { sent && !replay }
        clickKey = key
        clickSampled = sampled
        emit("use_entry action=$action key=$key sampled=$sampled sent=$sent replay=$replay")
    }

    fun use(kind: String, sequence: Int, action: Long?, key: Boolean, sampled: Boolean, sent: Boolean, replay: Boolean) {
        emit("use_sent kind=$kind sequence=$sequence action=$action key=$key sampled=$sampled sent=$sent replay=$replay")
    }

    private fun emit(detail: String) {
        record("SNEAK_TIMING epoch=$session tick=$tick phase=${if (inTick) "tick" else "between"} positions=$positions $detail")
    }
}
