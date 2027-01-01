package com.hawkslol.zpbw.geometry

import net.minecraft.core.BlockPos
import net.minecraft.core.Direction
import net.minecraft.core.SectionPos
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.world.level.BlockGetter
import net.minecraft.world.level.block.*
import net.minecraft.world.level.block.piston.PistonHeadBlock
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.phys.Vec3
import kotlin.math.*
import com.hawkslol.zpbw.nativebridge.NativeGameAccess

/** Existing voxel geometry with isolated ray/clearance exceptions and bounded diagnostic output.
 * Block exceptions are supported by NoammAddons PR332's author-reported SkyBlock tests;
 * local fixtures verify these rules, not equivalence to a remote server implementation.
 */
class EtherwarpRaycast(private val level: BlockGetter, private val chunk: (Int, Int) -> BlockGetter?) {
    data class Result(val succeeded: Boolean, val pos: BlockPos?, val landingFeetY: Int?,
                      val reason: String, val details: List<String>, val snapshot: Snapshot? = null)
    data class Cell(val pos: BlockPos, val stateId: Int)
    data class Snapshot(val start: Vec3, val end: Vec3, val cells: List<Cell>)
    companion object {
        private const val PASSABLE = 1
        private const val BLOCKS_FEET = 2

        /** Bukkit-style server ability direction. Native lookAngle uses a float sine
         * table; its millimetre error can select an adjacent voxel at a grazing edge. */
        fun direction(yaw: Float, pitch: Float): Vec3 {
            val y = Math.toRadians(yaw.toDouble())
            val p = Math.toRadians(pitch.toDouble())
            val horizontal = cos(p)
            return Vec3(-sin(y) * horizontal, -sin(p), cos(y) * horizontal)
        }

        /** Air is structural. Only the non-air blocks the native prediction ray skips are editable. */
        internal fun bundled(block: Block) = block !is AirBlock &&
            etherwarpBlockFlags[Block.getId(block.defaultBlockState())] and PASSABLE != 0

        private val etherwarpBlockFlags: IntArray by lazy {
            IntArray(Block.BLOCK_STATE_REGISTRY.size()).apply {
                Block.BLOCK_STATE_REGISTRY.forEach { state ->
                    val block = state.block
                    val passable = when (block) {
                        Blocks.PINK_PETALS, Blocks.WILDFLOWERS, Blocks.LEAF_LITTER -> true
                        is AirBlock,
                        is FlowerBlock, is TallGrassBlock, is BushBlock, is TallFlowerBlock, is ShortDryGrassBlock,
                        is TorchBlock, is RedstoneTorchBlock,
                        is TripWireBlock,
                        is RailBlock, is FireBlock, is VineBlock, is LiquidBlock, is SaplingBlock,
                        is CropBlock, is StemBlock, is SeagrassBlock, is TallSeagrassBlock, is SugarCaneBlock,
                        is MushroomBlock, is NetherWartBlock,
                        is ComparatorBlock, is RepeaterBlock,
                        is SmallDripleafBlock, is BigDripleafStemBlock, is DoublePlantBlock, is LeverBlock,
                        is SnowLayerBlock, is BubbleColumnBlock, is GrowingPlantBlock, is PistonHeadBlock,
                        is DryVegetationBlock, is ButtonBlock, is LanternBlock,
                        is SkullBlock, is WallSkullBlock, is LadderBlock, is FlowerPotBlock, is WebBlock,
                        is NetherPortalBlock -> true
                        else -> NativeGameAccess.redstoneWire(block)
                    }
                    val blocksFeet = block is SkullBlock || block is WallSkullBlock ||
                        block is FlowerPotBlock || block is LadderBlock ||
                        block is ComparatorBlock || block is RepeaterBlock
                    var flags = 0
                    if (passable) flags = flags or PASSABLE
                    if (blocksFeet) flags = flags or BLOCKS_FEET
                    this[Block.getId(state)] = flags
                }
            }
        }

    }

    private fun flags(state: BlockState) = etherwarpBlockFlags[Block.getId(state)]
    private fun clear(state: BlockState): Boolean {
        val block = state.block
        // These stop the ray but do not obstruct the destination's feet/head space.
        if (block is SignBlock || block is BannerBlock || block is WallBannerBlock || block is TripWireHookBlock)
            return true
        return flags(state) and (PASSABLE or BLOCKS_FEET) == PASSABLE
    }

    /** Read-only, bounded comparison; an unloaded cell stays unavailable, never loads a chunk. */
    fun changedCells(snapshot: Snapshot): List<Pair<Cell, Int?>> = snapshot.cells.mapNotNull { cell ->
        val view = chunk(SectionPos.blockToSectionCoord(cell.pos.x), SectionPos.blockToSectionCoord(cell.pos.z))
        val current = view?.getBlockState(cell.pos)?.let(Block::getId)
        if (current == cell.stateId) null else cell to current
    }

    fun trace(start: Vec3, end: Vec3, capture: Boolean = false, detailed: Boolean = true,
              exclusions: BlockExclusions = BlockExclusions.DEFAULT): Result {
        val path = if (detailed) ArrayList<String>() else null
        val cells = if (capture) ArrayList<Cell>() else null
        fun finish(ok: Boolean, pos: BlockPos?, y: Int?, reason: String, detail: String = ""): Result =
            Result(ok, pos, y, reason, path?.let { visited ->
                listOf("reason=$reason visited=${visited.size} target=$pos feetY=$y $detail") +
                    visited.chunked(16).mapIndexed { index, part -> "pathPart=$index cells=${part.joinToString(";")}" }
            } ?: emptyList(),
                cells?.let { Snapshot(start, end, it.toList()) })
        if (!listOf(start.x, start.y, start.z, end.x, end.y, end.z).all { it.isFinite() })
            return finish(false, null, null, "non_finite")
        var x = floor(start.x).toInt()
        var y = floor(start.y).toInt()
        var z = floor(start.z).toInt()
        val endX = floor(end.x).toInt()
        val endY = floor(end.y).toInt()
        val endZ = floor(end.z).toInt()
        val dx = end.x - start.x
        val dy = end.y - start.y
        val dz = end.z - start.z
        val sx = sign(dx).toInt()
        val sy = sign(dy).toInt()
        val sz = sign(dz).toInt()
        // A stationary axis must never win a boundary comparison, even at an integer origin.
        val tx = if (sx == 0) Double.POSITIVE_INFINITY else abs(1.0 / dx)
        val ty = if (sy == 0) Double.POSITIVE_INFINITY else abs(1.0 / dy)
        val tz = if (sz == 0) Double.POSITIVE_INFINITY else abs(1.0 / dz)
        var mx = if (sx == 0) Double.POSITIVE_INFINITY else abs((x + max(sx, 0) - start.x) * (1.0 / dx))
        var my = if (sy == 0) Double.POSITIVE_INFINITY else abs((y + max(sy, 0) - start.y) * (1.0 / dy))
        var mz = if (sz == 0) Double.POSITIVE_INFINITY else abs((z + max(sz, 0) - start.z) * (1.0 / dz))
        // A supported <=61 block ray crosses at most 109 cells. Bound evidence even for invalid callers.
        repeat(192) {
            val pos = BlockPos(x, y, z)
            val view = chunk(SectionPos.blockToSectionCoord(x), SectionPos.blockToSectionCoord(z))
                ?: return finish(false, pos, null, "unloaded_chunk")
            val state = view.getBlockState(pos)
            cells?.add(Cell(pos, Block.getId(state)))
            val flags = flags(state)
            path?.add("$x,$y,$z:${Block.getId(state)}:$flags")
            // User exclusions stop at the first solid hit. Never see through a wall or
            // change the separate rules for the space occupied by the player.
            val solid = flags and PASSABLE == 0
            if (solid && exclusions.excludes(state.block)) return finish(false, null, null, "excluded")
            if (solid || (!state.isAir && exclusions.allowsBundled(state.block))) {
                val top = state.getCollisionShape(level, pos).max(Direction.Axis.Y)
                val baseY = pos.y + max(1, ceil(top).toInt())
                val feet = view.getBlockState(BlockPos(x, baseY, z))
                val head = view.getBlockState(BlockPos(x, baseY + 1, z))
                cells?.add(Cell(BlockPos(x, baseY, z), Block.getId(feet)))
                cells?.add(Cell(BlockPos(x, baseY + 1, z), Block.getId(head)))
                val feetClear = clear(feet)
                val headClear = clear(head)
                fun describe(s: BlockState) = "${BuiltInRegistries.BLOCK.getKey(s.block)}#${Block.getId(s)}:$s"
                val detail = if (detailed) "hit=${describe(state)} collisionTop=$top feet=${describe(feet)} feetClear=$feetClear head=${describe(head)} headClear=$headClear" else ""
                return finish(feetClear && headClear, pos, baseY,
                    if (!feetClear) "blocked_feet" else if (!headClear) "blocked_head" else "landing", detail)
            }
            if (x == endX && y == endY && z == endZ) return finish(false, null, null, "range_end")
            // Preserve the established X/Y/Z tie order; no corner-rule change in this pass.
            when {
                mx <= my && mx <= mz -> { mx += tx; x += sx }
                my <= mz -> { my += ty; y += sy }
                else -> { mz += tz; z += sz }
            }
        }
        return finish(false, null, null, "step_limit")
    }
}
