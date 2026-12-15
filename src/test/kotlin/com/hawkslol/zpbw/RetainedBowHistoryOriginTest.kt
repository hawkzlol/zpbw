package com.hawkslol.zpbw

import net.minecraft.world.phys.Vec3
import kotlin.test.*

class RetainedBowHistoryOriginTest {
    private val source = Vec3(.5, 100.0, .5)
    private val target = Vec3(.5, 102.05, 17.5)

    @Test fun originalTargetCaptureNeedsNoRollbackAdmission() {
        assertTrue(RetainedBowHistoryOrigin.matches(Vec3(.5, 102.0, 17.5), target))
    }
    @Test fun restoredSourceCaptureRequiresTheQualifiedSeed() {
        assertFalse(RetainedBowHistoryOrigin.matches(source, target))
        assertTrue(RetainedBowHistoryOrigin.matches(source, target, source))
    }
    @Test fun unrelatedOrUnqualifiedRollbackCannotAdmitTheCapture() {
        val unrelated = Vec3(8.5, 100.0, .5)
        assertFalse(RetainedBowHistoryOrigin.matches(unrelated, target, source))
        assertFalse(RetainedBowHistoryOrigin.matches(source, target, unrelated))
    }
    @Test fun bothOriginsKeepTheSameNarrowCaptureTolerance() {
        assertTrue(RetainedBowHistoryOrigin.matches(Vec3(.500001, 100.124, .500001), target, source))
        assertFalse(RetainedBowHistoryOrigin.matches(Vec3(.50002, 100.0, .5), target, source))
        assertFalse(RetainedBowHistoryOrigin.matches(Vec3(.5, 100.126, .5), target, source))
    }
    @Test fun unknownOrNonfiniteCoordinatesNeverEstablishOrigin() {
        for (value in listOf(Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY)) {
            for (bad in listOf(Vec3(value,100.0,.5), Vec3(.5,value,.5), Vec3(.5,100.0,value))) {
                assertFalse(RetainedBowHistoryOrigin.matches(bad,target,source))
                assertFalse(RetainedBowHistoryOrigin.matches(bad,bad,bad))
            }
        }
    }
    @Test fun negativeWorldCoordinatesRemainValid() {
        val negative = Vec3(-30_000_000.0,-64.0,-30_000_000.0)
        assertTrue(RetainedBowHistoryOrigin.matches(negative,negative))
        assertTrue(RetainedBowHistoryOrigin.matches(negative,target,negative))
    }
    @Test fun runtimeQualifiesTheExactBarrierOwnerBeforeProvidingItsSeed() {
        val text=java.nio.file.Files.readString(EffectiveSources.path("src/main/kotlin/com/hawkslol/zpbw/ZpbwRuntime.kt"))
        val admission=text.substringAfter("private fun admitRetainedBowHistory(").substringBefore("private fun queuedBowOwnsCurrentInput")
        assertContains(admission,"chain.nativeFallback && handling == null && !bypass && it.owner === owner")
        assertContains(admission,"}?.seed?.move?.position()")
        assertContains(admission,"RetainedBowHistoryOrigin.matches(input.position, owner.target, ownedRollback)")
        assertContains(admission,"input.quickTap.admitRetainedHistory(owner)")
        assertFalse(admission.contains("action.run()"))
    }
}
