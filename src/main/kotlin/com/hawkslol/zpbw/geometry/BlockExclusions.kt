package com.hawkslol.zpbw.geometry

import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.resources.Identifier
import net.minecraft.world.level.block.Block

/** Save namespaced IDs so a missing mod or registry reorder cannot change another block's rule. */
data class BlockExclusions(
    val custom: Map<String, Boolean> = emptyMap(),
    val allowedBundled: Set<String> = emptySet(),
    val hideOnOverlay: Boolean = true
) {
    // Hiding is optional only for custom exclusions. Bundled ray choices always apply.
    private val bundledOnly by lazy { BlockExclusions(allowedBundled = allowedBundled) }
    fun forOverlay() = if (hideOnOverlay || custom.isEmpty()) this else bundledOnly

    // Resolve once per settings change. No string lookups or registry scans while raycasting.
    private fun resolve(ids: Collection<String>) = ids.mapNotNullTo(hashSetOf()) { id ->
        Identifier.tryParse(id)?.let { BuiltInRegistries.BLOCK.getOptional(it).orElse(null) }
    }
    private val excluded by lazy { resolve(custom.filterValues { it }.keys) }
    private val allowed by lazy { resolve(allowedBundled) }

    internal fun excludes(block: Block) = custom.isNotEmpty() && block in excluded
    internal fun allowsBundled(block: Block) = allowedBundled.isNotEmpty() && block in allowed

    companion object {
        val DEFAULT = BlockExclusions()
    }
}
