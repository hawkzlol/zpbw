package com.hawkslol.zpbw

import com.hawkslol.zpbw.geometry.BlockExclusions
import com.hawkslol.zpbw.geometry.EtherwarpRaycast
import com.hawkslol.zpbw.gui.*
import com.hawkslol.zpbw.nativebridge.NativeIdentity
import net.minecraft.SharedConstants
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.server.Bootstrap
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.Blocks
import java.awt.image.BufferedImage
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO
import kotlin.test.*

class BlockExclusionsTest {
    companion object {
        init { SharedConstants.tryDetectVersion(); Bootstrap.bootStrap() }
        private val browser by lazy { BlockBrowser.fromRegistry() }
    }

    private val defaults = BlockExclusions.DEFAULT
    private val values = ClickGuiValues(true, false, 3, 8)
    private fun entries(query: String) = browser.window(defaults, query).lines.mapNotNull { it.entry }

    @Test fun creativeSearchOnlyAcceptsBlocks() {
        for (item in listOf(Items.ZOMBIE_SPAWN_EGG, Items.DIAMOND_PICKAXE, Items.ARROW, Items.AIR))
            assertNull(BlockBrowser.creativeBlock(item.defaultInstance))
        assertSame(Blocks.DRAGON_EGG, BlockBrowser.creativeBlock(Items.DRAGON_EGG.defaultInstance))
        assertTrue(entries("spawn egg").isEmpty())
        assertTrue(entries("diamond_pickaxe").isEmpty())
        val hits = entries("GrAs").map { it.id }
        assertContains(hits, "minecraft:grass_block")
        assertContains(hits, "minecraft:short_grass")
        assertTrue(hits.any { "dry" in it && "grass" in it })
        assertEquals(hits.distinct(), hits)
        assertEquals("minecraft:grass_block", entries("minecraft:grass_block").single().id)
    }

    @Test fun bundledListMirrorsNativeRulesAndCannotBeRemoved() {
        val rows = browser.window(defaults).lines.mapNotNull { it.entry }
        val bundled = BuiltInRegistries.BLOCK.filter(EtherwarpRaycast::bundled)
        val ids = rows.flatMap { it.ids }
        assertEquals(bundled.map { BuiltInRegistries.BLOCK.getKey(it).toString() }.sorted(), ids.sorted())
        assertEquals(rows.size, rows.distinctBy { it.label }.size)
        assertFalse(rows.any { it.block == Blocks.AIR })
        assertTrue(rows.isNotEmpty())
        for (row in rows) {
            assertEquals(true, row.active(defaults))
            assertEquals(false, row.active(row.toggle(defaults)))
            assertEquals(defaults, row.toggle(row.toggle(defaults)))
            assertSame(defaults, row.remove(defaults))
        }
    }

    @Test fun pairedPlacementsHaveOneSwitchAndBothIdsAreSearchable() {
        for ((floor, wall) in listOf("torch" to "wall_torch",
            "wither_skeleton_skull" to "wither_skeleton_wall_skull", "zombie_head" to "zombie_wall_head")) {
            // Prefix search for "minecraft:torch" also finds torchflowers.
            val row = entries("minecraft:$floor").single { "minecraft:$floor" in it.ids }
            assertEquals(setOf("minecraft:$floor", "minecraft:$wall"), row.ids)
            assertEquals(row, entries("minecraft:$wall").single())
            assertEquals(1, entries(row.label).count { it.label == row.label })
            assertTrue(row.bundled)
            val allowed = row.toggle(defaults)
            assertEquals(row.ids, allowed.allowedBundled)
            assertEquals(defaults, row.toggle(allowed))
        }
        // Sharing an item alone does not make two differently named blocks interchangeable.
        assertNotEquals(entries("minecraft:tube_coral_fan").single(), entries("minecraft:tube_coral_wall_fan").single())
    }

    @Test fun mixedPlacementPreferencesRemainSeparateUntilTheUserEditsTheGroup() {
        val split = BlockExclusions(mapOf("minecraft:oak_wall_sign" to true), setOf("minecraft:wall_torch"))
        val rows = browser.window(split).lines.mapNotNull { it.entry }
        val torch = rows.single { it.id == "minecraft:torch" }
        val sign = rows.single { !it.bundled }
        assertTrue(sign.mixed(split))
        assertTrue(torch.mixed(split))
        assertEquals(setOf("minecraft:oak_wall_sign"), split.custom.keys)
        assertFalse(split.excludes(Blocks.OAK_SIGN))
        assertTrue(split.excludes(Blocks.OAK_WALL_SIGN))
        val unified = torch.toggle(sign.toggle(split))
        assertFalse(sign.mixed(unified))
        assertFalse(torch.mixed(unified))
        assertTrue(unified.excludes(Blocks.OAK_SIGN))
        assertTrue(unified.excludes(Blocks.OAK_WALL_SIGN))
        assertEquals(1, browser.window(unified).lines.count { it.entry == sign })
        assertEquals(defaults, sign.remove(unified))
    }

    @Test fun saveReloadToggleRemoveAndPreserveOtherSettings() {
        val dir = Files.createTempDirectory("block-prefs")
        val store = ZpbwSettingsStore(dir)
        Files.writeString(store.path, """{"firstInstall":false,"timeoutTicks":8,"chainMax":3,"future":42}""")
        val initial = store.load()
        assertEquals(defaults, initial.blockExclusions)
        val stone = entries("stone").first { it.block == Blocks.STONE }
        val grass = entries("grass").first { it.block == Blocks.GRASS_BLOCK }
        val torch = entries("torch").first { it.block == Blocks.TORCH }
        val first = stone.toggle(defaults)
        assertEquals(true, stone.active(first))
        val options = torch.toggle(grass.toggle(stone.toggle(first))).copy(hideOnOverlay = false)
        store.saveStrict(initial.copy(blockExclusions = options))
        val loaded = ZpbwSettingsStore(dir).load()
        assertEquals(options, loaded.blockExclusions)
        assertEquals(false, stone.active(loaded.blockExclusions))
        assertEquals(true, grass.active(loaded.blockExclusions))
        assertEquals(false, torch.active(loaded.blockExclusions))
        assertEquals(2, loaded.blockExclusions.custom.size)
        assertEquals(false, loaded.blockExclusions.hideOnOverlay)
        store.saveStrict(loaded.copy(blockExclusions = stone.remove(options)))
        assertNull(stone.active(store.load().blockExclusions))
        assertContains(Files.readString(store.path), "\"future\": 42")
        Files.delete(store.path)
        Files.delete(dir)
    }

    @Test fun onlyCustomRowsHaveAMinusAndAllRowsCanBeReached() {
        val custom = BlockExclusions(mapOf("minecraft:stone" to true))
        val controls = values.copy(blockExclusions = custom)
        val window = browser.window(custom)
        assertEquals("Your exclusions", window.at(0)?.title)
        assertEquals("Bundled with ZPBW.", window.at(2)?.title)
        assertTrue(window.limit > 0)
        assertEquals(window.limit, window.dragged(1000.0, 0.0).first)
        assertEquals(0, window.dragged(-1000.0, 0.0).first)
        for (offset in 0..window.limit) {
            val visible = window.scrollTo(offset)
            val picker = GuiPicker(blocks = visible)
            val actions = availableActions(GuiPage.BLOCKS, controls, picker)
            for (slot in blockRows.indices) {
                val entry = visible.at(slot)?.entry
                assertEquals(entry != null, blockRows[slot] in actions)
                val row = blockRowBounds[slot]
                val toggle = blockRows[slot].bounds
                val remove = blockRemovals[slot].bounds
                assertTrue(remove.right < toggle.x)
                assertEquals(row.right - 8, toggle.right)
                if (entry != null) {
                    fun hit(x: Int) = actionAt(GuiPage.BLOCKS, controls, x.toDouble(), row.y + 14.0, picker)
                    assertEquals(blockRows[slot], hit(toggle.right - 2))
                    assertEquals(blockRows[slot], hit(row.x + 12))
                    assertEquals(if (entry.bundled) blockRows[slot] else blockRemovals[slot], hit(remove.x + 13))
                }
                assertEquals(entry != null && !entry.bundled, blockRemovals[slot] in actions)
                for (action in listOf(blockRows[slot], blockRemovals[slot]).filter { it in actions }) {
                    val r = action.bounds
                    assertEquals(action, actionAt(GuiPage.BLOCKS, controls, r.x + 4.0, r.y + 5.0, picker))
                }
            }
        }
    }

    @Test fun disabledCopyButtonIsDimmedAndInertOnEveryPage() {
        val off = values.copy(allowDebugLogging = false)
        for (page in GuiPage.entries) {
            assertFalse(GuiAction.COPY_LOGS in availableActions(page, off))
            assertNull(actionAt(page, off, 540.0, 380.0))
        }
        val image = BufferedImage(1280, 800, BufferedImage.TYPE_INT_ARGB)
        fun footer(state: ClickGuiValues): IntArray {
            ClickGuiRaster.paint(image, ClickGuiFrame(GuiPage.GENERAL, state, "1.0.7"))
            return image.getRGB(964, 730, 284, 52, null, 0, 284)
        }
        fun brightest(pixels: IntArray) = pixels.maxOf { it ushr 16 and 255 }
        assertTrue(brightest(footer(off)) < brightest(footer(values)))
        image.flush()
    }

    @Test fun focusedSearchSharesSoundFieldCornersAndCaret() {
        val image = BufferedImage(1280, 800, BufferedImage.TYPE_INT_ARGB)
        val window = browser.window(defaults, "gras").copy(cursor = 4, selection = 4)
        fun field(page: GuiPage, action: GuiAction, picker: GuiPicker): IntArray {
            ClickGuiRaster.paint(image, ClickGuiFrame(page, values, "1.0.7", focus = action, picker = picker))
            return image.getRGB(302, 202, 220, 52, null, 0, 220)
        }
        val sound = field(GuiPage.SOUND_PICKER, GuiAction.SOUND_SEARCH,
            GuiPicker(search = "gras", searchCursor = 4, searchSelection = 4))
        val blocks = field(GuiPage.BLOCKS, GuiAction.BLOCK_SEARCH, GuiPicker(blocks = window))
        assertContentEquals(sound, blocks)
        image.flush()
    }

    @Test fun overlayHelpWorksOverBothLabelAndSwitchAndWithKeyboardFocus() {
        val action = GuiAction.BLOCK_OVERLAY
        val picker = GuiPicker(blocks = browser.window(defaults))
        for (x in listOf(489.0, 601.0))
            assertEquals(action, actionAt(GuiPage.BLOCKS, values, x, 114.0, picker))
        val image = BufferedImage(1280, 800, BufferedImage.TYPE_INT_ARGB)
        val frame = ClickGuiFrame(GuiPage.BLOCKS, values, "1.0.7", picker = picker)
        fun tooltip(state: ClickGuiFrame): IntArray {
            ClickGuiRaster.paint(image, state)
            return image.getRGB(636, 266, 612, 140, null, 0, 612)
        }
        val plain = tooltip(frame)
        val hovered = tooltip(frame.copy(hover = action))
        assertFalse(plain.contentEquals(hovered))
        assertContentEquals(hovered, tooltip(frame.copy(focus = action)))
        image.flush()
    }

    @Test fun renderBrowsingAndSearchStates() {
        val settings = BlockExclusions(linkedMapOf("minecraft:stone" to false, "minecraft:grass_block" to true))
        val output = System.getenv("ZPBW_CLICKGUI_PREVIEW")?.let { Files.createDirectories(Path.of(it, "mc${NativeIdentity.TARGET}")) }
        val image = BufferedImage(1280, 800, BufferedImage.TYPE_INT_ARGB)
        for ((name, window) in listOf("browse" to browser.window(settings),
            "search" to browser.window(defaults, "gras").copy(cursor = 4, selection = 4),
            "empty" to browser.window(defaults).copy(cursor = 0, selection = 0),
            "overlay-help" to browser.window(defaults), "torch" to browser.window(defaults, "torch"))) {
            val prefs = if (name == "browse") settings else defaults
            ClickGuiRaster.paint(image, ClickGuiFrame(GuiPage.BLOCKS, values.copy(allowDebugLogging = false,
                blockExclusions = prefs), "1.0.7", picker = GuiPicker(blocks = window),
                hover = GuiAction.BLOCK_OVERLAY.takeIf { name == "overlay-help" },
                focus = GuiAction.BLOCK_SEARCH.takeIf { window.cursor != null }))
            // Keep the full category label inside the selected sidebar background.
            for (x in 258..272) for (y in 405..452)
                assertTrue((image.getRGB(x, y) ushr 16 and 255) < 160, "Sidebar label overflow at $x,$y")
            output?.let { ImageIO.write(image, "png", it.resolve("blocks-$name.png").toFile()) }
        }
        image.flush()
    }
}
