package com.hawkslol.zpbw

import com.hawkslol.zpbw.geometry.BlockExclusions
import com.hawkslol.zpbw.geometry.EtherwarpPredictor
import com.hawkslol.zpbw.overlay.EtherwarpOverlay
import com.hawkslol.zpbw.visual.SmoothLandings
import com.hawkslol.zpbw.overlay.EtherwarpOptions
import com.hawkslol.zpbw.overlay.EtherwarpAudio
import com.hawkslol.zpbw.mixin.ZpbwPlayerAccessor
import com.hawkslol.zpbw.mixin.ZpbwGameModeAccessor
import com.hawkslol.zpbw.mixin.ZpbwMinecraftAccessor
import com.hawkslol.zpbw.nativebridge.NativeIdentity
import com.hawkslol.zpbw.nativebridge.NativeTeleportContract
import com.hawkslol.zpbw.nativebridge.NativeResponseStep
import com.hawkslol.zpbw.nativebridge.NativePacketSemantics
import net.minecraft.world.phys.EntityHitResult
import net.minecraft.world.item.ItemStack
import net.fabricmc.loader.api.FabricLoader
import net.minecraft.client.Minecraft
import com.mojang.blaze3d.platform.InputConstants
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.client.multiplayer.MultiPlayerGameMode
import net.minecraft.client.gui.screens.inventory.InventoryScreen
import net.minecraft.client.player.LocalPlayer
import net.minecraft.network.Connection
import net.minecraft.network.chat.Component
import net.minecraft.network.protocol.Packet
import net.minecraft.network.protocol.common.ServerboundKeepAlivePacket
import net.minecraft.network.protocol.common.ServerboundPongPacket
import net.minecraft.network.protocol.ping.ServerboundPingRequestPacket
import net.minecraft.network.protocol.game.*
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.PositionMoveRotation
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.Relative
import net.minecraft.world.entity.player.Player
import net.minecraft.world.entity.player.Inventory
import net.minecraft.world.inventory.ContainerInput
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.phys.Vec3

/** User-owned prediction only. No automatic use, guessed response, proxy, or heartbeat ownership. */
object ZpbwRuntime {
    private const val LANDING_HEIGHT_OFFSET = 0.05
    private val miningReplay = MiningReplayGate()
    enum class Mode { OFF, OBSERVE, REPLAY }
    private val mc get() = Minecraft.getInstance()
    private sealed interface Held {
        data class Wire(val packet: Packet<*>, val occurrence: Long =
            NativeDispatchScopes.currentSend?.id ?: NativeDispatchScopes.occurrenceId()) : Held
        data class Action(val name: String, val run: Runnable, val captureId: Long =
            NativeDispatchScopes.actionId ?: NativeDispatchScopes.occurrenceId()) : Held
        data class InventorySwap(val run: Runnable, val captureId: Long = NativeDispatchScopes.occurrenceId()) : Held
    }
    private val chain = ChainLedger<Pending, Held>(responseContract = NativeTeleportContract.sequence)
    private val externalOwnership = PredictionOwnership()
    private var queuedUse = false
    private var physicsBefore: Pair<LocalPlayer, List<Double>>? = null
    private var physicsRebases = 0
    private val warpTimeouts = ServerTickTimeouts<Connection>()
    private val stallGuard = ExperimentalStallGuard<Connection>()
    private var outboundPrediction = true
    private var movingChains = MovingChainMode.PREFER_NO_LAGBACK
    private val dropGuard = ReplayDropGuard()
    private var cancelledDropPlayer: LocalPlayer? = null
    private class ReplayProgress(val owner: Pending, val epoch: Long, val authority: Pose) {
        var motionRequests = 0
        var requests = 0
    }
    private var replayProgress: ReplayProgress? = null
    private var repairRecovery = false
    private var timeoutTicks = 20
    private var firstInstall = true
    internal var leftClickEtherwarp = false
        private set
    private var reducedChatLogs = false
    private var disableChatLogs = false
    internal var disableInRestrictedLocations = true
        private set
    internal var blockExclusions = BlockExclusions.DEFAULT
        private set
    internal var overlayOptions = EtherwarpOptions()
        private set
    private var mismatchFollowup: MismatchFollowup? = null
    private val firstInstallNotice = FirstInstallNotice()
    private val updateChecker by lazy { UpdateChecker(ZpbwClient.version, NativeIdentity.TARGET) }
    internal val updateResult: UpdateCheckResult? get() = updateChecker.snapshot()
    private val updateNotification = UpdateNotification()
    private var updateResultLogged = false
    private var updateNoticeShown = false
    private var mode = Mode.OFF
    private var rayAttempt = 0L
    private var generation = 0L
    @Volatile private var epoch = 0L
    private var observed = 0
    private var replayed = 0
    private var failed = 0
    private var motionCorrections = 0
    private var configErrors = 0
    private var realTeleports = 0
    @Volatile private var connected: Connection? = null
    private var world: ClientLevel? = null
    private var sessionPlayer: LocalPlayer? = null
    private var handling: Handling? = null
        set(value) {
            field = value
            value?.let { recoveryFence.beginAuthority(it.stream, it.packet) }
        }
    private var nativeRotation: Pair<Connection, ClientboundPlayerRotationPacket>? = null
    private var bypass = false
    private var replayingUseClick = false
    private var replayUseInput: net.minecraft.world.entity.player.Input? = null
    private var lastNotice = 0L
    private var recoveringUntil = 0L
    private var recoveryAdmissionReady = false
    private val recoveryFence = RecoveryPredictionFence<Connection>()
    private var lastRecoveryBlockReason: String? = null
    private fun recoveryBoundaryPending() = mode == Mode.REPLAY && chain.count == 0 && recoveryBarrier == null &&
        recoveryFence.awaitingFreshBoundary(connected)
    private data class RecoveryBarrier(val owner: Pending, val seed: Pose, var authority: Pose,
                                       var receivedTeleport: Boolean = false, var admissionProof: Boolean = true)
    private var recoveryBarrier: RecoveryBarrier? = null
    private var recoveryPhysics: Pair<RecoveryBarrier, Pose>? = null
    private val recoveryResume = RecoveryResumeGate()
    private val recoveryResumePending get() = recoveryResume.pending
    private var sourceCollision: Triple<LocalPlayer, Boolean, Boolean>? = null
    private var sentRotation: Pair<Float, Float>? = null
    private val transmittedCollisions = TransmittedCollisionHistory()
    private val movementInputs = MovementInputHistory()
    private val transmittedPosition = TransmittedPositionHistory()
    private val settlementSample = SettlementSampleGate()
    private val transmittedControls = TransmittedControlHistory()
    private val carriedSlots = CarriedSlotHistory<Connection>()
    private val meleeHistory = MeleeAttackHistory()
    private class MeleeClick(val weapon: QueuedMeleeWeapon, action: Runnable) : Runnable by action
    private data class WaitingInput(val name: String, val warp: Boolean, val stream: Connection,
        val player: LocalPlayer, val level: ClientLevel, val slot: Int, val item: ItemStack,
        val offhand: ItemStack, val yaw: Float, val pitch: Float, val position: Vec3,
        val deadline: ServerTickTimeouts.Stamp, val ticks: Int, val action: Runnable, val waitForLanding: Boolean,
        val afterSettlementSample: Boolean, val allowBlockToolWear: Boolean = false, val airBow: Boolean = false,
        val stallBow: Boolean = false, val useKeyReleasedAtCapture: Boolean = false,
        val inputOccurrence: Long? = null, val orderedBowSwap: Boolean = false,
        val meleeWeapon: QueuedMeleeWeapon? = null,
        val captureId: Long =
            NativeDispatchScopes.actionId ?: NativeDispatchScopes.occurrenceId()) {
        val startedAt = deadline.pings
        val nativeStartedAt = deadline.nativeTicks
        val quickTap = QueuedBowQuickTap(captureId, nativeStartedAt, useKeyReleasedAtCapture, inputOccurrence)
    }
    private val waitingInputs = ArrayDeque<WaitingInput>()
    private data class WheelSelection(val earlier: WaitingInput, val target: Int)
    private var wheelSelection: WheelSelection? = null
    private var dispatchingInput: WaitingInput? = null
    private val airBowCadence = RecoveryUseCadence()
    private var airBowOwner: AirBowInputOwner<LocalPlayer, ClientLevel, Connection>? = null
    // Uninvoked native intents stay in the existing bounded FIFO, never in old motion.
    private var retainedBowOwner: Pending? = null
    private var retainedBowInputOwner: AirBowInputOwner<LocalPlayer, ClientLevel, Connection>? = null
    private val retainedBowItemContext = RetainedBowItemContext()
    private var capturingOrderedBowSwap = false
    private var retainedBowReleaseOwner: Pending? = null
    private var retainedBowReleaseContext: AirBowInputOwner<LocalPlayer, ClientLevel, Connection>? = null
    private val retainedBowCadence = RecoveryUseCadence()
    // Occurrence provenance only: these are original input-method entries, never synthetic ticks.
    private var nativeInputOccurrence: Long? = null
    private var completedInputOccurrence: Long? = null
    private var inputHeadCapture: Long? = null
    private var inputHeadUseDown = true
    private var inputUseQueryDown: Boolean? = null
    private var inputUseQueryCount = 0
    private val physicalUsePass = OriginalUsePassSample()
    private var retainedInputTail = false
    private var capturingQueuedUseCredit = false
    private val retainedBowUseGate = RetainedBowUseGate<LocalPlayer>()
    // Non-owning identity alias; the successor action remains only in the bounded existing FIFO.
    private var recordedClosedHoldSuccessor: WaitingInput? = null
    private val retainedBowMetadataFence = RetainedBowMetadataFence<Pending>()
    private var retainedBowMetadataDeadline: ServerTickTimeouts.Stamp? = null
    private var retainedBowMetadataTicks = 20
    private data class BowMetadataHandling(val owner: Pending, val packet: ClientboundSetEntityDataPacket,
        val using: Boolean, val wasUsing: Boolean)
    private var retainedBowMetadataHandling: BowMetadataHandling? = null
    private var inputDispatchCancelled = false
    private var inputDispatchedThisTick = false
    private var queuedTickAim: Pair<Float, Float>? = null
    private data class VisibleLook(val player: LocalPlayer, val yaw: Float, val pitch: Float,
                                   val oldYaw: Float, val oldPitch: Float)
    private var visibleLook: VisibleLook? = null
    private val teleportIds = SessionTeleportIdHistory()
    private val events = ArrayDeque<String>()
    private val observations = ArrayDeque<Observation>()
    private val log by lazy { ZpbwLog() }
    internal val allowDebugLogging get() = log.enabled
    internal val sneakTiming = SneakUseTrace { log.record(it) }
    private val eyeStudy = EyeHeightStudy()
    private val settingsStore by lazy { ZpbwSettingsStore(FabricLoader.getInstance().gameDir.resolve("config/zpbw")) }
    internal val configLoadFailed get() = settingsStore.loadFailed

    private data class Pending(val generation: Long, val stream: Connection, val player: LocalPlayer,
        val level: ClientLevel, var target: Vec3, var source: PositionMoveRotation,
        var sourcePose: Pose, val started: Long, val dependent: Boolean,
        var use: ServerboundUseItemPacket? = null, val queuedInput: Boolean = false,
        var rayTrace: com.hawkslol.zpbw.geometry.EtherwarpTrace? = null,
        val predictionContext: String, val repairStamp: ExperimentalStallGuard.Stamp? = null,
        val outboundExperiment: Boolean = false, var outboundComparison: OutboundPredictionComparison? = null,
        val movingChainsMode: MovingChainMode = MovingChainMode.PREFER_NO_LAGBACK,
        var eyeSample: EyeHeightStudy.Sample? = null) {
        var flatStep: FlatStepHistory? = null
    }
    private data class MismatchFollowup(val generation: Long, val initialId: Int, val target: Vec3,
                                       val started: Long, var count: Int = 0)
    private data class Observation(val stream: Connection, val target: Vec3,
        val source: PositionMoveRotation, val started: Long, var use: ServerboundUseItemPacket? = null)
    private data class Handling(val stream: Connection, val packet: ClientboundPlayerPositionPacket,
        val pending: Pending?, val advanced: Pose?, val recovery: Boolean, var invalid: Boolean = false,
        val preserveAim: Pair<Float, Float>? = null, val transportRecovery: Boolean = false,
        val repairResponse: Boolean = false)
    private data class Pose(val move: PositionMoveRotation, val old: Vec3, val yawOld: Float, val pitchOld: Float,
        val ground: Boolean, val horizontal: Boolean, val vertical: Boolean, val below: Boolean) {
        fun restore(player: LocalPlayer) {
            player.setPos(move.position()); player.deltaMovement = move.deltaMovement()
            player.yRot = move.yRot(); player.xRot = move.xRot()
            player.setOldPosAndRot(old, yawOld, pitchOld)
            player.setOnGround(ground); player.horizontalCollision = horizontal
            player.verticalCollision = vertical; player.verticalCollisionBelow = below
        }
        fun at(position: Vec3) = copy(move = PositionMoveRotation(position, Vec3.ZERO, move.yRot(), move.xRot()), old = position,
            ground = false, horizontal = false, vertical = false, below = false)
        companion object {
            fun of(player: LocalPlayer) = Pose(PositionMoveRotation.of(player), player.oldPosition(), player.yRotO, player.xRotO,
                player.onGround(), player.horizontalCollision, player.verticalCollision, player.verticalCollisionBelow)
        }
    }

    fun initialize() {
        try {
            val loaded = settingsStore.loadWithResult()
            val settings = loaded.settings
            log.enabled = settings.allowDebugLogging
            loaded.diagnostics.forEach { event(it) }
            if (loaded.normalizationPending) configErrors++
            timeoutTicks = settings.timeoutTicks
            chain.configureMaximum(settings.chainMax)
            firstInstall = settings.firstInstall
            leftClickEtherwarp = settings.leftClickEtherwarp
            reducedChatLogs = settings.reducedChatLogs
            disableChatLogs = settings.disableChatLogs
            disableInRestrictedLocations = settings.disableInRestrictedLocations
            blockExclusions = settings.blockExclusions
            overlayOptions = settings.etherwarpOverlay
            SmoothLandings.configure(settings.smoothLandings)
            SmoothLandings.configureInterpolation(settings.cameraInterpolation)
            outboundPrediction = settings.outboundPrediction
            movingChains = settings.movingChains
            NoSneakDelay.configure(settings.noSneakDelay)
            mode = if (settings.enabled) Mode.REPLAY else Mode.OFF
        } catch (failure: Exception) {
            firstInstall = false // An unreadable existing config is not a fresh installation.
            configErrors++; event("CONFIG_READ_FAILED type=${failure.javaClass.simpleName}")
        }
        event("INITIALIZED version=${ZpbwClient.version} enabled=${mode == Mode.REPLAY} orderedActions=true chainmax=${chain.maximum} observe=automatic timeoutTicks=$timeoutTicks")
        updateChecker.start()
    }
    fun select(requested: Mode): String {
        check(mc.isSameThread)
        if (requested == Mode.OBSERVE && chain.count > 0) return "Use /zpbw off first; let the current chain settle."
        if (requested != mode) invalidateRecoveryAdmission()
        if (requested == Mode.OFF) {
            settlementSample.reset()
            SmoothLandings.clear()
            cancelWaitingInputs("disabled")
            mode = requested; event("MODE OFF pending=${chain.count}")
            if (!saveSettings()) return "Disabled, but config could not be saved."
            return "Disabled Zero Ping Blinkwarp." // Existing pending predictions still settle or fall back without kicking.
        }
        observations.clear(); mode = requested; event("MODE $requested")
        if (!saveSettings()) return "Setting changed, but config could not be saved."
        return if (requested == Mode.REPLAY && recoveryFence.isSuspended(connected))
            "Enabled Zero Ping Blinkwarp. Waiting for server synchronization."
        else if (requested == Mode.REPLAY) "Enabled Zero Ping Blinkwarp."
            else "Observation active. Vanilla gameplay remains unchanged."
    }
    fun configureTimeout(ticks: Int): String {
        check(mc.isSameThread)
        val normalized = ticks.coerceIn(2, 20)
        timeoutTicks = normalized
        event("TIMEOUT_SETTING ticks=$normalized")
        val message = "Set Blinkwarp timeout to $normalized ticks."
        return if (saveSettings()) message else "$message Config could not be saved."
    }

    fun chainMaximum(): Int = chain.maximum

    internal fun resetBlinkwarpToOptimizedDefaults(): Boolean {
        check(mc.isSameThread)
        val preset = settingsSnapshot().copy(enabled = true, chainMax = 3, timeoutTicks = 8, smoothLandings = false, cameraInterpolation = false,
            movingChains = MovingChainMode.PREFER_NO_LAGBACK)
        try {
            settingsStore.saveStrict(preset)
        } catch (failure: Exception) {
            configErrors++
            event("BLINKWARP_DEFAULTS_SAVE_FAILED type=${failure.javaClass.simpleName}")
            return false
        }
        if (mode != Mode.REPLAY) {
            invalidateRecoveryAdmission()
            observations.clear()
            mode = Mode.REPLAY
        }
        chain.configureMaximum(preset.chainMax)
        timeoutTicks = preset.timeoutTicks
        movingChains = preset.movingChains
        SmoothLandings.configure(preset.smoothLandings)
        SmoothLandings.configureInterpolation(preset.cameraInterpolation)
        event("BLINKWARP_DEFAULTS_APPLIED enabled=${preset.enabled} chainmax=${preset.chainMax} timeoutTicks=$timeoutTicks smoothLandings=${preset.smoothLandings} movingChains=${preset.movingChains.key}")
        return true
    }

    internal fun configureSmoothLandings(enabled: Boolean): Boolean {
        check(mc.isSameThread)
        try {
            settingsStore.saveStrict(settingsSnapshot().copy(smoothLandings = enabled))
        } catch (failure: Exception) {
            configErrors++
            event("SMOOTH_LANDINGS_SAVE_FAILED type=${failure.javaClass.simpleName}")
            return false
        }
        SmoothLandings.configure(enabled)
        return true
    }

    internal fun configureCameraInterpolation(enabled: Boolean): Boolean {
        check(mc.isSameThread)
        try {
            settingsStore.saveStrict(settingsSnapshot().copy(cameraInterpolation = enabled))
        } catch (failure: Exception) {
            configErrors++
            event("CAMERA_INTERPOLATION_SAVE_FAILED type=${failure.javaClass.simpleName}")
            return false
        }
        SmoothLandings.configureInterpolation(enabled)
        return true
    }

    internal fun configureMovingChains(value: MovingChainMode): Boolean {
        check(mc.isSameThread)
        try { settingsStore.saveStrict(settingsSnapshot().copy(movingChains = value)) }
        catch (failure: Exception) {
            configErrors++; event("MOVING_CHAINS_SAVE_FAILED type=${failure.javaClass.simpleName}")
            return false
        }
        movingChains = value
        event("MOVING_CHAINS_SETTING mode=${value.key}")
        return true
    }

    private fun waitForMovingLanding(player: LocalPlayer) =
        movingChains == MovingChainMode.PREFER_NO_LAGBACK &&
            chain.tail?.value?.movingChainsMode == MovingChainMode.PREFER_NO_LAGBACK && player.input.moveVector.lengthSquared() > 0

    internal fun configureDebugLogging(enabled: Boolean): Boolean {
        check(mc.isSameThread)
        try { settingsStore.saveStrict(settingsSnapshot().copy(allowDebugLogging = enabled)) }
        catch (failure: Exception) {
            configErrors++
            event("DEBUG_LOG_SETTING_WRITE_FAILED type=${failure.javaClass.simpleName}")
            return false
        }
        log.enabled = enabled
        if (!enabled) {
            // Discard incomplete diagnostic samples. Gameplay ownership is independent.
            connected?.let(NativeDispatchScopes::clear)
            observations.clear()
            mismatchFollowup = null
            sneakTiming.reset(epoch)
        }
        return true
    }

    internal fun configureOutboundPrediction(enabled: Boolean): Boolean {
        check(mc.isSameThread)
        try { settingsStore.saveStrict(settingsSnapshot().copy(outboundPrediction = enabled)) }
        catch (failure: Exception) {
            configErrors++
            event("OUTBOUND_PREDICTION_SAVE_FAILED type=${failure.javaClass.simpleName}")
            return false
        }
        outboundPrediction = enabled
        if (!enabled) settlementSample.reset()
        event("OUTBOUND_PREDICTION enabled=$enabled pending=${chain.count}")
        return true
    }

    internal fun configureLeftClickEtherwarp(enabled: Boolean): Boolean {
        check(mc.isSameThread)
        try { settingsStore.saveStrict(settingsSnapshot().copy(leftClickEtherwarp = enabled)) }
        catch (failure: Exception) {
            configErrors++
            event("LCEW_SAVE_FAILED type=${failure.javaClass.simpleName}")
            return false
        }
        leftClickEtherwarp = enabled
        if (!enabled) LeftClickEtherwarp.cancel()
        return true
    }

    internal fun canDispatchLeftClick(player: LocalPlayer) =
        nativeInputOccurrence != null && dispatchingInput == null && !inputDispatchedThisTick &&
            !bypass && handling == null && waitingInputs.isEmpty() && retainedBowOwner == null &&
            recoveryBarrier == null && !recoveryResumePending && !recoveryBoundaryPending() &&
            !positionReportPending() && !waitForMovingLanding(player) && chain.canAdd

    internal fun leftClickTick(connection: Connection) = warpTimeouts.stamp(connection)?.nativeTicks
    internal val latestWarpGeneration get() = chain.tail?.generation

    internal fun configureBlockExclusions(value: BlockExclusions): Boolean {
        check(mc.isSameThread)
        try { settingsStore.saveStrict(settingsSnapshot().copy(blockExclusions = value)) }
        catch (failure: Exception) {
            configErrors++
            event("EXCLUSIONS_SAVE_FAILED type=${failure.javaClass.simpleName}")
            return false
        }
        blockExclusions = value
        EtherwarpOverlay.clear()
        return true
    }

    internal fun configureEtherwarpOptions(restrict: Boolean, overlay: EtherwarpOptions): Boolean {
        check(mc.isSameThread)
        try {
            settingsStore.saveStrictIfChanged(settingsSnapshot().copy(disableInRestrictedLocations = restrict, etherwarpOverlay = overlay))
        } catch (failure: Exception) {
            configErrors++
            event("ETHERWARP_OPTION_SAVE_FAILED type=${failure.javaClass.simpleName}")
            return false
        }
        disableInRestrictedLocations = restrict
        if (overlayOptions.customSound != overlay.customSound || overlayOptions.soundTiming != overlay.soundTiming ||
            overlayOptions.soundId != overlay.soundId) EtherwarpAudio.clear()
        overlayOptions = overlay
        return true
    }

    internal fun etherwarpLocationRestricted() = disableInRestrictedLocations && EtherwarpLocations.restricted(mc)

    /** The renderer only reads the current source. It never allocates or advances transport ownership. */
    internal fun etherwarpOverlayOrigin(): Vec3? =
        if (chain.nativeFallback) null else chain.tail?.value?.takeIf { identity(it) }?.target

    internal fun configureChatLogs(reduced: Boolean, disabled: Boolean): Boolean {
        check(mc.isSameThread)
        try {
            settingsStore.saveStrict(settingsSnapshot().copy(reducedChatLogs = reduced, disableChatLogs = disabled))
        } catch (failure: Exception) {
            configErrors++
            event("CHAT_LOG_SETTING_WRITE_FAILED type=${failure.javaClass.simpleName}")
            return false
        }
        reducedChatLogs = reduced
        disableChatLogs = disabled
        event("CHAT_LOG_SETTING reduced=$reduced disabled=$disabled")
        return true
    }

    fun configureChainMaximum(value: Int): Boolean {
        check(mc.isSameThread)
        val normalized = value.coerceIn(1, 5)
        val old = chain.maximum
        try { settingsStore.saveStrict(settingsSnapshot().copy(chainMax = normalized)) }
        catch (failure: Exception) {
            configErrors++
            event("CHAIN_MAX_WRITE_FAILED type=${failure.javaClass.simpleName} retained=$old")
            return false
        }
        chain.configureMaximum(normalized)
        event("CHAIN_MAX_SETTING previous=$old value=$normalized pending=${chain.count} queued=${waitingInputs.size}")
        return true
    }

    /** Netty receive boundary only: no player, journal, chat or packet-send access here. */
    @JvmStatic fun received(connection: Connection, packet: Packet<*>) {
        observeRepairTiming(connection, packet)
        if (packet is ClientboundPlayerPositionPacket) recoveryFence.received(connection)
        WarpTimeoutPackets.receive(warpTimeouts, connection, packet).forEach { expiry ->
            mc.execute { expire(connection, expiry) }
        }
    }

    private fun observeRepairTiming(connection: Connection, packet: Packet<*>) {
        when (packet) {
            is net.minecraft.network.protocol.common.ClientboundPingPacket -> stallGuard.ping(connection, packet.id, System.nanoTime())
            is ClientboundBundlePacket -> packet.subPackets().forEach { observeRepairTiming(connection, it) }
        }
    }

    /** Runs only at existing client-thread boundaries, after the source tick is committed. */
    private fun repairStalledPrediction() {
        if (externalPredictionActive() || bypass || handling != null ||
            chain.nativeFallback || recoveryBarrier != null) return
        val p = chain.head?.value ?: return
        val stamp = p.repairStamp ?: return
        val now = System.nanoTime()
        if (!identity(p) || !stallGuard.stale(p.stream, stamp, now)) return
        val entries = chain.pendingSnapshot()
        if (!entries.all { it.cut && it.value.use != null } ||
            !warpTimeouts.restartForRecovery(p.stream, entries.map { it.generation }, 20)) return
        event("EXPERIMENTAL_STALL generation=${p.generation} ageUs=${(now - p.started)/1000} pending=${chain.count} retained=${chain.size} ${stallGuard.diagnostics(p.stream, now, stamp)}")
        repairRecovery = true
        recover("experimental_server_stall", retainForRecovery = true)
        releaseRecoveryHoldToNative("experimental_server_stall")
    }

    private fun expire(connection: Connection, expiry: ServerTickTimeouts.Expiry) {
        attach()
        val pending = chain.head?.value
        if (recoveryBarrier == null && pending != null && connected === connection && identity(pending) &&
            handling == null && !bypass) {
            val entries = chain.pendingSnapshot()
            // Finish any already-open source tick under the existing path. This prototype
            // drains only uses whose original input/movement/TickEnd has fully closed.
            if (entries.all { it.cut && it.value.use != null } &&
                warpTimeouts.restartAfterExpiry(connection, expiry, entries.map { it.generation }, 20)) {
                event("TIMEOUT generation=${expiry.generation} ticks=${expiry.ticks}")
                recover("server_tick_timeout", timeout = expiry.ticks, retainForRecovery = true)
                releaseRecoveryHoldToNative()
                return
            }
        }
        if (!warpTimeouts.claim(expiry)) return
        if (recoveryBarrier != null) {
            finishRecoveryBarrier("recovery_ping_deadline", restore = true)
            return
        }
        if (connected === connection && pending != null && identity(pending)) {
            event("TIMEOUT generation=${expiry.generation} ticks=${expiry.ticks}")
            recover("server_tick_timeout", timeout = expiry.ticks)
        }
    }
    private fun drainTimeouts() {
        val connection = connected ?: return
        warpTimeouts.expiredTickets().forEach { expire(connection, it) }
    }

    @JvmStatic fun channelClosed(connection: Connection) {
        stallGuard.unbind(connection)
        NativeDispatchScopes.clear(connection)
        warpTimeouts.suspend(connection)
        externalOwnership.invalidateConnection(connection)
    }

    /** No state handoff is allowed while either transport or already-committed input is owned. */
    fun acquireExternalPrediction(owner: Any?): Boolean {
        if (!mc.isSameThread || owner == null) return false
        attach()
        refreshExternalSession()
        if (mc.connection?.hasClientLoaded() != true) return false
        val acquired = externalOwnership.tryAcquire(owner, true, PredictionOwnership.DrainState(
            pending = chain.count, retained = chain.size, actions = chain.hasActions || queuedUse || waitingInputs.isNotEmpty() || dispatchingInput != null ||
                retainedBowOwner != null || retainedBowUseGate.drawing,
            handling = handling != null || nativeRotation != null, replaying = bypass || replayingUseClick || replayUseInput != null,
            sourcePhysics = sourceCollision != null || physicsBefore != null || recoveryPhysics != null || recoveryResumePending || movementInputs.hasRebase ||
                inputDispatchedThisTick || queuedTickAim != null || visibleLook != null,
            recovery = System.nanoTime() < recoveringUntil,
            inputCommitted = NoSneakDelay.hasCommitment() || LeftClickEtherwarp.busy))
        if (acquired) {
            settlementSample.reset()
            SmoothLandings.clear()
            invalidateRecoveryAdmission()
            mismatchFollowup = null
            observations.clear() // Do not attribute external uses to an old passive ray.
        }
        return acquired
    }
    fun ownsExternalPrediction(owner: Any?): Boolean {
        if (!mc.isSameThread || owner == null) return false
        refreshExternalSession()
        return externalOwnership.owns(owner, true)
    }
    fun releaseExternalPrediction(owner: Any?): Boolean {
        if (!mc.isSameThread || owner == null) return false
        refreshExternalSession()
        return externalOwnership.release(owner, true)
    }
    private fun refreshExternalSession() {
        val stream = mc.connection?.connection?.takeIf { it.isConnected }
        externalOwnership.bind(stream, mc.level, mc.player)
    }
    fun externalPredictionActive(): Boolean {
        if (mc.isSameThread) refreshExternalSession()
        return externalOwnership.active()
    }

    fun configureNoSneakDelay(enabled: Boolean? = null): String {
        check(mc.isSameThread)
        NoSneakDelay.configure(enabled ?: !NoSneakDelay.enabled)
        val message = "${if (NoSneakDelay.enabled) "Enabled" else "Disabled"} NoSneakDelay."
        event("NSD_MODE enabled=${NoSneakDelay.enabled}")
        return if (saveSettings()) message else "$message Config could not be saved."
    }
    fun canSendSneakEarly() = !externalPredictionActive() && chain.count == 0 && handling == null && !bypass &&
        !recoveryResumePending && System.nanoTime() >= recoveringUntil

    /** A first use precedes this tick's input sample. A newly pressed key alone does not
     * arm the server's Etherwarp. NSD's earlier native input is already in this history.
     * Dependent uses retain their existing queued-input semantics. */
    private fun predictionSneak(): Boolean? = if (chain.count == 0 && dispatchingInput == null)
        transmittedControls.input.shift() else NoSneakDelay.sneakForPrediction()
    fun sneakEvent(detail: String) = event("NSD_$detail pending=${chain.count}")

    private fun timingPlayer() = mc.player?.takeIf {
        it === sessionPlayer && mc.level === world && mc.connection?.connection === connected
    }

    @JvmStatic fun traceSneakBinding(down: Boolean) {
        if (allowDebugLogging && timingPlayer() != null) sneakTiming.binding(down)
    }

    @JvmStatic fun traceUseEntry() {
        if (!allowDebugLogging || !mc.isSameThread) return
        val player = timingPlayer() ?: return
        sneakTiming.click(NativeDispatchScopes.actionId, mc.options.keyShift.isDown,
            player.input.keyPresses.shift(), transmittedControls.input.shift(), dispatchingInput != null || bypass)
    }

    private fun traceSend(packet: Packet<*>, rotationResponse: Boolean) {
        val player = timingPlayer() ?: return
        val replay = bypass || replayProgress != null || dispatchingInput != null
        val sequence = when (packet) {
            is ServerboundPlayerInputPacket -> return sneakTiming.sentInput(packet.input.shift(), replay)
            is ServerboundMovePlayerPacket -> {
                if (packet.hasPosition() && !replay && handling == null && !rotationResponse) sneakTiming.position()
                return
            }
            is ServerboundUseItemPacket -> packet.sequence
            is ServerboundUseItemOnPacket -> packet.sequence
            else -> return
        }
        sneakTiming.use(if (packet is ServerboundUseItemPacket) "item" else "block", sequence,
            NativeDispatchScopes.actionId, mc.options.keyShift.isDown, player.input.keyPresses.shift(),
            transmittedControls.input.shift(), replay)
    }

    /** Route armed shovel actions and valid Etherwarp block clicks into the native item ability. */
    @JvmStatic fun redirectShovelBlockUse(player: LocalPlayer, hand: InteractionHand,
                                         hit: net.minecraft.world.phys.BlockHitResult): net.minecraft.world.InteractionResult? {
        if (externalPredictionActive()) return null
        if ((bypass && !replayingUseClick) || !mc.isSameThread || mode != Mode.REPLAY || player !== mc.player ||
            hand != InteractionHand.MAIN_HAND) return null
        if (chain.nativeFallback || etherwarpLocationRestricted()) return null
        val level = mc.level ?: return null
        val game = mc.gameMode ?: return null
        if (game.isSpectator || player.cooldowns.isOnCooldown(player.mainHandItem)) return null
        val sneaking = predictionSneak() ?: (player.isShiftKeyDown || mc.options.keyShift.isDown)
        val shovelRoute = ShovelBlockUsePolicy.routes(player.mainHandItem, sneaking, level.getBlockState(hit.blockPos),
                hit.direction, level.getBlockState(hit.blockPos.above()).isAir)
        val warpRoute = (chain.count > 0 || sneaking) && EtherwarpPredictor.qualifiesForBlockUse(player.mainHandItem, sneaking) &&
            EtherwarpPredictor.predictCurrentEtherwarpForRotation(player.yRot, player.xRot, chain.tail?.value?.target,
                sneakingOverride = predictionSneak(), exclusions = blockExclusions)?.succeeded == true
        if (!shovelRoute && !warpRoute) return null
        if (warpRoute) event("ETHERWARP_BLOCK_USE_ROUTED pending=${chain.count}")
        event("SHOVEL_BLOCK_USE_ROUTED hand=$hand block=${hit.blockPos} face=${hit.direction}")
        return ShovelBlockUsePolicy.consumeRoutedUse { game.useItem(player, hand) }
    }

    @JvmStatic fun beforeUse(player: Player, hand: InteractionHand): Boolean {
        if (externalPredictionActive()) return false
        queuedUse = false
        if (bypass || !mc.isSameThread || player !== mc.player) return false
        if (chain.nativeFallback) return false
        if (hand != InteractionHand.MAIN_HAND) {
            queuedUse = deferAction("offhand_use") { mc.gameMode!!.useItem(player, hand) }
            return queuedUse
        }
        attach()
        repairStalledPrediction()
        val local = mc.player ?: return false
        val level = mc.level ?: return false
        val stream = mc.connection?.connection ?: return false
        if (stallGuard.blocksAdmission(stream, System.nanoTime())) {
            if (chain.count == 0 || chain.nativeFallback) return false
            queuedUse = queueInput("use", false) { mc.gameMode!!.useItem(local, hand) }
            return true // Only an unfinished source commitment may postpone this native action.
        }
        if (recoveryBarrier != null || recoveryResumePending) {
            queuedUse = queueInput("use", false) { mc.gameMode!!.useItem(local, hand) }
            return true
        }
        val recoveryBoundary = recoveryBoundaryPending()
        if (recoveryFence.isSuspended(stream) && !recoveryBoundary) return false
        if (!stream.isConnected || local.isPassenger ||
            local.isFallFlying || local.isInWater || local.isInLava || !local.isAlive || mc.gui.screen() != null) {
            recover("use_outside_envelope"); return false
        }
        if (mode != Mode.REPLAY && chain.count > 0) recover("vanilla_use_after_off")
        // Unresolved work remains native until genuine authority and its following
        // fresh input/TickEnd boundary restore prediction admission.
        // Server has not received held intermediate displacement. Dependent rays start at the
        // preceding predicted landing, never at an unsent advanced client position.
        val anchor = if (mode == Mode.REPLAY) chain.tail?.value?.target else null
        val predictionSneak = predictionSneak()
        val predicted = if (etherwarpLocationRestricted()) null else EtherwarpPredictor.predictCurrentEtherwarpForRotation(local.yRot, local.xRot, anchor,
            sneakingOverride = predictionSneak, exclusions = blockExclusions, countSkips = allowDebugLogging, captureTrace = allowDebugLogging && mode == Mode.REPLAY)
        if (allowDebugLogging && predicted != null) {
            val attempt = ++rayAttempt
            predicted.diagnostics.forEach { event("PREDICTION_RAY attempt=$attempt nextGeneration=${generation + 1} pending=${chain.count} $it") }
        }
        val unshifted = predicted?.takeIf { it.succeeded }?.landingFeetPosition?.add(0.0, LANDING_HEIGHT_OFFSET, 0.0)
        if (recoveryBoundary) {
            if (unshifted == null) return false
            queuedUse = queueInput("warp_use", true) { mc.gameMode!!.useItem(local, hand) }
            event("RECOVERY_CLICK_QUEUED kind=warp_use queued=${waitingInputs.size}")
            return true
        }
        if (unshifted == null && dispatchingInput?.warp == true) {
            cancelInputDispatch("queued_target_changed")
            queuedUse = true
            return true
        }
        if (dispatchingInput == null && (waitingInputs.isNotEmpty() || inputDispatchedThisTick)) {
            queuedUse = queueInput(if (unshifted != null) "warp_use" else "use", unshifted != null) { mc.gameMode!!.useItem(local, hand) }
            return true
        }
        if (unshifted == null) {
            event("USE_NO_PREDICTION pending=${chain.count} predictionSneak=$predictionSneak sentSneak=${transmittedControls.input.shift()} sampledSneak=${local.isShiftKeyDown} keySneak=${mc.options.keyShift.isDown}")
            if (FastActionPolicy.keepPendingOnVanillaUse(chain.count)) {
                queuedUse = deferAction("use") { mc.gameMode!!.useItem(local, hand) }
                return queuedUse
            }
            recover("invalid_dependent_prediction")
            return false // Invalid real uses remain vanilla, not manufactured successful teleports.
        }
        val positionPending = positionReportPending() || waitForMovingLanding(local)
        if (mode == Mode.REPLAY && dispatchingInput == null && (positionPending || !chain.canAdd)) {
            queuedUse = queueInput("warp_use", true) { mc.gameMode!!.useItem(local, hand) }
            return true
        }
        if (mode == Mode.REPLAY && (positionPending || !chain.canAdd)) {
            event("USE_BACKPRESSURE pending=${chain.count} max=${chain.maximum} sourceCut=${chain.tail?.cut}")
            notice(ZpbwMessages.waiting(chain.count, chain.maximum))
            return true
        }
        if (mode != Mode.REPLAY) {
            if (!allowDebugLogging) return false
            while (observations.size >= 32) observations.removeFirst()
            observations.addLast(Observation(stream, unshifted, PositionMoveRotation.of(local), System.nanoTime()))
            event("OBSERVE_USE_PREPARED target=${xyz(unshifted)}")
            return false
        }
        val target = unshifted
        // Explicit coalescing before the next real use: original inputs/commands/natural TickEnds
        // pass in order; obsolete intermediate XYZ must not replay at a later destination.
        forwardEnvelope(stream, chain.coalesce(), "next_use")
        val sourcePose = Pose.of(local).let { if (anchor == null) it else it.at(anchor) }
        val predictionContext = if (!allowDebugLogging) "" else "rayOrigin=${xyz(sourcePose.move.position())} " +
            "sentPosition=${transmittedPosition.position} sentLook=$sentRotation velocity=${xyz(local.deltaMovement)} " +
            "playerTick=${local.tickCount} queued=${dispatchingInput != null} sneak=$predictionSneak"
        generation++
        if (chain.count == 0) epoch++ // New independent chain, not an old scheduled callback's owner.
        chain.add(generation, Pending(generation, stream, local, level, target, sourcePose.move,
            sourcePose, System.nanoTime(), anchor != null, queuedInput = dispatchingInput != null, rayTrace = predicted.trace,
            predictionContext = predictionContext, repairStamp = stallGuard.stamp(stream, System.nanoTime()),
            outboundExperiment = chain.tail?.value?.outboundExperiment ?: outboundPrediction,
            movingChainsMode = chain.tail?.value?.movingChainsMode ?: movingChains))
        val budget = dispatchingInput
        if (!warpTimeouts.startAt(stream, generation, budget?.ticks ?: timeoutTicks, budget?.deadline)) {
            recover(if (budget == null) "session_transition" else "server_tick_timeout", timeout = budget?.ticks)
            return budget != null
        }
        event("PREPARED generation=$generation pending=${chain.count} anchor=${xyz(sourcePose.move.position())} target=${xyz(target)}")
        return false // Actual vanilla use/sequence passes BEFORE previous confirmations.
    }

    @JvmStatic fun withNativeSelection(game: MultiPlayerGameMode, packet: Packet<*>, send: Runnable) {
        if (mc.isSameThread && game === mc.gameMode) carriedSlots.withSelection(packet, send)
        else send.run()
    }

    /** Vanilla removes from the selected stack before sending an unconditional single/all drop. */
    @JvmStatic fun cancelUnsafeHotbarDrop(player: LocalPlayer, wholeStack: Boolean): Boolean {
        if (!mc.isSameThread || player !== mc.player || externalPredictionActive()) return false
        if (!dropGuard.inProtectedCallback) {
            if (retainedBowOwner != null) cancelWaitingInputs("recovery_bow_drop_boundary")
            if (bypass || handling != null || chain.nativeFallback) return false
            val tail = chain.tail ?: return false
            if (!identity(tail.value)) return false
            // Before the first source cut vanilla still owns the live action, including its original drop.
            if (!tail.cut && !tail.value.dependent && recoveryBarrier == null) return false
        }
        if (mc.options.keyDrop.isDown) cancelledDropPlayer = player
        event("INPUT_CANCELLED kind=hotbar_drop wholeStack=$wholeStack slot=${player.inventory.selectedSlot} reason=drop_requires_fresh_input")
        notice(ZpbwMessages.plain("Item drop cancelled. Press Drop again after Blinkwarp settles."))
        return true
    }

    /** Only a new press can rearm a keyboard drop that was cancelled during this hold. */
    @JvmStatic fun afterKeyboardClick(action: Int, key: KeyEvent) {
        val owner = cancelledDropPlayer ?: return
        if (mc.player !== owner) {
            cancelledDropPlayer = null
            return
        }
        val drop = mc.options.keyDrop
        if (!drop.matches(key)) return
        when (action) {
            InputConstants.PRESS -> cancelledDropPlayer = null
            // Native click just credited every matching binding. Remove only Drop's new credit.
            InputConstants.REPEAT -> drop.consumeClick()
        }
    }

    @JvmStatic fun capture(connection: Connection, packet: Packet<*>): Boolean {
        if (externalPredictionActive()) return false
        // A separate native Rotate reply is neither speculative movement nor a teleport ACK.
        if (NativeRotationResponseScope.isCurrentResponse(connection, packet)) return false
        if (bypass || handling != null || connection !== connected) return false
        if (!mc.isSameThread) {
            if (NativeThreadControlPolicy.allows(packet)) return false
            val owner = epoch
            mc.execute { if (epoch == owner && connected === connection && chain.count > 0) recover("off_thread_gameplay") }
            return false // Never swallow off-thread packets or take heartbeat ownership.
        }
        if (retainedBowOwner != null && dispatchingInput == null) {
            val drawRelease = packet is ServerboundPlayerActionPacket &&
                packet.action == ServerboundPlayerActionPacket.Action.RELEASE_USE_ITEM &&
                (retainedBowUseGate.drawing && mc.player?.let(retainedBowUseGate::canRelease) == true ||
                    originalBowMetadataRelease(packet))
            if (mc.gui.screen() != null || mc.gui.overlay() != null)
                cancelWaitingInputs("recovery_bow_screen_boundary")
            else if (packet is ServerboundSetCarriedItemPacket && packet.slot != retainedBowInputOwner?.slot)
                cancelWaitingInputs("recovery_bow_selection_boundary")
            else if (!drawRelease && (FastActionPolicy.worldAction(packet) || NativePacketSemantics.swing(packet)))
                cancelWaitingInputs("recovery_bow_untracked_action")
        }
        // Vanilla's hand swap can reach the server before its inventory update returns.
        // The old stone may still pass the local stack check while the server already holds pearls.
        if (packet is ServerboundPlayerActionPacket && packet.action == ServerboundPlayerActionPacket.Action.SWAP_ITEM_WITH_OFFHAND) {
            val pending = waitingInputs.iterator()
            while (pending.hasNext()) {
                val input = pending.next()
                if (input.name == "offhand_use" && input.stream === connection) {
                    pending.remove()
                    event("INPUT_CAPTURE_CANCELLED kind=offhand_use reason=hand_swap capture=${input.captureId}")
                }
            }
        }
        val tail = chain.tail ?: return false
        if (!identity(tail.value)) {
            // Vanilla may clear its world/install the configuration listener before
            // the next tick refresh. Existing lifecycle cleanup owns that discard.
            reconcileCaptureSession(tail, { attach() }, { chain.tail }) { recover("session_changed") }
            return false
        }
        if (chain.nativeFallback) return false // Only future original native sends; no old journal replay.
        if (packet is ServerboundUseItemPacket && tail.value.use == null && !tail.cut) return false
        if (packet is ServerboundPongPacket || packet is ServerboundKeepAlivePacket ||
            packet is ServerboundChatPacket || packet is ServerboundChatCommandPacket ||
            packet is ServerboundChatCommandSignedPacket || packet is ServerboundPingRequestPacket) return false
        if (recoveryBarrier != null) {
            // Failed speculation never becomes a burst of old motion, input or TickEnds.
            // Keep only the same bounded inventory/container synchronization journal.
            if (RecoveryPacketPolicy.discard(packet)) return true
            if (FastActionPolicy.retains(packet)) {
                try {
                    chain.retain(Held.Wire(packet))
                    if (packet is ServerboundSetCarriedItemPacket) carriedSlots.captured()
                    return true
                } catch (_: IllegalStateException) { finishRecoveryBarrier("recovery_buffer_limit", restore = true) }
            } else finishRecoveryBarrier("unsupported_recovery_${packet.javaClass.simpleName}", restore = true)
            return false
        }
        if (!tail.cut && !tail.value.dependent) return false
        if (!tail.cut && packet is ServerboundMovePlayerPacket && !packet.hasPosition()) return false
        if (!tail.cut && packet is ServerboundClientTickEndPacket) {
            forwardEnvelope(connection, chain.coalesce(), "source_tick")
            return false // Exactly this original source TickEnd passes once before local prediction.
        }
        val fastAction = tail.cut && FastActionPolicy.retains(packet)
        // Slot synchronization stays in its original tick position beside held movement.
        // The local selected slot already changed through vanilla's input handler.
        if (fastAction || packet is ServerboundMovePlayerPacket || packet is ServerboundClientTickEndPacket ||
            packet is ServerboundPlayerInputPacket || packet is ServerboundPlayerCommandPacket || NativePacketSemantics.swing(packet)) {
            try {
                chain.retain(Held.Wire(packet), action = fastAction)
                if (packet is ServerboundSetCarriedItemPacket) carriedSlots.captured()
                if (fastAction && allowDebugLogging) event("FAST_ACTION_QUEUED kind=${kind(packet)} pending=${chain.count}")
                if (allowDebugLogging) event("RETAIN generation=${tail.generation} kind=${kind(packet)} size=${chain.size}")
                return true
            } catch (_: IllegalStateException) {
                recover("packet_buffer_limit")
                return packet is ServerboundMovePlayerPacket || (fastAction && FastActionPolicy.worldAction(packet))
            }
        }
        recover("unsupported_outgoing_${packet.javaClass.simpleName}")
        return false
    }

    /** Only reached after the real send delegate; cancelled capture never reaches it. */
    @JvmStatic fun beforeSendDelegate(connection: Connection, packet: Packet<*>) {
        if (connection !== connected) return
        if (mc.isSameThread && packet is ServerboundPlayerInputPacket) LeftClickEtherwarp.sending(connection, packet)
        if (mc.isSameThread) replayProgress?.let { progress ->
            progress.requests++
            if (packet is ServerboundMovePlayerPacket || packet is ServerboundClientTickEndPacket ||
                packet is ServerboundPlayerInputPacket || packet is ServerboundAcceptTeleportationPacket) progress.motionRequests++
        }
        if (mc.isSameThread && packet is ServerboundUseItemPacket && packet.hand == InteractionHand.MAIN_HAND &&
            !bypass && handling == null) {
            val pending = chain.tail?.takeIf { !it.cut }?.value
            if (pending != null && pending.outboundExperiment && !pending.dependent && pending.use == null &&
                pending.outboundComparison == null && identity(pending) && !externalPredictionActive()) {
                val local = pending.player.position()
                val sent = transmittedPosition.position?.let { Vec3(it.x, it.y, it.z) }
                val sneak = predictionSneak()
                fun ray(origin: Vec3) = EtherwarpPredictor.predictCurrentEtherwarpForRotation(
                    packet.yRot, packet.xRot, origin, sneakingOverride = sneak,
                    countSkips = allowDebugLogging, captureTrace = allowDebugLogging, exclusions = blockExclusions)
                val localRay = ray(local)
                val sentRay = sent?.let { if (it == local) localRay else ray(it) }
                val comparison = OutboundPredictionComparison(local, sent, packet.yRot, packet.xRot, localRay, sentRay)
                if (comparison.excluded) {
                    // No position was predicted yet. Withdraw only the unsent preparation,
                    // leaving the original use and subsequent native response untouched.
                    if (chain.withdrawPreparation(pending.generation)) {
                        warpTimeouts.cancel(pending.generation)
                        epoch++
                        event("PREDICTION_EXCLUDED generation=${pending.generation}")
                    } else recover("excluded_outbound_target", restore = false)
                } else pending.outboundComparison = comparison
                comparison.selected?.let { selected ->
                    pending.target = selected.landingFeetPosition!!.add(0.0, LANDING_HEIGHT_OFFSET, 0.0)
                    pending.rayTrace = selected.trace
                    val trace = selected.trace
                    if (trace != null && !pending.queuedInput && pending.player.deltaMovement.y > 0 &&
                        kotlin.math.abs(trace.eyeHeight - 1.27) < 0.00001) {
                        sneakTiming.atUse(NativeDispatchScopes.actionId)?.let { click ->
                            val alternate = try { EtherwarpPredictor.standingEyeAtUse(trace) }
                                catch (_: RuntimeException) { null }
                            pending.eyeSample = eyeStudy.capture(pending.generation, packet.sequence, click,
                                pending.player.pose.name, pending.target, alternate, LANDING_HEIGHT_OFFSET)
                        }
                    }
                }
                if (allowDebugLogging) event("OUTBOUND_PREDICTION_SAMPLE generation=${pending.generation} sequence=${packet.sequence} " +
                    "local=$local sent=$sent yaw=${packet.yRot} pitch=${packet.xRot} " +
                    "localTarget=${localRay?.landingFeetPosition} sentTarget=${sentRay?.landingFeetPosition} " +
                    "selected=${comparison.selection} issuedTarget=${pending.target}")
            }
        }
        log.recordIfEnabled {
            val send = NativeDispatchScopes.delegating(connection, packet) ?: return
            "SEND_REQUEST occurrence=${send.id} action=${send.action} kind=${kind(packet)}"
        }
    }
    @JvmStatic fun afterSend(connection: Connection, packet: Packet<*>) {
        if (!mc.isSameThread || connection !== connected) return
        if (packet is ServerboundAttackPacket) {
            val player = mc.player
            if (player == null || player !== sessionPlayer || mc.level !== world || externalPredictionActive())
                meleeHistory.clear()
            else meleeHistory.sent(player.inventory.selectedSlot, player.mainHandItem, warpTimeouts.stamp(connection)?.nativeTicks)
        }
        if (packet is ServerboundPlayerActionPacket && packet.action == ServerboundPlayerActionPacket.Action.RELEASE_USE_ITEM)
            retainedBowOwner?.let { retainedBowMetadataFence.originalReleaseSent(it, nativeInputOccurrence, packet) }
        if (packet is ServerboundUseItemPacket) {
            if (retainedBowMetadataFence.pending) cancelWaitingInputs("recovery_bow_item_state_new_use")
            retainedBowMetadataFence.newUse()
        }
        val rotationResponse = NativeRotationResponseScope.isCurrentResponse(connection, packet)
        if (!bypass && handling == null && !rotationResponse && packet is ServerboundMovePlayerPacket)
            settlementSample.sent(if (allowDebugLogging) kind(packet) else "")
        // Include bypass replay and genuine native responses, but never retained packets.
        transmittedControls.sent(packet)
        if (allowDebugLogging) traceSend(packet, rotationResponse)
        NativeTeleportContract.combinedAcknowledgement(packet)?.let { acknowledged ->
            val position = acknowledged.position!!
            sentRotation = acknowledged.yaw!! to acknowledged.pitch!!
            transmittedPosition.position(position.x, position.y, position.z, regular = false)
            transmittedCollisions.combinedAcknowledgement()
            event("NATIVE_ACK_POSE kind=${acknowledged.step} xyz=${xyz(position)} collision=server_derived_false_false")
        }
        if (packet is ServerboundSetCarriedItemPacket) carriedSlots.sent(packet.slot, mc.gameMode)
        if (packet is ServerboundMovePlayerPacket) transmittedPosition.movementRequested(packet.hasPosition())
        if (packet is ServerboundMovePlayerPacket && packet.hasRotation())
            sentRotation = packet.getYRot(0f) to packet.getXRot(0f)
        // A genuine response or post-confirmation dependent look does not advance the
        // retained simulation. Track its actual wire flags separately from physics history.
        if (packet is ServerboundMovePlayerPacket)
            transmittedCollisions.sent(packet.isOnGround, packet.horizontalCollision(), handling == null && !rotationResponse &&
                !(chain.hasConfirmedPrefix && chain.tail?.let { !it.cut && it.value.dependent } == true))
        if (packet is ServerboundPlayerInputPacket) movementInputs.input(packet.input.shift())
        if (packet is ServerboundMovePlayerPacket && packet.hasPosition())
            movementInputs.position(teleportResponse = handling != null)
        if (packet is ServerboundMovePlayerPacket && packet.hasPosition())
            transmittedPosition.position(packet.getX(0.0), packet.getY(0.0), packet.getZ(0.0), regular = handling == null)
        if (packet is ServerboundClientTickEndPacket) {
            if (!bypass && handling == null) warpTimeouts.stamp(connection)?.nativeTicks?.let { tick ->
                mc.player?.let { retainedBowUseGate.tickEndSent(it, tick) }
                if (validateBowMetadataFence() && retainedBowMetadataFence.naturalTickEndSent()) {
                    retainedBowMetadataDeadline = null
                    event("RECOVERY_BOW_ITEM_STATE_FRESH_BOUNDARY")
                }
            }
            if (!bypass && handling == null) settlementSample.end(connection, mc.level, mc.player)?.let {
                event("SETTLEMENT_SAMPLE_READY generation=$it nativeTick=${mc.level?.gameTime}")
            }
            transmittedPosition.tickEnd()
            val resumed = recoveryResume.naturalTickEndSent()
            if (resumed != RecoveryResumeGate.Completion.WAITING) {
                if (resumed == RecoveryResumeGate.Completion.END_PROVED_DRAIN_GRACE) {
                    // Positive drain evidence only; the transport fence independently
                    // governs new predictions. The shared timer still protects late
                    // reconciliation, early NSD and external ownership.
                    recoveryAdmissionReady = true
                    event("RECOVERY_PROVED_DRAIN_ADMISSION_READY")
                }
                event("RECOVERY_INPUT_READY")
            }
            // Unissued waiting clicks have no server effects. They must not deadlock
            // admission; dispatch remains blocked until this original boundary leaves.
            val clean = handling == null && recoveryBarrier == null && chain.count == 0 && chain.size == 0 && !chain.nativeFallback &&
                !recoveryResumePending && !bypass && !externalPredictionActive() &&
                connection === mc.connection?.connection && mc.level === world &&
                mc.player?.let { it === sessionPlayer && it.isAlive && it.x.isFinite() && it.y.isFinite() &&
                    it.z.isFinite() && it.yRot.isFinite() && it.xRot.isFinite() } == true &&
                mc.gui.screen() == null && mc.gui.overlay() == null
            val recoveryBefore = if (allowDebugLogging && recoveryFence.isSuspended(connection)) recoveryFence.diagnostics(connection) else null
            if (recoveryFence.naturalTickEnd(connection, clean)) {
                recoveringUntil = 0L
                recoveryAdmissionReady = true
                lastRecoveryBlockReason = null
                event("RECOVERY_PREDICTION_RESUMED freshConnection=false nativeAuthority=true queued=${waitingInputs.size} $recoveryBefore")
            } else if (recoveryFence.isSuspended(connection)) {
                val reason = recoveryFence.blocker(connection, clean)
                if (reason != lastRecoveryBlockReason) {
                    lastRecoveryBlockReason = reason
                    event("RECOVERY_WAIT wait=$reason pending=${chain.count} retained=${chain.size} queued=${waitingInputs.size} $recoveryBefore")
                }
            } else {
                lastRecoveryBlockReason = null
            }
        }
        if (rotationResponse) {
            event("NATIVE_ROTATION_RESPONSE_REQUESTED ${kind(packet)}")
            return // No source cut, rollback-pose change or ledger response step.
        }
        if (packet is ServerboundUseItemOnPacket || packet is ServerboundUseItemPacket)
            recoveryFence.restart(connection) // An actual native use needs fresh authority; unissued clicks do not.
        if (externalPredictionActive()) return
        if (chain.nativeFallback) return // Sent history above remains current; no speculative source/aim work below.
        // A real native use outside a prepared generation can create a new future
        // teleport. A previous completed drain cannot authorize prediction past it.
        // This also covers offhand and replayed uses; no packet occurrence is invented.
        if (packet is ServerboundUseItemOnPacket || (packet is ServerboundUseItemPacket &&
                (bypass || handling != null || chain.tail?.let { !it.cut && it.value.use == null } != true))) {
            invalidateRecoveryAdmission()
        }
        if (bypass || handling != null) return
        if (packet is ServerboundUseItemPacket) {
            if (dispatchingInput != null || chain.hasConfirmedPrefix) queuedTickAim = packet.yRot to packet.xRot
            event("USE_REQUESTED sequence=${packet.sequence} yaw=${packet.yRot} pitch=${packet.xRot} pending=${chain.count}")
            if (allowDebugLogging) event("USE_CONTEXT sequence=${packet.sequence} sentPosition=${transmittedPosition.position} sentLook=$sentRotation sentSneak=${transmittedControls.input.shift()} local=${mc.player?.position()} velocity=${mc.player?.deltaMovement} nativeTick=${mc.level?.gameTime} nsdCommitment=${NoSneakDelay.hasCommitment()}")
            val tail = chain.tail
            if (tail != null && !tail.cut && tail.value.use == null) tail.value.use = packet
            else observations.lastOrNull { it.stream === connection && it.use == null }?.use = packet
        }
        val tail = chain.tail ?: return
        val p = tail.value
        if (packet is ServerboundMovePlayerPacket && !packet.hasPosition() && !tail.cut) {
            if (allowDebugLogging) event("SOURCE_STATE_REQUESTED generation=${p.generation} ${kind(packet)}")
            if (p.dependent && !chain.hasConfirmedPrefix) {
                // This real source movement updates the server's collision state, even before
                // any teleport confirms. Recovery must not resume the older grounded snapshot.
                val rollback = chain.head!!.value
                rollback.sourcePose = rollback.sourcePose.copy(ground = packet.isOnGround,
                    horizontal = packet.horizontalCollision(), vertical = packet.isOnGround, below = packet.isOnGround)
            }
        }
        if (packet !is ServerboundClientTickEndPacket || tail.cut || p.use == null || !identity(p)) return
        if (!p.dependent) {
            p.sourcePose = Pose.of(p.player)
            if (p.queuedInput) p.sourcePose = p.sourcePose.copy(move = PositionMoveRotation(
                p.sourcePose.move.position(), p.sourcePose.move.deltaMovement(), p.use!!.yRot, p.use!!.xRot))
            p.source = p.sourcePose.move
        }
        chain.cut(tail.generation)
        event("SOURCE_TICK_END_REQUESTED generation=${p.generation} source=${xyz(p.sourcePose.move.position())} yaw=${p.sourcePose.move.yRot()} pitch=${p.sourcePose.move.xRot()} target=${xyz(p.target)}")
        p.player.setPos(p.target); p.player.deltaMovement = Vec3.ZERO; p.player.setOldPosAndRot()
        if (!p.dependent && chain.count == 1 && !chain.hasConfirmedPrefix && recoveryBarrier == null)
            p.flatStep = FlatStepHistory(p.target.y - LANDING_HEIGHT_OFFSET, p.target, p.player.tickCount)
        SmoothLandings.begin(p.player, LANDING_HEIGHT_OFFSET)
        prepareReplayLook(p.player)
        if (p.dependent) {
            p.player.setOnGround(p.sourcePose.ground); p.player.horizontalCollision = p.sourcePose.horizontal
            p.player.verticalCollision = p.sourcePose.vertical; p.player.verticalCollisionBelow = p.sourcePose.below
        }
        // Independent source tick remains unchanged; no invented movement or TickEnd.
        event("LOCAL_PREDICTED generation=${p.generation} use=${p.use!!.sequence} elapsedUs=${(System.nanoTime()-p.started)/1000} pending=${chain.count}")
        EtherwarpAudio.onLocalWarp(p.player, p.source.position(), p.target, overlayOptions)
    }

    /** Coalesce XYZ in a dependent use's original source tick, retaining native look selection.
     * Position-only speculation must not advance the transmitted collision history. Native
     * sendPosition chooses its one appropriate packet; no extra packet or tick is constructed. */
    @JvmStatic fun sourceTick(player: LocalPlayer) {
        if (externalPredictionActive()) return
        if (!mc.isSameThread || player !== sessionPlayer) return
        if (outboundPrediction && chain.count == 0 && handling == null && !bypass &&
            settlementSample.begin(connected, mc.level, player))
            if (allowDebugLogging) event("SETTLEMENT_SAMPLE_BEGIN pose=${xyz(player.position())} velocity=${xyz(player.deltaMovement)} " +
                "ground=${player.onGround()} horizontal=${player.horizontalCollision} nativeTick=${mc.level?.gameTime}")
        val tail = chain.tail ?: return
        val p = tail.value
        if (!mc.isSameThread || handling != null || tail.cut || !p.dependent || p.use == null || player !== p.player || !identity(p)) return
        // Native click animations/input belong before this tick's movement. Waiting until
        // TickEnd would move a chained block-click swing after Rot (Grim PacketOrderO).
        forwardEnvelope(p.stream, chain.coalesce(), "source_before_move")
        val sender = player as ZpbwPlayerAccessor
        sender.`zpbw$setXLast`(player.x); sender.`zpbw$setYLast`(player.y); sender.`zpbw$setZLast`(player.z)
        sender.`zpbw$setPositionReminder`(if (NativeTeleportContract.responseIncludesMovementPosition) 0 else transmittedPosition.reminder)
        // Compare against the look actually sent, not a withheld tick's sender cache.
        // Unchanged straight chains must not manufacture redundant look updates.
        sender.`zpbw$setYRotLast`(sentRotation?.first ?: Math.nextUp(player.yRot))
        sender.`zpbw$setXRotLast`(sentRotation?.second ?: player.xRot)
        // After a real confirmation the server has moved to its acknowledged pose. Its
        // native response flags supersede the pre-teleport ground state for new uses.
        val physicsCollision = transmittedCollisions.simulation
            ?: chain.head!!.value.sourcePose.let { it.ground to it.horizontal }
        val collision = transmittedCollisions.sourceFlags(chain.hasConfirmedPrefix) ?: physicsCollision
        sender.`zpbw$setLastOnGround`(collision.first)
        sender.`zpbw$setLastHorizontalCollision`(collision.second)
        sourceCollision = Triple(player, player.onGround(), player.horizontalCollision)
        // Neither an unsent landing nor an unsent departure can change the source state.
        // Native teleport responses also preserve that prior simulation state.
        player.setOnGround(collision.first); player.horizontalCollision = collision.second
        p.sourcePose = p.sourcePose.copy(ground = physicsCollision.first, horizontal = physicsCollision.second,
            vertical = physicsCollision.first, below = physicsCollision.first)
        if (allowDebugLogging) event("SOURCE_XYZ_COALESCED generation=${p.generation}")
    }
    @JvmStatic fun sourceTickFinished(player: LocalPlayer) {
        if (externalPredictionActive()) return
        settlementSample.finish()
        val saved = sourceCollision ?: return
        sourceCollision = null
        if (player === saved.first) { player.setOnGround(saved.second); player.horizontalCollision = saved.third }
    }
    /** Only the successful original sendPosition return qualifies; finally cleanup cannot. */
    @JvmStatic fun sourceTickSucceeded(player: LocalPlayer) {
        if (externalPredictionActive()) return
        if (!mc.isSameThread || player !== sessionPlayer) return
        settlementSample.completed(connected, mc.level, player)?.let {
            if (allowDebugLogging) event("SETTLEMENT_SAMPLE_SENT generation=${it.generation} packets=${it.packets} " +
                "first=${it.firstPacket ?: "none_native_suppression"} pose=${xyz(player.position())}")
        }
    }
    /** The queued native click, its physics and its movement report share one input sample.
     * Restore both current and interpolated view before rendering; never override only the wire look. */
    @JvmStatic fun beginQueuedPhysicsTick(player: LocalPlayer) {
        if (!mc.isSameThread || player !== sessionPlayer || externalPredictionActive()) return
        val aim = queuedTickAim ?: return
        check(visibleLook == null)
        visibleLook = VisibleLook(player, player.yRot, player.xRot, player.yRotO, player.xRotO)
        player.yRot = aim.first; player.xRot = aim.second
        event("QUEUED_SOURCE_INPUT yaw=${aim.first} pitch=${aim.second} viewYaw=${visibleLook!!.yaw} viewPitch=${visibleLook!!.pitch}")
    }
    @JvmStatic fun finishQueuedPhysicsTick(player: LocalPlayer) {
        val view = visibleLook ?: return
        if (player !== view.player) return
        player.yRot = view.yaw; player.xRot = view.pitch
        player.yRotO = view.oldYaw; player.xRotO = view.oldPitch
        visibleLook = null
    }

    /** Every genuine handler runs. Mismatches restore authoritative interpretation, never kick. */
    @JvmStatic fun beforeNativeRotation(connection: Connection, packet: ClientboundPlayerRotationPacket) {
        if (!mc.isSameThread || externalPredictionActive()) return
        attach(connection)
        if (retainedBowMetadataFence.tracked) invalidateBowMetadataFence("recovery_bow_item_state_rotation_authority")
        check(nativeRotation == null)
        nativeRotation = connection to packet
        event("NATIVE_ROTATION_BEGIN pending=${chain.count}")
    }
    @JvmStatic fun beforeNativeRotationResponse(connection: Connection, incoming: ClientboundPlayerRotationPacket,
                                                packet: Packet<*>): NativeRotationResponseScope.Response? {
        if (!mc.isSameThread) return null
        val handler = nativeRotation ?: return null
        if (handler.first !== connection || handler.second !== incoming) return null
        return NativeRotationResponseScope.beginResponse(connection, handler, packet)
    }
    @JvmStatic fun afterNativeRotation(connection: Connection, packet: ClientboundPlayerRotationPacket) {
        if (!mc.isSameThread) return
        val current = nativeRotation ?: return
        if (current.first !== connection || current.second !== packet) return
        nativeRotation = null
        event("NATIVE_ROTATION_END pending=${chain.count}")
    }
    @JvmStatic fun beforeGenuine(connection: Connection, packet: ClientboundPlayerPositionPacket): Boolean {
        attach(connection)
        if (retainedBowMetadataFence.tracked) invalidateBowMetadataFence("recovery_bow_item_state_position_authority")
        repairStalledPrediction() // Includes a just-returned Ping/teleport batch before settlement.
        drainTimeouts() // Enforce the Netty deadline even if the packet queue runs before tasks.
        val duplicate = teleportIds.record(packet.id())
        realTeleports++
        if (externalPredictionActive()) return false // The external owner and vanilla own this handler.
        settlementSample.reset()
        event("TELEPORT id=${packet.id()} duplicate=$duplicate raw=${xyz(packet.change().position())} flags=${packet.relatives()} pending=${chain.count} velocity=${xyz(packet.change().deltaMovement())} yaw=${packet.change().yRot()} pitch=${packet.change().xRot()}")
        if (chain.nativeFallback) {
            SmoothLandings.clear()
            if (repairRecovery) {
                val head = chain.head
                val pending = head?.value
                if (pending != null && identity(pending) && head.cut && !duplicate &&
                    matches(pending.source, pending.target,
                        PositionMoveRotation.calculateAbsolute(pending.source, packet.change(), packet.relatives()), packet)) {
                    warpTimeouts.cancel(pending.generation)
                    chain.genuine(pending.generation, packet.id(), nativeRecovery = true)
                    handling = Handling(connection, packet, pending, null, false,
                        transportRecovery = true, repairResponse = true)
                    event("REPAIR_GENUINE_MATCH generation=${pending.generation} id=${packet.id()} pending=${chain.count}")
                } else {
                    handling = Handling(connection, packet, null, null, false)
                    if (retainedBowOwner != null) cancelWaitingInputs("unrelated_recovery_authority")
                    event("REPAIR_UNRELATED_AUTHORITY id=${packet.id()} pending=${chain.count}")
                }
                return false // Every original handler/reply runs; unmatched authority claims no issued ticket.
            }
            retireNativeFallback("genuine_authority_arrived")
            handling = Handling(connection, packet, null, null, false)
            return false // Original native fields/cleanup/replies; no guessed FIFO success or cache rebase.
        }
        val entry = chain.head
        val p = entry?.value
        if (p == null || connection !== p.stream) {
            SmoothLandings.clear()
            cancelWaitingInputs("unrelated_teleport")
            val observation = observations.firstOrNull { it.stream === connection && it.use != null }
            if (observation != null) {
                val absolute = PositionMoveRotation.calculateAbsolute(observation.source, packet.change(), packet.relatives())
                val match = matches(observation.source, observation.target, absolute, packet)
                if (match) observed++
                event("OBSERVE_RESULT id=${packet.id()} exact=$match waitUs=${(System.nanoTime()-observation.started)/1000} actual=${xyz(absolute.position())}")
                observations.removeFirst()
            }
            handling = Handling(connection, packet, null, null, System.nanoTime() < recoveringUntil)
            return false
        }
        val absolute = PositionMoveRotation.calculateAbsolute(p.source, packet.change(), packet.relatives())
        if (allowDebugLogging) p.outboundComparison?.let {
            event("OUTBOUND_PREDICTION_RESULT generation=${p.generation} id=${packet.id()} " +
                "duplicate=$duplicate ${it.result(absolute.position(), LANDING_HEIGHT_OFFSET)}")
        }
        val decision = ConfirmationPolicy.inspect(p.source, p.target, absolute, packet.relatives())
        val exact = decision.canReplay
        val identityValid = identity(p)
        if (allowDebugLogging) p.eyeSample?.let { sample ->
            p.eyeSample = null
            val excluded = when {
                !identityValid || p.use?.sequence != sample.sequence -> "identity"
                !entry.cut || duplicate || chain.count != 1 || recoveryBarrier != null -> "ambiguous_ownership"
                !decision.finite || !decision.supportedFlags || !decision.zeroVelocity -> "correction"
                else -> null
            }
            eyeStudy.observe(sample, absolute.position(), excluded)
        }
        warpTimeouts.cancel(p.generation) // Also covers main-thread/direct handler delivery.
        if (allowDebugLogging) event("CONFIRMATION_CHECK generation=${p.generation} id=${packet.id()} positionMatch=${decision.positionMatches} zeroVelocity=${decision.zeroVelocity} rotationMatch=${decision.rotationMatches} finite=${decision.finite} supportedFlags=${decision.supportedFlags} sourceYaw=${p.source.yRot()} sourcePitch=${p.source.xRot()} actualYaw=${absolute.yRot()} actualPitch=${absolute.xRot()} actualVelocity=${xyz(absolute.deltaMovement())} reason=${decision.reason}")
        if (identityValid && entry.cut && !duplicate && decision.motionCorrection) {
            val aim = p.player.yRot to p.player.xRot
            // Position was right, but replaying zero-velocity speculation would override real
            // server physics. Let the complete native handler apply that motion and cancel only
            // dependent speculation; preserve the user's camera after the genuine response.
            // The native handler preserves ground/collision state. Seed it from the actual
            // source-tick state, not the speculative chain's later grounded landing.
            recover(decision.reason, actual = absolute.position(), positionConfirmed = true)
            p.player.yRot = p.source.yRot(); p.player.xRot = p.source.xRot()
            handling = Handling(connection, packet, null, null, true, preserveAim = aim)
            return false
        }
        if (!identityValid || !entry.cut || duplicate || !exact) {
            event("MISMATCH generation=${p.generation} id=${packet.id()} exact=$exact cut=${entry.cut} distance=${absolute.position().distanceTo(p.target)} duplicate=$duplicate identity=$identityValid")
            if (allowDebugLogging && identityValid && entry.cut && !duplicate && decision.finite && !decision.positionMatches) {
                mismatchFollowup = MismatchFollowup(p.generation, packet.id(), p.target, System.nanoTime())
                event("PREDICTION_MISMATCH_CONTEXT generation=${p.generation} use=${p.use?.sequence} id=${packet.id()} " +
                    "${p.predictionContext} sourceAtCut=${xyz(p.source.position())} receivedVelocity=${xyz(absolute.deltaMovement())}")
            }
            if (allowDebugLogging && identityValid && decision.finite && !decision.positionMatches) p.rayTrace?.let { trace ->
                try {
                    EtherwarpPredictor.audit(trace, absolute.position()).forEach { detail ->
                        event("PREDICTION_MISMATCH_AUDIT generation=${p.generation} id=${packet.id()} $detail")
                    }
                } catch (_: RuntimeException) {
                    event("PREDICTION_MISMATCH_AUDIT generation=${p.generation} id=${packet.id()} unavailable=world_read_error")
                }
            }
            val reason = when {
                !identityValid -> "session_changed"
                !entry.cut -> "confirmation_before_source_tick"
                duplicate -> "duplicate_confirmation"
                else -> decision.reason
            }
            recover(reason, actual = absolute.position())
            handling = Handling(connection, packet, null, null, true)
            return false
        }
        chain.genuine(p.generation, packet.id())
        val barrier = recoveryBarrier
        val visibleAim = p.player.yRot to p.player.xRot
        if (barrier != null) {
            p.player.setOnGround(barrier.seed.ground)
            p.player.horizontalCollision = barrier.seed.horizontal
            p.player.verticalCollision = barrier.seed.vertical
            p.player.verticalCollisionBelow = barrier.seed.below
        }
        handling = Handling(connection, packet, p, if(barrier == null) Pose.of(p.player) else null, false,
            preserveAim = visibleAim.takeIf { barrier != null }, transportRecovery = barrier != null)
        p.player.yRot = p.source.yRot(); p.player.xRot = p.source.xRot()
        event("GENUINE_MATCH generation=${p.generation} id=${packet.id()} waitUs=${(System.nanoTime()-p.started)/1000}")
        return false // Vanilla owns its genuine Accept and PosRot, always.
    }

    @JvmStatic fun nativeResponse(connection: Connection, response: Packet<*>, genuine: ClientboundPlayerPositionPacket) {
        if (externalPredictionActive()) return
        val h = handling ?: return
        if (connection !== h.stream || genuine !== h.packet) return
        event("NATIVE_RESPONSE id=${genuine.id()} kind=${kind(response)}")
        val nativeObservation = NativeTeleportContract.observe(response)
        recoveryFence.nativeResponse(connection, genuine,
            nativeObservation?.step?.takeIf { nativeObservation.id == null || nativeObservation.id == genuine.id() })
        val p = h.pending ?: return
        try {
            val observation = nativeObservation ?: error("unexpected_native_response")
            observation.id?.let { check(it == genuine.id()) }
            observation.position?.let { position ->
                check(position.distanceToSqr(p.target) <= 1e-14)
                check(position.x.isFinite() && position.y.isFinite() && position.z.isFinite())
                check(observation.yaw!!.isFinite() && observation.pitch!!.isFinite())
                check(observation.yaw == p.player.yRot && observation.pitch == p.player.xRot)
            }
            if (observation.step == NativeResponseStep.POSITION_ROTATION)
                check(observation.wireCollision == (false to false))
            chain.response(genuine.id(), observation.step, nativeRecovery = h.repairResponse)
        } catch (_: IllegalStateException) { h.invalid = true }
    }

    /** Queue accounting stays independent of prediction leases and runs only after
     * the original native handler returns/throws on the actual client thread. */
    @JvmStatic fun nativePositionHandled(connection: Connection, packet: ClientboundPlayerPositionPacket) {
        if (!mc.isSameThread) return
        recoveryFence.processed(connection)
        val h = handling
        if (h == null || h.stream !== connection || h.packet !== packet)
            recoveryFence.invalidateAuthority(connection)
    }

    /** A thrown native handler cannot leave a scope or release a successful-looking suffix. */
    @JvmStatic fun abortedGenuine(connection: Connection, packet: ClientboundPlayerPositionPacket) {
        if (!mc.isSameThread) return
        val h = handling ?: return
        if (connection !== h.stream || packet !== h.packet) return
        handling = null
        recoveryFence.invalidateAuthority(connection)
        if (h.pending != null) {
            recover("native_handler_exception", restore = false, actual = mc.player?.position())
            mc.player?.let(::rebaseSender)
        }
        event("NATIVE_HANDLER_ABORTED id=${packet.id()}")
    }

    @JvmStatic fun afterGenuine(connection: Connection, packet: ClientboundPlayerPositionPacket) {
        if (externalPredictionActive()) return
        if (!mc.isSameThread) return
        val h = handling ?: return
        if (connection !== h.stream || packet !== h.packet) return
        handling = null
        recordMismatchFollowup(packet)
        val p = h.pending
        if (p != null) {
            if (!identity(p) || h.invalid) {
                recover("native_response_or_session_contract", restore = false, actual = mc.player?.position())
                mc.player?.let(::rebaseSender)
                return
            }
            try {
                val held = if (h.repairResponse) chain.settle(p.generation, packet.id(), nativeRecovery = true)
                    else chain.settle(p.generation, packet.id())
                if (!h.transportRecovery && chain.count == 0 &&
                    p.repairStamp?.let { stallGuard.stale(connection, it, System.nanoTime()) } == true) {
                    // A slow native handler can cross the age limit after beforeGenuine.
                    // Its genuine response is already complete; keep that actual pose, and
                    // forward only synchronization from the abandoned journal.
                    val authority = Pose.of(p.player)
                    recoveryBarrier = RecoveryBarrier(p, authority, authority).also { it.receivedTeleport = true }
                    event("EXPERIMENTAL_STALE_SETTLEMENT generation=${p.generation} discarded=${held.size} ${stallGuard.diagnostics(connection, System.nanoTime(), p.repairStamp)}")
                    finishRecoveryBarrier("genuine_drain_complete", restore = false, completed = held)
                    return
                }
                if (h.transportRecovery) {
                    val barrier = recoveryBarrier ?: error("retired_recovery_handler")
                    h.preserveAim?.let { (yaw, pitch) -> p.player.yRot = yaw; p.player.xRot = pitch }
                    barrier.authority = Pose.of(p.player)
                    barrier.receivedTeleport = true
                    event("RECOVERY_GENUINE generation=${p.generation} id=${packet.id()} pending=${chain.count}")
                    if (chain.count == 0) {
                        if (h.repairResponse) {
                            check(held.isEmpty())
                            chain.clear(); warpTimeouts.clear(); epoch++
                            recoveryBarrier = null; recoveryPhysics = null; repairRecovery = false
                            recoveryResume.reset()
                            if (retainedBowOwner === p)
                                event("RECOVERY_BOW_AUTHORITY_COMPLETE generation=${p.generation} id=${packet.id()} queued=${waitingInputs.size}")
                            event("REPAIR_GENUINE_DRAIN_COMPLETE id=${packet.id()}")
                        } else finishRecoveryBarrier("genuine_drain_complete", restore = false, completed = held)
                    }
                    event("VANILLA_HANDLER_COMPLETE id=${packet.id()} pose=${xyz(p.player.position())}")
                    recoveryFence.handlerCompleted(connection, packet)
                    drainTimeouts()
                    return
                }
                if (chain.count == 0) epoch++
                if (chain.count == 0 && p.outboundExperiment && outboundPrediction && mode == Mode.REPLAY) {
                    settlementSample.arm(p.stream, p.level, p.player, p.generation)
                    if (allowDebugLogging) event("SETTLEMENT_SAMPLE_ARMED generation=${p.generation} id=${packet.id()} " +
                        "authority=${xyz(p.player.position())} authorityVelocity=${xyz(p.player.deltaMovement)} " +
                        "advanced=${xyz(h.advanced!!.move.position())} held=${held.size} " +
                        "firstMove=${held.filterIsInstance<Held.Wire>().firstOrNull { it.packet is ServerboundMovePlayerPacket }?.let { kind(it.packet) } ?: "none"}")
                }
                val previousProgress = replayProgress
                val progress = if (held.any { it is Held.Action })
                    ReplayProgress(p, epoch, Pose.of(p.player)) else null
                h.advanced!!.restore(p.player)
                val replaySender = mc.gameMode
                var attempted = 0
                var requestsBeforeEntry = 0
                bypass = true
                replayProgress = progress
                try {
                    while (attempted < held.size) {
                        requestsBeforeEntry = progress?.requests ?: 0
                        when (val original = held[attempted++]) {
                            is Held.Wire -> p.stream.send(original.packet)
                            is Held.InventorySwap -> original.run.run()
                            is Held.Action -> {
                                event("ACTION_CAPTURE_RUN_BEGIN kind=${original.name} capture=${original.captureId}")
                                try { original.run.run(); event("FAST_ACTION_EXECUTED kind=${original.name} capture=${original.captureId} effect=not_measured") }
                                finally { event("ACTION_CAPTURE_RUN_END kind=${original.name} capture=${original.captureId}") }
                            }
                        }
                    }
                } catch (failure: RuntimeException) {
                    val failed = held[attempted - 1]
                    val remaining = held.subList(attempted, held.size)
                    val kind = if (failed is Held.Wire) failed.packet.javaClass.simpleName else "action"
                    event("REPLAY_INTERRUPTED generation=${p.generation} kind=$kind type=${failure.javaClass.simpleName} " +
                        "attempted=$attempted remaining=${remaining.size} unattemptedMenuClicks=${remaining.count { it is Held.InventorySwap || it is Held.Wire && it.packet is ServerboundContainerClickPacket }}")
                    if (failed is Held.Action && progress != null && progress.requests == requestsBeforeEntry &&
                        identity(p) && !externalPredictionActive()) {
                        dispatchIndependentSwap(remaining)
                    }
                    if (identity(p) && !externalPredictionActive() && replaySender != null && replaySender === mc.gameMode) {
                        val accessor = replaySender as ZpbwGameModeAccessor
                        val selected = p.player.inventory.selectedSlot
                        val cached = accessor.`zpbw$getCarriedIndex`()
                        val failedSlot = ((failed as? Held.Wire)?.packet as? ServerboundSetCarriedItemPacket)?.slot
                        val hasSelection = remaining.any { it is Held.Wire &&
                            (it.packet as? ServerboundSetCarriedItemPacket)?.slot == selected }
                        val base = carriedSlots.interruptedBase(p.stream, replaySender, selected, cached, failedSlot, hasSelection)
                        if (base != null) accessor.`zpbw$setCarriedIndex`(base)
                        event("RECOVERY_HOTBAR_CACHE generation=${p.generation} selected=$selected cached=$cached " +
                            "unattemptedSelection=$hasSelection restoredBase=${base ?: "none"}")
                    }
                    throw failure
                } finally { replayProgress = previousProgress; bypass = false }
                replayed++
                event("SETTLED generation=${p.generation} id=${packet.id()} replayed=${held.size} pending=${chain.count} pose=${xyz(p.player.position())}")
            } catch (_: RuntimeException) { recover("settle_failed", restore = false, actual = mc.player?.position()); mc.player?.let(::rebaseSender) }
        } else if (h.recovery) {
            mc.player?.let { player ->
                // Preserve vanilla's first post-teleport physics. Include the authoritative
                // position in the next natural movement so a stationary ground transition
                // above the destination surface is not a positionless claim.
                h.preserveAim?.let { (yaw, pitch) -> player.yRot = yaw; player.xRot = pitch }
                rebaseSender(player, forceLook = h.preserveAim != null)
                (player as ZpbwPlayerAccessor).`zpbw$setPositionReminder`(20)
                refreshRecoveryPick()
            }
            event("RECOVERY_AUTHORITATIVE id=${packet.id()} pose=${mc.player?.position()?.let(::xyz)}")
        }
        event("VANILLA_HANDLER_COMPLETE id=${packet.id()} pose=${mc.player?.position()?.let(::xyz)}")
        recoveryFence.handlerCompleted(connection, packet)
        drainTimeouts() // A blocked successor expiry can now recover after this real response.
    }

    private fun recordMismatchFollowup(packet: ClientboundPlayerPositionPacket) {
        val followup = mismatchFollowup ?: return
        val elapsed = System.nanoTime() - followup.started
        if (elapsed > 1_000_000_000L) {
            mismatchFollowup = null
            return
        }
        if (packet.id() == followup.initialId) return
        val player = mc.player ?: return
        val position = player.position()
        followup.count++
        event("PREDICTION_MISMATCH_FOLLOWUP generation=${followup.generation} id=${packet.id()} afterUs=${elapsed / 1000} " +
            "index=${followup.count} position=${xyz(position)} velocity=${xyz(player.deltaMovement)} " +
            "matchesGuess=${position.distanceToSqr(followup.target) <= 1e-14}")
        if (followup.count >= 4) mismatchFollowup = null
    }

    fun tick() {
        attach()
        LeftClickEtherwarp.tick()
        repairStalledPrediction()
        val update = updateChecker.snapshot()
        if (update != null && !updateResultLogged) {
            updateResultLogged = true
            event("UPDATE_CHECK_COMPLETE status=${update.status} version=${update.version ?: "none"}")
        }
        val inSkyblock = !reducedChatLogs && !disableChatLogs &&
            (firstInstall || (!updateNoticeShown && update?.status == UpdateCheckStatus.AVAILABLE)) &&
            mc.player != null && mc.connection != null && SkyblockDetector.inSkyblock(mc)
        var welcomeShown = false
        if (firstInstall && firstInstallNotice.poll(firstInstall, mc.level,
                inSkyblock, System.nanoTime())) {
            automaticChat { ZpbwMessages.welcome(ZpbwClient.version) { mc.font.width(it) } }
            firstInstall = false
            if (!saveSettings()) event("FIRST_INSTALL_SAVE_FAILED")
            event("FIRST_INSTALL_SHOWN version=${ZpbwClient.version}")
            welcomeShown = true
        }
        updateNotification.poll(update, firstInstall || welcomeShown, mc.level, inSkyblock, System.nanoTime())?.let {
            updateNoticeShown = true
            automaticChat {
                ZpbwMessages.updateAvailable(ZpbwClient.version, it.version!!, it.url!!, prerelease = it.prerelease) { text -> mc.font.width(text) }
            }
            event("UPDATE_NOTICE_SHOWN version=${it.version} prerelease=${it.prerelease}")
        }
        val p = chain.head?.value
        if (p != null && (!identity(p) || !p.player.isAlive || p.player.isPassenger)) recover("player_lifecycle_changed")
        // This is the existing Fabric END_CLIENT_TICK callback, not an outgoing TickEnd.
        connected?.let { connection -> warpTimeouts.completedClientTick(connection).forEach { expire(connection, it) } }
        drainTimeouts()
        expireWaitingInputs()
        validateBowMetadataFence()
        recoveryFence.nativeTick(connected)
        // Minecraft does not call handleKeybinds while a screen/overlay is open.
        // Retire stale world clicks here, so closing the UI cannot revive an old action.
        if ((waitingInputs.isNotEmpty() || retainedBowOwner != null || retainedBowUseGate.drawing) &&
            (mc.gui.screen() != null || mc.gui.overlay() != null)) {
            cancelWaitingInputs("input_context_changed")
            notice(ZpbwMessages.queuedCancellation("A screen was opened.", "input_context_changed"))
        }
    }
    @JvmStatic fun takeQueuedUse(): Boolean = queuedUse.also { queuedUse = false }

    private fun queueInput(name: String, warp: Boolean, action: Runnable): Boolean =
        queueInput(name, warp, false, action)

    private fun queueInput(name: String, warp: Boolean, allowBlockToolWear: Boolean, action: Runnable): Boolean =
        queueInput(name, warp, allowBlockToolWear, false, action)

    private fun queueInput(name: String, warp: Boolean, allowBlockToolWear: Boolean, airBow: Boolean, action: Runnable): Boolean {
        if (chain.nativeFallback && retainedBowOwner == null) return false
        val player = mc.player ?: return false
        val level = mc.level ?: return false
        val stream = mc.connection?.connection ?: return false
        val stamp = warpTimeouts.stamp(stream) ?: return false
        val bowWear = !warp && nativeAirBowInput(player) &&
            (name == "use_click" || (capturingOrderedBowSwap && name == "offhand_swap_input"))
        if (retainedBowOwner != null && !retainedBowOwnerMatches(player, level, stream, bowWear)) {
            cancelWaitingInputs("recovery_bow_owner_changed"); return false
        }
        if (waitingInputs.size >= 32 || (warp && waitingInputs.count { it.warp } >= chain.maximum)) {
            notice(ZpbwMessages.waiting(chain.count, chain.maximum))
            event("INPUT_BACKPRESSURE kind=$name pending=${chain.count} queued=${waitingInputs.size}")
            return true
        }
        val queuedBow = !warp && name == "use_click" && nativeAirBowInput(player)
        waitingInputs.addLast(WaitingInput(name, warp, stream, player, level, player.inventory.selectedSlot,
            player.mainHandItem.copy(), player.offhandItem.copy(), player.yRot, player.xRot, player.position(),
            stamp, timeoutTicks, dropGuard.capture(action), waitForLanding = warp && waitForMovingLanding(player),
            afterSettlementSample = name == "warp_click" && outboundPrediction && chain.count == 0 &&
                waitingInputs.isEmpty() && settlementSample.pending(stream, level, player),
            allowBlockToolWear = allowBlockToolWear && !warp && name == "use_click",
            meleeWeapon = (action as? MeleeClick)?.weapon,
            airBow = airBow && !warp && name == "use_click",
            stallBow = queuedBow, useKeyReleasedAtCapture = queuedBow && !mc.options.keyUse.isDown,
            inputOccurrence = nativeInputOccurrence,
            orderedBowSwap = capturingOrderedBowSwap && retainedBowOwner != null && !warp &&
                name == "offhand_swap_input" && nativeAirBowInput(player)))
        admitRetainedBowHistory(waitingInputs.last())
        if (waitingInputs.last().waitForLanding)
            event("MOVING_CHAIN_WAIT pending=${chain.count} capture=${waitingInputs.last().captureId}")
        event("INPUT_QUEUED kind=$name pending=${chain.count} queued=${waitingInputs.size} deadlineTicks=$timeoutTicks capture=${waitingInputs.last().captureId}")
        return true
    }
    private fun cancelWaitingInputs(reason: String) {
        clearRetainedBowInputs()
        resetAirBowCadence()
        if (waitingInputs.isNotEmpty()) event("INPUTS_CANCELLED reason=$reason count=${waitingInputs.size}")
        waitingInputs.forEach { event("INPUT_CAPTURE_CANCELLED kind=${it.name} reason=$reason capture=${it.captureId}") }
        waitingInputs.clear()
        finishWheelSelection() // A cancelled click cannot replay when its screen closes.
    }
    private fun cancelInputDispatch(reason: String, miningContextCurrent: Boolean = false) {
        val input = dispatchingInput ?: return
        inputDispatchCancelled = true
        inputDispatchedThisTick = false
        queuedTickAim = null
        val obsolete = MiningInputPolicy.obsoleteContinuation(input.name, reason, miningContextCurrent)
        if (!obsolete) {
            cancelWaitingInputs(reason)
            notice(ZpbwMessages.queuedCancellation("The target or player state changed.", reason))
        }
        event("INPUT_DISPATCH_CANCELLED kind=${input.name} reason=$reason capture=${input.captureId} obsoleteContinuation=$obsolete followingPreserved=${if (obsolete) waitingInputs.size else 0}")
    }
    private fun expireWaitingInputs() {
        // Settings may change between clicks: a later short deadline must not wait for
        // an earlier long one to reach the queue head.
        val expired = waitingInputs.firstOrNull {
            val reached = warpTimeouts.deadlineReached(it.stream, it.deadline, it.ticks)
            reached == null || (it.warp && reached)
        } ?: return
        if (warpTimeouts.deadlineReached(expired.stream, expired.deadline, expired.ticks) == null) { cancelWaitingInputs("session_changed"); return }
        cancelWaitingInputs("server_tick_timeout")
        if (expired.warp) {
            failed++
            event("INPUT_TIMEOUT kind=${expired.name} dispatched=false ticks=${expired.ticks}")
            automaticChat {
                ZpbwMessages.queuedCancellation("Waiting for the server took too long.", "server_tick_timeout")
            }
        }
    }
    private fun clearNativeInputProvenance() {
        waitingInputs.forEach { it.quickTap.invalidateObservation() }
        if (retainedBowMetadataFence.tracked) invalidateBowMetadataFence("recovery_bow_item_state_input_gap")
        retainedBowUseGate.inputGap()
        recordedClosedHoldSuccessor = null
        physicalUsePass.clear()
        nativeInputOccurrence = null; completedInputOccurrence = null; inputHeadCapture = null
        inputHeadUseDown = true; inputUseQueryDown = null; inputUseQueryCount = 0
    }

    @JvmStatic fun beginNativeInputPass() {
        if (!mc.isSameThread) return
        if (nativeInputOccurrence != null) {
            clearNativeInputProvenance()
            event("QUEUED_BOW_INPUT_HISTORY_GAP reason=unfinished_or_reentrant_original_input")
        }
        nativeInputOccurrence = NativeDispatchScopes.occurrenceId()
        inputHeadCapture = waitingInputs.lastOrNull()?.takeIf(::queuedBowOwnsCurrentInput)?.captureId
        inputHeadUseDown = mc.options.keyUse.isDown
        physicalUsePass.begin(nativeInputOccurrence, inputHeadUseDown)
        inputUseQueryDown = null; inputUseQueryCount = 0
    }

    /** Read the unchanged operand of the actual native fallback query. */
    @JvmStatic fun observeQueuedBowUseQuery(key: net.minecraft.client.KeyMapping, down: Boolean) {
        if (!mc.isSameThread || nativeInputOccurrence == null || key !== mc.options.keyUse) return
        physicalUsePass.observe(nativeInputOccurrence, down)
        val input = waitingInputs.lastOrNull() ?: return
        if (input.captureId != inputHeadCapture || !queuedBowOwnsCurrentInput(input)) return
        inputUseQueryCount++; inputUseQueryDown = down
    }

    /** Before native keybind handling, never from the teleport replay/bypass stack. */
    @JvmStatic fun dispatchWaitingInput() {
        if (!mc.isSameThread || externalPredictionActive()) return
        attach(); repairStalledPrediction(); drainTimeouts(); expireWaitingInputs()
        validateBowMetadataFence()
        if (!retainedInputTail) {
            validateRecordedClosedHold()
            mc.player?.let { retainedBowUseGate.inputStarted(it, it.isUsingItem) }
                ?: retainedBowUseGate.clear()
            if (waitingInputs.isEmpty() && !retainedBowUseGate.drawing) clearRetainedBowInputs()
            if (retainedBowOwner != null || chargedQueuedBow()) return
        }
        if (recoveryBarrier != null || recoveryResumePending || recoveryFence.isSuspended(connected)) return
        if (retainedBowMetadataFence.pending) return
        if (handling != null || bypass || dispatchingInput != null || inputDispatchedThisTick) return
        val next = waitingInputs.firstOrNull() ?: return
        if (next.warp && positionReportPending()) return
        if (next.warp && chain.count > 0 && (next.waitForLanding || waitForMovingLanding(next.player))) return
        if (!chain.canDispatch(next.warp)) return
        val player = next.player
        val mobile = MiningInputPolicy.isMining(next.name) || next.name in setOf("warp_use", "warp_click", "use", "use_click", "offhand_use", "entity_attack_click", "entity_use_click", "offhand_swap_input")
        if (mc.player !== player || mc.level !== next.level || mc.connection?.connection !== next.stream ||
            !next.stream.isConnected || !player.isAlive || player.isPassenger || mc.gui.screen() != null ||
            player.isHandsBusy || mc.gameMode?.isSpectator != false ||
            (if (next.stallBow || next.orderedBowSwap) !retainedBowItemMatches(next.item, player.inventory.getItem(next.slot))
            else if (next.meleeWeapon != null) !next.meleeWeapon.matches(player.inventory.selectedSlot, player.mainHandItem)
            else !QueuedBlockToolContext.matches(next.allowBlockToolWear, next.item, player.inventory.getItem(next.slot))) ||
            !ItemStack.isSameItemSameComponents(next.offhand, player.offhandItem) ||
            (!mobile && player.position().distanceToSqr(next.position) > 1e-10) ||
            (next.warp && (player.isFallFlying || player.isInWater || player.isInLava ||
                !EtherwarpPredictor.qualifiesForBlockUse(player.inventory.getItem(next.slot),
                NoSneakDelay.sneakForPrediction() ?: player.isShiftKeyDown) || player.cooldowns.isOnCooldown(player.inventory.getItem(next.slot))))) {
            cancelWaitingInputs("context_changed"); notice(ZpbwMessages.queuedCancellation("Player state or held item changed.", "context_changed")); return
        }
        val nativeTick = warpTimeouts.stamp(next.stream)?.nativeTicks ?: return
        // Requalify only scheduling: an earlier valid gesture still executes natively if
        // ammunition or creative mode changed while it waited.
        val airBow = next.airBow && instantAirBow(player, next.item, next.offhand)
        val retained = retainedBowOwner != null
        val retainedHistory = retained && next.quickTap.retainedHistoryMatches(retainedBowOwner)
        if (next.quickTap.usesRetainedHistoryBound && !retainedHistory) {
            cancelWaitingInputs("retained_bow_history_owner_changed"); return
        }
        if (next.stallBow && !airBow && player.isUsingItem) return
        if (next.orderedBowSwap && !orderedBowSwapDispatchable(player)) return
        if (retained && next.stallBow && !retainedBowCadence.ready(next.nativeStartedAt, nativeTick)) return
        if (airBow && !retained) {
            if (!airBowCadence.active || !airBowOwnerMatches(next)) {
                airBowCadence.begin()
                airBowOwner = AirBowInputOwner(next.player, next.level, next.stream, next.slot, next.item, next.offhand)
            }
            if (!airBowCadence.ready(next.nativeStartedAt, nativeTick)) return
        } else resetAirBowCadence()
        waitingInputs.removeFirst()
        val replayClosedHold = retained && !airBow && !next.airBow && next.stallBow &&
            !next.useKeyReleasedAtCapture && next.quickTap.releaseAfterNativeTicks > 1 &&
            next.quickTap.successorCaptureId != null &&
            waitingInputs.firstOrNull()?.captureId == next.quickTap.successorCaptureId &&
            retainedInputTail && physicalUsePass.matchesTail(nativeInputOccurrence, mc.options.keyUse.isDown) &&
            (mc.options.keyUse as com.hawkslol.zpbw.mixin.ZpbwKeyMappingAccessor).`zpbw$getClickCount`() == 0 &&
            recordedClosedHoldContext()
        val slot = player.inventory.selectedSlot
        val aim = player.yRot to player.xRot
        dispatchingInput = next
        inputDispatchCancelled = false
        inputDispatchedThisTick = true
        queuedTickAim = next.yaw to next.pitch
        try {
            player.inventory.setSelectedSlot(next.slot)
            player.yRot = next.yaw; player.xRot = next.pitch
            event("ACTION_CAPTURE_RUN_BEGIN kind=${next.name} capture=${next.captureId}")
            try { next.action.run() }
            finally { event("ACTION_CAPTURE_RUN_END kind=${next.name} capture=${next.captureId}") }
            if (retained && next.stallBow && !inputDispatchCancelled) {
                retainedBowCadence.dispatched(next.nativeStartedAt, nativeTick)
            } else if (airBow && !inputDispatchCancelled) airBowCadence.dispatched(next.nativeStartedAt, nativeTick)
            else if (airBow) resetAirBowCadence()
            if (!inputDispatchCancelled && next.stallBow && player.isUsingItem) {
                recordedClosedHoldSuccessor = null
                val stillOwnedHistory = retainedHistory && next.quickTap.retainedHistoryMatches(retainedBowOwner)
                if (next.quickTap.usesRetainedHistoryBound && !stillOwnedHistory) {
                    // The original native use already ran; do not transfer its old logical
                    // interval into a replacement session. Keep only its genuine first-end fence.
                    retainedBowUseGate.drawStarted(player)
                    event("QUEUED_BOW_HISTORY_INTERRUPTED capture=${next.captureId}")
                } else retainedBowUseGate.drawStarted(player, next.quickTap.releaseRecorded,
                    next.quickTap.releaseAfterNativeTicks, stillOwnedHistory)
                if (replayClosedHold && recordedClosedHoldContext() &&
                    retainedBowUseGate.beginRecordedClosedHold(player, mc.options.keyUse.isDown)) {
                    recordedClosedHoldSuccessor = waitingInputs.firstOrNull()
                    event("QUEUED_BOW_CLOSED_HOLD capture=${next.captureId} sourcePasses=${next.quickTap.releaseAfterNativeTicks}")
                }
                event("QUEUED_BOW_NATIVE_DRAW capture=${next.captureId} nativeTick=$nativeTick")
            }
            event("${if (inputDispatchCancelled) "INPUT_CANCELLED" else "INPUT_DISPATCHED"} kind=${next.name} waitedTicks=${warpTimeouts.sample(next.stream)?.minus(next.startedAt)} remaining=${waitingInputs.size} capture=${next.captureId}")
        } catch (_: RuntimeException) {
            cancelWaitingInputs("dispatch_failed")
            recover("input_dispatch_failed")
        } finally {
            player.inventory.setSelectedSlot(slot)
            player.yRot = aim.first; player.xRot = aim.second
            dispatchingInput = null
        }
    }
    /** Scroll events apply between keybind passes. Keep the genuine wheel changes behind
     * the older click only when its post-landing sample has already completed. */
    @JvmStatic fun deferWheelSelection(inventory: Inventory, slot: Int): Boolean {
        if (!mc.isSameThread) return false
        val earlier = waitingInputs.singleOrNull() ?: return false
        if (!earlier.afterSettlementSample || mode != Mode.REPLAY || chain.count != 0 || chain.size != 0 ||
            !chain.canDispatch(true) || dispatchingInput != null || inputDispatchedThisTick || handling != null ||
            bypass || recoveryBarrier != null || recoveryResumePending || recoveryFence.isSuspended(connected) ||
            externalPredictionActive() || mc.gui.screen() != null || mc.gui.overlay() != null ||
            mc.player !== earlier.player || mc.level !== earlier.level || mc.connection?.connection !== earlier.stream ||
            inventory !== earlier.player.inventory || inventory.selectedSlot != earlier.slot || positionReportPending()) return false
        val previous = wheelSelection?.takeIf { it.earlier === earlier }?.target ?: earlier.slot
        val target = Math.floorMod(previous + slot - earlier.slot, Inventory.getSelectionSize())
        wheelSelection = WheelSelection(earlier, target)
        event("WHEEL_SELECTION_WAIT capture=${earlier.captureId} target=$target")
        return true
    }

    @JvmStatic fun finishWheelSelection() {
        val wheel = wheelSelection ?: return
        // An OS scroll can arrive after handleKeybinds and before tick tail. Only
        // dispatch or explicit cancellation retires the earlier click.
        if (dispatchingInput != null || waitingInputs.any { it === wheel.earlier }) return
        wheelSelection = null
        val old = wheel.earlier
        if (mc.player === old.player && mc.level === old.level && mc.connection?.connection === old.stream &&
            old.player.isAlive && old.player.inventory.selectedSlot == old.slot) {
            old.player.inventory.setSelectedSlot(wheel.target)
            event("WHEEL_SELECTION_APPLIED capture=${old.captureId} target=${wheel.target}")
        }
    }

    private fun nativeAirBowInput(player: LocalPlayer): Boolean =
        mc.hitResult?.type == net.minecraft.world.phys.HitResult.Type.MISS &&
            AirBowInput.recoverable(player.mainHandItem, player.offhandItem, player.hasInfiniteMaterials())

    private fun clearRetainedBowInputs() {
        retainedBowOwner = null; retainedBowInputOwner = null; retainedBowCadence.reset()
        retainedBowItemContext.clear()
        retainedBowReleaseOwner = null; retainedBowReleaseContext = null
        retainedBowUseGate.clear()
        recordedClosedHoldSuccessor = null
        retainedBowMetadataFence.clear()
        retainedBowMetadataDeadline = null
        retainedBowMetadataHandling = null
    }

    private fun retainedBowItemMatches(expected: ItemStack, current: ItemStack): Boolean {
        if (ItemStack.isSameItemSameComponents(expected, current)) return true
        if (retainedBowOwner == null) return false
        val owner = retainedBowInputOwner ?: return false
        return retainedBowItemContext.matches(owner.item, expected, current)
    }

    private fun retainedBowOwnerMatches(player: LocalPlayer, level: ClientLevel, stream: Connection, allowWear: Boolean): Boolean {
        val owner = retainedBowInputOwner ?: return false
        return owner.player === player && owner.level === level && owner.stream === stream &&
            owner.slot == player.inventory.selectedSlot &&
            (if (allowWear) retainedBowItemMatches(owner.item, player.mainHandItem)
            else ItemStack.isSameItemSameComponents(owner.item, player.mainHandItem)) &&
            ItemStack.isSameItemSameComponents(owner.offhand, player.offhandItem)
    }

    private fun canRetainStalledBowInputs(): Boolean {
        val entry = chain.head ?: return false
        val p = entry.value
        if (chain.count != 1 || !entry.cut || p.use == null || !identity(p) ||
            !p.player.isAlive || p.player.isPassenger || mc.gui.screen() != null || mc.gui.overlay() != null ||
            p.player.isHandsBusy || mc.gameMode?.isSpectator != false ||
            waitingInputs.isEmpty() || waitingInputs.none { it.stallBow } ||
            chain.retainedCount { it !is Held.Wire || FastActionPolicy.worldAction(it.packet) } != 0) return false
        val first = waitingInputs.first { it.stallBow }
        val owner = AirBowInputOwner(first.player, first.level, first.stream, first.slot, first.item, first.offhand)
        return waitingInputs.all { input ->
            owner.matches(input.player, input.level, input.stream, input.slot, input.item, input.offhand) &&
            (input.stallBow || input.name == "offhand_swap_input") && input.stream === p.stream &&
                input.player === p.player && input.level === p.level &&
                ItemStack.isSameItemSameComponents(input.item, p.player.inventory.getItem(input.slot)) &&
                ItemStack.isSameItemSameComponents(input.offhand, p.player.offhandItem) &&
                kotlin.math.abs(input.position.x - p.target.x) <= 1e-5 &&
                kotlin.math.abs(input.position.z - p.target.z) <= 1e-5 &&
                kotlin.math.abs(input.position.y - p.target.y) <= .125
        }
    }

    private fun chargedQueuedBow(): Boolean {
        val next = waitingInputs.firstOrNull() ?: return false
        return next.stallBow && !instantAirBow(next.player, next.item, next.offhand)
    }

    /** Source recording only; this does not admit a callback through recovery authority. */
    private fun admitRetainedBowHistory(input: WaitingInput) {
        val owner = retainedBowOwner ?: return
        if (!identity(owner) || !input.stallBow || input.airBow || !queuedBowOwnsCurrentInput(input) ||
            !AirBowInput.recoverable(input.item, input.offhand, input.player.hasInfiniteMaterials()) ||
            input.item.count != 1 || !input.item.isDamageableItem || input.item.damageValue < 0 ||
            input.item.damageValue >= input.item.maxDamage ||
            !input.item.getOrDefault(net.minecraft.core.component.DataComponents.ENCHANTMENTS,
                net.minecraft.world.item.enchantment.ItemEnchantments.EMPTY).isEmpty ||
            instantAirBow(input.player, input.item, input.offhand)) return
        // Natural recovery restores the physical source pose before genuine authority
        // arrives. A later real air-bow press can be captured in that exact owned seed.
        // Recording its source interval neither changes that pose nor admits dispatch.
        val ownedRollback = recoveryBarrier?.takeIf {
            chain.nativeFallback && handling == null && !bypass && it.owner === owner
        }?.seed?.move?.position()
        if (!RetainedBowHistoryOrigin.matches(input.position, owner.target, ownedRollback)) return
        input.quickTap.admitRetainedHistory(owner)
    }

    private fun queuedBowOwnsCurrentInput(input: WaitingInput): Boolean =
        input.stallBow && mc.player === input.player && mc.level === input.level &&
            mc.connection?.connection === input.stream && input.stream.isConnected && input.player.isAlive &&
            !input.player.isPassenger && mc.gui.screen() == null && mc.gui.overlay() == null &&
            input.player.inventory.selectedSlot == input.slot &&
            retainedBowItemMatches(input.item, input.player.mainHandItem) &&
            ItemStack.isSameItemSameComponents(input.offhand, input.player.offhandItem)

    /** Observe only a real key-up after the original method, while this intent is still uninvoked. */
    private fun observeFollowingQueuedBowInput() {
        if (!mc.isSameThread || bypass || dispatchingInput != null || externalPredictionActive()) return
        val input = waitingInputs.lastOrNull() ?: return
        val tick = warpTimeouts.stamp(input.stream)?.nativeTicks ?: run {
            input.quickTap.invalidateObservation(); return
        }
        if (input.quickTap.inputCompleted(tick, completedInputOccurrence, nativeInputOccurrence,
                input.captureId == inputHeadCapture,
                queuedBowOwnsCurrentInput(input) && !waitingInputs.any { it.name == "offhand_swap_input" },
                inputUseQueryCount, inputHeadUseDown, inputUseQueryDown, mc.options.keyUse.isDown))
            event("QUEUED_BOW_QUICK_TAP_KEYUP capture=${input.captureId} nativeTick=$tick")
    }

    /** Original key handling has finished; charged uses cannot release in this same pass. */
    @JvmStatic fun dispatchRetainedInputAfterKeybinds() {
        try {
            observeFollowingQueuedBowInput()
            if (retainedBowOwner == null && !chargedQueuedBow()) { retainedBowUseGate.inputFinished(); return }
            retainedInputTail = true
            try { dispatchWaitingInput() }
            finally { retainedInputTail = false; retainedBowUseGate.inputFinished() }
        } finally {
            retainedBowMetadataFence.inputFinished()
            physicalUsePass.clear()
            completedInputOccurrence = nativeInputOccurrence; nativeInputOccurrence = null
            inputHeadCapture = null; inputUseQueryDown = null; inputUseQueryCount = 0
        }
    }

    /** Observe the unchanged result of the real consumeClick, never synthesize a press. */
    @JvmStatic fun retainedUseCredit(key: net.minecraft.client.KeyMapping, consumed: Boolean) {
        val player = mc.player ?: return
        retainedBowUseGate.observeNativeUseCredit(key === mc.options.keyUse, consumed)
        val afterRelease = retainedBowUseGate.consumedUse(player, key === mc.options.keyUse, consumed)
        val duringClosedHold = !afterRelease && retainedBowUseGate.replayingClosedHold &&
            key === mc.options.keyUse && consumed && recordedClosedHoldContext() &&
            retainedBowUseGate.consumedRecordedPress(player, key === mc.options.keyUse, consumed, mc.options.keyUse.isDown)
        if (!afterRelease && !duringClosedHold) return
        capturingQueuedUseCredit = true
        try {
            if (!deferEntityClick(false) && !deferUseClick()) {
                cancelWaitingInputs("recovery_bow_credit_context_changed"); return
            }
            event("QUEUED_BOW_NATIVE_USE_CREDIT capture=${waitingInputs.lastOrNull()?.captureId}")
        } finally { capturingQueuedUseCredit = false }
    }

    /** Deliberately narrow first duration cohort: stationary live ordinary charged bow context. */
    private fun recordedClosedHoldContext(): Boolean {
        val owner = retainedBowOwner ?: return false
        val player = owner.player
        if (retainedBowUseGate.replayingClosedHold) {
            val successor = recordedClosedHoldSuccessor ?: return false
            if (waitingInputs.firstOrNull() !== successor || !queuedBowOwnsCurrentInput(successor)) return false
        }
        if (!identity(owner) || chain.count != 0 || chain.nativeFallback || handling != null || bypass ||
            recoveryBarrier != null || recoveryResumePending || recoveryFence.isSuspended(connected) ||
            retainedBowMetadataFence.pending || externalPredictionActive() ||
            !player.isAlive || player.isPassenger || player.isHandsBusy || player.isFallFlying ||
            player.isInWater || player.isInLava || mc.gameMode?.isSpectator != false ||
            mc.gui.screen() != null || mc.gui.overlay() != null ||
            mc.hitResult?.type != net.minecraft.world.phys.HitResult.Type.MISS ||
            !retainedBowOwnerMatches(player, owner.level, owner.stream, true) ||
            !AirBowInput.recoverable(player.mainHandItem, player.offhandItem, player.hasInfiniteMaterials()) ||
            instantAirBow(player, player.mainHandItem, player.offhandItem) ||
            player.mainHandItem.count != 1 || !player.mainHandItem.isDamageableItem ||
            !player.mainHandItem.getOrDefault(net.minecraft.core.component.DataComponents.ENCHANTMENTS,
                net.minecraft.world.item.enchantment.ItemEnchantments.EMPTY).isEmpty ||
            kotlin.math.abs(player.x - owner.target.x) > 1e-5 || kotlin.math.abs(player.z - owner.target.z) > 1e-5 ||
            kotlin.math.abs(player.deltaMovement.x) > 1e-12 || kotlin.math.abs(player.deltaMovement.z) > 1e-12) return false
        val input = player.input.keyPresses
        return !input.forward() && !input.backward() && !input.left() && !input.right() && !input.jump() && !input.shift() && !input.sprint() &&
            !mc.options.keyUp.isDown && !mc.options.keyDown.isDown && !mc.options.keyLeft.isDown &&
            !mc.options.keyRight.isDown && !mc.options.keyJump.isDown && !mc.options.keyShift.isDown && !mc.options.keySprint.isDown
    }

    private fun validateRecordedClosedHold() {
        if (!retainedBowUseGate.replayingClosedHold) { recordedClosedHoldSuccessor = null; return }
        if (!recordedClosedHoldContext()) {
            retainedBowUseGate.cancelRecordedClosedHold()
            recordedClosedHoldSuccessor = null
            event("QUEUED_BOW_CLOSED_HOLD_INTERRUPTED reason=live_context_changed")
        }
    }

    /** Only the release-side query can replay a qualified closed gesture's recorded duration. */
    @JvmStatic fun retainedDrawReleaseKeyDown(key: net.minecraft.client.KeyMapping, originalDown: Boolean): Boolean {
        if (!mc.isSameThread || bypass || externalPredictionActive() || key !== mc.options.keyUse) return originalDown
        val player = mc.player ?: return originalDown
        validateRecordedClosedHold()
        retainedBowOwner?.let { owner ->
            if (validateBowMetadataFence()) retainedBowMetadataFence.releaseQuery(owner, nativeInputOccurrence, originalDown)
        }
        return retainedBowUseGate.releaseKeyDown(player, originalDown)
    }

    /** Native activation writes retire unrelated old draw/input ownership, including metadata stop/restart between inputs. */
    @JvmStatic fun retainedBowActivationChanged(player: LocalPlayer, started: Boolean) {
        if (!mc.isSameThread || mc.player !== player) return
        if (retainedBowMetadataHandling == null) {
            if (retainedBowMetadataFence.pending && (started || !retainedBowMetadataFence.releasing))
                cancelWaitingInputs("recovery_bow_item_state_activation_changed")
            else if (!retainedBowMetadataFence.pending) {
                retainedBowMetadataFence.activationBoundary()
                retainedBowMetadataDeadline = null
            }
        }
        retainedBowUseGate.activationChanged(player, started)
        if (!retainedBowUseGate.replayingClosedHold) recordedClosedHoldSuccessor = null
    }

    private fun bowMetadataContext(owner: Pending): Boolean =
        retainedBowOwner === owner && identity(owner) && chain.count == 0 && !chain.nativeFallback &&
            handling == null && !bypass && dispatchingInput == null && recoveryBarrier == null &&
            !recoveryResumePending && !recoveryFence.isSuspended(connected) && !externalPredictionActive() &&
            owner.player.isAlive && !owner.player.isPassenger && !owner.player.isHandsBusy &&
            mc.gameMode?.isSpectator == false && mc.gui.screen() == null && mc.gui.overlay() == null &&
            AirBowInput.recoverable(owner.player.mainHandItem, owner.player.offhandItem, owner.player.hasInfiniteMaterials()) &&
            owner.player.mainHandItem.getOrDefault(net.minecraft.core.component.DataComponents.ENCHANTMENTS,
                net.minecraft.world.item.enchantment.ItemEnchantments.EMPTY).isEmpty &&
            retainedBowOwnerMatches(owner.player, owner.level, owner.stream, true) && waitingInputs.isNotEmpty() &&
            waitingInputs.all { input ->
                (input.stallBow || input.orderedBowSwap) && input.player === owner.player &&
                    input.level === owner.level && input.stream === owner.stream &&
                    input.slot == owner.player.inventory.selectedSlot &&
                    retainedBowItemMatches(input.item, owner.player.mainHandItem) &&
                    ItemStack.isSameItemSameComponents(input.offhand, owner.player.offhandItem)
            }

    private fun invalidateBowMetadataFence(reason: String) {
        if (retainedBowMetadataFence.pending) cancelWaitingInputs(reason)
        else {
            retainedBowMetadataFence.clear()
            retainedBowMetadataDeadline = null
            retainedBowMetadataHandling = null
        }
    }

    private fun validateBowMetadataFence(): Boolean {
        if (!retainedBowMetadataFence.tracked) return false
        val owner = retainedBowOwner
        val stamp = retainedBowMetadataDeadline
        if (owner == null || stamp == null || !bowMetadataContext(owner) ||
            warpTimeouts.deadlineReached(owner.stream, stamp, retainedBowMetadataTicks) != false) {
            invalidateBowMetadataFence("recovery_bow_item_state_context_or_deadline")
            return false
        }
        return true
    }

    /** Observe one explicit living-item flag in the actual native handler; never skip that handler. */
    @JvmStatic fun beforeBowMetadata(stream: Connection, packet: ClientboundSetEntityDataPacket, flagsId: Int): Any? {
        if (!mc.isSameThread || stream !== connected || !retainedBowMetadataFence.tracked) return null
        val owner = retainedBowOwner ?: return null
        if (packet.id() != owner.player.id || mc.level?.getEntity(packet.id()) !== owner.player) return null
        val fields = packet.packedItems().filter { it.id() == flagsId }
        if (fields.isEmpty()) return null
        if (!validateBowMetadataFence()) return null
        val flags = fields.singleOrNull()?.value() as? Byte
        if (flags == null || retainedBowMetadataHandling != null || (flags.toInt() and 3) == 3) {
            cancelWaitingInputs("recovery_bow_item_state_invalid_metadata")
            return null
        }
        return BowMetadataHandling(owner, packet, (flags.toInt() and 1) != 0, owner.player.isUsingItem)
            .also { retainedBowMetadataHandling = it }
    }

    @JvmStatic fun afterBowMetadata(token: Any?, completed: Boolean) {
        val current = token as? BowMetadataHandling ?: return
        if (!mc.isSameThread || retainedBowMetadataHandling !== current) return
        retainedBowMetadataHandling = null
        if (!completed || !validateBowMetadataFence() || current.owner.player.isUsingItem != current.using) {
            cancelWaitingInputs("recovery_bow_item_state_metadata_failed")
            return
        }
        val owner = current.owner
        if (current.using) {
            if (retainedBowMetadataFence.pending) {
                // Same-state metadata cannot restart the finite deadline. A new activation cannot inherit it.
                if (!current.wasUsing) cancelWaitingInputs("recovery_bow_item_state_replacement")
            } else if (!current.wasUsing && !retainedBowUseGate.drawing && retainedBowMetadataFence.begin(owner)) {
                event("RECOVERY_BOW_ITEM_STATE_WAIT generation=${owner.generation} queued=${waitingInputs.size}")
            }
        } else {
            if (retainedBowMetadataFence.authoritativeStopCompleted(owner))
                event("RECOVERY_BOW_ITEM_STATE_STOP generation=${owner.generation} queued=${waitingInputs.size}")
            if (!retainedBowMetadataFence.tracked) retainedBowMetadataDeadline = null
        }
    }

    private fun originalBowMetadataRelease(packet: Packet<*>): Boolean {
        if (!retainedBowMetadataFence.pending || !validateBowMetadataFence()) return false
        val owner = retainedBowOwner ?: return false
        val accepted = retainedBowMetadataFence.originalReleasePacket(owner, nativeInputOccurrence, packet)
        if (accepted) event("RECOVERY_BOW_ITEM_STATE_NATIVE_RELEASE occurrence=$nativeInputOccurrence")
        return accepted
    }

    /** Only a real original F at the head can precede this draw's native release.
     * Earlier draws must remain releasable so older bow inputs can reach that head. */
    private fun orderedBowSwapDispatchable(player: LocalPlayer): Boolean {
        if (!mc.isSameThread || bypass || externalPredictionActive() || handling != null ||
            dispatchingInput != null || inputDispatchedThisTick || recoveryBarrier != null ||
            recoveryResumePending || recoveryFence.isSuspended(connected) || retainedBowMetadataFence.pending || retainedBowOwner == null ||
            !chain.canDispatch(false) || !retainedBowUseGate.canRelease(player)) return false
        val next = waitingInputs.firstOrNull() ?: return false
        return next.orderedBowSwap && next.player === player && mc.player === player &&
            next.level === mc.level && next.stream === mc.connection?.connection && next.stream.isConnected &&
            player.isAlive && !player.isPassenger && !player.isHandsBusy &&
            mc.gameMode?.isSpectator == false && mc.gui.screen() == null && mc.gui.overlay() == null &&
            player.inventory.selectedSlot == next.slot && warpTimeouts.stamp(next.stream) != null &&
            retainedBowItemMatches(next.item, player.inventory.getItem(next.slot)) &&
            ItemStack.isSameItemSameComponents(next.offhand, player.offhandItem)
    }

    @JvmStatic fun waitForRetainedDraw(player: Player): Boolean =
        player is LocalPlayer && !retainedBowUseGate.canRelease(player, orderedBowSwapDispatchable(player))

    @JvmStatic fun retainedDrawReleaseStarted(player: Player) {
        retainedBowReleaseOwner = null; retainedBowReleaseContext = null
        if (player !is LocalPlayer) return
        retainedBowOwner?.let { owner ->
            if (validateBowMetadataFence()) retainedBowMetadataFence.releaseStarted(owner, nativeInputOccurrence)
        }
        retainedBowUseGate.releaseStarted(player)
        val level = mc.level ?: return
        val stream = mc.connection?.connection ?: return
        if (retainedBowOwner != null && retainedBowUseGate.ownsNativeRelease(player) &&
            retainedBowOwnerMatches(player, level, stream, true)) {
            retainedBowReleaseOwner = retainedBowOwner
            retainedBowReleaseContext = AirBowInputOwner(player, level, stream, player.inventory.selectedSlot,
                player.mainHandItem.copy(), player.offhandItem.copy())
        }
    }

    @JvmStatic fun retainedDrawReleaseFinished(player: Player, completed: Boolean) {
        val owner = retainedBowReleaseOwner
        val context = retainedBowReleaseContext
        retainedBowReleaseOwner = null; retainedBowReleaseContext = null
        if (player is LocalPlayer) {
            if (retainedBowMetadataFence.releasing) {
                val current = retainedBowOwner
                if (current == null || !retainedBowMetadataFence.releaseFinished(current, nativeInputOccurrence, completed))
                    cancelWaitingInputs("recovery_bow_item_state_release_failed")
            }
            if (completed && owner != null && owner === retainedBowOwner && context != null &&
                retainedBowUseGate.ownsNativeRelease(player) && context.player === player &&
                mc.player === player && context.level === mc.level && context.stream === mc.connection?.connection &&
                player.isAlive && context.slot == player.inventory.selectedSlot &&
                ItemStack.isSameItemSameComponents(context.offhand, player.offhandItem) &&
                retainedBowItemContext.releaseItemMatches(context.item, player.mainHandItem)) {
                retainedBowItemContext.releaseCompleted()
                if (waitingInputs.isNotEmpty() && bowMetadataContext(owner)) warpTimeouts.stamp(context.stream)?.let { stamp ->
                    retainedBowMetadataFence.ownedReleaseCompleted(owner)
                    retainedBowMetadataDeadline = stamp
                    retainedBowMetadataTicks = timeoutTicks
                }
            }
            retainedBowUseGate.releaseFinished(player, completed)
        }
    }

    /** The native F-key packet is still unissued; keep its one original delegate after older clicks. */
    @JvmStatic fun deferOrderedOffhandSwap(action: Runnable): Boolean {
        // With no unexecuted predecessor, keep native F before native key-up/release.
        // A live completed draw owns release bookkeeping, not a reason to delay this F.
        if (!mc.isSameThread || bypass || dispatchingInput != null || externalPredictionActive() ||
            waitingInputs.isEmpty() || (retainedBowOwner == null && waitingInputs.none { it.stallBow })) return false
        capturingOrderedBowSwap = true
        return try {
            queueInput("offhand_swap_input", false, Runnable {
                val game = mc.gameMode ?: return@Runnable
                (game as ZpbwGameModeAccessor).`zpbw$syncCarriedItem`()
                action.run()
            })
        } finally { capturingOrderedBowSwap = false }
    }

    private fun resetAirBowCadence() {
        airBowCadence.reset()
        airBowOwner = null
    }

    /** Compare captured owners, never the latest physical selection: older valid clicks
     * retain their place in the queue, but a different bow must not inherit timing debt. */
    private fun airBowOwnerMatches(next: WaitingInput): Boolean {
        val owner = airBowOwner ?: return false
        return owner.matches(next.player, next.level, next.stream, next.slot, next.item, next.offhand)
    }

    private fun instantAirBow(player: LocalPlayer, main: ItemStack, off: ItemStack): Boolean =
        AirBowInput.qualifies(main, off, player.hasInfiniteMaterials(), !player.getProjectile(main).isEmpty)

    private fun airBowSessionContinues(): Boolean {
        val owner = airBowOwner ?: return false
        val player = mc.player ?: return false
        val tick = warpTimeouts.stamp(owner.stream)?.nativeTicks ?: return false
        return owner.player === player && owner.level === mc.level && owner.stream === connected &&
            mc.connection?.connection === owner.stream && owner.stream.isConnected && player.isAlive &&
            mc.gui.screen() == null && mc.gui.overlay() == null && !externalPredictionActive() &&
            (mc.options.keyUse.isDown || airBowCadence.withinRepeatWindow(tick, 4)) &&
            player.inventory.selectedSlot == owner.slot &&
            ItemStack.isSameItemSameComponents(owner.item, player.mainHandItem) &&
            ItemStack.isSameItemSameComponents(owner.offhand, player.offhandItem) &&
            instantAirBow(player, player.mainHandItem, player.offhandItem) &&
            mc.hitResult?.type == net.minecraft.world.phys.HitResult.Type.MISS
    }

    @JvmStatic fun finishInputDispatchTick() {
        if (waitingInputs.isEmpty() && !retainedBowUseGate.drawing && dispatchingInput == null) clearRetainedBowInputs()
        finishWheelSelection()
        inputDispatchedThisTick = false; queuedTickAim = null
        if (waitingInputs.isEmpty() && !airBowSessionContinues()) resetAirBowCadence()
    }

    /** A held click has no result yet. Resume vanilla's complete hand/block/item decision once,
     * rather than returning a synthetic SUCCESS from its first block-use step. */
    @JvmStatic fun deferUseClick(): Boolean {
        if (externalPredictionActive()) return false
        val nativePress = if (mc.isSameThread && dispatchingInput == null && !bypass)
            retainedBowUseGate.takeNativeUseCredit() else false
        if (mc.isSameThread && !bypass && dispatchingInput == null && waitingInputs.isEmpty() &&
            airBowCadence.active && !airBowSessionContinues())
            resetAirBowCadence()
        if (bypass || dispatchingInput != null || !mc.isSameThread || (chain.nativeFallback && retainedBowOwner == null) || (chain.count == 0 && waitingInputs.isEmpty() && !inputDispatchedThisTick && !airBowCadence.active && !recoveryResumePending && !positionReportPending() && !recoveryBoundaryPending() && retainedBowOwner == null && !capturingQueuedUseCredit)) return false
        val player = mc.player ?: return false
        val level = mc.level ?: return false
        val game = mc.gameMode ?: return false
        val input = mc as ZpbwMinecraftAccessor
        val hit = input.`zpbw$getHitResult`() ?: return false
        if (hit is EntityHitResult || player.isHandsBusy || game.isDestroying || game.isSpectator || mc.gui.screen() != null) return false
        val block = (hit as? net.minecraft.world.phys.BlockHitResult)?.takeIf { it.type == net.minecraft.world.phys.HitResult.Type.BLOCK }
        // A valid Etherwarp has its own ordered source-use path, including close block clicks.
        // redirectShovelBlockUse routes the dependent ability before block-use deferral can
        // occupy the journal and prevent the following item use from joining the chain.
        // This read-only preflight does not prepare a warp, allocate a sequence or send a packet.
        val warpClick = mode == Mode.REPLAY && !etherwarpLocationRestricted() && !player.cooldowns.isOnCooldown(player.mainHandItem) &&
            EtherwarpPredictor.predictCurrentEtherwarpForRotation(player.yRot, player.xRot, chain.tail?.value?.target,
                sneakingOverride = NoSneakDelay.sneakForPrediction(), exclusions = blockExclusions)?.succeeded == true
        val positionPending = warpClick && positionReportPending()
        if (warpClick && retainedBowOwner == null && !capturingQueuedUseCredit && !positionPending && !waitForMovingLanding(player) && recoveryBarrier == null && !recoveryResumePending && chain.canAdd && waitingInputs.isEmpty() && !inputDispatchedThisTick && !recoveryBoundaryPending()) return false
        val main = player.mainHandItem.copy()
        val off = player.offhandItem.copy()
        val state = block?.let { level.getBlockState(it.blockPos) }
        val clickedInput = NoSneakDelay.inputForClick() ?: player.input.keyPresses
        val allowBlockToolWear = !warpClick && block != null
        // A quiver bow without client ammunition is an instant native air use.
        // Keep original presses in native input frames, preserving captured tick separation.
        val airBow = !warpClick && hit.type == net.minecraft.world.phys.HitResult.Type.MISS &&
            instantAirBow(player, main, off)
        // A held retry cannot resolve independently while an earlier charged draw has not run.
        // Real consumed presses remain separate; instant quiver uses retain their existing cadence.
        val chargedBow = !warpClick && block == null &&
            AirBowInput.recoverable(main, off, player.hasInfiniteMaterials()) && !airBow
        if (chargedBow && !nativePress && mc.options.keyUse.isDown && waitingInputs.any {
                it.stallBow && it.slot == player.inventory.selectedSlot &&
                    retainedBowItemMatches(it.item, main) && ItemStack.isSameItemSameComponents(it.offhand, off)
            }) {
            input.`zpbw$setRightClickDelay`(4)
            event("BOW_HELD_REPEAT_WAITING_FOR_NATIVE_DRAW")
            return true
        }
        val releasedPredecessor = if (chargedBow && nativePress) waitingInputs.lastOrNull()?.takeIf(::queuedBowOwnsCurrentInput) else null
        val queued = deferAction(if (warpClick) "warp_click" else "use_click", allowBlockToolWear, airBow) {
            if (mc.gui.screen() != null || mc.gameMode !== game || player.isHandsBusy || game.isDestroying ||
                (if (!warpClick && block == null && AirBowInput.recoverable(main, off, player.hasInfiniteMaterials()))
                    !retainedBowItemMatches(main, player.mainHandItem)
                else !QueuedBlockToolContext.matches(allowBlockToolWear, main, player.mainHandItem)) ||
                !ItemStack.isSameItemSameComponents(off, player.offhandItem) ||
                (!warpClick && block != null && (!player.isWithinBlockInteractionRange(block.blockPos, 0.0) ||
                    level.getBlockState(block.blockPos) != state))) {
                event("USE_CLICK_CANCELLED reason=target_item_or_context_changed")
                cancelInputDispatch("queued_click_context_changed")
            } else {
                val advancedHit = input.`zpbw$getHitResult`()
                val advancedEntity = mc.crosshairPickEntity
                val advancedInput = player.input.keyPresses
                val delay = input.`zpbw$getRightClickDelay`()
                val nativeDraw = !warpClick && block == null &&
                    AirBowInput.recoverable(main, off, player.hasInfiniteMaterials()) && !instantAirBow(player, main, off)
                try {
                    replayingUseClick = true; replayUseInput = clickedInput
                    player.input.keyPresses = clickedInput
                    if (dispatchingInput != null) {
                        // Etherwarp is directional: recompute its ray from the settled origin.
                        // Ordinary block clicks keep the original validated world point.
                        if (!warpClick && block != null) aimAtClickedPoint(player, hit.location)
                        input.`zpbw$pick`(1.0f)
                        val fresh = input.`zpbw$getHitResult`()
                        val sameBlock = warpClick || block == null || (fresh is net.minecraft.world.phys.BlockHitResult && fresh.blockPos == block.blockPos && fresh.type == block.type)
                        if (!sameBlock || fresh is EntityHitResult || (!warpClick && fresh?.type != hit.type)) {
                            cancelInputDispatch("queued_click_target_changed")
                            event("USE_CLICK_CANCELLED reason=queued_ray_changed")
                            return@deferAction
                        }
                    } else input.`zpbw$setHitResult`(hit)
                    mc.crosshairPickEntity = null
                    input.`zpbw$startUseItem`() // Owns fall-through, both hands and real-result swings.
                } finally {
                    replayingUseClick = false; replayUseInput = null
                    player.input.keyPresses = advancedInput
                    input.`zpbw$setHitResult`(advancedHit); mc.crosshairPickEntity = advancedEntity
                    // A newly started charged draw keeps vanilla's own reuse delay.
                    if (!nativeDraw || !player.isUsingItem) input.`zpbw$setRightClickDelay`(delay)
                }
            }
        }
        val appended = waitingInputs.lastOrNull()
        if (queued && releasedPredecessor != null && appended != null && appended !== releasedPredecessor &&
            waitingInputs.any { it === releasedPredecessor } && waitingInputs.size >= 2 &&
            waitingInputs.elementAt(waitingInputs.size - 2) === releasedPredecessor &&
            waitingInputs.none { it.name == "offhand_swap_input" } && queuedBowOwnsCurrentInput(releasedPredecessor) &&
            queuedBowOwnsCurrentInput(appended) && releasedPredecessor.quickTap.sealByLaterPress(appended.captureId, appended.nativeStartedAt, appended.inputOccurrence))
            event("QUEUED_BOW_QUICK_TAP_SEALED capture=${releasedPredecessor.captureId} followingCapture=${appended.captureId} nativeTick=${appended.nativeStartedAt}")
        if (queued) input.`zpbw$setRightClickDelay`(4)
        return queued
    }
    fun deferredUseInput() = replayUseInput

    /** Keep native attack/interact, swing and other mods' click-scoped observers together. */
    @JvmStatic fun deferEntityClick(attack: Boolean): Boolean {
        if (externalPredictionActive()) return false
        if (bypass || dispatchingInput != null || !mc.isSameThread || (chain.nativeFallback && retainedBowOwner == null) || (chain.count == 0 && waitingInputs.isEmpty() && !inputDispatchedThisTick && !recoveryResumePending && retainedBowOwner == null && !capturingQueuedUseCredit)) return false
        val input = mc as ZpbwMinecraftAccessor
        val hit = input.`zpbw$getHitResult`() as? EntityHitResult ?: return false
        val player = mc.player ?: return false
        val gameMode = mc.gameMode ?: return false
        if (player.isHandsBusy || gameMode.isSpectator || mc.gui.screen() != null ||
            (attack && input.`zpbw$getMissTime`() > 0) || (!attack && gameMode.isDestroying)) return false
        val weapon = if (attack) meleeHistory.capture(player.inventory.selectedSlot, player.mainHandItem,
            warpTimeouts.stamp(player.connection.connection)?.nativeTicks, timeoutTicks) else null
        val item = if (attack) ItemStack.EMPTY else player.mainHandItem.copy()
        val offhand = player.offhandItem.copy()
        val capturedClickScope = NativeDispatchScopes.actionId
        val click = Runnable {
            // Never retarget a later crosshair, reused entity ID, changed stack, or removed target.
            val entity = hit.entity
            if (!entity.isAlive || entity.level() !== mc.level || mc.level?.getEntity(entity.id) !== entity ||
                !entity.boundingBox.inflate(1e-4).contains(hit.location) ||
                !player.isWithinEntityInteractionRange(entity, 0.0) || mc.gui.screen() != null ||
                (if (weapon != null) !weapon.matches(player.inventory.selectedSlot, player.mainHandItem)
                else !ItemStack.isSameItemSameComponents(item, player.mainHandItem)) ||
                (!attack && !ItemStack.isSameItemSameComponents(offhand, player.offhandItem))) {
                event("ENTITY_CLICK_CANCELLED reason=target_or_item_changed attack=$attack capture=$capturedClickScope")
                cancelInputDispatch("queued_entity_context_changed")
            } else {
                val advancedHit = input.`zpbw$getHitResult`()
                val advancedEntity = mc.crosshairPickEntity
                val currentDelay = input.`zpbw$getRightClickDelay`()
                try {
                    if (dispatchingInput != null) {
                        // Keep this original entity/point, not the user's later crosshair.
                        // A tiny inward bias avoids a floating-point miss at its exact surface.
                        aimAtClickedPoint(player, hit.location.lerp(entity.boundingBox.center, 1e-6))
                        input.`zpbw$pick`(1.0f)
                        val fresh = input.`zpbw$getHitResult`() as? EntityHitResult
                        if (fresh?.entity !== entity) {
                            cancelInputDispatch("queued_entity_target_changed")
                            event("ENTITY_CLICK_CANCELLED reason=queued_ray_changed attack=$attack capture=$capturedClickScope")
                            return@Runnable
                        }
                    } else input.`zpbw$setHitResult`(hit)
                    mc.crosshairPickEntity = entity
                    if (attack) input.`zpbw$startAttack`() else input.`zpbw$startUseItem`()
                } finally {
                    input.`zpbw$setHitResult`(advancedHit)
                    mc.crosshairPickEntity = advancedEntity
                    // The source click already paid vanilla's four-tick input delay.
                    if (!attack) input.`zpbw$setRightClickDelay`(currentDelay)
                }
            }
        }
        val queued = if (weapon != null) deferAction("entity_attack_click", MeleeClick(weapon, click))
            else deferAction("entity_use_click", click)
        if (queued && !attack) input.`zpbw$setRightClickDelay`(4)
        return queued
    }

    /** Express an already validated click point in the settled player's native input frame. */
    private fun aimAtClickedPoint(player: LocalPlayer, point: Vec3) {
        ClickIntentAim.toward(player.eyePosition, point, player.yRot)?.let {
            player.yRot = it.first; player.xRot = it.second
            queuedTickAim = it
        }
    }

    /** Retain the complete native block click, including its animation and other mods' click
     * observers. Deferring only startDestroyBlock would leave its original swing in old history. */
    @JvmStatic fun deferBlockAttack(continuing: Boolean, attackHeld: Boolean): Boolean {
        if (!mc.isSameThread || externalPredictionActive() || bypass || dispatchingInput != null || !attackHeld || chain.nativeFallback) return false
        val world = mc.level ?: return false
        if (chain.count == 0 && waitingInputs.isEmpty() && !recoveryResumePending)
            return continuing && miningReplay.continuedAt(world, world.gameTime)
        val player = mc.player ?: return false
        val game = mc.gameMode ?: return false
        val input = mc as ZpbwMinecraftAccessor
        val hit = input.`zpbw$getHitResult`() as? net.minecraft.world.phys.BlockHitResult ?: return false
        if (hit.type != net.minecraft.world.phys.HitResult.Type.BLOCK || player.isHandsBusy ||
            game.isSpectator || mc.gui.screen() != null || input.`zpbw$getMissTime`() > 0) return false
        if (MiningInputPolicy.coalesce(continuing, waitingInputs.asSequence().map { it.name })) return true
        val target = hit.blockPos.immutable()
        val expected = world.getBlockState(target)
        if (expected.isAir) return false
        return queueInput(if (continuing) "block_continue_click" else "block_attack_click", false, Runnable {
            val sameContext = mc.level === world && mc.player === player && mc.gameMode === game &&
                player.isAlive && mc.gui.screen() == null
            val valid = sameContext && world.hasChunkAt(target) &&
                world.getBlockState(target) == expected && player.isWithinBlockInteractionRange(target, 0.0)
            val liveHit = input.`zpbw$getHitResult`() as? net.minecraft.world.phys.BlockHitResult
            val attackHeldNow = mc.options.keyAttack.isDown
            val liveTarget = liveHit?.type == net.minecraft.world.phys.HitResult.Type.BLOCK && liveHit.blockPos == target
            val nativeTarget = game.isDestroying && (game as ZpbwGameModeAccessor).`zpbw$sameDestroyTarget`(target)
            val stillMining = !continuing || MiningInputPolicy.canContinue(attackHeldNow, liveTarget, nativeTarget)
            if (!valid || !stillMining) {
                event("MINING_CLICK_SKIPPED continuing=$continuing validTarget=$valid liveContinuation=$stillMining attackHeld=$attackHeldNow liveTarget=$liveTarget nativeTarget=$nativeTarget sameContext=$sameContext")
                cancelInputDispatch("queued_mining_context_changed", miningContextCurrent = sameContext)
                return@Runnable
            }
            val advancedHit = input.`zpbw$getHitResult`()
            val advancedEntity = mc.crosshairPickEntity
            try {
                aimAtClickedPoint(player, hit.location.lerp(Vec3.atCenterOf(target), 1e-6))
                input.`zpbw$pick`(1.0f)
                val fresh = input.`zpbw$getHitResult`() as? net.minecraft.world.phys.BlockHitResult
                if (fresh?.type != net.minecraft.world.phys.HitResult.Type.BLOCK || fresh.blockPos != target) {
                    event("MINING_CLICK_SKIPPED continuing=$continuing reason=queued_ray_changed")
                    cancelInputDispatch("queued_mining_ray_changed", miningContextCurrent = sameContext)
                    return@Runnable
                }
                miningReplay.replay(world, world.gameTime, continuing, true, stillMining) {
                    if (continuing) input.`zpbw$continueAttack`(true) else input.`zpbw$startAttack`()
                }
            } finally {
                input.`zpbw$setHitResult`(advancedHit)
                mc.crosshairPickEntity = advancedEntity
            }
        })
    }

    /** Run mining after the old movement journal drains, at a normal input boundary. Breaking
     * support inside replay would invalidate the physics of every later held movement. */
    @JvmStatic fun deferMining(pos: net.minecraft.core.BlockPos, continuing: Boolean, action: Runnable): Boolean {
        if (!mc.isSameThread || externalPredictionActive() || bypass || dispatchingInput != null || (chain.nativeFallback && retainedBowOwner == null)) return false
        // After a queued start, ordinary held mining may continue in the same native tick.
        // inputDispatchedThisTick alone must not create a perpetual continuation backlog.
        val world = mc.level ?: return false
        if (chain.count == 0 && waitingInputs.isEmpty() && !recoveryResumePending && retainedBowOwner == null)
            return continuing && miningReplay.continuedAt(world, world.gameTime)
        val player = mc.player ?: return false
        val game = mc.gameMode ?: return false
        if (MiningInputPolicy.coalesce(continuing, waitingInputs.asSequence().map { it.name })) return true
        val target = pos.immutable()
        val expected = world.getBlockState(target)
        return queueInput(if (continuing) "continue_dig" else "start_dig", false, Runnable {
            val sameContext = mc.level === world && mc.player === player && mc.gameMode === game &&
                player.isAlive && mc.gui.screen() == null
            val valid = sameContext && world.hasChunkAt(target) &&
                !expected.isAir && world.getBlockState(target) == expected &&
                player.isWithinBlockInteractionRange(target, 0.0)
            val hit = (mc as ZpbwMinecraftAccessor).`zpbw$getHitResult`() as? net.minecraft.world.phys.BlockHitResult
            val stillMining = !continuing || MiningInputPolicy.canContinue(mc.options.keyAttack.isDown,
                hit?.blockPos == target, game.isDestroying && (game as ZpbwGameModeAccessor).`zpbw$sameDestroyTarget`(target))
            if (!miningReplay.replay(world, world.gameTime, continuing, valid, stillMining) { action.run() }) {
                event("MINING_INPUT_SKIPPED continuing=$continuing validTarget=$valid liveContinuation=$stillMining")
                cancelInputDispatch("queued_mining_context_changed", miningContextCurrent = sameContext)
            }
        })
    }

    /** Hold the native inventory action before vanilla mutates the two displayed stacks. */
    @JvmStatic fun deferInventorySwap(game: MultiPlayerGameMode, player: Player, menuId: Int, index: Int, button: Int): Boolean {
        if (mc.isSameThread && retainedBowOwner != null && mc.gui.screen() != null)
            cancelWaitingInputs("recovery_bow_inventory_boundary")
        if (!mc.isSameThread || bypass || handling != null || chain.nativeFallback ||
            recoveryBarrier != null || externalPredictionActive()) return false
        val tail = chain.tail ?: return false
        val owner = tail.value
        if (!tail.cut || !identity(owner) || player !== owner.player || game !== mc.gameMode || button !in 0..8) return false
        val screen = mc.gui.screen() as? InventoryScreen ?: return false
        val menu = player.inventoryMenu
        val inventory = player.inventory
        if (menu !== player.containerMenu || menu.containerId != menuId || !menu.carried.isEmpty) return false
        val source = menu.slots.getOrNull(index) ?: return false
        if (source.container !== inventory || source.containerSlot !in 0..35 || source.containerSlot == button) return false
        val sourceStack = source.item.copy()
        val targetStack = inventory.getItem(button).copy()
        val revision = menu.stateId
        val click = Held.InventorySwap(Runnable {
            val current = identity(owner) && game === mc.gameMode && !externalPredictionActive() &&
                screen === mc.gui.screen() && menu === player.containerMenu && menu.stateId == revision &&
                menu.carried.isEmpty && ItemStack.matches(source.item, sourceStack) && ItemStack.matches(inventory.getItem(button), targetStack)
            if (current) {
                event("ACTION_INVENTORY_SWAP_DISPATCH generation=${owner.generation}")
                game.handleContainerInput(menuId, index, button, ContainerInput.SWAP, player)
            }
            else event("INPUT_CANCELLED kind=inventory_swap reason=menu_or_stacks_changed")
        })
        try {
            chain.retain(click, action = true)
            event("ACTION_INVENTORY_SWAP_HELD capture=${click.captureId} generation=${owner.generation}")
        } catch (_: IllegalStateException) { recover("action_buffer_limit") }
        return true
    }

    /** A single still-valid UI intent can finish if no earlier unsent operation can mutate its inventory.
     * The action that threw is excluded, and the caller has established that it attempted no native send. */
    private fun dispatchIndependentSwap(remaining: List<Held>) {
        val swap = remaining.filterIsInstance<Held.InventorySwap>().singleOrNull() ?: return
        for (entry in remaining) {
            if (entry === swap) {
                try { swap.run.run() }
                catch (failure: RuntimeException) { event("INVENTORY_SWAP_FAILED type=${failure.javaClass.simpleName}") }
                return
            }
            if (entry !is Held.Wire) return
            when (entry.packet) {
                is ServerboundSetCarriedItemPacket, is ServerboundMovePlayerPacket,
                is ServerboundClientTickEndPacket, is ServerboundPlayerInputPacket -> Unit
                else -> return
            }
        }
    }

    @JvmStatic fun deferAction(name: String, action: Runnable): Boolean = deferAction(name, false, action)

    private fun deferAction(name: String, allowBlockToolWear: Boolean, action: Runnable): Boolean =
        deferAction(name, allowBlockToolWear, false, action)

    private fun deferAction(name: String, allowBlockToolWear: Boolean, airBow: Boolean, action: Runnable): Boolean {
        if (externalPredictionActive()) return false
        if (bypass || dispatchingInput != null || !mc.isSameThread) return false
        if (chain.nativeFallback && retainedBowOwner == null) return false
        if (capturingQueuedUseCredit || airBow || (name == "use_click" && mc.player?.let(::nativeAirBowInput) == true) || retainedBowOwner != null || recoveryBarrier != null || recoveryResumePending || waitingInputs.isNotEmpty() || inputDispatchedThisTick || name == "warp_click" || chain.tail?.cut == false)
            return queueInput(name, name == "warp_click", allowBlockToolWear, airBow, action)
        val tail = chain.tail ?: return false
        if (!tail.cut || !identity(tail.value)) return false
        val player = tail.value.player
        val gameMode = mc.gameMode ?: return false
        val accessor = gameMode as ZpbwGameModeAccessor
        val pose = Pose.of(player)
        val slot = player.inventory.selectedSlot
        val replayAction = dropGuard.capture(action)
        try {
            // This vanilla method creates any required slot packet BEFORE the deferred action.
            accessor.`zpbw$syncCarriedItem`()
            val heldAction = Held.Action(name, Runnable {
                // Check the real selection before replay temporarily restores the captured slot.
                if (action is MeleeClick && player.inventory.selectedSlot != action.weapon.slot) {
                    event("ENTITY_CLICK_CANCELLED reason=weapon_slot_changed attack=true")
                    return@Runnable
                }
                val advanced = Pose.of(player)
                val currentSlot = player.inventory.selectedSlot
                val carried = accessor.`zpbw$getCarriedIndex`()
                val progress = replayProgress
                val requestsAtEntry = progress?.motionRequests
                var resume = advanced
                try {
                    pose.restore(player); player.inventory.setSelectedSlot(slot)
                    accessor.`zpbw$setCarriedIndex`(slot)
                    replayAction.run()
                } catch (failure: RuntimeException) {
                    if (progress != null && replayProgress === progress &&
                        progress.owner === tail.value && progress.epoch == epoch && identity(tail.value) &&
                        !externalPredictionActive() && player.isAlive && !player.isPassenger &&
                        progress.motionRequests == requestsAtEntry && player.position() == pose.move.position() &&
                        player.deltaMovement == pose.move.deltaMovement()) {
                        val anchor = if (progress.motionRequests == 0) progress.authority else {
                            // Only a complete prefix reaching this very callback's captured position is usable.
                            val last = transmittedPosition.position
                            pose.takeIf { last != null && it.move.position() == Vec3(last.x, last.y, last.z) }
                        }
                        // A stationary vertical landing settle is a separate native behavior.
                        // Only discard horizontal walking that belonged to the abandoned suffix.
                        if (anchor != null && anchor.ground && advanced.ground &&
                            (anchor.move.position().x != advanced.move.position().x ||
                                anchor.move.position().z != advanced.move.position().z)) {
                            resume = anchor.copy(move = PositionMoveRotation(anchor.move.position(), anchor.move.deltaMovement(),
                                advanced.move.yRot(), advanced.move.xRot()), yawOld = advanced.yawOld, pitchOld = advanced.pitchOld)
                            event("RECOVERY_ACTION_POSE generation=${tail.generation} origin=${if (progress.motionRequests == 0) "native_handler" else "completed_prefix"} pose=${xyz(anchor.move.position())} velocity=${xyz(anchor.move.deltaMovement())}")
                        }
                    }
                    throw failure
                } finally {
                    resume.restore(player); player.inventory.setSelectedSlot(currentSlot)
                    accessor.`zpbw$setCarriedIndex`(carried)
                }
            })
            chain.retain(heldAction, action = true)
            event("FAST_ACTION_DEFERRED kind=$name pending=${chain.count} capture=${heldAction.captureId}")
        } catch (_: IllegalStateException) { recover("action_buffer_limit") }
        return true
    }
    fun joined() { firstInstallNotice.reset(); updateNotification.reset(); attach(); event("JOIN observe=automatic mode=$mode realTeleports=$realTeleports") }
    fun reset() {
        if (!mc.isSameThread) {
            val owner = connected
            val ownerEpoch = epoch
            mc.execute { if (connected === owner && epoch == ownerEpoch) reset() }
            return
        }
        LeftClickEtherwarp.reset()
        meleeHistory.clear()
        if (chain.pendingSnapshot().any { it.value.use != null })
            suspendRecoveryPrediction(connected, "disconnect_with_issued_use")
        connected?.let(NativeDispatchScopes::clear)
        cancelledDropPlayer = null
        settlementSample.reset()
        carriedSlots.bind(null)
        miningReplay.reset()
        firstInstallNotice.reset()
        updateNotification.reset()
        EtherwarpLocations.reset()
        EtherwarpAudio.clear()
        SmoothLandings.clear()
        wheelSelection = null
        cancelWaitingInputs("disconnect"); inputDispatchedThisTick = false
        queuedTickAim = null; visibleLook = null
        recoveryBarrier = null; recoveryPhysics = null; recoveryResume.reset(); recoveryAdmissionReady = false
        externalOwnership.bind(null, null, null)
        NoSneakDelay.reset()
        epoch++; warpTimeouts.bind(null); stallGuard.bind(null); repairRecovery = false
        sneakTiming.reset(epoch)
        chain.clear(); observations.clear(); handling = null; nativeRotation = null; teleportIds.clear()
        clearNativeInputProvenance()
        connected = null; world = null; sessionPlayer = null; sentRotation = null
        transmittedCollisions.reset()
        movementInputs.reset()
        transmittedPosition.reset()
        transmittedControls.reset()
        mismatchFollowup = null
        event("DISCONNECT cleared=true enabled=${mode == Mode.REPLAY}")
    }
    fun status() = "${if (mode == Mode.REPLAY) "on" else "off"}; orderedActions=true, nsd=${NoSneakDelay.enabled}, outboundPrediction=$outboundPrediction, movingChains=${movingChains.key}, pending=${chain.count}/${chain.maximum}, timeoutTicks=$timeoutTicks, recoverySuspended=${recoveryFence.isSuspended(connected)}, drainProved=$recoveryAdmissionReady, recoveryReason=${recoveryFence.reason(connected) ?: "none"}, retained=${chain.size}, genuine=$realTeleports, observedMatches=$observed, settled=$replayed, fallbacks=$failed, motionCorrections=$motionCorrections, physicsRebases=$physicsRebases, logDrops=${log.dropped.get()}, logErrors=${log.errors.get()}, configErrors=$configErrors; remote acceptance not measured"

    // Check the swept footprint at each real move, including the initial crouch and moves
    // that did not produce a position report. Never load a chunk to prove clearance.
    private fun supportedFlatMove(player: LocalPlayer, path: FlatStepHistory, delta: Vec3, review: Boolean = false): Boolean {
        val box = player.boundingBox.expandTowards(delta)
        val x0 = kotlin.math.floor(box.minX).toInt()
        val x1 = kotlin.math.floor(box.maxX).toInt()
        val z0 = kotlin.math.floor(box.minZ).toInt()
        val z1 = kotlin.math.floor(box.maxZ).toInt()
        if (x1 - x0 !in 0..3 || z1 - z0 !in 0..3 || player.bbHeight > 2.0f) return false
        if (!path.cover(x0, x1, z0, z1)) return false
        val level = player.level()
        val floorY = path.floor.toInt()
        val pos = net.minecraft.core.BlockPos.MutableBlockPos()
        fun flat(x: Int, z: Int): Boolean {
            if (!level.hasChunk(x shr 4, z shr 4)) return false
            pos.set(x, floorY - 1, z)
            val support = level.getBlockState(pos)
            if (!support.isCollisionShapeFullBlock(level, pos) || !support.fluidState.isEmpty) return false
            for (dy in 0..2) {
                pos.set(x, floorY + dy, z)
                if (!level.getBlockState(pos).isAir) return false
            }
            return true
        }
        if (review) return path.supported(::flat)
        for (x in x0..x1) for (z in z0..z1) if (!flat(x, z)) return false
        return true
    }

    @JvmStatic fun beginFlatMove(player: LocalPlayer, type: net.minecraft.world.entity.MoverType, delta: Vec3): Any? {
        if (!mc.isSameThread) return null
        val p = chain.tail?.value ?: return null
        val path = p.flatStep ?: return null
        if (p.player !== player || type != net.minecraft.world.entity.MoverType.SELF ||
            handling != null || bypass || recoveryBarrier != null || chain.nativeFallback ||
            player.horizontalCollision || player.isPassenger || player.isFallFlying || player.abilities.flying ||
            player.isInWater || player.isInLava || !path.begin(player.position(), player.tickCount, delta) ||
            !supportedFlatMove(player, path, delta)) {
            path.reject()
            return null
        }
        return path
    }

    @JvmStatic fun finishFlatMove(token: Any?, player: LocalPlayer, delta: Vec3, completed: Boolean) {
        val path = token as? FlatStepHistory ?: return
        path.finish(player.position(), player.tickCount, delta, completed && !player.horizontalCollision &&
            chain.tail?.value?.flatStep === path)
    }

    private fun physicsState(player: LocalPlayer): List<Double> = listOf(
        Attributes.MOVEMENT_SPEED, Attributes.GRAVITY, Attributes.JUMP_STRENGTH,
        Attributes.SNEAKING_SPEED, Attributes.STEP_HEIGHT, Attributes.SCALE, Attributes.FLYING_SPEED
    ).map { player.getAttribute(it)?.value ?: 0.0 } + listOf(
        (player.getEffect(MobEffects.LEVITATION)?.amplifier ?: -1).toDouble(),
        (player.getEffect(MobEffects.SLOW_FALLING)?.amplifier ?: -1).toDouble())

    @JvmStatic fun beforePhysicsUpdate() {
        if (externalPredictionActive()) return
        if (!mc.isSameThread) return
        if (chain.nativeFallback) { physicsBefore = null; return }
        physicsBefore = mc.player?.takeIf { chain.count > 0 && handling == null }?.let { it to physicsState(it) }
    }
    @JvmStatic fun afterPhysicsUpdate() {
        if (externalPredictionActive()) return
        if (!mc.isSameThread) return
        if (chain.nativeFallback) { physicsBefore = null; return }
        val before = physicsBefore ?: return
        physicsBefore = null
        val tail = chain.tail ?: return
        val p = tail.value
        if (!tail.cut) return // The real source tick has not relocated the player yet.
        if (handling != null || before.first !== p.player || !identity(p)) return
        val after = physicsState(p.player)
        if (before.second == after) return
        val flat = p.flatStep
        if (flat != null && recoveryBarrier == null && !p.dependent && chain.count == 1 &&
            !chain.hasConfirmedPrefix && p.use != null && !chain.hasActions && waitingInputs.isEmpty() &&
            dispatchingInput == null && !bypass && !recoveryResumePending && !recoveryFence.isSuspended(p.stream) &&
            FlatStepHistory.onlyStepChanged(before.second, after) &&
            flat.complete(p.player.position(), p.player.tickCount) &&
            supportedFlatMove(p.player, flat, Vec3.ZERO, review = true)) {
            // The native attribute is already applied. No completed move depended on stepping.
            event("FLAT_STEP_UPDATE generation=${p.generation} previous=${before.second[FlatStepHistory.STEP]} current=${after[FlatStepHistory.STEP]} moves=${flat.moves} retained=${chain.size}")
            return
        }
        p.flatStep = null
        val obsolete = chain.rebaseJournal()
        if (recoveryBarrier != null) {
            forwardRecoveryEnvelope(p.stream, obsolete)
            event("RECOVERY_PHYSICS_CHANGED discarded=${obsolete.size}")
            return
        }
        // A prior warp's buff can be acknowledged before the final warp confirms. Replaying
        // pre-buff motion then would ask the server to validate physics the client no longer has.
        // Keep every pending genuine warp; discard only obsolete motion/unexecuted actions.
        forwardEnvelope(p.stream, obsolete, "physics_changed", cancelWorldActions = true)
        // Discarded ticks also contained pose/input history. The next native aiStep must
        // start from the last transmitted simulation step, while sampling live input normally.
        movementInputs.rebase()
        p.player.setPos(p.target); p.player.deltaMovement = Vec3.ZERO
        p.player.setOnGround(p.sourcePose.ground)
        p.player.horizontalCollision = p.sourcePose.horizontal
        p.player.verticalCollision = p.sourcePose.vertical
        p.player.verticalCollisionBelow = p.sourcePose.below
        p.player.setOldPosAndRot(); rebaseSender(p.player, forceLook = true); prepareReplayLook(p.player)
        // Rebase erased vanilla's pre-teleport XYZ delta. Its first resumed tick still needs
        // a position-bearing report, especially a zero-distance ground transition at Y+0.05.
        // It stays held until the genuine response; no extra packet or simulation tick is added.
        (p.player as ZpbwPlayerAccessor).`zpbw$setPositionReminder`(20)
        physicsRebases++
        event("PHYSICS_REBASE stepBefore=${before.second[FlatStepHistory.STEP]} stepAfter=${after[FlatStepHistory.STEP]} pending=${chain.count} discarded=${obsolete.size} speedBefore=${before.second[0]} speedAfter=${after[0]} target=${xyz(p.target)} crouching=${p.player.isCrouching} input=${p.player.input.keyPresses} sentInput=${p.player.lastSentInput}")
    }
    @JvmStatic fun previousSneakForPhysics(player: LocalPlayer, original: Boolean): Boolean {
        if (!mc.isSameThread || player !== sessionPlayer || externalPredictionActive()) return original
        val restored = movementInputs.previousSneak(original)
        if (restored != original) event("PHYSICS_INPUT_REBASED previousSneak=$restored speculativeSneak=$original")
        return restored
    }
    @JvmStatic fun finishPreviousPhysicsInput() { movementInputs.clearRebase() }
    @Synchronized fun diagnostics(): List<String> = events.toList()
    fun logReport(): String {
        check(mc.isSameThread)
        fun bounded(value: String) = value.filter { it >= ' ' && it != '\u007f' }.reportPrefix(160)
        val mods = FabricLoader.getInstance().allMods.sortedBy { it.metadata.id }.take(200)
            .joinToString(", ") { bounded(it.metadata.id) + "@" + bounded(it.metadata.version.friendlyString) }.reportPrefix(12_000)
        val environment = if (mc.connection == null) "disconnected" else if (mc.hasSingleplayerServer()) "singleplayer" else "multiplayer"
        return "ZPBW troubleshooting report v1\n" +
            "Version: ${ZpbwClient.version}\nCaptured: ${java.time.Instant.now()}\n" +
            "Platform: ${bounded(System.getProperty("os.name", "unknown"))}; Java: ${bounded(System.getProperty("java.version", "unknown"))}\n" +
            "Session: $environment; Minecraft: ${NativeIdentity.TARGET}\nSettings: enabled=${mode == Mode.REPLAY}, noSneakDelay=${NoSneakDelay.enabled}, chainMax=${chain.maximum}, timeoutTicks=$timeoutTicks, outboundPrediction=$outboundPrediction, movingChains=${movingChains.key}, firstInstall=$firstInstall, reducedChatLogs=$reducedChatLogs, disableChatLogs=$disableChatLogs, allowDebugLogging=$allowDebugLogging\n" +
            "State: ${status()}\nRecovery: ${recoveryFence.diagnostics(connected)} queued=${waitingInputs.size} inputBoundaryPending=$recoveryResumePending\nServer lag compensation: nativeFallback=${chain.nativeFallback} repairRecovery=$repairRecovery ${stallGuard.diagnostics(connected, System.nanoTime(), chain.head?.value?.repairStamp)}\nUpdate check: ${updateChecker.status}\nMods: $mods\n" +
            "Contains local positions, timings and mod versions. No chat, server address, account details or raw packet payloads are collected.\n\n" +
            eyeStudy.report() + "\n\n" + log.snapshot()
    }
    private fun attach(stream: Connection? = mc.connection?.connection) {
        // A temporarily absent PLAY listener, or a stale handler's Connection, is
        // not evidence of a fresh transport during native reconfiguration.
        if (stream != null && stream === mc.connection?.connection && recoveryFence.bindCurrent(stream))
            event("RECOVERY_PREDICTION_RESUMED freshConnection=true")
        carriedSlots.bind(stream)
        if (stream !== connected || mc.level !== world || mc.player !== sessionPlayer) {
            LeftClickEtherwarp.reset()
            meleeHistory.clear()
            carriedSlots.invalidateSender()
            SmoothLandings.clear()
            connected?.let(NativeDispatchScopes::clear)
            externalOwnership.bind(null, null, null)
            miningReplay.reset()
            val count = chain.count
            if (chain.pendingSnapshot().any { it.value.use != null })
                suspendRecoveryPrediction(connected, "session_changed_with_issued_use")
            epoch++; warpTimeouts.bind(stream); stallGuard.bind(stream); repairRecovery = false
            sneakTiming.reset(epoch)
            chain.clear(); observations.clear(); handling = null; nativeRotation = null
            teleportIds.bind(stream, mc.level) // Clears on world-only changes too, with the same TCP connection.
            clearNativeInputProvenance()
            connected = stream; world = mc.level; sessionPlayer = mc.player; sentRotation = null
            wheelSelection = null
            cancelWaitingInputs("session_changed"); inputDispatchedThisTick = false
            queuedTickAim = null; visibleLook = null
            recoveryBarrier = null; recoveryPhysics = null; recoveryResume.reset(); recoveryAdmissionReady = false
            recoveryFence.restart(stream)
            transmittedCollisions.reset()
            movementInputs.reset()
            transmittedPosition.reset()
            settlementSample.reset()
            transmittedControls.reset()
            mismatchFollowup = null
            event("SESSION epoch=$epoch discarded=$count connected=${stream != null}")
        }
        showRecoveryNotice(stream)
    }
    private fun identity(p: Pending) = mc.connection?.connection === p.stream && mc.player === p.player && mc.level === p.level && p.stream.isConnected
    /** Before vanilla replaces its player/world but preserves the game-mode sender cache. */
    @JvmStatic fun beforeWorldReplacement(stream: Connection) {
        if (!mc.isSameThread || stream !== connected) return
        if (retainedBowMetadataFence.tracked) invalidateBowMetadataFence("recovery_bow_item_state_world_replacement")
        settlementSample.reset()
        SmoothLandings.clear()
        carriedSlots.abandon(stream)?.let { slot ->
            (mc.gameMode as? ZpbwGameModeAccessor)?.`zpbw$setCarriedIndex`(slot)
            event("WORLD_SLOT_CACHE_REBASED slot=$slot")
        }
    }
    internal fun settingsSnapshot() = ZpbwSettings(mode == Mode.REPLAY, NoSneakDelay.enabled, timeoutTicks,
        firstInstall, chain.maximum, reducedChatLogs, disableChatLogs, disableInRestrictedLocations, overlayOptions,
        SmoothLandings.enabled, outboundPrediction, movingChains, SmoothLandings.interpolationEnabled, allowDebugLogging, blockExclusions, leftClickEtherwarp)
    private fun saveSettings(): Boolean = try {
        settingsStore.save(settingsSnapshot()); true
    } catch (failure: Exception) {
        configErrors++; event("CONFIG_WRITE_FAILED type=${failure.javaClass.simpleName}"); false
    }
    private fun matches(source: PositionMoveRotation, target: Vec3, actual: PositionMoveRotation, packet: ClientboundPlayerPositionPacket) =
        ConfirmationPolicy.inspect(source, target, actual, packet.relatives()).canReplay
    private fun recover(reason: String, restore: Boolean = true, actual: Vec3? = null, positionConfirmed: Boolean = false, timeout: Int? = null,
                        retainForRecovery: Boolean = false) {
        settlementSample.reset()
        SmoothLandings.clear()
        invalidateRecoveryAdmission() // Includes empty-ledger fallback before a real vanilla use.
        if (recoveryBarrier != null) {
            finishRecoveryBarrier(reason, restore)
            return
        }
        val retainBows = reason == "experimental_server_stall" && retainForRecovery && canRetainStalledBowInputs()
        if (retainBows) {
            retainedBowOwner = chain.head!!.value
            val first = waitingInputs.first { it.stallBow }
            retainedBowInputOwner = AirBowInputOwner(first.player, first.level, first.stream, first.slot, first.item, first.offhand)
            retainedBowCadence.begin()
            retainedBowItemContext.clear()
            waitingInputs.forEach(::admitRetainedBowHistory)
            resetAirBowCadence()
            event("RECOVERY_BOW_INPUTS_RETAINED generation=${retainedBowOwner!!.generation} count=${waitingInputs.size}")
        } else if (chain.count > 0) cancelWaitingInputs(reason)
        inputDispatchedThisTick = false
        queuedTickAim = null
        movementInputs.clearRebase()
        val p = chain.head?.value ?: run { warpTimeouts.clear(); return }
        val count = chain.count
        val keepTransport = retainForRecovery && identity(p)
        if (!keepTransport && chain.pendingSnapshot().any { it.value.use != null })
            suspendRecoveryPrediction(p.stream, reason)
        if (!keepTransport) warpTimeouts.clear()
        val held = if (keepTransport) chain.rebaseJournal() else chain.clear()
        if (positionConfirmed) motionCorrections++ else failed++
        epoch++
        recoveringUntil = System.nanoTime() + 1_000_000_000
        event("${if (positionConfirmed) "MOTION_RECONCILED" else "FALLBACK"} reason=$reason cancelled=$count retained=${held.size} restore=$restore guess=${xyz(p.target)} actual=${actual?.let(::xyz) ?: "unavailable"} distance=${actual?.distanceTo(p.target) ?: "unknown"}")
        if (!identity(p)) return // Never send old world/connection objects to a successor session.
        if (restore) {
            val yaw = p.player.yRot; val pitch = p.player.xRot
            p.sourcePose.restore(p.player)
            // Roll back physics, not the user's new aim. Especially important when the next real
            // use is invalid: restoring an older camera could accidentally make it a valid warp.
            p.player.yRot = yaw; p.player.xRot = pitch
            rebaseSender(p.player, forceLook = true)
        }
        if (keepTransport) {
            val seed = Pose.of(p.player)
            recoveryBarrier = RecoveryBarrier(p, seed, seed)
            event("RECOVERY_BARRIER_STARTED pending=${chain.count} budgetPings=20")
        }
        // This generation is abandoned. Its old input/sprint/TickEnd history must not
        // advance the server clock in a burst after a stall; only synchronization survives.
        forwardRecoveryEnvelope(p.stream, held)
        val controls = p.player as ZpbwPlayerAccessor
        controls.`zpbw$setLastSentInput`(transmittedControls.input)
        controls.`zpbw$setWasSprinting`(transmittedControls.sprinting)
        // Preserve any NSD commitment that really left the client. The next native sample
        // owns changed input; recovery does not send input or clear the NSD latch itself.
        if (restore) movementInputs.rebase()
        if (restore) {
            // A timeout can roll back to the exact last transmitted position. Forcing a
            // heartbeat there invents a redundant position report (Grim BadPacketsV).
            // Discarded speculative ticks do not advance the actual sender history.
            val sender = p.player as ZpbwPlayerAccessor
            transmittedPosition.position?.let {
                sender.`zpbw$setXLast`(it.x); sender.`zpbw$setYLast`(it.y); sender.`zpbw$setZLast`(it.z)
            }
            sender.`zpbw$setPositionReminder`(transmittedPosition.reminder)
        }
        // tick() picks before handleKeybinds(), whose HEAD may expire this warp. Its next
        // native attack/use must not consume the cached target from the abandoned location.
        refreshRecoveryPick()
        val mismatch = timeout == null && !positionConfirmed && actual != null && reason == "position_mismatch"
        // Experimental abandonment already has the ordinary synchronization notice.
        // It is not evidence that the server rejected the predicted destination.
        if (reason != "experimental_server_stall") automaticChat(mismatch) {
            if (timeout != null) ZpbwMessages.timeout(timeout)
            else ZpbwMessages.failure(p.target.point(), actual?.point(), reason, positionConfirmed)
        }
    }

    /** Native self motion belongs before its following teleport, never to replay after it. */
    @JvmStatic fun beforeAuthoritativeMotion(entity: Entity?): Any? {
        if (externalPredictionActive()) return null
        if (!mc.isSameThread || entity !== mc.player) return null
        attach(); drainTimeouts()
        if (retainedBowOwner != null) cancelWaitingInputs("authoritative_motion_changed")
        if (chain.nativeFallback) return null
        recoveryBarrier?.let { return it.takeIf { barrier -> identity(barrier.owner) } }
        val p = chain.head?.value ?: return null
        if (!identity(p) || handling != null || bypass) return null
        val entries = chain.pendingSnapshot()
        val keepTransport = entries.all { it.cut && it.value.use != null } &&
            warpTimeouts.restartForRecovery(p.stream, entries.map { it.generation }, 20)
        recover("authoritative_motion_changed", retainForRecovery = keepTransport)
        return recoveryBarrier
    }
    @JvmStatic fun afterAuthoritativeMotion(entity: Entity?, token: Any?) {
        if (externalPredictionActive()) return
        if (!mc.isSameThread || token == null) return
        val barrier = recoveryBarrier ?: return
        if (token !== barrier || entity !== barrier.owner.player || !identity(barrier.owner)) return
        // Keep the actual native impulse if the use was denied and no teleport ever follows.
        barrier.authority = Pose.of(barrier.owner.player)
        event("RECOVERY_NATIVE_MOTION velocity=${xyz(barrier.authority.move.deltaMovement())}")
    }

    /** Error-only motion pause. Native input sampling still runs exactly once in aiStep. */
    @JvmStatic fun beforeRecoveryPhysics(player: LocalPlayer) {
        if (!mc.isSameThread || externalPredictionActive()) return
        if (chain.nativeFallback) return
        val barrier = recoveryBarrier ?: return
        if (player !== barrier.owner.player || !identity(barrier.owner)) return
        recoveryPhysics = barrier to Pose.of(player)
    }
    @JvmStatic fun afterRecoveryPhysics(player: LocalPlayer) {
        if (!mc.isSameThread || externalPredictionActive()) return
        val frame = recoveryPhysics ?: return
        recoveryPhysics = null
        if (recoveryBarrier !== frame.first || player !== frame.first.owner.player || !identity(frame.first.owner)) return
        val yaw = player.yRot; val pitch = player.xRot
        frame.second.restore(player)
        player.yRot = yaw; player.xRot = pitch
    }
    @JvmStatic fun recoveryInputSampled(player: LocalPlayer) {
        if (!mc.isSameThread || externalPredictionActive()) return
        if (player === sessionPlayer) {
            recoveryResume.inputSampled()
            recoveryFence.inputSampled(connected)
            if (validateBowMetadataFence()) retainedBowMetadataFence.inputSampled()
        }
    }

    private fun invalidateRecoveryAdmission() {
        recoveryAdmissionReady = false
        recoveryResume.invalidateProof()
        recoveryFence.invalidateAuthority(connected)
        recoveryBarrier?.admissionProof = false
    }

    private fun suspendRecoveryPrediction(stream: Connection?, reason: String) {
        if (!recoveryFence.suspend(stream, reason)) return
        invalidateRecoveryAdmission()
        event("RECOVERY_PREDICTION_SUSPENDED reason=$reason until=native_authority_and_fresh_input")
        showRecoveryNotice(stream)
    }
    private fun showRecoveryNotice(stream: Connection?) {
        if (mc.player != null && stream != null && stream === mc.connection?.connection && recoveryFence.takeNotice(stream))
            automaticChat { ZpbwMessages.recoverySuspended() }
    }

    /** The first real timeout ends the hold, not ownership of its failed issued work.
     * Future input/physics/sends are vanilla; no packet is constructed or retried here. */
    private fun releaseRecoveryHoldToNative(reason: String = "issued_warp_timeout") {
        val barrier = recoveryBarrier ?: return
        if (!identity(barrier.owner)) return
        val obsolete = chain.beginNativeFallback()
        barrier.admissionProof = false
        recoveryPhysics = null; physicsBefore = null; queuedTickAim = null
        recoveringUntil = 0L
        suspendRecoveryPrediction(barrier.owner.stream, reason)
        forwardRecoveryEnvelope(barrier.owner.stream, obsolete)
        recoveryResume.begin(false)
        event("RECOVERY_NATIVE_FALLBACK pending=${chain.count} obsolete=${obsolete.size} predictionSuspended=true")
    }

    /** Arrival/deadline retires failed observations, never successful warp ownership.
     * Native gameplay may already have advanced; do not restore an old pose/input/cache. */
    private fun retireNativeFallback(reason: String) {
        check(chain.nativeFallback)
        repairRecovery = false
        val generations = chain.pendingSnapshot().map { it.generation }
        val obsolete = chain.clear()
        recoveryBarrier = null; recoveryPhysics = null; physicsBefore = null
        warpTimeouts.clear(); epoch++
        recoveryFence.restart(connected)
        cancelWaitingInputs(reason)
        event("RECOVERY_NATIVE_OWNERSHIP_RETIRED reason=$reason generations=$generations discarded=${obsolete.size} settled=false")
    }

    private fun finishRecoveryBarrier(reason: String, restore: Boolean, completed: List<Held>? = null) {
        if (chain.nativeFallback) { retireNativeFallback(reason); return }
        val barrier = recoveryBarrier ?: return
        if (reason != "genuine_drain_complete" || completed == null || chain.count != 0 || !barrier.receivedTeleport || restore)
            suspendRecoveryPrediction(barrier.owner.stream, reason)
        recoveryBarrier = null; recoveryPhysics = null
        warpTimeouts.clear()
        val held = completed ?: chain.clear()
        epoch++
        if (reason != "genuine_drain_complete") cancelWaitingInputs(reason)
        event("RECOVERY_BARRIER_END reason=$reason pending=${chain.count} synchronized=${held.size} authoritative=${barrier.receivedTeleport}")
        val p = barrier.owner
        if (!identity(p)) return
        if (restore) {
            val yaw = p.player.yRot; val pitch = p.player.xRot
            barrier.authority.restore(p.player)
            p.player.yRot = yaw; p.player.xRot = pitch
        }
        forwardRecoveryEnvelope(p.stream, held)
        val sender = p.player as ZpbwPlayerAccessor
        sender.`zpbw$setLastSentInput`(transmittedControls.input)
        sender.`zpbw$setWasSprinting`(transmittedControls.sprinting)
        movementInputs.rebase()
        rebaseSender(p.player, forceLook = true)
        if (barrier.receivedTeleport) sender.`zpbw$setPositionReminder`(20)
        else {
            transmittedPosition.position?.let {
                sender.`zpbw$setXLast`(it.x); sender.`zpbw$setYLast`(it.y); sender.`zpbw$setZLast`(it.z)
            }
            sender.`zpbw$setPositionReminder`(transmittedPosition.reminder)
        }
        // A native fresh sample and its original TickEnd must reach the wire before queued
        // clicks can consume the new input. No input packet or TickEnd is manufactured.
        recoveryResume.begin(reason == "genuine_drain_complete" && completed != null &&
            chain.count == 0 && barrier.receivedTeleport && barrier.admissionProof && !restore)
        refreshRecoveryPick()
    }
    private fun refreshRecoveryPick() {
        val input = mc as ZpbwMinecraftAccessor
        // Native pick can return early without a camera; never leave a speculative target
        // behind in that case. This performs a raycast only, not an attack or interaction.
        input.`zpbw$setHitResult`(null)
        mc.crosshairPickEntity = null
        input.`zpbw$pick`(1.0f)
    }
    private fun prepareReplayLook(player: LocalPlayer) {
        // A genuine absolute teleport can return the previous server look. The first natural
        // speculative movement must carry its own look, rather than inherit the native ACK's.
        // This only dirties vanilla's sender cache; no movement packet is constructed here.
        (player as ZpbwPlayerAccessor).`zpbw$setYRotLast`(Math.nextUp(player.yRot))
    }
    private fun rebaseSender(player: LocalPlayer, forceLook: Boolean = false) {
        val sender = player as ZpbwPlayerAccessor
        sender.`zpbw$setXLast`(player.x); sender.`zpbw$setYLast`(player.y); sender.`zpbw$setZLast`(player.z)
        // Recovery may have discarded look changes. Compare with the last transmitted look;
        // forcing a duplicate when the user never turned is invalid (AimDuplicateLook).
        sender.`zpbw$setYRotLast`(if (forceLook) sentRotation?.first ?: player.yRot else player.yRot)
        sender.`zpbw$setXRotLast`(if (forceLook) sentRotation?.second ?: player.xRot else player.xRot)
        sender.`zpbw$setLastOnGround`(player.onGround()); sender.`zpbw$setLastHorizontalCollision`(player.horizontalCollision)
        sender.`zpbw$setPositionReminder`(if (NativeTeleportContract.responseIncludesMovementPosition) 0 else transmittedPosition.reminder)
        event("SENDER_REBASED pose=${xyz(player.position())}")
    }
    /** Admission only. The existing cut tail retains original movement until genuine drain;
     * the next original keybind callback retries the unchanged, bounded waiting input. */
    private fun positionReportPending() = mode == Mode.REPLAY &&
        ((outboundPrediction && chain.count == 0 && settlementSample.pending(connected, mc.level, mc.player)) ||
            (!NativeTeleportContract.responseIncludesMovementPosition && transmittedPosition.waitForPosition(
                chain.retainedCount { it is Held.Wire && it.packet is ServerboundClientTickEndPacket })))
    private fun forwardEnvelope(stream: Connection, held: List<Held>, reason: String, cancelWorldActions: Boolean = false) {
        bypass = true
        try { for (entry in held) if (entry is Held.Wire) {
            val original = entry.packet
            if (original !is ServerboundMovePlayerPacket &&
                !(cancelWorldActions && FastActionPolicy.worldAction(original))) stream.send(original)
        } }
        finally { bypass = false }
        if (cancelWorldActions) event("FAST_ACTIONS_CANCELLED count=${held.count { it is Held.Action || (it is Held.Wire && FastActionPolicy.worldAction(it.packet)) }} reason=$reason")
        if (held.isNotEmpty()) event("COALESCED reason=$reason droppedMovement=${held.count { it is Held.Wire && it.packet is ServerboundMovePlayerPacket }} originalEnvelope=${held.count { it is Held.Wire && it.packet !is ServerboundMovePlayerPacket }}")
    }
    private fun forwardRecoveryEnvelope(stream: Connection, held: List<Held>) {
        var forwarded = 0
        bypass = true
        try { for (entry in held) if (entry is Held.Wire && !RecoveryPacketPolicy.discard(entry.packet)) {
            stream.send(entry.packet)
            forwarded++
        } } finally { bypass = false }
        event("RECOVERY_JOURNAL_CANCELLED discarded=${held.size - forwarded} synchronized=$forwarded")
    }
    @JvmStatic fun admitted(connection: Connection, packet: Packet<*>) {
        if (packet is ServerboundPlayerInputPacket) LeftClickEtherwarp.admitted(connection, packet)
        if (!allowDebugLogging || connection !== connected) return
        val occurrence = NativeDispatchScopes.admitted(connection, packet)
        // Keep the actual use angles beyond the short high-volume movement tail. This is
        // diagnostic admission evidence, never a claim that the server accepted the use.
        if (packet is ServerboundUseItemPacket)
            log.record("USE_NETTY_ADMITTED sequence=${packet.sequence} yaw=${packet.yRot} pitch=${packet.xRot}")
        if (packet is ServerboundUseItemPacket || packet is ServerboundMovePlayerPacket ||
            packet is ServerboundAcceptTeleportationPacket || packet is ServerboundClientTickEndPacket ||
            packet is ServerboundPlayerInputPacket || packet is ServerboundPlayerCommandPacket)
            log.recordIfEnabled { "NETTY_ADMITTED occurrence=${occurrence?.id} action=${occurrence?.action} ${kind(packet)}" } // Admission, not socket delivery/server acceptance.
    }
    private fun kind(packet: Packet<*>): String = when (packet) {
        is ServerboundUseItemPacket -> "Use sequence=${packet.sequence}"
        is ServerboundAcceptTeleportationPacket -> "Accept id=${packet.id}"
        is ServerboundMovePlayerPacket -> "${packet.javaClass.simpleName} xyz=${packet.getX(Double.NaN)},${packet.getY(Double.NaN)},${packet.getZ(Double.NaN)} yaw=${packet.getYRot(Float.NaN)} pitch=${packet.getXRot(Float.NaN)} ground=${packet.isOnGround} horizontal=${packet.horizontalCollision()}"
        else -> packet.javaClass.simpleName
    }
    private fun xyz(value: Vec3) = "${value.x},${value.y},${value.z}"
    private fun Vec3.point() = PredictionFailureSupport.Point(x, y, z)
    private fun automaticChat(destinationMismatch: Boolean = false, detail: () -> Component) {
        ZpbwMessages.automaticChat(reducedChatLogs, disableChatLogs, destinationMismatch, detail)?.let {
            mc.gui.chatListener().handleSystemMessage(it, false)
        }
    }

    private fun notice(message: Component) {
        if (reducedChatLogs || disableChatLogs) return
        val now = System.nanoTime()
        if (now - lastNotice > 1_000_000_000) {
            lastNotice = now
            automaticChat { message }
        }
    }
    @Synchronized private fun event(text: String) {
        if (!allowDebugLogging) return
        if (events.size == 128) events.removeFirst()
        events.addLast("${System.nanoTime()} $text")
        log.record(text)
    }
}
