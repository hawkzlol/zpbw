package com.hawkslol.zpbw

import com.hawkslol.zpbw.geometry.BlockExclusions
import com.hawkslol.zpbw.geometry.EtherwarpRaycast
import com.hawkslol.zpbw.geometry.EtherwarpTrace
import com.hawkslol.zpbw.geometry.atEyeHeight
import net.minecraft.SharedConstants
import net.minecraft.core.BlockPos
import net.minecraft.server.Bootstrap
import net.minecraft.world.level.BlockGetter
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.entity.BlockEntity
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.material.FluidState
import net.minecraft.world.phys.Vec3
import kotlin.test.*

/** Real block states and shapes from the native lane in an independent fixture. */
class EtherwarpRaycastTest {
    companion object { init { SharedConstants.tryDetectVersion(); Bootstrap.bootStrap() } }
    private class World : BlockGetter {
        val blocks = mutableMapOf<BlockPos, BlockState>()
        var reads = 0
        override fun getBlockEntity(pos: BlockPos): BlockEntity? = null
        override fun getBlockState(pos: BlockPos): BlockState { reads++; return blocks[pos] ?: Blocks.AIR.defaultBlockState() }
        override fun getFluidState(pos: BlockPos): FluidState = getBlockState(pos).fluidState
        override fun getHeight() = 384
        override fun getMinY() = -64
        fun ray(start: Vec3 = Vec3(0.5, 1.27, 0.5), end: Vec3 = Vec3(0.5, 1.27, 10.5)) =
            EtherwarpRaycast(this) { _, _ -> this }.trace(start, end)
    }
    private val target = BlockPos(0, 1, 5)
    private fun world() = World().also { it.blocks[target] = Blocks.STONE.defaultBlockState() }

    @Test fun customBlockStopsPredictionWithoutSeeingThroughItOrChangingClearance() {
        val w = world()
        val behind = BlockPos(0, 1, 7)
        w.blocks[behind] = Blocks.GRASS_BLOCK.defaultBlockState()
        val caster = EtherwarpRaycast(w) { _, _ -> w }
        fun ray(settings: BlockExclusions) = caster.trace(Vec3(0.5, 1.27, 0.5), Vec3(0.5, 1.27, 10.5), exclusions = settings)
        val excluded = BlockExclusions(mapOf("minecraft:stone" to true))
        assertFalse(ray(excluded).succeeded)
        assertNull(ray(excluded).pos)
        assertEquals("excluded", ray(excluded).reason)
        assertNull(ray(excluded.forOverlay()).pos)
        assertEquals(target, ray(excluded.copy(hideOnOverlay = false).forOverlay()).pos)
        assertEquals(target, ray(BlockExclusions(mapOf("minecraft:stone" to false))).pos)
        w.blocks.remove(target)
        w.blocks[behind.above()] = Blocks.STONE.defaultBlockState()
        assertEquals("blocked_feet", ray(excluded).reason)
    }

    @Test fun togglingBundledSkipChangesTargetWithoutMakingAirOrObstructionsLandable() {
        val w = world()
        val torch = BlockPos(0, 1, 2)
        w.blocks[torch] = Blocks.TORCH.defaultBlockState()
        val ray = EtherwarpRaycast(w) { _, _ -> w }
        val rules = BlockExclusions(allowedBundled = setOf("minecraft:torch", "minecraft:air"))
        fun hit(settings: BlockExclusions) = ray.trace(Vec3(0.5, 1.27, 0.5), Vec3(0.5, 1.27, 10.5), exclusions = settings)
        assertEquals(target, hit(BlockExclusions.DEFAULT).pos)
        assertEquals(torch, hit(rules).pos)
        assertTrue(hit(rules).succeeded)
        w.blocks[torch.above()] = Blocks.STONE.defaultBlockState()
        assertFalse(hit(rules).succeeded)
        assertEquals(target, hit(BlockExclusions.DEFAULT).pos)
    }

    @Test fun overlaySwitchOnlyAffectsCustomExclusionsAndPreservesBundledChoices() {
        val w = world()
        val near = BlockPos(0, 1, 2)
        val ray = EtherwarpRaycast(w) { _, _ -> w }
        fun overlay(rules: BlockExclusions) =
            ray.trace(Vec3(0.5, 1.27, 0.5), Vec3(0.5, 1.27, 10.5), exclusions = rules.forOverlay()).pos
        val hide = BlockExclusions(mapOf("minecraft:stone" to true),
            setOf("minecraft:torch", "minecraft:wall_torch"))
        val show = hide.copy(hideOnOverlay = false)
        assertNull(overlay(hide))
        assertEquals(target, overlay(show))
        assertTrue(show.excludes(Blocks.STONE))
        for (block in listOf(Blocks.TORCH, Blocks.WALL_TORCH)) {
            w.blocks[near] = block.defaultBlockState()
            assertEquals(near, overlay(hide))
            assertEquals(near, overlay(show))
            assertEquals(target, overlay(show.copy(allowedBundled = emptySet())))
        }
    }

    @Test fun frozenEyeComparisonScoresSuccessfulAndMissedUsesBeforeAnySubsequentWorldChange() {
        val w = World()
        val near = BlockPos(0, 1, 3)
        val far = BlockPos(0, 1, 6)
        w.blocks[near] = Blocks.STONE.defaultBlockState()
        w.blocks[far] = Blocks.STONE.defaultBlockState()
        val ray = EtherwarpRaycast(w) { _, _ -> w }
        val start = Vec3(0.5, 2.30, 0.5)
        val end = start.add(0.0, -1.0, 8.0)
        val original = ray.trace(start, end, capture = true)
        assertEquals(near, original.pos)
        val trace = EtherwarpTrace(original.snapshot!!, 1.27)
        val alternate = ray.atEyeHeight(trace, 1.62)
        assertEquals(far, alternate.pos)
        val study = EyeHeightStudy()
        val early = SneakUseTrace.Click(true, false, 0, 8000)
        val low = Vec3(.5, 2.05, 3.5)
        val high = Vec3(.5, 2.05, 6.5)
        fun sample(i: Int) = study.capture(i.toLong(), i, early, "STANDING", low, alternate, .05)
        val hit = sample(1)
        val miss = sample(2)
        w.blocks.remove(far)
        assertEquals("range_end", ray.atEyeHeight(trace, 1.62).reason)
        study.observe(hit, low, null)
        study.observe(miss, high, null)
        study.observe(sample(3), Vec3.ZERO, null)
        study.observe(sample(4), high, "correction")
        study.observe(study.capture(5, 5, early, "STANDING", low, original, .05), low, null)
        sample(6) // No comparable reply arrived.
        assertContains(study.report(), "EARLY captured=6 unpaired=1 BOTH=1 CROUCH_ONLY=1 STAND_ONLY=1 NEITHER=1 INCONCLUSIVE=1")
    }

    @Test fun inconclusiveGeometryIsDistinctFromAStandingRayThatWouldDecline() {
        val w = World()
        val study = EyeHeightStudy()
        val control = SneakUseTrace.Click(true, true, 1, 60000)
        val low = Vec3(.5, 2.05, 3.5)
        val unloaded = EtherwarpRaycast(w) { _, _ -> null }.trace(Vec3.ZERO, low)
        val end = w.ray()
        study.observe(study.capture(1, 1, control, "STANDING", low, unloaded, .05), low, null)
        study.observe(study.capture(2, 2, control, "STANDING", low, end, .05), low, null)
        repeat(20) {
            val unknown = control.copy(positionsSincePress = null, pressAgeUs = null)
            study.observe(study.capture(10L + it, it, unknown, "STANDING", low, null, .05), low, null)
        }
        val report = study.report()
        assertContains(report, "CONTROL captured=2 unpaired=0 BOTH=0 CROUCH_ONLY=1 STAND_ONLY=0 NEITHER=0 INCONCLUSIVE=1")
        assertContains(report, "UNKNOWN_EDGE captured=20")
        assertEquals(14, report.lines().count { it.contains("generation=") })
    }

    @Test fun groundCoverPassesInTheRayAndInLandingClearanceForEveryNativeState() {
        val flower = BlockPos(0, 1, 2)
        for (block in listOf(Blocks.WILDFLOWERS, Blocks.PINK_PETALS, Blocks.LEAF_LITTER)) {
            for (state in block.stateDefinition.possibleStates) {
                val w = world()
                w.blocks[flower] = state
                w.blocks[target.above()] = state
                w.blocks[target.above(2)] = state
                val hit = w.ray()
                assertTrue(hit.succeeded, state.toString())
                assertEquals(target, hit.pos)
                w.blocks.remove(target)
                assertEquals("range_end", w.ray().reason)
            }
        }
    }

    @Test fun recordedFlowerRaysContinueToTheReconstructedSupport() {
        data class Route(val start: Vec3, val yaw: Float, val pitch: Float,
                         val flower: BlockPos, val plant: BlockState, val support: BlockPos)
        val cases = listOf(
            Route(Vec3(.95902, 6.40156, .55308), 224.86415f, 9.003768f,
                BlockPos(24, 1, -23), Blocks.WILDFLOWERS.defaultBlockState(), BlockPos(25, 0, -24)),
            Route(Vec3(.94307, 4.27, .31569), 20.5506f, 9.260969f,
                BlockPos(-6, 1, 18), Blocks.PINK_PETALS.defaultBlockState(), BlockPos(-7, 0, 19)),
            Route(Vec3(.5, 6.05430, .5), 138.31805f, 22.38073f,
                BlockPos(-7, 1, -8), Blocks.WILDFLOWERS.defaultBlockState(), BlockPos(-8, 0, -9))
        )
        for (case in cases) {
            val w = World()
            val end = case.start.add(EtherwarpRaycast.direction(case.yaw, case.pitch).scale(61.0))
            w.blocks[case.support] = Blocks.STONE.defaultBlockState()
            w.blocks[case.flower] = Blocks.STONE.defaultBlockState()
            assertEquals(case.flower, w.ray(case.start, end).pos, "The ray must cross the flower cell first")
            w.blocks[case.flower] = case.plant
            val hit = w.ray(case.start, end)
            assertTrue(hit.succeeded)
            assertEquals(case.support, hit.pos)
            assertEquals(case.support.y + 1, hit.landingFeetY)
        }
    }

    @Test fun integerBoundaryStationaryAxesNeverStall() {
        for (x in listOf(-1.0, 0.0, 1.0)) for (y in listOf(1.0, 1.27)) {
            val w = World(); val pos = BlockPos(x.toInt(), 1, 5)
            w.blocks[pos] = Blocks.STONE.defaultBlockState()
            assertEquals(pos, w.ray(Vec3(x, y, 0.5), Vec3(x, y, 10.5)).pos)
            assertTrue(w.reads < 20)
        }
    }
    @Test fun allAxisDirectionsFindFirstBlock() {
        for (axis in 0..2) for (sign in listOf(-1, 1)) {
            val w = World(); val coord = intArrayOf(0, 0, 0); coord[axis] = 5 * sign
            val pos = BlockPos(coord[0], coord[1], coord[2]); w.blocks[pos] = Blocks.STONE.defaultBlockState()
            val end = DoubleArray(3); end[axis] = 10.0 * sign
            assertEquals(pos, w.ray(Vec3.ZERO, Vec3(end[0], end[1], end[2])).pos)
        }
    }
    @Test fun exactCornerKeepsExistingXFirstTieRule() {
        val w = World(); val pos = BlockPos(1, 0, 0); w.blocks[pos] = Blocks.STONE.defaultBlockState()
        assertEquals(pos, w.ray(Vec3(0.5, 0.5, 0.5), Vec3(3.5, 3.5, 3.5)).pos)
    }
    @Test fun emptyZeroLengthRayStopsImmediately() {
        val w = World(); assertEquals("range_end", w.ray(Vec3.ZERO, Vec3.ZERO).reason); assertEquals(1, w.reads)
    }
    @Test fun rangeEndpointIsIncludedButNextVoxelIsNot() {
        val w = world()
        assertFalse(w.ray(end = Vec3(0.5, 1.27, 4.999)).succeeded)
        assertTrue(w.ray(end = Vec3(0.5, 1.27, 5.0)).succeeded)
    }
    @Test fun unsupportedNonfiniteInputNeverReadsWorld() {
        val w = World(); assertEquals("non_finite", w.ray(end = Vec3(Double.NaN, 0.0, 0.0)).reason)
        assertEquals(0, w.reads)
    }
    @Test fun unloadedChunkStopsBeforeAnyRead() {
        val w = world(); val r = EtherwarpRaycast(w) { _, _ -> null }.trace(Vec3.ZERO, Vec3(0.0, 0.0, 10.0))
        assertEquals("unloaded_chunk", r.reason); assertFalse(r.succeeded); assertEquals(0, w.reads)
    }
    @Test fun supportedMaximumDiagonalFitsEvidenceBudget() {
        val w = World(); val r = w.ray(Vec3.ZERO, Vec3(35.218, 35.218, 35.218))
        assertEquals("range_end", r.reason); assertTrue(w.reads < 110)
        assertTrue(r.details.all { it.length < 1600 }); assertTrue(r.details.size <= 13)
    }
    @Test fun unexpectedLongRayIsBounded() {
        val w = World(); val r = w.ray(end = Vec3(0.5, 1.27, 10000.0))
        assertEquals("step_limit", r.reason); assertEquals(192, w.reads)
    }
    @Test fun feetAndHeadSolidObstructionsRejectFirstTarget() {
        for (pos in listOf(target.above(), target.above(2))) {
            val w = world(); w.blocks[pos] = Blocks.STONE.defaultBlockState()
            val r = w.ray(); assertFalse(r.succeeded); assertEquals(target, r.pos)
            assertContains(r.details.first(), "Clear=false")
        }
    }
    @Test fun comparatorAndRepeaterBlockBothClearanceCells() {
        for (block in listOf(Blocks.COMPARATOR, Blocks.REPEATER)) for (pos in listOf(target.above(), target.above(2))) {
            val w = world(); w.blocks[pos] = block.defaultBlockState()
            assertFalse(w.ray().succeeded, "$block at $pos")
        }
    }
    @Test fun vineSignAndBannerAllowBothClearanceCells() {
        for (block in listOf(Blocks.VINE, Blocks.OAK_SIGN, Blocks.OAK_WALL_SIGN, Blocks.BANNER.white(), Blocks.WALL_BANNER.white())) {
            val w = world(); w.blocks[target.above()] = block.defaultBlockState(); w.blocks[target.above(2)] = block.defaultBlockState()
            assertTrue(w.ray().succeeded, "$block")
        }
    }
    @Test fun hookStopsRayButAllowsClearance() {
        val w = world(); val hook = BlockPos(0, 1, 2); w.blocks[hook] = Blocks.TRIPWIRE_HOOK.defaultBlockState()
        assertEquals(hook, w.ray().pos); assertTrue(w.ray().succeeded)
        w.blocks.remove(hook); w.blocks[target.above()] = Blocks.TRIPWIRE_HOOK.defaultBlockState()
        assertTrue(w.ray().succeeded)
    }
    @Test fun unchangedSkullLadderAndPotStillBlockClearance() {
        for (block in listOf(Blocks.PLAYER_HEAD, Blocks.LADDER, Blocks.FLOWER_POT)) {
            val w = world(); w.blocks[target.above()] = block.defaultBlockState(); assertFalse(w.ray().succeeded)
        }
    }
    @Test fun partialAndTallCollisionLandingHeightIsPreserved() {
        for ((block, y) in listOf(Blocks.STONE_SLAB to 2, Blocks.OAK_FENCE_GATE to 3)) {
            val w = world(); w.blocks[target] = block.defaultBlockState()
            assertEquals(y, w.ray().landingFeetY)
        }
    }
    @Test fun fullPathAndTerminalBlockStateAreRecorded() {
        val w = world()
        w.blocks[target] = Blocks.OAK_FENCE_GATE.defaultBlockState()
        w.blocks[target.above(2)] = Blocks.VINE.defaultBlockState()
        w.blocks[target.above(3)] = Blocks.OAK_WALL_SIGN.defaultBlockState()
        val r = w.ray()
        assertContains(r.details.first(), "hit=minecraft:oak_fence_gate")
        assertContains(r.details.first(), "open=false")
        assertContains(r.details.first(), "feet=minecraft:vine")
        assertContains(r.details.first(), "up=false")
        assertContains(r.details.first(), "head=minecraft:oak_wall_sign")
        assertContains(r.details.first(), "facing=north")
        assertContains(r.details.first(), "collisionTop=1.5")
        assertFalse(r.details.first().contains("java.util.stream"))
        assertTrue(r.details.first().length < 1600)
        assertContains(r.details.first(), "feetClear=true")
        assertContains(r.details.last(), "0,1,5:")
    }
}
