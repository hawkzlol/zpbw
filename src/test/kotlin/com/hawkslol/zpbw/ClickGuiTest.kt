package com.hawkslol.zpbw

import com.google.gson.JsonParser
import com.hawkslol.zpbw.gui.*
import com.hawkslol.zpbw.nativebridge.NativeIdentity
import com.hawkslol.zpbw.overlay.EtherwarpSoundTiming
import java.awt.Color
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.test.*

class ClickGuiTest {
    @Test fun movingWarpLabelsFitBesideTheHelpBadge() {
        val graphics = BufferedImage(640, 400, BufferedImage.TYPE_INT_ARGB).createGraphics()
        try {
            val font = resource("font/barlow-semibold.ttf").use { java.awt.Font.createFont(java.awt.Font.TRUETYPE_FONT, it) }
            fun width(text: String, size: Float) = font.deriveFont(size).getStringBounds(text, graphics.fontRenderContext).width
            assertTrue(ClickGuiViewport.SIDEBAR_WIDTH + 13 + width("Etherwarps While Moving", 16f) + 5 <= GuiAction.MOVING_CHAINS_HELP.bounds.x)
            for (mode in MovingChainMode.entries) assertTrue(width(mode.label, 15f) + 14 < GuiAction.MOVING_CHAINS.bounds.width)
        } finally { graphics.dispose() }
    }

    private val resolutions = listOf(1920 to 1080, 2560 to 1440, 3440 to 1440, 3840 to 2160)
    private val values = ClickGuiValues(enabled = true, noSneakDelay = false, chainMax = 4, timeoutTicks = 19)

    @Test fun soundPreviewRequiresEitherTheSavedSoundOrTheFallback() {
        val saved = values.overlay.copy(soundId = "minecraft:entity.enderman.teleport")
        val available = values.copy(overlay = saved, resolvedSoundId = saved.soundId)
        val fallback = available.copy(resolvedSoundId = values.overlay.soundId)
        val missing = available.copy(resolvedSoundId = null)
        assertFalse(available.soundUnavailable)
        assertTrue(fallback.soundUnavailable)
        assertTrue(missing.soundUnavailable)
        for (state in listOf(available, fallback, missing)) {
            assertEquals(saved, state.overlay)
            val actions = availableActions(GuiPage.SOUND, state)
            assertTrue(GuiAction.PICK_SOUND in actions)
            val preview = GuiAction.PREVIEW_SOUND
            assertEquals(state.resolvedSoundId != null, preview in actions)
            assertEquals(preview.takeIf { it in actions }, actionAt(GuiPage.SOUND, state, 300.0, 230.0))
        }
    }

    @Test fun fallbackIsMarkedWithoutSelectingItAndTheSavedChoiceCanReturn() {
        val preferred = "minecraft:entity.enderman.teleport"
        val default = values.overlay.soundId
        val available = values.copy(overlay = values.overlay.copy(soundId = preferred, customSound = true),
            resolvedSoundId = preferred)
        val fallback = available.copy(resolvedSoundId = default)
        val missing = available.copy(resolvedSoundId = null)
        val picker = GuiPicker(sounds = listOf(default, "minecraft:block.note_block.pling"))
        val image = BufferedImage(1280, 800, BufferedImage.TYPE_INT_ARGB)
        val output = System.getenv("ZPBW_CLICKGUI_PREVIEW")?.let { Path.of(it, "mc${NativeIdentity.TARGET}") }
        fun render(name: String, page: GuiPage, state: ClickGuiValues, model: GuiPicker = picker) {
            ClickGuiRaster.paint(image, ClickGuiFrame(page, state, "1.0.7", picker = model))
            if (output != null) {
                Files.createDirectories(output)
                ImageIO.write(image, "png", output.resolve("sound-$name.png").toFile())
            }
        }
        fun rowColor(row: Int) = image.getRGB(308, (soundRows[row].bounds.y + 10) * 2)
        render("fallback-picker", GuiPage.SOUND_PICKER, fallback)
        assertEquals(rowColor(1), rowColor(0), "The fallback row must not have the selected background")
        val tag = image.getRGB(950, 278, 125, 36, null, 0, 125)
        render("restored-picker", GuiPage.SOUND_PICKER, available,
            picker.copy(sounds = listOf(default, preferred)))
        assertNotEquals(rowColor(1), rowColor(0))
        assertFalse(tag.contentEquals(image.getRGB(950, 278, 125, 36, null, 0, 125)))
        render("fallback", GuiPage.SOUND, fallback)
        val controls = image.getRGB(520, 432, 726, 60, null, 0, 726)
        render("missing", GuiPage.SOUND, missing)
        assertFalse(controls.contentEquals(image.getRGB(520, 432, 726, 60, null, 0, 726)))
        render("long-id", GuiPage.SOUND_PICKER, missing.copy(
            overlay = missing.overlay.copy(soundId = "minecraft:" + "w".repeat(118))), GuiPicker())
        assertTrue((304..1246).any { image.getRGB(it, 159) == 0xFF493B34.toInt() })
        assertEquals(image.getRGB(280, 159), image.getRGB(1252, 159))
    }

    @Test fun fallbackPreviewShowsStopForTheActualPreviewId() {
        val fallback = values.copy(overlay = values.overlay.copy(soundId = "minecraft:entity.enderman.teleport"),
            resolvedSoundId = values.overlay.soundId)
        val image = BufferedImage(1280, 800, BufferedImage.TYPE_INT_ARGB)
        fun button(id: String?): IntArray {
            ClickGuiRaster.paint(image, ClickGuiFrame(GuiPage.SOUND, fallback, "1.0.7",
                picker = GuiPicker(previewSound = id)))
            val rect = GuiAction.PREVIEW_SOUND.bounds
            return image.getRGB(rect.x * 2, rect.y * 2, rect.width * 2, rect.height * 2, null, 0, rect.width * 2)
        }
        val idle = button(null)
        assertContentEquals(idle, button(fallback.overlay.soundId))
        assertFalse(idle.contentEquals(button(fallback.resolvedSoundId)))
    }

    @Test fun exportResultsFitBesideTheCopyButton() {
        val image = BufferedImage(1280, 800, BufferedImage.TYPE_INT_ARGB)
        val font = resource("font/barlow-regular.ttf").use { java.awt.Font.createFont(java.awt.Font.TRUETYPE_FONT, it) }
            .deriveFont(12f)
        val context = java.awt.font.FontRenderContext(null, true, true)
        for (copied in listOf(true, false)) for (saved in listOf(true, false)) {
            val result = LogExportResult(copied, if (saved) Path.of(ClipboardReport.RELATIVE_PATH) else null)
            val width = font.getStringBounds(result.notice, context).width
            assertTrue(ClickGuiViewport.SIDEBAR_WIDTH + 13 + width + 8 < GuiAction.COPY_LOGS.bounds.x)
        }
        System.getenv("ZPBW_CLICKGUI_PREVIEW")?.let {
            val output = Path.of(it, "mc${NativeIdentity.TARGET}")
            Files.createDirectories(output)
            val result = LogExportResult(true, null)
            ClickGuiRaster.paint(image, ClickGuiFrame(GuiPage.GENERAL, values, "1.0.7",
                notice = result.notice, warning = result.warning))
            ImageIO.write(image, "png", output.resolve("export-file-warning.png").toFile())
        }
    }

    @Test fun configWarningStaysInTheHeaderOnEveryPageEvenWithAFooterNotice() {
        val plain = BufferedImage(1280, 800, BufferedImage.TYPE_INT_ARGB)
        val warned = BufferedImage(1280, 800, BufferedImage.TYPE_INT_ARGB)
        val output = System.getenv("ZPBW_CLICKGUI_PREVIEW")?.let { Path.of(it, "mc${NativeIdentity.TARGET}") }
        for (page in GuiPage.entries) {
            val frame = ClickGuiFrame(page, values, "1.0.7", notice = "Could not save Etherwarp settings.", warning = true)
            ClickGuiRaster.paint(plain, frame)
            ClickGuiRaster.paint(warned, frame.copy(values = values.copy(configLoadFailed = true)))
            var title = false
            var recovery = false
            for (y in 0 until plain.height) for (x in 0 until plain.width) {
                if (plain.getRGB(x, y) == warned.getRGB(x, y)) continue
                assertTrue(x / 2 in ClickGuiViewport.SIDEBAR_WIDTH until GuiAction.CLOSE.bounds.x && y / 2 in 2..35)
                if (x > 360 && y < 36) title = true
                if (x > 360 && y > 38) recovery = true
            }
            assertTrue(title && recovery)
            if (output != null && page == GuiPage.GENERAL) {
                Files.createDirectories(output)
                ImageIO.write(warned, "png", output.resolve("config-warning.png").toFile())
            }
        }
    }

    @Test fun movingWarpPreferenceAndHelpAreIndependentlyReachable() {
        for (action in listOf(GuiAction.MOVING_CHAINS, GuiAction.MOVING_CHAINS_HELP)) {
            val rect = action.bounds
            val offset = SettingsPane(GuiPage.BLINKWARP, availableActions(GuiPage.BLINKWARP, values)).reveal(action, 0)
            assertEquals(action, actionAt(GuiPage.BLINKWARP, values, rect.x + rect.width / 2.0, rect.y + rect.height / 2.0 - offset, scroll = offset))
            assertFalse(action in availableActions(GuiPage.GENERAL, values))
        }
    }

    @Test fun wholeWordsAndPrefixesTakePriorityOverInteriorMatches() {
        val sapling = "minecraft:block.bamboo_sapling.break"
        val pling = "minecraft:block.note_block.pling"
        val catalog = listOf(sapling, "minecraft:block.cherry_sapling.hit", pling)
        for (query in listOf("pling", "pLi")) {
            assertEquals(listOf(pling) + catalog.take(2), searchSounds(catalog, query))
        }
        assertEquals(listOf(pling), searchSounds(catalog, "NOTE BLOCK pling"))
        assertEquals(listOf(pling), searchSounds(catalog, "minecraft:block.note_block.pling"))
        assertEquals(catalog.take(2), searchSounds(catalog, "apling"))
        assertEquals(catalog, searchSounds(catalog, ""))
        assertTrue(searchSounds(catalog, "missing").isEmpty())
    }

    @Test fun framebufferBoundsAndEveryHitTargetStayFixedAcrossGuiScales() {
        for ((width, height) in resolutions + (854 to 480)) {
            val native = ClickGuiViewport(width, height, width, height)
            for (scale in 1..(height / 240)) {
                val guiWidth = (width + scale - 1) / scale
                val guiHeight = (height + scale - 1) / scale
                val viewport = ClickGuiViewport(width, height, guiWidth, guiHeight)
                val message = "${width}×$height at GUI scale $scale"
                assertEquals(native.left, viewport.left * width / guiWidth, 1e-8, message)
                assertEquals(native.top, viewport.top * height / guiHeight, 1e-8, message)
                assertEquals(native.scaleX, viewport.scaleX * width / guiWidth, 1e-8, message)
                assertEquals(native.scaleY, viewport.scaleY * height / guiHeight, 1e-8, message)
                assertTrue(native.left > 0 && native.top > 0, message)
                for (page in GuiPage.entries) {
                    val picker = GuiPicker(sounds = List(6) { "minecraft:test.sound_$it" }, soundPage = 1, soundPages = 3)
                    val actions = availableActions(page, values, picker)
                    val pane = SettingsPane(page, actions)
                    for (action in actions) {
                        val rect = action.bounds
                        val offset = pane.reveal(action, 0)
                        val rawX = native.left + native.scaleX * (rect.x + rect.width / 2.0)
                        val rawY = native.top + native.scaleY * (rect.y + rect.height / 2.0 - offset)
                        val x = viewport.x(rawX * guiWidth / width)
                        val y = viewport.y(rawY * guiHeight / height)
                        assertEquals(action, actionAt(page, values, x, y, picker, offset), message)
                        assertEquals(1, actions.count { if (it.inPane) pane.clip.contains(x,y) && it.bounds.contains(x,y + offset)
                            else it.bounds.contains(x,y) }, message)
                    }
                }
            }
        }
    }

    @Test fun scrolledPaneClipsPaintAndInputAndLeavesChromeFixed() {
        val page = GuiPage.OVERLAY
        val pane = SettingsPane(page, availableActions(page, values))
        val limit = pane.limit
        assertTrue(limit > 0)
        val bar = pane.thumb(0)
        assertEquals(0.0, pane.dragOffset(-100.0, 0.0))
        assertEquals(limit.toDouble(), pane.dragOffset(pane.track.bottom.toDouble(), 0.0))
        assertEquals(pane.track.bottom, pane.thumb(limit).bottom)
        assertTrue(bar.height < pane.track.height)
        val target = GuiAction.FULL_BLOCK.bounds
        val x = target.x + target.width / 2.0
        val y = target.y + target.height / 2.0
        assertNotEquals(GuiAction.FULL_BLOCK, pane.hit(x, y, 0))
        assertEquals(GuiAction.FULL_BLOCK, pane.hit(x, y - limit, limit))
        assertEquals(GuiAction.COPY_LOGS, pane.hit(570.0, 377.0, limit))
        val before = BufferedImage(640,400,BufferedImage.TYPE_INT_ARGB)
        val after = BufferedImage(640,400,BufferedImage.TYPE_INT_ARGB)
        val frame = ClickGuiFrame(page, values, "test")
        ClickGuiRaster.paint(before,frame)
        ClickGuiRaster.paint(after,frame.copy(scroll = limit))
        for (rect in listOf(GuiRect(0,0,640,pane.clip.y), GuiRect(0,357,640,43), GuiRect(0,93,137,264))) {
            assertContentEquals(before.getRGB(rect.x,rect.y,rect.width,rect.height,null,0,rect.width),
                after.getRGB(rect.x,rect.y,rect.width,rect.height,null,0,rect.width))
        }
        assertNotEquals(before.getRGB(600,(y-limit).toInt()),after.getRGB(600,(y-limit).toInt()))
        assertEquals(0, SettingsPane(GuiPage.NO_SNEAK_DELAY, availableActions(GuiPage.NO_SNEAK_DELAY, values)).limit)
    }

    @Test fun limitsAndInactivePagesHaveNoLiveHitTargets() {
        val upper = values.copy(chainMax = 5, timeoutTicks = 20)
        val lower = values.copy(chainMax = 1, timeoutTicks = 2)
        for ((settings, blocked) in listOf(
            upper to listOf(GuiAction.CHAIN_UP, GuiAction.TIMEOUT_UP),
            lower to listOf(GuiAction.CHAIN_DOWN, GuiAction.TIMEOUT_DOWN)
        )) {
            for (action in blocked) assertNull(hit(GuiPage.BLINKWARP, settings, action))
        }
        assertEquals(GuiAction.TOGGLE, hit(GuiPage.NO_SNEAK_DELAY, values, GuiAction.TOGGLE))
        assertNull(hit(GuiPage.NO_SNEAK_DELAY, values, GuiAction.CHAIN_DOWN))
        assertFalse(GuiAction.TOGGLE in availableActions(GuiPage.GENERAL, values))
        assertFalse(GuiAction.REDUCE_CHAT in availableActions(GuiPage.NO_SNEAK_DELAY, values))
        assertEquals(GuiAction.COPY_LOGS, hit(GuiPage.GENERAL, values, GuiAction.COPY_LOGS))
        assertEquals(GuiAction.GITHUB, hit(GuiPage.GENERAL, values, GuiAction.GITHUB))
        assertEquals(GuiAction.GITHUB_ISSUES, hit(GuiPage.GENERAL, values, GuiAction.GITHUB_ISSUES))
        assertEquals(GuiAction.REDUCE_CHAT, hit(GuiPage.GENERAL, values, GuiAction.REDUCE_CHAT))
        assertEquals(GuiAction.DISABLE_CHAT, hit(GuiPage.GENERAL, values, GuiAction.DISABLE_CHAT))
        assertEquals(GuiAction.RESTRICT_LOCATIONS, hit(GuiPage.GENERAL, values, GuiAction.RESTRICT_LOCATIONS))
        assertEquals(GuiAction.SOUND, hit(GuiPage.OVERLAY, values, GuiAction.SOUND))
        assertEquals(GuiAction.SHOW_ALWAYS, hit(GuiPage.OVERLAY, values, GuiAction.SHOW_ALWAYS))
        assertNull(hit(GuiPage.SOUND, values, GuiAction.SOUND_ON_FAILED))
        val immediate = values.copy(overlay = values.overlay.copy(soundTiming = EtherwarpSoundTiming.BLINKWARP))
        assertEquals(GuiAction.SOUND_ON_FAILED, hit(GuiPage.SOUND, immediate, GuiAction.SOUND_ON_FAILED))
        assertNull(hit(GuiPage.OVERLAY, values, GuiAction.BACK))
        assertEquals(GuiAction.COLOR_ALPHA, hit(GuiPage.COLOR, values, GuiAction.COLOR_ALPHA))
        val picker = GuiPicker(sounds = listOf("minecraft:entity.enderman.teleport"), soundPage = 1, soundPages = 2)
        assertEquals(GuiAction.SOUND_SEARCH, actionAt(GuiPage.SOUND_PICKER, values, 200.0, 114.0, picker))
        assertEquals(GuiAction.SOUND_0, actionAt(GuiPage.SOUND_PICKER, values, 200.0, 149.0, picker))
        assertEquals(GuiAction.PREVIEW_0, actionAt(GuiPage.SOUND_PICKER, values, 580.0, 149.0, picker))
        assertNull(actionAt(GuiPage.SOUND_PICKER, values, 200.0, 177.0, picker))
        assertNull(actionAt(GuiPage.SOUND_PICKER, values, 580.0, 177.0, picker))
        assertTrue(GuiAction.SOUND_PREVIOUS in availableActions(GuiPage.SOUND_PICKER, values, picker))
        assertFalse(GuiAction.SOUND_NEXT in availableActions(GuiPage.SOUND_PICKER, values, picker))
        assertNull(hit(GuiPage.BLINKWARP, values, GuiAction.GITHUB))
    }

    @Test fun debugLoggingSwitchAndTooltipAreReachableUnderOutboundPrediction() {
        val action = GuiAction.ALLOW_DEBUG_LOGGING
        assertTrue(values.allowDebugLogging)
        assertTrue(GuiAction.OUTBOUND_PREDICTION.bounds.bottom < action.bounds.y)
        assertTrue(action.bounds.bottom < GuiAction.GITHUB.bounds.y)
        assertEquals(action, hit(GuiPage.GENERAL, values, action))
        assertFalse(action in availableActions(GuiPage.BLINKWARP, values))
        val version = checkNotNull(javaClass.getResourceAsStream("/fabric.mod.json")).bufferedReader().use {
            JsonParser.parseReader(it).asJsonObject.get("version").asString
        }
        val frame = ClickGuiFrame(GuiPage.GENERAL, values, version)
        val image = BufferedImage(1280, 800, BufferedImage.TYPE_INT_ARGB)
        fun render(state: ClickGuiFrame): IntArray {
            ClickGuiRaster.paint(image, state)
            return image.getRGB(0, 0, image.width, image.height, null, 0, image.width)
        }
        val enabled = render(frame)
        val badge = GuiAction.DEBUG_LOGGING_HELP
        assertEquals(badge, hit(GuiPage.GENERAL, values, badge))
        // The raster is 2x. Measure the actual last light label pixel before the badge.
        val end = (badge.bounds.x * 2 - 1 downTo 302).first { x ->
            (528..559).any { y -> (enabled[y * image.width + x] ushr 16 and 255) > 180 }
        }
        assertTrue(badge.bounds.x * 2 - end - 1 in 8..18)
        val disabled = render(frame.copy(values = values.copy(allowDebugLogging = false)))
        assertFalse(enabled.contentEquals(disabled))
        val hovered = render(frame.copy(hover = action))
        System.getenv("ZPBW_CLICKGUI_PREVIEW")?.let {
            val dir = Files.createDirectories(Path.of(it, "mc${NativeIdentity.TARGET}"))
            ImageIO.write(image, "png", dir.resolve("debug-logging.png").toFile())
        }
        val focused = render(frame.copy(focus = action))
        // Compare the tooltip area, excluding the switch outline.
        fun tooltip(pixels: IntArray) = pixels.sliceArray(400 * image.width until 504 * image.width)
        assertFalse(tooltip(enabled).contentEquals(tooltip(hovered)))
        assertContentEquals(tooltip(hovered), tooltip(focused))
        image.flush()
    }

    @Test fun resetIsOnlyClickableOnBlinkwarpAboveTheLogsButton() {
        val reset = GuiAction.RESET_BLINKWARP
        val logs = GuiAction.COPY_LOGS.bounds
        assertEquals(logs.right, reset.bounds.right)
        assertTrue(reset.bounds.bottom < logs.y)
        for (page in GuiPage.entries) {
            val action = hit(page, values, reset)
            if (page == GuiPage.BLINKWARP) assertEquals(reset, action) else assertNotEquals(reset, action)
        }
    }

    @Test fun blinkwarpHelpStaysVisibleOnHoverAndKeyboardFocusOnlyOnItsPage() {
        val image = BufferedImage(1280, 800, BufferedImage.TYPE_INT_ARGB)
        val frame = ClickGuiFrame(GuiPage.BLINKWARP, values, "1.0.4")
        val output = System.getenv("ZPBW_CLICKGUI_PREVIEW")?.let { Path.of(it, "mc${NativeIdentity.TARGET}") }
        output?.let { Files.createDirectories(it) }
        for (help in listOf(GuiAction.CHAIN_HELP, GuiAction.TIMEOUT_HELP, GuiAction.MOVING_CHAINS_HELP)) {
            val scroll = SettingsPane(GuiPage.BLINKWARP, availableActions(GuiPage.BLINKWARP, values)).reveal(help, 0)
            val visibleFrame = frame.copy(scroll = scroll)
            assertEquals(help, actionAt(GuiPage.BLINKWARP, values, help.bounds.x + 1.0, help.bounds.y + 1.0 - scroll, scroll = scroll))
            assertFalse(help in availableActions(GuiPage.GENERAL, values))
            val x = (help.bounds.right + 16) * 2
            val y = (help.bounds.y - scroll + (if (help == GuiAction.MOVING_CHAINS_HELP) -18 else 5)) * 2
            ClickGuiRaster.paint(image, visibleFrame)
            val withoutTooltip = image.getRGB(x, y)
            ClickGuiRaster.paint(image, visibleFrame.copy(hover = help))
            val withTooltip = image.getRGB(x, y)
            assertNotEquals(withoutTooltip, withTooltip)
            output?.let { ImageIO.write(image, "png", it.resolve("${help.name.lowercase()}.png").toFile()) }
            ClickGuiRaster.paint(image, visibleFrame.copy(focus = help))
            assertEquals(withTooltip, image.getRGB(x, y))
            ClickGuiRaster.paint(image, frame.copy(page = GuiPage.GENERAL, hover = help))
            val general = image.getRGB(x, y)
            ClickGuiRaster.paint(image, frame.copy(page = GuiPage.GENERAL))
            assertEquals(general, image.getRGB(x, y))
        }
        image.flush()
    }

    @Test fun failedGuessHelpAppearsAboveItsRowOnlyWithBlinkwarpSoundTiming() {
        val help = GuiAction.SOUND_ON_FAILED_HELP
        val immediate = values.copy(overlay = values.overlay.copy(soundTiming = EtherwarpSoundTiming.BLINKWARP))
        assertEquals(help, hit(GuiPage.SOUND, immediate, help))
        assertNull(hit(GuiPage.SOUND, values, help))
        val frame = ClickGuiFrame(GuiPage.SOUND, immediate, "1.0.4")
        val image = BufferedImage(1280, 800, BufferedImage.TYPE_INT_ARGB)
        ClickGuiRaster.paint(image, frame)
        val above = image.getRGB(800, 600)
        val footer = image.getRGB(800, 740)
        ClickGuiRaster.paint(image, frame.copy(hover = help))
        assertNotEquals(above, image.getRGB(800, 600))
        assertEquals(footer, image.getRGB(800, 740))
        System.getenv("ZPBW_CLICKGUI_PREVIEW")?.let {
            val output = Files.createDirectories(Path.of(it, "mc${NativeIdentity.TARGET}"))
            ImageIO.write(image, "png", output.resolve("failed_guess_help.png").toFile())
        }
        image.flush()
    }

    @Test fun sneakSubtitleHelpIsReachableOutsideTheScrollingPane() {
        val help = GuiAction.NSD_HELP
        assertEquals(help, hit(GuiPage.NO_SNEAK_DELAY, values, help))
        assertFalse(help in availableActions(GuiPage.BLINKWARP, values))
        val frame = ClickGuiFrame(GuiPage.NO_SNEAK_DELAY, values, "test")
        val image = BufferedImage(640, 400, BufferedImage.TYPE_INT_ARGB)
        ClickGuiRaster.paint(image, frame)
        val closed = image.getRGB(455, 106)
        for (opened in listOf(frame.copy(hover = help), frame.copy(focus = help))) {
            ClickGuiRaster.paint(image, opened)
            assertNotEquals(closed, image.getRGB(455, 106))
        }
        image.flush()
    }

    @Test fun hexSupportsExactColorAndOpacityAndRejectsPartialValues() {
        val initial = ColorPickerDraft.fromArgb(0x440077FF)
        assertEquals("#0077FF44", initial.hex)
        assertEquals(0x441A73E8, initial.withHex("1a73e8")?.argb)
        assertEquals(0x801A73E8.toInt(), initial.withHex("#1A73E880")?.argb)
        assertEquals(0x001A73E8, initial.withHex("#1A73E800")?.argb)
        assertEquals(initial.hue, initial.withHex("#808080")?.hue)
        for (hex in listOf("", "#123", "#1234567", "#12345GGG", "#123456789")) assertNull(initial.withHex(hex))
        val invalid = GuiPicker(draft = initial, hexText = "#123", hexValid = false)
        assertFalse(GuiAction.APPLY_COLOR in availableActions(GuiPage.COLOR, values, invalid))
        assertTrue(GuiAction.BACK in availableActions(GuiPage.COLOR, values, invalid))
    }

    @Test fun saturationPlanePaintsWhiteHueAndBlackAtItsCorners() {
        val picker = GuiPicker(draft = ColorPickerDraft(2f / 3, 0.5f, 0.5f, 128))
        val image = BufferedImage(640, 400, BufferedImage.TYPE_INT_ARGB)
        ClickGuiRaster.paint(image, ClickGuiFrame(GuiPage.COLOR, values, "1.0.4", picker = picker))
        val plane = GuiAction.COLOR_PLANE.bounds
        val white = Color(image.getRGB(plane.x + 2, plane.y + 2))
        val blue = Color(image.getRGB(plane.right - 3, plane.y + 2))
        val black = Color(image.getRGB(plane.right - 3, plane.bottom - 3))
        assertTrue(white.red >= 248 && white.green >= 248 && white.blue >= 248)
        assertTrue(blue.red <= 5 && blue.green <= 5 && blue.blue >= 248)
        assertTrue(black.red <= 5 && black.green <= 5 && black.blue <= 5)
    }

    @Test fun sharedViewRendersAllPagesWithRealFontsAndCleanIconMasks() {
        for (icon in GuiIcon.entries) {
            resource("textures/gui/${icon.texture}.png").use { stream ->
                ImageIO.read(stream).also { image ->
                    assertEquals(96, image.width)
                    assertEquals(96, image.height)
                    assertEquals(0, image.getRGB(0, 0).ushr(24))
                    val pixels = image.getRGB(0, 0, 96, 96, null, 0, 96)
                    val alphas = pixels.map { it.ushr(24) }
                    assertTrue(255 in alphas && alphas.any { it in 1..254 })
                    assertTrue(pixels.all { it and 0xFFFFFF == 0xFFFFFF }, "Bilinear sampling can pull color from the transparent edge")
                }
            }
        }
        val output = System.getenv("ZPBW_CLICKGUI_PREVIEW")?.let { Path.of(it, "mc${NativeIdentity.TARGET}") }
        output?.let { Files.createDirectories(it) }
        val version = checkNotNull(javaClass.getResourceAsStream("/fabric.mod.json")).bufferedReader().use {
            JsonParser.parseReader(it).asJsonObject.get("version").asString
        }
        for ((width, height) in resolutions) {
            val pages = if (width == 1920) GuiPage.entries else listOf(GuiPage.BLINKWARP)
            for (page in pages) {
                val viewport = ClickGuiViewport(width, height, width, height)
                val image = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
                val panelImage = BufferedImage((ClickGuiViewport.WIDTH * viewport.pixelScale).roundToInt(),
                    (ClickGuiViewport.HEIGHT * viewport.pixelScale).roundToInt(), BufferedImage.TYPE_INT_ARGB)
                ClickGuiRaster.paint(panelImage, ClickGuiFrame(page, values.copy(chainMax = 5, timeoutTicks = 20), version))
                val graphics = image.createGraphics()
                try {
                    graphics.color = Color(0x182431)
                    graphics.fillRect(0, 0, width, height)
                    graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
                    graphics.drawImage(panelImage, viewport.left.roundToInt(), viewport.top.roundToInt(), null)
                } finally {
                    graphics.dispose()
                    panelImage.flush()
                }
                val footer = pixel(image, viewport, ClickGuiViewport.SIDEBAR_WIDTH - 1, 390)
                val panel = pixel(image, viewport, ClickGuiViewport.SIDEBAR_WIDTH, 390)
                assertNotEquals(footer, panel, "Sidebar divider should continue below the footer line")
                for (action in listOf(GuiAction.OVERLAY, GuiAction.BLINKWARP, GuiAction.NO_SNEAK_DELAY, GuiAction.SOUND, GuiAction.BLOCKS, GuiAction.LCEW, GuiAction.GENERAL)) {
                    assertLabelCentered(image, viewport, action.bounds)
                }
                if (page == GuiPage.BLINKWARP) {
                    assertEquals(0xA8D5F2, pixel(image, viewport, 589, 113))
                }
                if (output != null) {
                    ImageIO.write(image, "png", output.resolve("${width}x${height}-${page.name.lowercase()}.png").toFile())
                }
                image.flush()
            }
        }
    }

    private fun hit(page: GuiPage, settings: ClickGuiValues, action: GuiAction) =
        actionAt(page, settings, action.bounds.x + 1.0, action.bounds.y + 1.0)

    private fun pixel(image: BufferedImage, viewport: ClickGuiViewport, x: Int, y: Int) =
        image.getRGB((viewport.left + (x + 0.5) * viewport.scaleX).toInt(),
            (viewport.top + (y + 0.5) * viewport.scaleY).toInt()) and 0xFFFFFF

    private fun assertLabelCentered(image: BufferedImage, viewport: ClickGuiViewport, row: GuiRect) {
        val startX = (viewport.left + (row.x + 26) * viewport.scaleX).toInt()
        val endX = (viewport.left + row.right * viewport.scaleX).toInt()
        val startY = (viewport.top + row.y * viewport.scaleY).toInt()
        val endY = (viewport.top + row.bottom * viewport.scaleY).toInt()
        val inkRows = (startY until endY).filter { y ->
            (startX until endX).any { x -> (image.getRGB(x, y) shr 16 and 0xFF) > 140 }
        }
        assertTrue(inkRows.isNotEmpty())
        val inkCenter = (inkRows.first() + inkRows.last() + 1) / 2.0
        val iconCenter = viewport.top + (row.y + row.height / 2.0) * viewport.scaleY
        assertTrue(abs(inkCenter - iconCenter) <= 2, "Sidebar label center $inkCenter differs from icon center $iconCenter")
    }

    private fun resource(path: String) = checkNotNull(javaClass.getResourceAsStream("/assets/zpbw/$path"))

}
