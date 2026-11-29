package com.hawkslol.zpbw

import com.hawkslol.zpbw.geometry.EtherwarpRaycast
import net.minecraft.world.phys.Vec3

/** Client-thread observations from rising first uses. Samples retain no reference to a world or player. */
internal class EyeHeightStudy {
    enum class Group { EARLY, CONTROL, UNKNOWN_EDGE }
    enum class Outcome { BOTH, CROUCH_ONLY, STAND_ONLY, NEITHER, INCONCLUSIVE }
    data class Sample(
        val generation: Long, val sequence: Int, val timing: SneakUseTrace.Click, val pose: String,
        val crouch: Vec3, val stand: Vec3?, val rayReason: String, val group: Group
    )
    private val started = LongArray(Group.entries.size)
    private val outcomes = Array(Group.entries.size) { LongArray(Outcome.entries.size) }
    private val recent = Array(Group.entries.size) { ArrayDeque<String>() }

    fun capture(generation: Long, sequence: Int, click: SneakUseTrace.Click, pose: String, crouch: Vec3,
                alternate: EtherwarpRaycast.Result?, offset: Double): Sample {
        val group = when {
            click.positionsSincePress == null -> Group.UNKNOWN_EDGE
            click.positionsSincePress == 0L && click.key && !click.sampled && pose == "STANDING" -> Group.EARLY
            else -> Group.CONTROL
        }
        val standing = alternate?.takeIf { it.succeeded }?.let { hit ->
            val pos = requireNotNull(hit.pos)
            Vec3(pos.x + 0.5, requireNotNull(hit.landingFeetY) + offset, pos.z + 0.5)
        }
        started[group.ordinal]++
        return Sample(generation, sequence, click, pose, crouch, standing, alternate?.reason ?: "unavailable", group)
    }

    fun observe(sample: Sample, actual: Vec3, excluded: String?) {
        val crouchMatches = actual.distanceToSqr(sample.crouch) <= 1e-14
        val standMatches = sample.stand?.let { actual.distanceToSqr(it) <= 1e-14 } == true
        val unknownRay = sample.stand == null && sample.rayReason !in setOf("range_end", "blocked_feet", "blocked_head")
        val outcome = when {
            excluded != null || unknownRay -> Outcome.INCONCLUSIVE
            crouchMatches && standMatches -> Outcome.BOTH
            crouchMatches -> Outcome.CROUCH_ONLY
            standMatches -> Outcome.STAND_ONLY
            else -> Outcome.NEITHER
        }
        outcomes[sample.group.ordinal][outcome.ordinal]++
        val rows = recent[sample.group.ordinal]
        if (rows.size == 12) rows.removeFirst()
        rows.addLast("  generation=${sample.generation} use=${sample.sequence} outcome=$outcome pose=${sample.pose} " +
            "key=${sample.timing.key} sampled=${sample.timing.sampled} positionsSincePress=${sample.timing.positionsSincePress} " +
            "pressAgeUs=${sample.timing.pressAgeUs} crouch=${sample.crouch} stand=${sample.stand ?: sample.rayReason} " +
            "received=$actual" + (excluded?.let { " excluded=$it" } ?: ""))
    }

    fun report() = buildString {
        append("Rising first-warps: click-time eye comparison (client session, outbound sent-origin uses)")
        for (group in Group.entries) {
            val totals = outcomes[group.ordinal]
            append("\n  $group captured=${started[group.ordinal]} unpaired=${started[group.ordinal] - totals.sum()}")
            for (outcome in Outcome.entries) append(" $outcome=${totals[outcome.ordinal]}")
            for (line in recent[group.ordinal]) append("\n").append(line)
        }
    }
}
