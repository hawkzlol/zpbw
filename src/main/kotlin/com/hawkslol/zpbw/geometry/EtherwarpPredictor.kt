package com.hawkslol.zpbw.geometry

import net.minecraft.client.Minecraft
import net.minecraft.core.BlockPos
import net.minecraft.core.component.DataComponents
import net.minecraft.world.entity.Pose
import net.minecraft.world.item.ItemStack
import net.minecraft.world.phys.Vec3

data class EtherwarpRotationPrediction(
    val succeeded: Boolean,
    val target: BlockPos?,
    val landingFeetPosition: Vec3?,
    val diagnostics: List<String>,
    val trace: EtherwarpTrace? = null,
    val excluded: Boolean = false
)
data class EtherwarpTrace(val ray: EtherwarpRaycast.Snapshot, val eyeHeight: Double)

internal fun EtherwarpRaycast.atEyeHeight(trace: EtherwarpTrace, height: Double): EtherwarpRaycast.Result {
    val shift = height - trace.eyeHeight
    return trace(trace.ray.start.add(0.0, shift, 0.0), trace.ray.end.add(0.0, shift, 0.0), detailed = false)
}

/** Item/source selection remains separate from the testable block ray. Remote parity is unproved. */
object EtherwarpPredictor {
    private val mc get() = Minecraft.getInstance()
    @JvmStatic
    fun predictCurrentEtherwarpForRotation(
        yaw: Float,
        pitch: Float,
        sourceOverride: Vec3? = null,
        requireArmed: Boolean = true,
        countSkips: Boolean = true,
        sneakingOverride: Boolean? = null,
        captureTrace: Boolean = false,
        exclusions: BlockExclusions = BlockExclusions.DEFAULT
    ): EtherwarpRotationPrediction? {
        val player = mc.player ?: return null
        val heldData = heldItemData(player.mainHandItem)
        if (!isEtherwarpItem(heldData)) return null
        val sneaking = sneakingOverride ?: (player.isShiftKeyDown || mc.options.keyShift.isDown)
        if (requireArmed && !sneaking && heldData.id != "ETHERWARP_CONDUIT") return null

        if (heldData.tunedTransmission !in 0..4) return null
        val range = 57.0 + heldData.tunedTransmission
        val position = sourceOverride ?: player.position()
        val eyePose = if (sneaking || player.isCrouching) Pose.CROUCHING else player.pose
        val eyeHeight = player.getDimensions(eyePose).eyeHeight().toDouble()
        val start = position.add(0.0, eyeHeight, 0.0)
        val look = EtherwarpRaycast.direction(yaw, pitch)
        val level = mc.level ?: return null
        val hit = EtherwarpRaycast(level) { x, z -> if (level.hasChunk(x, z)) level.getChunk(x, z) else null }
            .trace(start, start.add(look.scale(range)), captureTrace, detailed = countSkips, exclusions = exclusions)
        val landing = if (hit.succeeded) hit.pos?.let { Vec3(it.x + 0.5, hit.landingFeetY!!.toDouble(), it.z + 0.5) } else null
        val diagnostics = if (!countSkips) emptyList() else {
            val input = "origin=$position anchorOverride=${sourceOverride != null} eye=$eyeHeight bodyEye=${player.eyeHeight} eyePose=$eyePose playerPose=${player.pose} crouching=${player.isCrouching} shift=${player.isShiftKeyDown} keyShift=${mc.options.keyShift.isDown} effectiveSneak=$sneaking override=$sneakingOverride yaw=$yaw pitch=$pitch range=$range direction=double"
            listOf(input) + hit.details
        }
        return EtherwarpRotationPrediction(hit.succeeded, hit.pos, landing, diagnostics,
            hit.snapshot?.let { EtherwarpTrace(it, eyeHeight) }, excluded = hit.reason == "excluded")
    }

    /** Additional read of loaded geometry for the diagnostic comparison at use time. */
    internal fun standingEyeAtUse(trace: EtherwarpTrace): EtherwarpRaycast.Result? {
        val level = mc.level ?: return null
        return EtherwarpRaycast(level) { x, z -> if (level.hasChunk(x, z)) level.getChunk(x, z) else null }
            .atEyeHeight(trace, 1.62)
    }

    /** Failure-only evidence, never an alternative admission/confirmation rule. */
    fun audit(trace: EtherwarpTrace, actual: Vec3): List<String> {
        val level = mc.level ?: return listOf("unavailable=world_missing")
        val ray = EtherwarpRaycast(level) { x,z -> if (level.hasChunk(x,z)) level.getChunk(x,z) else null }
        val changed = ray.changedCells(trace.ray)
        fun resultAt(height: Double): String {
            val result = ray.atEyeHeight(trace, height)
            val feet = result.pos?.takeIf { result.succeeded }?.let { Vec3(it.x+.5,result.landingFeetY!!+.05,it.z+.5) }
            return "$height:${feet ?: result.reason}:matches=${feet?.distanceToSqr(actual)?.let { it<=1e-12 } == true}"
        }
        return listOf("start=${trace.ray.start} end=${trace.ray.end} eye=${trace.eyeHeight} changed=${changed.size} sampled=${trace.ray.cells.size}",
            "eyeHypotheses=${listOf(trace.eyeHeight,1.54,1.62).distinct().joinToString(";", transform=::resultAt)} diagnosticOnly=true") +
            changed.take(8).map { (old,now) -> "cell=${old.pos} before=${old.stateId} now=${now ?: "unloaded"}" }
    }

    private data class HeldData(val id: String?, val hasEthermerge: Boolean, val tunedTransmission: Int)

    /** Null means the attack belongs to vanilla. Conduits can be used without sneaking. */
    internal fun sneakRequired(stack: ItemStack): Boolean? {
        val data = heldItemData(stack)
        if (!isEtherwarpItem(data) || data.tunedTransmission !in 0..4) return null
        return data.id != "ETHERWARP_CONDUIT"
    }

    fun qualifiesForBlockUse(stack: ItemStack, sneaking: Boolean): Boolean {
        val required = sneakRequired(stack) ?: return false
        return !required || sneaking
    }

    private fun heldItemData(stack: ItemStack): HeldData {
        if (stack.isEmpty) return HeldData(null, false, 0)
        val data = stack.get(DataComponents.CUSTOM_DATA)?.copyTag()
        val tag = data?.getCompound("ExtraAttributes")?.orElse(data)
        return HeldData(
            tag?.getStringOr("id", "")?.ifEmpty { null },
            tag?.getIntOr("ethermerge", 0) == 1,
            tag?.getIntOr("tuned_transmission", 0) ?: 0
        )
    }

    private fun isEtherwarpItem(data: HeldData): Boolean = when (data.id) {
        "ASPECT_OF_THE_END", "ASPECT_OF_THE_VOID" -> data.hasEthermerge
        "ETHERWARP_CONDUIT" -> true
        else -> false
    }

}
