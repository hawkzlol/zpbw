package com.hawkslol.zpbw

import net.minecraft.world.phys.Vec3
import kotlin.math.abs

/** Recording eligibility only. The optional rollback seed must be qualified by
 * Runtime's exact retained/barrier owner and pre-handler fallback phase. */
internal object RetainedBowHistoryOrigin {
    fun matches(captured: Vec3, target: Vec3, ownedRollback: Vec3? = null): Boolean =
        near(captured, target) || (ownedRollback != null && near(captured, ownedRollback))

    private fun near(actual: Vec3, expected: Vec3): Boolean =
        abs(actual.x - expected.x) <= 1e-5 && abs(actual.z - expected.z) <= 1e-5 &&
            abs(actual.y - expected.y) <= .125
}
