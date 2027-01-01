package com.hawkslol.zpbw

import com.hawkslol.zpbw.gui.*
import com.hawkslol.zpbw.nativebridge.NativeIdentity
import java.awt.image.BufferedImage
import java.awt.image.DataBufferInt
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO
import kotlin.test.*

/** Apply each submitted, tightly packed tile at its actual GPU destination, then compare all pixels. */
class ClickGuiSurfaceTest {
    private val values = ClickGuiValues(true, false, 3, 20)
    private val overlay = ClickGuiFrame(GuiPage.OVERLAY, values, "1.0.7")
    private val sound = overlay.copy(page = GuiPage.SOUND)
    private fun color(h: Float, s: Float = .8f, a: Int = 186): ClickGuiFrame {
        val draft = ColorPickerDraft(h, s, .93f, a)
        return overlay.copy(page = GuiPage.COLOR, picker = GuiPicker(draft = draft, hexText = draft.hex))
    }

    @Test fun updateStatesAreDistinctAndStayInsideTheGeneralHeading() {
        val checking = ClickGuiFrame(GuiPage.GENERAL, values.copy(disableChatLogs = true), "1.0.7")
        val output = System.getenv("ZPBW_CLICKGUI_PREVIEW")?.let {
            Files.createDirectories(Path.of(it, "mc${NativeIdentity.TARGET}"))
        }
        fun render(frame: ClickGuiFrame, name: String): IntArray {
            val image = BufferedImage(1280, 800, BufferedImage.TYPE_INT_ARGB)
            ClickGuiRaster.paint(image, frame)
            if (output != null) ImageIO.write(image, "png", output.resolve("general-$name.png").toFile())
            return (image.raster.dataBuffer as DataBufferInt).data
        }
        val before = render(checking, "checking")
        val labels = mutableSetOf<String>()
        for ((name, result) in listOf(
            "available" to UpdateCheckResult(UpdateCheckStatus.AVAILABLE, "1.0.8"),
            "current" to UpdateCheckResult(UpdateCheckStatus.CURRENT),
            "incompatible" to UpdateCheckResult(UpdateCheckStatus.NO_COMPATIBLE_ASSETS),
            "failed" to UpdateCheckResult(UpdateCheckStatus.NETWORK_ERROR),
            "long" to UpdateCheckResult(UpdateCheckStatus.AVAILABLE, "1.0.8+" + "W".repeat(58))
        )) {
            assertTrue(labels.add(ClickGuiView.updateLabel(result)))
            val after = render(checking.copy(values = checking.values.copy(updateResult = result)), name)
            assertFalse(before.contentEquals(after))
            for (i in before.indices) if (before[i] != after[i]) {
                assertTrue(i % 1280 in 548..1250 && i / 1280 in 90..151)
            }
        }
        assertEquals("Up to date", ClickGuiView.updateLabel(UpdateCheckResult(UpdateCheckStatus.CURRENT)))
        assertEquals("No compatible release", ClickGuiView.updateLabel(UpdateCheckResult(UpdateCheckStatus.NO_RELEASE)))
        assertEquals("Update check failed", ClickGuiView.updateLabel(UpdateCheckResult(UpdateCheckStatus.HTTP_ERROR)))
    }

    @Test fun changedFramesAndTransferRectanglesMatchFullResolutionRaster() {
        val saved = values.overlay.copy(soundId = "minecraft:entity.enderman.teleport")
        val available = values.copy(overlay = saved, resolvedSoundId = saved.soundId)
        val fallback = available.copy(resolvedSoundId = values.overlay.soundId)
        val missing = available.copy(resolvedSoundId = null)
        val picker = sound.copy(page = GuiPage.SOUND_PICKER, picker = GuiPicker(sounds = listOf(values.overlay.soundId)))
        val frames = listOf(
            overlay, overlay.copy(scroll = 32), overlay.copy(scroll = 55),
            overlay.copy(scroll = 55, hover = GuiAction.LINE_WIDTH),
            overlay.copy(scroll = 55, hover = GuiAction.LINE_WIDTH, values = values.copy(overlay = values.overlay.copy(lineWidth = 8))),
            overlay.copy(hover = GuiAction.OVERLAY_TOGGLE), overlay.copy(notice = "Saved"),
            color(.45f), color(.80f), color(.80f, a = 0), color(.80f, a = 255),
            color(.80f, 0f), color(.80f, 1f), color(.80f).copy(focus = GuiAction.COLOR_HEX),
            sound, sound.copy(values = values.copy(overlay = values.overlay.copy(soundVolume = 1.67f))),
            sound.copy(values = values.copy(overlay = values.overlay.copy(soundPitch = 0.45f))),
            sound.copy(hover = GuiAction.PICK_SOUND), sound.copy(hover = GuiAction.CLOSE),
            overlay.copy(page = GuiPage.BLOCKS, hover = GuiAction.BLOCK_OVERLAY),
            overlay.copy(page = GuiPage.BLOCKS), overlay.copy(page = GuiPage.BLOCKS, focus = GuiAction.BLOCK_SEARCH),
            overlay.copy(page = GuiPage.SOUND_PICKER), overlay.copy(page = GuiPage.SOUND_PICKER,
                picker = GuiPicker(search = "click", sounds = listOf("minecraft:ui.button.click"))),
            overlay.copy(page = GuiPage.GENERAL), overlay.copy(page = GuiPage.BLINKWARP, hover = GuiAction.CHAIN_HELP),
            overlay, overlay.copy(values = values.copy(configLoadFailed = true)), overlay,
            sound.copy(values = available), sound.copy(values = fallback), sound.copy(values = missing),
            sound.copy(values = available), picker.copy(values = available), picker.copy(values = fallback),
            picker.copy(values = missing), picker.copy(values = available)
        )
        for ((width, height) in listOf(512 to 320, 818 to 511, 1280 to 800, 1707 to 1067, 2560 to 1600)) {
            val image = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
            val want = (image.raster.dataBuffer as DataBufferInt).data
            val pixels = ByteBuffer.allocateDirect(width * height * 4)
            val actual = IntArray(width * height)
            ClickGuiSurface(width, height, pixels).use { surface ->
                for ((index, frame) in frames.withIndex()) {
                    var transferred = 0
                    surface.update(frame) { rect, bytes ->
                        assertTrue(bytes.isDirect)
                        assertEquals(rect.width * rect.height * 4, bytes.remaining())
                        assertTrue(rect.x >= 0 && rect.right <= width && rect.y >= 0 && rect.bottom <= height)
                        transferred += bytes.remaining()
                        val packed = bytes.order(ByteOrder.nativeOrder()).asIntBuffer()
                        for (y in rect.y until rect.bottom) packed.get(actual, y * width + rect.x, rect.width)
                    }
                    val label = "frame $index on $width x $height"
                    assertTrue(transferred > 0, label)
                    if (index == 0 || frame.page != frames[index - 1].page) {
                        assertEquals(pixels.capacity(), transferred, label)
                    } else if (width >= 640 && index in listOf(1, 4, 8, 9, 15, 16)) {
                        assertTrue(transferred < pixels.capacity(), label)
                    }
                    surface.update(frame.copy()) { _, _ -> fail("Unchanged frame uploaded") }
                    ClickGuiRaster.paint(image, frame)
                    for (i in actual.indices) {
                        val c = want[i]
                        val expected = (c and 0xFF00FF00.toInt()) or ((c and 255) shl 16) or ((c ushr 16) and 255)
                        if (expected != actual[i]) fail("Frame $index on $width x $height at ${i % width},${i / width} expected $expected got ${actual[i]}")
                    }
                }
            }
            image.flush()
        }
    }

    @Test fun failedSubmissionForcesFullRefreshEvenWhenPreviousFrameReturns() {
        val pixels = ByteBuffer.allocateDirect(640 * 400 * 4)
        ClickGuiSurface(640, 400, pixels).use { surface ->
            surface.update(overlay) { _, _ -> }
            assertFailsWith<IllegalStateException> {
                surface.update(overlay.copy(scroll = 7)) { _, _ -> error("test submission failure") }
            }
            var bytes = 0
            surface.update(overlay) { _, part -> bytes += part.remaining() }
            assertEquals(pixels.capacity(), bytes)
        }
    }
}
