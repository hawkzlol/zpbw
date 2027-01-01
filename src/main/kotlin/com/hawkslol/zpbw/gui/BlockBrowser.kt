package com.hawkslol.zpbw.gui

import com.hawkslol.zpbw.geometry.BlockExclusions
import com.hawkslol.zpbw.geometry.EtherwarpRaycast
import net.minecraft.client.multiplayer.SessionSearchTrees
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.world.item.BlockItem
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.StandingAndWallBlockItem
import net.minecraft.world.level.block.AirBlock
import net.minecraft.world.level.block.Block
import kotlin.math.roundToInt

internal data class BlockEntry(val id: String, val label: String, val bundled: Boolean, val block: Block? = null,
                              val ids: Set<String> = setOf(id)) {
    val icon by lazy { block?.asItem()?.defaultInstance?.takeUnless { it.isEmpty } }

    private fun excluded(settings: BlockExclusions, key: String) =
        if (bundled) key !in settings.allowedBundled else settings.custom[key] == true

    fun active(settings: BlockExclusions): Boolean? {
        if (!bundled && ids.none(settings.custom::containsKey)) return null
        return ids.all { excluded(settings, it) }
    }

    // Older saves could target each placement independently. Preserve that split until edited.
    fun mixed(settings: BlockExclusions) = ids.size > 1 &&
        ids.any { excluded(settings, it) != excluded(settings, id) }

    fun toggle(settings: BlockExclusions): BlockExclusions {
        val enable = active(settings) != true
        if (bundled) {
            val allowed = settings.allowedBundled
            return settings.copy(allowedBundled = if (enable) allowed - ids else allowed + ids)
        }
        return settings.copy(custom = settings.custom + ids.associateWith { enable })
    }

    fun remove(settings: BlockExclusions) =
        if (bundled) settings else settings.copy(custom = settings.custom - ids)
}

internal data class BlockLine(val title: String, val entry: BlockEntry? = null, val count: Int? = null)

internal data class BlockWindow(val query: String = "", val lines: List<BlockLine> = emptyList(),
                                val first: Int = 0, val cursor: Int? = null, val selection: Int? = null) {
    val limit get() = (lines.size - blockRows.size).coerceAtLeast(0)
    fun at(slot: Int) = if (slot in blockRows.indices) lines.getOrNull(first + slot) else null
    fun scrollTo(index: Int) = copy(first = index.coerceIn(0, limit))
    fun thumb(): GuiRect {
        val h = (track.height * blockRows.size / lines.size.coerceAtLeast(blockRows.size)).coerceAtLeast(18)
        return GuiRect(track.x + 2, track.y + (track.height - h) * first / limit.coerceAtLeast(1), 5, h)
    }
    fun dragged(y: Double, grab: Double) = scrollTo(
        ((y - grab - track.y) * limit / (track.height - thumb().height).coerceAtLeast(1)).roundToInt())

    companion object { val track = GuiRect(627, 136, 10, 213) }
}

/** Build on first opening, then search only on edits. Keep registry-only blocks without an item form. */
internal class BlockBrowser(entries: List<BlockEntry>) {
    private val catalog = entries.sortedBy { it.label.lowercase() }
    private val byId = buildMap {
        for (entry in catalog) for (id in entry.ids) put(id, entry)
    }
    private val bundled = catalog.filter { it.bundled }

    fun window(settings: BlockExclusions, query: String = "", trees: SessionSearchTrees? = null): BlockWindow {
        val term = query.trim().lowercase()
        val lines = buildList {
            if (term.isEmpty()) {
                val custom = settings.custom.keys.mapNotNull { id ->
                    val entry = byId[id] ?: BlockEntry(id, id, false)
                    entry.takeUnless { it.bundled }
                }.distinctBy { it.id }
                add(BlockLine("Your exclusions", count = custom.size))
                if (custom.isEmpty()) add(BlockLine("Search above to add a block."))
                custom.asReversed().forEach { add(BlockLine(it.label, it)) }
                add(BlockLine("Bundled with ZPBW.", count = bundled.size))
                bundled.forEach { add(BlockLine(it.label, it)) }
            } else {
                val tags = term.startsWith('#')
                val native = when {
                    trees == null -> emptyList()
                    tags -> trees.creativeTagSearch().search(term.drop(1))
                    else -> trees.creativeNameSearch().search(term)
                }.mapNotNullTo(hashSetOf(), ::creativeBlock)
                val matches = catalog.filter { entry ->
                    entry.block in native || (!tags && (entry.label.contains(term, true) ||
                        entry.ids.any { it.contains(term) || it.substringAfter(':').replace('_', ' ').contains(term) }))
                }.sortedBy { !it.label.startsWith(term, true) }
                add(BlockLine("Search results", count = matches.size))
                if (matches.isEmpty()) add(BlockLine("No matching blocks."))
                matches.forEach { add(BlockLine(it.label, it)) }
            }
        }
        return BlockWindow(query, lines)
    }

    companion object {
        // Creative also returns tools, spawn eggs and other non-block items.
        internal fun creativeBlock(stack: ItemStack): Block? =
            (stack.item as? BlockItem)?.block?.takeUnless { it is AirBlock }

        // Only group native placement variants with the same translation key and ray behavior.
        // Distinct blocks can share a translated display name, or even use the same item.
        private fun representative(block: Block): Block {
            val standing = (block.asItem() as? StandingAndWallBlockItem)?.block ?: return block
            return if (standing.descriptionId == block.descriptionId &&
                EtherwarpRaycast.bundled(standing) == EtherwarpRaycast.bundled(block)) standing else block
        }

        fun fromRegistry(): BlockBrowser {
            fun id(block: Block) = BuiltInRegistries.BLOCK.getKey(block).toString()
            val groups = BuiltInRegistries.BLOCK.filterNot { it is AirBlock }.groupBy(::representative)
            return BlockBrowser(groups.map { (block, variants) ->
                val label = block.name.string.takeUnless { it == block.descriptionId || it.isBlank() }
                    ?: id(block).substringAfter(':').replace('_', ' ').replaceFirstChar { it.uppercase() }
                BlockEntry(id(block), label, EtherwarpRaycast.bundled(block), block, variants.mapTo(linkedSetOf(), ::id))
            })
        }
    }
}
