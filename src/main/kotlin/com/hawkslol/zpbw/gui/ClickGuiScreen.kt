package com.hawkslol.zpbw.gui

import com.hawkslol.zpbw.geometry.BlockExclusions
import com.hawkslol.zpbw.ZpbwClient
import com.hawkslol.zpbw.ZpbwMessages
import com.hawkslol.zpbw.ZpbwRuntime
import com.hawkslol.zpbw.nativebridge.NativeGuiTexture
import com.hawkslol.zpbw.nativebridge.NativeSettingsScreen
import com.hawkslol.zpbw.nativebridge.NativeTextFocus
import com.hawkslol.zpbw.nativebridge.createMenuEditor
import com.hawkslol.zpbw.overlay.EtherwarpAudio
import com.hawkslol.zpbw.overlay.EtherwarpOptions
import com.hawkslol.zpbw.overlay.EtherwarpSoundTiming
import com.hawkslol.zpbw.overlay.OverlayShape
import com.mojang.blaze3d.platform.InputConstants
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.ConfirmLinkScreen
import net.minecraft.client.input.CharacterEvent
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.client.resources.sounds.SimpleSoundInstance
import net.minecraft.network.chat.Component
import net.minecraft.resources.Identifier
import org.lwjgl.system.MemoryUtil
import java.net.URI
import kotlin.math.roundToInt

internal class ClickGuiScreen : NativeSettingsScreen(Component.literal("ZPBW Settings")) {
    private var page = categoryMemory.category
        set(value) {
            if (field != value) { scroll = 0.0; scrollbarGrab = null }
            field = value
            categoryMemory.remember(value)
        }
    private var scroll = 0.0
    private var scrollbarGrab: Double? = null
    private var focus: GuiAction? = null
        set(value) {
            val hadTextFocus = field?.isEditor == true
            field = value
            val hasTextFocus = value?.isEditor == true
            if (hadTextFocus != hasTextFocus) NativeTextFocus.set(minecraft, this, hasTextFocus)
        }
    private var notice: String? = null
    private var warning = false
    private var exportingLogs = false
    private val version = ZpbwClient.version
    private var panel: PanelTexture? = null
    private var picker = GuiPicker()
    private val blocks by lazy { BlockBrowser.fromRegistry() }
    private val blockSearch by lazy {
        createMenuEditor(minecraft, { picker.blocks.query }, { filterBlocks(it) },
            { it.length <= 80 && it.none(Char::isISOControl) })
    }
    private var blockGrab: Double? = null
    private var hoveredBlock: GuiAction? = null
    private var soundCatalog = emptyList<String>()
    private var catalogSize = -1
    private var catalogResolution: String? = null
    private var activeSlider: GuiAction? = null
    private var pendingLineWidth: Int? = null
    private var pendingSoundAdjustment: Float? = null
    private var preview: Pair<String, SimpleSoundInstance>? = null
    private val editingHex get() = focus == GuiAction.COLOR_HEX
    private val hexEditor by lazy {
        createMenuEditor(minecraft, { picker.hexText }, ::updateHex, HEX_INPUT::matches)
    }
    private val soundSearch by lazy {
        createMenuEditor(minecraft, { picker.search }, { filterSounds(it, 0) }, SOUND_QUERY::matches)
    }

    override fun isPauseScreen() = false

    override fun drawSettings(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int) {
        val viewport = viewport() ?: return
        val values = values()
        if (page == GuiPage.SOUND_PICKER && (catalogResolution != values.resolvedSoundId ||
                catalogSize != minecraft.soundManager.availableSounds.size)) {
            refreshSounds(values, picker.search, picker.soundPage)
            if (focus in soundRows || focus in soundPreviews || focus !in availableActions(page, values, picker)) focus = null
        }
        if (focus == GuiAction.PREVIEW_SOUND && values.resolvedSoundId == null) focus = null
        if (page == GuiPage.BLOCKS && picker.blocks.lines.isEmpty()) filterBlocks("")
        val pane = settingsPane(values)
        scroll = scroll.coerceIn(0.0, pane.limit.toDouble())
        val offset = scroll.roundToInt()
        val hover = pane.hit(viewport.x(mouseX.toDouble()), viewport.y(mouseY.toDouble()), offset)
        hoveredBlock = hover?.takeIf { it in blockRows }
        val pixelScale = viewport.pixelScale.coerceAtMost(4.0)
        val rasterWidth = (ClickGuiViewport.WIDTH * pixelScale).roundToInt().coerceAtLeast(1)
        val rasterHeight = (ClickGuiViewport.HEIGHT * pixelScale).roundToInt().coerceAtLeast(1)
        val surface = panel?.takeIf { it.width == rasterWidth && it.height == rasterHeight } ?: run {
            releasePanel()
            PanelTexture(rasterWidth, rasterHeight).also { panel = it }
        }
        val shownPicker = picker.copy(
            blocks = if (focus == GuiAction.BLOCK_SEARCH) picker.blocks.copy(
                cursor = blockSearch.cursorPos, selection = blockSearch.selectionPos) else picker.blocks,
            hexCursor = if (editingHex) hexEditor.cursorPos else null,
            hexSelection = if (editingHex) hexEditor.selectionPos else null,
            searchCursor = if (focus == GuiAction.SOUND_SEARCH) soundSearch.cursorPos else null,
            searchSelection = if (focus == GuiAction.SOUND_SEARCH) soundSearch.selectionPos else null,
            previewSound = preview?.takeIf { minecraft.soundManager.isActive(it.second) }?.first
        )
        surface.update(ClickGuiFrame(page, values, version, hover, focus, notice, warning, shownPicker, offset))
        graphics.fill(0, 0, width, height, ClickGuiView.SCRIM)
        graphics.pose().pushMatrix()
        try {
            graphics.pose().translate(viewport.left.toFloat(), viewport.top.toFloat())
                .scale(viewport.scaleX.toFloat(), viewport.scaleY.toFloat())
            surface.texture.blit(graphics, ClickGuiViewport.WIDTH, ClickGuiViewport.HEIGHT)
            if (page == GuiPage.BLOCKS) for ((index, row) in blockRowBounds.withIndex()) {
                val stack = picker.blocks.at(index)?.entry?.icon ?: continue
                graphics.fakeItem(stack, row.x + 8, row.y + 6)
            }
        } finally {
            graphics.pose().popMatrix()
        }
    }

    override fun mouseClicked(event: MouseButtonEvent, doubleClick: Boolean): Boolean {
        if (event.button() != InputConstants.MOUSE_BUTTON_LEFT) return false
        val viewport = viewport() ?: return false
        focus = null
        val values = values()
        val x = viewport.x(event.x())
        val y = viewport.y(event.y())
        val pane = settingsPane(values)
        val offset = scroll.roundToInt().coerceIn(0, pane.limit)
        val window = picker.blocks
        if (page == GuiPage.BLOCKS && window.limit > 0 && BlockWindow.track.contains(x, y)) {
            val thumb = window.thumb()
            val grab = if (y >= thumb.y && y < thumb.bottom) y - thumb.y else thumb.height / 2.0
            blockGrab = grab
            picker = picker.copy(blocks = window.dragged(y, grab))
            return true
        }
        if (pane.limit > 0 && pane.track.contains(x, y)) {
            val thumb = pane.thumb(offset)
            val grab = if (y >= thumb.y && y < thumb.bottom) y - thumb.y else thumb.height / 2.0
            scrollbarGrab = grab
            scroll = pane.dragOffset(y, grab)
            return true
        }
        val action = pane.hit(x, y, offset) ?: return false
        if (action in DRAG_CONTROLS) {
            activeSlider = action
            updateSlider(action, x, y + offset)
        } else activate(action, values)
        return true
    }

    override fun mouseDragged(event: MouseButtonEvent, dragX: Double, dragY: Double): Boolean {
        val viewport = viewport() ?: return false
        val y = viewport.y(event.y())
        blockGrab?.let { grab ->
            picker = picker.copy(blocks = picker.blocks.dragged(y, grab))
            return true
        }
        scrollbarGrab?.let { grab ->
            scroll = settingsPane(values()).dragOffset(y, grab)
            return true
        }
        val slider = activeSlider ?: return false
        updateSlider(slider, viewport.x(event.x()), y + scroll.roundToInt())
        return true
    }

    override fun mouseReleased(event: MouseButtonEvent): Boolean {
        if (event.button() != InputConstants.MOUSE_BUTTON_LEFT) return false
        if (blockGrab != null) { blockGrab = null; return true }
        if (scrollbarGrab != null) { scrollbarGrab = null; return true }
        val slider = activeSlider ?: return false
        activeSlider = null
        val width = pendingLineWidth
        pendingLineWidth = null
        val adjustment = pendingSoundAdjustment
        pendingSoundAdjustment = null
        if (width != null) {
            val values = values()
            if (width != values.overlay.lineWidth) save(values, values.overlay.copy(lineWidth = width))
        }
        if (adjustment != null) {
            val values = values()
            val updated = updateSoundOption(values.overlay, slider, adjustment)
            if (updated != values.overlay) save(values, updated)
        }
        return true
    }

    private fun settingsPane(values: ClickGuiValues) = SettingsPane(page, availableActions(page, values, picker))

    override fun mouseScrolled(mouseX: Double, mouseY: Double, horizontal: Double, vertical: Double): Boolean {
        val viewport = viewport() ?: return false
        val pane = settingsPane(values())
        if (page == GuiPage.BLOCKS && vertical.isFinite() && vertical != 0.0 && blockGrab == null &&
            pane.clip.contains(viewport.x(mouseX), viewport.y(mouseY)) && picker.blocks.limit > 0) {
            scrollBlocks(picker.blocks.first + if (vertical > 0) -2 else 2)
            return true
        }
        if (vertical == 0.0 || !vertical.isFinite() || activeSlider != null || scrollbarGrab != null ||
            pane.limit == 0 || !pane.clip.contains(viewport.x(mouseX), viewport.y(mouseY))) return false
        scroll = (scroll - vertical * 32.0).coerceIn(0.0, pane.limit.toDouble())
        focus?.takeIf { it.inPane }?.let {
            val y = it.bounds.y - scroll.roundToInt()
            if (y + it.bounds.height <= pane.clip.y || y >= pane.clip.bottom) focus = null
        }
        return true
    }

    private fun updateSlider(action: GuiAction, x: Double, y: Double) {
        val rect = action.bounds
        val along = ((x - rect.x) / (rect.width - 1)).coerceIn(0.0, 1.0)
        val down = ((y - rect.y) / (rect.height - 1)).coerceIn(0.0, 1.0)
        val draft = picker.draft
        when (action) {
            GuiAction.LINE_WIDTH -> pendingLineWidth = (along * 7).roundToInt() + 1
            GuiAction.SOUND_VOLUME -> pendingSoundAdjustment = (along * 200).roundToInt() / 100f
            GuiAction.SOUND_PITCH -> pendingSoundAdjustment = (10 + (along * 190).roundToInt()) / 100f
            GuiAction.COLOR_PLANE -> setColor(draft.copy(saturation = along.toFloat(), brightness = (1.0 - down).toFloat()))
            GuiAction.COLOR_HUE -> setColor(draft.copy(hue = down.toFloat()))
            GuiAction.COLOR_ALPHA -> setColor(draft.copy(opacity = (along * 255).roundToInt()))
            else -> Unit
        }
    }

    private fun setColor(draft: ColorPickerDraft) {
        picker = picker.copy(draft = draft, hexText = draft.hex, hexValid = true)
    }

    private fun updateHex(text: String) {
        val accepted = picker.draft.withHex(text)
        picker = picker.copy(draft = accepted ?: picker.draft, hexText = text.uppercase(), hexValid = accepted != null)
    }

    private fun updateSoundOption(options: EtherwarpOptions, action: GuiAction, value: Float) =
        if (action == GuiAction.SOUND_VOLUME) options.copy(soundVolume = EtherwarpOptions.volume(value))
        else options.copy(soundPitch = EtherwarpOptions.pitch(value))

    private fun stopPreview() {
        preview?.second?.let(minecraft.soundManager::stop)
        preview = null
    }

    private fun playPreview(id: String, options: EtherwarpOptions) {
        val wasPlaying = preview?.let { it.first == id && minecraft.soundManager.isActive(it.second) } == true
        stopPreview()
        if (wasPlaying) return
        if (options.soundVolume == 0f) {
            notice = "Volume is set to zero."
            return
        }
        val instance = EtherwarpAudio.preview(id, options)
        if (instance != null) preview = id to instance
        else {
            warning = true
            notice = "Sound playback is unavailable."
        }
    }

    override fun charTyped(event: CharacterEvent): Boolean {
        if (page == GuiPage.COLOR && editingHex) return hexEditor.charTyped(event)
        if (focus == GuiAction.BLOCK_SEARCH) return blockSearch.charTyped(event)
        if (focus == GuiAction.SOUND_SEARCH) return soundSearch.charTyped(event)
        return super.charTyped(event)
    }

    override fun keyPressed(event: KeyEvent): Boolean {
        val values = values()
        if (event.key() == InputConstants.KEY_ESCAPE && page in listOf(GuiPage.COLOR, GuiPage.SOUND_PICKER)) {
            activate(GuiAction.BACK, values)
            return true
        }
        if (page == GuiPage.BLOCKS && !event.isCycleFocus() && blockKey(event, values)) return true
        if (editingHex && !event.isCycleFocus()) {
            if (event.isSelection() && picker.hexValid) activate(GuiAction.APPLY_COLOR, values)
            else hexEditor.keyPressed(event)
            return true
        }
        if (focus == GuiAction.SOUND_SEARCH && !event.isCycleFocus()) {
            soundSearch.keyPressed(event)
            return true
        }
        val actions = availableActions(page, values, picker)
        val pane = SettingsPane(page, actions)
        if (event.isCycleFocus()) {
            val current = actions.indexOf(focus)
            val next = if (event.hasShiftDown()) {
                if (current <= 0) actions.lastIndex else current - 1
            } else (current + 1) % actions.size
            focus = actions[next]
            scroll = pane.reveal(actions[next], scroll.roundToInt()).toDouble()
            return true
        }
        if (pane.limit > 0 && (event.key() == InputConstants.KEY_PAGEUP || event.key() == InputConstants.KEY_PAGEDOWN)) {
            val direction = if (event.key() == InputConstants.KEY_PAGEUP) -1 else 1
            scroll = (scroll + direction * pane.clip.height).coerceIn(0.0, pane.limit.toDouble())
            focus = null
            return true
        }
        val action = focus
        if (action == GuiAction.COLOR_PLANE && (event.key() == InputConstants.KEY_UP || event.key() == InputConstants.KEY_DOWN)) {
            val step = if (event.key() == InputConstants.KEY_UP) 0.01f else -0.01f
            val draft = picker.draft
            setColor(draft.copy(brightness = (draft.brightness + step).coerceIn(0f, 1f)))
            return true
        }
        if (action != null && (event.key() == InputConstants.KEY_LEFT || event.key() == InputConstants.KEY_RIGHT)) {
            val direction = if (event.key() == InputConstants.KEY_RIGHT) 1 else -1
            if (action == GuiAction.LINE_WIDTH) {
                save(values, values.overlay.copy(lineWidth = (values.overlay.lineWidth + direction).coerceIn(1, 8)))
                return true
            }
            val draft = picker.draft
            if (action == GuiAction.COLOR_ALPHA || action == GuiAction.COLOR_HUE || action == GuiAction.COLOR_PLANE) {
                setColor(when (action) {
                    GuiAction.COLOR_ALPHA -> draft.copy(opacity = (draft.opacity + direction).coerceIn(0, 255))
                    GuiAction.COLOR_HUE -> draft.copy(hue = (draft.hue + direction / 360f).mod(1f))
                    else -> draft.copy(saturation = (draft.saturation + direction / 100f).coerceIn(0f, 1f))
                })
                return true
            }
            if (action == GuiAction.SOUND_VOLUME || action == GuiAction.SOUND_PITCH) {
                val current = if (action == GuiAction.SOUND_VOLUME) values.overlay.soundVolume else values.overlay.soundPitch
                save(values, updateSoundOption(values.overlay, action, ((current * 100).roundToInt() + direction) / 100f))
                return true
            }
        }
        if (event.isSelection() && action != null && action in actions) {
            activate(action, values)
            return true
        }
        return super.keyPressed(event)
    }

    private fun activate(action: GuiAction, values: ClickGuiValues) {
        if (action.isHelp) return
        notice = null
        warning = false
        val previousPage = page
        when (action) {
            GuiAction.CHAIN_HELP, GuiAction.TIMEOUT_HELP, GuiAction.SOUND_ON_FAILED_HELP,
            GuiAction.MOVING_CHAINS_HELP, GuiAction.NSD_HELP, GuiAction.DEBUG_LOGGING_HELP -> Unit
            GuiAction.OVERLAY -> page = GuiPage.OVERLAY
            GuiAction.BLINKWARP -> page = GuiPage.BLINKWARP
            GuiAction.NO_SNEAK_DELAY -> page = GuiPage.NO_SNEAK_DELAY
            GuiAction.LCEW -> page = GuiPage.LCEW
            GuiAction.GENERAL -> page = GuiPage.GENERAL
            GuiAction.TOGGLE -> {
                if (page == GuiPage.LCEW) {
                    if (!ZpbwRuntime.configureLeftClickEtherwarp(!values.leftClickEtherwarp)) {
                        warning = true
                        notice = "Could not save Left Click Etherwarp."
                    }
                    return
                }
                val message = if (page == GuiPage.BLINKWARP) {
                    ZpbwRuntime.select(if (values.enabled) ZpbwRuntime.Mode.OFF else ZpbwRuntime.Mode.REPLAY)
                } else ZpbwRuntime.configureNoSneakDelay(!values.noSneakDelay)
                showSaveNotice(message)
                if (!warning && message.endsWith("Waiting for server synchronization.")) notice = "Waiting for server synchronization."
            }
            GuiAction.CHAIN_DOWN, GuiAction.CHAIN_UP -> {
                val step = if (action == GuiAction.CHAIN_UP) 1 else -1
                if (!ZpbwRuntime.configureChainMaximum(values.chainMax + step)) {
                    warning = true
                    notice = "Could not save chain maximum."
                }
            }
            GuiAction.TIMEOUT_DOWN, GuiAction.TIMEOUT_UP -> {
                val step = if (action == GuiAction.TIMEOUT_UP) 1 else -1
                showSaveNotice(ZpbwRuntime.configureTimeout(values.timeoutTicks + step))
            }
            GuiAction.REDUCE_CHAT, GuiAction.DISABLE_CHAT -> {
                val reduced = values.reducedChatLogs xor (action == GuiAction.REDUCE_CHAT)
                val disabled = values.disableChatLogs xor (action == GuiAction.DISABLE_CHAT)
                if (!ZpbwRuntime.configureChatLogs(reduced, disabled)) {
                    warning = true
                    notice = "Could not save chat settings."
                }
            }
            GuiAction.RESTRICT_LOCATIONS -> save(values, restrict = !values.disableInRestrictedLocations)
            GuiAction.SMOOTH_LANDINGS -> if (!ZpbwRuntime.configureSmoothLandings(!values.smoothLandings)) {
                warning = true
                notice = "Could not save Smooth Landings (Visual)."
            }
            GuiAction.CAMERA_INTERPOLATION -> if (!ZpbwRuntime.configureCameraInterpolation(!values.cameraInterpolation)) {
                warning = true
                notice = "Could not save Camera Interpolation (Visual)."
            }
            GuiAction.RESET_BLINKWARP -> {
                warning = !ZpbwRuntime.resetBlinkwarpToOptimizedDefaults()
                notice = if (warning) "Could not save optimized Blinkwarp defaults." else "Optimized Blinkwarp defaults applied."
            }
            GuiAction.MOVING_CHAINS -> if (!ZpbwRuntime.configureMovingChains(values.movingChains.next())) {
                warning = true
                notice = "Could not save Etherwarps While Moving."
            }
            GuiAction.OUTBOUND_PREDICTION -> if (!ZpbwRuntime.configureOutboundPrediction(!values.outboundPrediction)) {
                warning = true
                notice = "Could not save Outbound Prediction."
            }
            GuiAction.ALLOW_DEBUG_LOGGING -> if (!ZpbwRuntime.configureDebugLogging(!values.allowDebugLogging)) {
                warning = true
                notice = "Could not save Allow Debug Logging."
            }
            GuiAction.OVERLAY_TOGGLE -> save(values, values.overlay.copy(enabled = !values.overlay.enabled))
            GuiAction.SHOW_ALWAYS -> save(values, values.overlay.copy(showAlways = !values.overlay.showAlways))
            GuiAction.DEPTH -> save(values, values.overlay.copy(depth = !values.overlay.depth))
            GuiAction.FULL_BLOCK -> save(values, values.overlay.copy(fullBlock = !values.overlay.fullBlock))
            GuiAction.RENDER_MODE -> {
                val style = OverlayShape.entries[(values.overlay.style.ordinal + 1) % OverlayShape.entries.size]
                save(values, values.overlay.copy(style = style))
            }
            GuiAction.SUCCESS_FILL, GuiAction.SUCCESS_OUTLINE, GuiAction.FAIL_FILL, GuiAction.FAIL_OUTLINE -> {
                val color = OverlayColor.entries.first { it.action == action }
                picker = GuiPicker(color, ColorPickerDraft.fromArgb(color.read(values.overlay)))
                page = GuiPage.COLOR
            }
            GuiAction.COLOR_HEX -> {
                focus = action
                hexEditor.selectAll()
            }
            GuiAction.APPLY_COLOR -> {
                if (picker.hexValid && save(values, picker.color.write(values.overlay, picker.draft.argb))) page = GuiPage.OVERLAY
            }
            GuiAction.BLOCKS -> {
                page = GuiPage.BLOCKS
                filterBlocks("")
                focus = GuiAction.BLOCK_SEARCH
                blockSearch.selectAll()
            }
            GuiAction.BLOCK_SEARCH, GuiAction.BLOCK_CLEAR -> {
                if (action == GuiAction.BLOCK_CLEAR) filterBlocks("")
                focus = GuiAction.BLOCK_SEARCH
                blockSearch.selectAll()
            }
            GuiAction.BLOCK_OVERLAY -> saveBlocks(values.blockExclusions.copy(hideOnOverlay = !values.blockExclusions.hideOnOverlay))
            GuiAction.BLOCK_0, GuiAction.BLOCK_1, GuiAction.BLOCK_2, GuiAction.BLOCK_3,
            GuiAction.BLOCK_4, GuiAction.BLOCK_5, GuiAction.BLOCK_6 ->
                changeBlock(blockRows.indexOf(action), values.blockExclusions, remove = false)
            GuiAction.REMOVE_BLOCK_0, GuiAction.REMOVE_BLOCK_1, GuiAction.REMOVE_BLOCK_2,
            GuiAction.REMOVE_BLOCK_3, GuiAction.REMOVE_BLOCK_4, GuiAction.REMOVE_BLOCK_5, GuiAction.REMOVE_BLOCK_6 ->
                changeBlock(blockRemovals.indexOf(action), values.blockExclusions, remove = true)
            GuiAction.SOUND -> page = GuiPage.SOUND
            GuiAction.SOUND_TOGGLE -> save(values, values.overlay.copy(customSound = !values.overlay.customSound))
            GuiAction.SOUND_ON_FAILED -> save(values, values.overlay.copy(soundOnFailedWarps = !values.overlay.soundOnFailedWarps))
            GuiAction.SOUND_TIMING -> {
                val timing = if (values.overlay.soundTiming == EtherwarpSoundTiming.BLINKWARP) EtherwarpSoundTiming.ETHERWARP
                    else EtherwarpSoundTiming.BLINKWARP
                save(values, values.overlay.copy(soundTiming = timing))
            }
            GuiAction.PICK_SOUND -> {
                refreshSounds(values, "", 0)
                page = GuiPage.SOUND_PICKER
                focus = GuiAction.SOUND_SEARCH
                soundSearch.selectAll()
            }
            GuiAction.SOUND_SEARCH -> {
                focus = GuiAction.SOUND_SEARCH
                soundSearch.selectAll()
            }
            GuiAction.PREVIEW_SOUND -> values.resolvedSoundId?.let { playPreview(it, values.overlay) }
            GuiAction.PREVIEW_0, GuiAction.PREVIEW_1, GuiAction.PREVIEW_2,
            GuiAction.PREVIEW_3, GuiAction.PREVIEW_4, GuiAction.PREVIEW_5 -> {
                picker.sounds.getOrNull(soundPreviews.indexOf(action))?.let { playPreview(it, values.overlay) }
            }
            GuiAction.SOUND_PREVIOUS -> filterSounds(picker.search, picker.soundPage - 1)
            GuiAction.SOUND_NEXT -> filterSounds(picker.search, picker.soundPage + 1)
            GuiAction.SOUND_0, GuiAction.SOUND_1, GuiAction.SOUND_2, GuiAction.SOUND_3,
            GuiAction.SOUND_4, GuiAction.SOUND_5 -> {
                val selected = picker.sounds.getOrNull(soundRows.indexOf(action)) ?: return
                if (save(values, values.overlay.copy(soundId = selected))) page = GuiPage.SOUND
            }
            GuiAction.BACK -> page = if (page == GuiPage.SOUND_PICKER) GuiPage.SOUND else GuiPage.OVERLAY
            GuiAction.LINE_WIDTH, GuiAction.COLOR_PLANE, GuiAction.COLOR_HUE, GuiAction.COLOR_ALPHA,
            GuiAction.SOUND_PITCH, GuiAction.SOUND_VOLUME -> Unit
            GuiAction.COPY_LOGS -> {
                if (!values.allowDebugLogging) return
                notice = COPYING_LOGS
                if (!exportingLogs) {
                    exportingLogs = true
                    ZpbwClient.copyLogs(minecraft) { result ->
                        exportingLogs = false
                        if (notice == COPYING_LOGS) {
                            warning = result.warning
                            notice = result.notice
                        }
                    }
                }
            }
            GuiAction.GITHUB -> ConfirmLinkScreen.confirmLinkNow(this, URI.create(ZpbwMessages.REPOSITORY))
            GuiAction.GITHUB_ISSUES -> ConfirmLinkScreen.confirmLinkNow(this, URI.create("${ZpbwMessages.REPOSITORY}/issues"))
            GuiAction.CLOSE -> onClose()
        }
        if (page != previousPage) {
            stopPreview()
        }
        if (focus !in availableActions(page, values(), picker)) focus = null
    }

    private fun filterBlocks(query: String, first: Int = 0) {
        val window = blocks.window(ZpbwRuntime.blockExclusions, query, minecraft.connection?.searchTrees())
        picker = picker.copy(blocks = window.scrollTo(first))
        hoveredBlock = null
    }

    private fun scrollBlocks(first: Int) {
        picker = picker.copy(blocks = picker.blocks.scrollTo(first))
        hoveredBlock = null
        if (focus in blockRows || focus in blockRemovals) focus = null
    }

    private fun saveBlocks(next: BlockExclusions): Boolean {
        warning = !ZpbwRuntime.configureBlockExclusions(next)
        notice = if (warning) "Could not save block exclusions." else null
        return !warning
    }

    private fun changeBlock(slot: Int, settings: BlockExclusions, remove: Boolean) {
        val row = picker.blocks.at(slot)?.entry ?: return
        val adding = row.active(settings) == null
        if (remove && (row.bundled || adding)) return
        if (!saveBlocks(if (remove) row.remove(settings) else row.toggle(settings))) return
        if (adding) {
            filterBlocks("")
            blockSearch.selectAll()
            focus = GuiAction.BLOCK_SEARCH
        } else {
            if (remove) filterBlocks(picker.blocks.query, picker.blocks.first)
            focus = if (remove) null else blockRows[slot]
        }
    }

    private fun blockKey(event: KeyEvent, values: ClickGuiValues): Boolean {
        val key = event.key()
        val window = picker.blocks
        val editing = focus == GuiAction.BLOCK_SEARCH
        if (key == InputConstants.KEY_ESCAPE) {
            if (window.query.isEmpty()) return false
            activate(GuiAction.BLOCK_CLEAR, values)
            return true
        }
        if (key == InputConstants.KEY_PAGEUP || key == InputConstants.KEY_PAGEDOWN) {
            scrollBlocks(window.first + if (key == InputConstants.KEY_PAGEUP) -blockRows.size else blockRows.size)
            return true
        }
        val slot = blockRows.indexOf(focus)
        if (key == InputConstants.KEY_MINUS && (!editing || window.query.isEmpty())) {
            val selected = if (slot >= 0) slot else blockRows.indexOf(hoveredBlock)
            val row = window.at(selected)?.entry
            if (row != null && !row.bundled && row.active(values.blockExclusions) != null) {
                changeBlock(selected, values.blockExclusions, remove = true)
                return true
            }
        }
        if ((editing || slot >= 0) && (key == InputConstants.KEY_DOWN || key == InputConstants.KEY_UP)) {
            val step = if (key == InputConstants.KEY_DOWN) 1 else -1
            var i = if (editing) window.first else window.first + slot + step
            while (i in window.lines.indices && window.lines[i].entry == null) i += step
            if (i < 0) focus = GuiAction.BLOCK_SEARCH
            if (i in window.lines.indices) {
                scrollBlocks(window.first.coerceIn(i - blockRows.lastIndex, i))
                focus = blockRows[i - picker.blocks.first]
            }
            return true
        }
        if (!editing) return false
        if (key == InputConstants.KEY_RETURN || key == InputConstants.KEY_NUMPADENTER) {
            if (window.query.isNotBlank()) blockRows.indices.firstOrNull { window.at(it)?.entry != null }
                ?.let { changeBlock(it, values.blockExclusions, remove = false) }
        } else blockSearch.keyPressed(event)
        return true
    }

    // Resource reloads can restore a missing choice while the picker is open.
    private fun refreshSounds(values: ClickGuiValues, search: String, page: Int) {
        catalogSize = minecraft.soundManager.availableSounds.size
        catalogResolution = values.resolvedSoundId
        soundCatalog = EtherwarpAudio.catalog()
        filterSounds(search, page)
    }

    private fun filterSounds(search: String, page: Int) {
        val matches = searchSounds(soundCatalog, search)
        val batch = soundRows.size
        val pages = ((matches.size + batch - 1) / batch).coerceAtLeast(1)
        val current = page.coerceIn(0, pages - 1)
        picker = GuiPicker(search = search, sounds = matches.drop(current * batch).take(batch), soundPage = current, soundPages = pages)
    }

    private fun save(values: ClickGuiValues, overlay: EtherwarpOptions = values.overlay,
                     restrict: Boolean = values.disableInRestrictedLocations): Boolean {
        if (ZpbwRuntime.configureEtherwarpOptions(restrict, overlay)) {
            if (notice == ETHERWARP_SAVE_ERROR) {
                notice = null
                warning = false
            }
            return true
        }
        warning = true
        notice = ETHERWARP_SAVE_ERROR
        return false
    }

    private fun showSaveNotice(message: String) {
        if (message.endsWith("config could not be saved.", ignoreCase = true)) {
            warning = true
            notice = "Could not save to config."
        }
    }

    private fun values(): ClickGuiValues = with(ZpbwRuntime.settingsSnapshot()) {
        var overlay = pendingLineWidth?.let { etherwarpOverlay.copy(lineWidth = it) } ?: etherwarpOverlay
        pendingSoundAdjustment?.let { overlay = updateSoundOption(overlay, checkNotNull(activeSlider), it) }
        val resolved = if (page == GuiPage.SOUND || page == GuiPage.SOUND_PICKER)
            EtherwarpAudio.effectiveSoundId(overlay.soundId) else overlay.soundId
        ClickGuiValues(enabled, noSneakDelay, chainMax, timeoutTicks, reducedChatLogs, disableChatLogs,
            disableInRestrictedLocations, overlay, smoothLandings, outboundPrediction, movingChains, cameraInterpolation,
            allowDebugLogging, blockExclusions, ZpbwRuntime.configLoadFailed, resolved, leftClickEtherwarp,
            updateResult = if (page == GuiPage.GENERAL) ZpbwRuntime.updateResult else null)
    }

    private fun viewport(): ClickGuiViewport? {
        val window = minecraft.window
        if (window.width <= 0 || window.height <= 0 || width <= 0 || height <= 0) return null
        return ClickGuiViewport(window.width, window.height, width, height)
    }

    override fun removed() {
        blockGrab = null
        hoveredBlock = null
        scrollbarGrab = null
        activeSlider = null
        pendingLineWidth = null
        pendingSoundAdjustment = null
        focus = null
        stopPreview()
        releasePanel()
        super.removed()
    }

    private fun releasePanel() {
        val surface = panel ?: return
        panel = null
        surface.close()
    }

    private inner class PanelTexture(val width: Int, val height: Int) : AutoCloseable {
        val texture = NativeGuiTexture(minecraft.textureManager, PANEL_TEXTURE, width, height)
        private val raster = ClickGuiSurface(width, height, MemoryUtil.memByteBuffer(texture.pixels.pointer, width * height * 4))

        fun update(frame: ClickGuiFrame) = raster.update(frame, texture::upload)

        override fun close() {
            try { raster.close() } finally { texture.close() }
        }
    }

    companion object {
        private val categoryMemory = GuiCategoryMemory()
        private val HEX_INPUT = Regex("#?[0-9a-fA-F]{0,8}")
        private val SOUND_QUERY = Regex("[A-Za-z0-9:._/ -]{0,80}")
        private val DRAG_CONTROLS = setOf(GuiAction.LINE_WIDTH, GuiAction.SOUND_VOLUME, GuiAction.SOUND_PITCH,
            GuiAction.COLOR_PLANE, GuiAction.COLOR_HUE, GuiAction.COLOR_ALPHA)
        private const val COPYING_LOGS = "Copying debug logs…"
        private const val ETHERWARP_SAVE_ERROR = "Could not save Etherwarp settings."
        private val PANEL_TEXTURE = Identifier.fromNamespaceAndPath("zpbw", "dynamic/menu")
    }
}
