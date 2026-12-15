package com.hawkslol.zpbw

import kotlin.test.*
import net.minecraft.world.phys.Vec3

class FlatStepHistoryTest {
    private val anchor = Vec3(.5, 100.05, .5)
    private val walk = Vec3(0.0, -0.0784, .2)
    private val arrived = Vec3(.5, 100.0, .7)
    private fun flat() = FlatStepHistory(100.0, anchor, 17)
    private fun attrs(height: Double) = listOf(.1, .08, .42, .3, height, 1.0, .05, -1.0, -1.0)
    @Test fun nativeHeightTransitionsOnly() {
        for ((a,b) in listOf(.6 to 1.2, 1.2 to .6, .6f.toDouble() to 1.2f.toDouble()))
            assertTrue(FlatStepHistory.onlyStepChanged(attrs(a), attrs(b)))
        for (h in listOf(.6, 1.0, Double.NaN, Double.POSITIVE_INFINITY))
            assertFalse(FlatStepHistory.onlyStepChanged(attrs(.6), attrs(h)))
    }
    @Test fun anyOtherPhysicsChangeRetainsNormalRebase() {
        for (i in attrs(.6).indices - 4) {
            val changed = attrs(1.2).toMutableList()
            changed[i] += 0.01
            assertFalse(FlatStepHistory.onlyStepChanged(attrs(.6), changed))
        }
        assertFalse(FlatStepHistory.onlyStepChanged(emptyList(), emptyList()))
    }
    @Test fun landingAndFlatWalkingRemainEligibleAcrossTwoUpdates() {
        val h = flat()
        assertFalse(h.complete(anchor, 17))
        assertTrue(h.begin(anchor, 18, walk))
        assertFalse(h.complete(anchor, 18))
        h.finish(arrived, 18, walk, true)
        assertTrue(h.complete(arrived, 18))
        assertTrue(h.begin(arrived, 19, walk))
        val next = Vec3(.5, 100.0, .9)
        h.finish(next, 19, walk, true)
        assertTrue(h.complete(next, 19))
        assertFalse(h.complete(next, 20))
        assertFalse(h.complete(anchor, 19))
    }
    @Test fun blockAscentFallingAndEdgeClampsRejectPermanently() {
        for (bad in listOf(Vec3(.5,101.0,.7), Vec3(.5,99.9,.7), Vec3(.5,100.0,.65), Vec3(.4,100.0,.7))) {
            val h = flat()
            assertTrue(h.begin(anchor, 18, walk))
            h.finish(bad, 18, walk, true)
            assertFalse(h.complete(bad, 18))
            assertFalse(h.begin(anchor, 18, walk))
        }
    }
    @Test fun abortReentryAndMissedTickReject() {
        for (mode in 0..3) {
            val h = flat()
            assertTrue(h.begin(anchor, 18, walk))
            if (mode == 1) assertFalse(h.begin(anchor, 18, walk))
            if (mode == 2) h.reject()
            h.finish(arrived, if (mode == 3) 19 else 18, walk, mode != 0)
            assertFalse(h.complete(arrived, 18))
        }
        assertFalse(flat().begin(anchor, 19, walk))
        assertFalse(flat().begin(arrived, 18, walk))
    }
    @Test fun upwardOrNonFiniteOrOversizeMovementsReject() {
        for (bad in listOf(Vec3(0.0, .1, .2), Vec3(1.6,0.0,.2), Vec3(Double.NaN,0.0,.1)))
            assertFalse(flat().begin(anchor,18,bad))
    }

    @Test fun unexplainedVerticalChangeCannotQualify() {
        for ((request,result) in listOf(Vec3(0.0,0.0,.2) to 100.0, walk to 100.04)) {
            val path = flat()
            assertTrue(path.begin(anchor, 18, request))
            path.finish(Vec3(.5,result,.7), 18, request, true)
            assertFalse(path.complete(Vec3(.5,result,.7),18))
        }
    }
    @Test fun firstMoveOnLandingMayHaveZeroVerticalDelta() {
        val path = flat()
        assertTrue(path.begin(anchor, 18, Vec3.ZERO))
        path.finish(anchor, 18, Vec3.ZERO, true)
        assertTrue(path.complete(anchor, 18))
    }
    @Test fun removedEarlierFloorAndEarlierWallInvalidateReview() {
        val path = flat()
        assertFalse(path.supported { _,_ -> true })
        assertTrue(path.cover(-1,0,0,1))
        assertTrue(path.cover(0,1,1,2))
        assertTrue(path.supported { _,_ -> true })
        assertFalse(path.supported { x,z -> x != -1 || z != 0 })
        assertFalse(path.supported { x,z -> x != 0 || z != 0 })
    }
    @Test fun unboundedOrInvertedFootprintCannotRequalify() {
        val path = flat()
        assertTrue(path.cover(-2,3,-1,4))
        assertFalse(path.cover(3,4,0,1))
        assertFalse(path.cover(0,0,0,0))
        assertFalse(flat().cover(1,0,0,0))
        assertFalse(flat().cover(Int.MIN_VALUE,Int.MAX_VALUE,0,0))
    }
}
