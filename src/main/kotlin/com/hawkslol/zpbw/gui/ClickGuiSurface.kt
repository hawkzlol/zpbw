package com.hawkslol.zpbw.gui

import java.awt.image.BufferedImage
import java.awt.image.DataBufferInt
import java.lang.foreign.Arena
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.ceil

/** Retain the full-resolution image and native pixels. Only changed rectangles cross the GPU boundary. */
internal class ClickGuiSurface(val width: Int, val height: Int, private val pixels: ByteBuffer) : AutoCloseable {
    private val image = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
    private val source = (image.raster.dataBuffer as DataBufferInt).data
    private val abgr = pixels.order(ByteOrder.nativeOrder()).asIntBuffer()
    private val full = GuiRect(0, 0, width, height)
    private var previous: ClickGuiFrame? = null
    // RenderPearl accepts tightly packed rows. Reuse a bounded staging area even at the 4x cap.
    private val arena = Arena.ofShared()
    private val staging by lazy { arena.allocate(minOf(pixels.capacity(), 2 * 1024 * 1024).toLong(), 4).asByteBuffer() }

    fun update(frame: ClickGuiFrame, upload: (GuiRect, ByteBuffer) -> Unit) {
        val old = previous
        if (frame == old) return
        // An interrupted paint or transfer must be retried as a complete frame.
        previous = null
        val region = if (old == null || width < ClickGuiViewport.WIDTH || height < ClickGuiViewport.HEIGHT) null
            else damage(old, frame)?.let(::rasterBounds)
        ClickGuiRaster.paint(image, frame, region)
        convert(region ?: full)
        if (region == null) upload(full, pixels) else uploadRegion(region, upload)
        previous = frame
    }

    private fun convert(rect: GuiRect) {
        for (y in rect.y until rect.bottom) {
            val first = y * width + rect.x
            for (i in first until first + rect.width) {
                val argb = source[i]
                abgr.put(i, (argb and 0xFF00FF00.toInt()) or ((argb and 0x00FF0000) ushr 16) or ((argb and 0xFF) shl 16))
            }
        }
    }

    private fun uploadRegion(rect: GuiRect, upload: (GuiRect, ByteBuffer) -> Unit) {
        val packed = staging
        val rowBytes = rect.width * 4
        val rows = packed.capacity() / rowBytes
        var y = rect.y
        while (y < rect.bottom) {
            val count = minOf(rows, rect.bottom - y)
            packed.clear()
            for (row in 0 until count) {
                packed.put(row * rowBytes, pixels, ((y + row) * width + rect.x) * 4, rowBytes)
            }
            packed.limit(count * rowBytes)
            upload(GuiRect(rect.x, y, rect.width, count), packed)
            y += count
        }
    }

    private fun rasterBounds(rect: GuiRect): GuiRect {
        val left = rect.x * width / ClickGuiViewport.WIDTH
        val top = rect.y * height / ClickGuiViewport.HEIGHT
        val right = ceil(rect.right * width.toDouble() / ClickGuiViewport.WIDTH).toInt()
        val bottom = ceil(rect.bottom * height.toDouble() / ClickGuiViewport.HEIGHT).toInt()
        return GuiRect(left, top, right - left, bottom - top)
    }

    override fun close() {
        arena.close()
        image.flush()
    }

    companion object {
        // Include antialiased edges, dividers and scroll thumb. Stay inside the opaque panel.
        private val pane = GuiRect(141, 91, 496, 268)
        private fun GuiAction?.outsidePane() = this != null && (!inPane || isHelp || this == GuiAction.BLOCK_OVERLAY)

        /** Null requests a full repaint. The fast paths are valid only when all surrounding UI is unchanged. */
        private fun damage(old: ClickGuiFrame, next: ClickGuiFrame): GuiRect? {
            if (old.page != next.page || old.version != next.version || old.notice != next.notice ||
                old.warning != next.warning || old.values.allowDebugLogging != next.values.allowDebugLogging ||
                old.values.configLoadFailed != next.values.configLoadFailed ||
                old.hover.outsidePane() || next.hover.outsidePane() || old.focus.outsidePane() || next.focus.outsidePane())
                return null
            val stableControls = old.hover == next.hover && old.focus == next.focus && old.scroll == next.scroll
            val before = old.values.overlay
            val after = next.values.overlay
            return when (next.page) {
                GuiPage.COLOR -> {
                    if (old.picker.color != next.picker.color) return null
                    if (!stableControls || next.scroll != 0 || old.picker.hexValid != next.picker.hexValid) return pane
                    val from = old.picker.draft
                    val to = next.picker.draft
                    if (from.copy(opacity = to.opacity) == to) GuiRect(450, 106, 183, 183)
                    else GuiRect(142, 101, 491, 198)
                }
                GuiPage.OVERLAY -> {
                    if (stableControls && before.copy(lineWidth = after.lineWidth) == after) {
                        val y = GuiAction.LINE_WIDTH.bounds.y - next.scroll - 4
                        if (y >= pane.y && y + 30 <= pane.bottom) GuiRect(446, y, 187, 30) else pane
                    } else pane
                }
                GuiPage.SOUND -> if (stableControls && next.scroll == 0 &&
                    old.values.resolvedSoundId == next.values.resolvedSoundId &&
                    old.picker.previewSound == next.picker.previewSound &&
                    before.copy(soundPitch = after.soundPitch, soundVolume = after.soundVolume) == after)
                    GuiRect(379, 254, 254, 68) else pane
                GuiPage.SOUND_PICKER -> if (before.soundId != after.soundId ||
                    old.values.resolvedSoundId != next.values.resolvedSoundId) null else pane
                GuiPage.BLOCKS -> pane
                else -> null
            }
        }
    }
}
