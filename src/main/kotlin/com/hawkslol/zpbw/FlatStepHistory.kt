package com.hawkslol.zpbw

import net.minecraft.world.phys.Vec3
import kotlin.math.abs

/** Bound to one pending destination. A failed or partial movement history stays ineligible. */
internal class FlatStepHistory(val floor: Double, start: Vec3, startTick: Int) {
    private var last = start
    private var tick = startTick
    private var open = false
    private var valid = floor.isFinite() && floor == kotlin.math.floor(floor)
    var moves = 0
        private set

    private var x0 = Int.MAX_VALUE
    private var x1 = Int.MIN_VALUE
    private var z0 = Int.MAX_VALUE
    private var z1 = Int.MIN_VALUE

    fun reject() { valid = false }

    /** Recheck every previously traversed column at update time. Cap the enclosing
     * rectangle even when the player is accelerated or turns back on the same tick. */
    fun cover(minX: Int, maxX: Int, minZ: Int, maxZ: Int): Boolean {
        if (!valid) return false
        x0 = minOf(x0, minX)
        x1 = maxOf(x1, maxX)
        z0 = minOf(z0, minZ)
        z1 = maxOf(z1, maxZ)
        if (minX > maxX || minZ > maxZ || x1.toLong()-x0 !in 0L..5L || z1.toLong()-z0 !in 0L..5L) reject()
        return valid
    }

    fun supported(check: (Int, Int) -> Boolean): Boolean {
        if (!valid || x0 > x1 || z0 > z1) return false
        for (x in x0..x1) for (z in z0..z1) if (!check(x, z)) return false
        return true
    }

    fun begin(position: Vec3, now: Int, delta: Vec3): Boolean {
        if (!valid) return false
        if (open || moves >= 32 || now.toLong() != tick.toLong() + 1 ||
            position != last || position.y !in floor..(floor + 0.050001) ||
            delta.x !in -1.5..1.5 || delta.z !in -1.5..1.5 || delta.y !in -0.25..0.0) {
            reject()
            return false
        }
        open = true
        return true
    }

    fun finish(position: Vec3, now: Int, delta: Vec3, completed: Boolean) {
        if (!valid) return
        if (!open || !completed || now.toLong() != tick.toLong() + 1 ||
            position.y !in floor..last.y ||
            !(abs(position.y - maxOf(floor, last.y + delta.y)) <= 1e-9) ||
            !(abs(position.x - last.x - delta.x) <= 1e-9 && abs(position.z - last.z - delta.z) <= 1e-9)) {
            reject()
            return
        }
        last = position
        tick = now
        moves++
        open = false
    }

    fun complete(position: Vec3, now: Int) =
        valid && !open && moves > 0 && last == position && tick == now

    companion object {
        // Same order as physicsState. A simultaneous change to another attribute still rebases.
        const val STEP = 4
        fun onlyStepChanged(before: List<Double>, after: List<Double>): Boolean {
            if (before.size != 9 || after.size != 9) return false
            for (i in before.indices) {
                if (!before[i].isFinite() || !after[i].isFinite() || (i != STEP && before[i] != after[i])) return false
            }
            val a = before[STEP]
            val b = after[STEP]
            return (abs(a - 0.6) < 1e-6 && abs(b - 1.2) < 1e-6) ||
                (abs(a - 1.2) < 1e-6 && abs(b - 0.6) < 1e-6)
        }
    }
}
