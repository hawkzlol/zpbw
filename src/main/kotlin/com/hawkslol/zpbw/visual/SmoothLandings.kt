package com.hawkslol.zpbw.visual

import net.minecraft.client.Camera
import net.minecraft.client.Minecraft
import net.minecraft.client.player.LocalPlayer
import net.minecraft.world.phys.Vec3

/** Short-lived alignment of the first-person camera shared by the world and its overlays. */
object SmoothLandings {
    internal var enabled = false
        private set
    internal var interpolationEnabled = false
        private set
    private var player: LocalPlayer? = null
    private var settle: LandingCameraSettle? = null
    private var glide: LandingCameraGlide? = null

    internal fun configure(value: Boolean) {
        enabled = value
        settle = null
    }

    internal fun configureInterpolation(value: Boolean) {
        interpolationEnabled = value
        glide = null
    }

    internal fun begin(owner: LocalPlayer, heightOffset: Double) {
        if (!enabled && !interpolationEnabled) return
        val now = System.nanoTime()
        player = owner
        settle = if (enabled) LandingCameraSettle(owner.y, heightOffset, now) else null
        glide = if (interpolationEnabled) {
            val camera = Minecraft.getInstance().gameRenderer.mainCamera()
            // Relocating the player leaves the last rendered camera intact until alignWithEntity.
            if (camera.entity() === owner && !camera.isDetached) LandingCameraGlide(camera.position(), now) else null
        } else null
    }

    internal fun clear() {
        player = null
        settle = null
        glide = null
    }

    @JvmStatic
    fun renderPosition(camera: Camera, native: Vec3, partialTick: Float): Vec3 {
        if (settle == null && glide == null) return native
        val client = Minecraft.getInstance()
        if (camera !== client.gameRenderer.mainCamera()) return native
        val owner = player
        if (owner == null || owner !== client.player || owner.level() !== client.level ||
            camera.entity() !== owner || camera.isDetached || owner.isSpectator || owner.isPassenger || owner.isSleeping) {
            clear()
            return native
        }
        val now = System.nanoTime()
        val offset = settle?.offset(owner.yo, owner.y, partialTick, now)
        if (offset == null) settle = null
        val destination = if (offset == null || offset == 0.0) native else Vec3(native.x, native.y - offset, native.z)
        val displayed = glide?.position(destination, now)
        if (displayed != null) return displayed
        glide = null
        if (settle == null) player = null
        return destination
    }
}

/** Decay the initial displacement while preserving subsequent native walking and eye motion. */
internal class LandingCameraGlide(private val origin: Vec3, private val startedAt: Long) {
    private var displacement: Vec3? = null

    fun position(destination: Vec3, now: Long): Vec3? {
        val elapsed = now - startedAt
        if (elapsed !in 0L until 50_000_000L) return null
        val offset = displacement ?: origin.subtract(destination).also { displacement = it }
        val remaining = 1.0 - elapsed / 50_000_000.0
        return destination.add(offset.scale(remaining * remaining))
    }
}

/** Remove the remaining landing offset from the render camera, including the first frame. */
internal class LandingCameraSettle(private val arrivalY: Double, private val heightOffset: Double, private val startedAt: Long) {
    private val floorY = arrivalY - heightOffset

    /** Null releases the camera on native motion outside the settling interval. */
    fun offset(previousFeetY: Double, feetY: Double, partialTick: Float, now: Long): Double? {
        if (now - startedAt !in 0L until 220_000_000L || heightOffset <= 0.0 || partialTick !in 0f..1f) return null
        val epsilon = 1e-7
        val arrivalBand = (floorY - epsilon)..(arrivalY + epsilon)
        if (previousFeetY !in arrivalBand || feetY !in arrivalBand ||
            feetY > previousFeetY + epsilon || previousFeetY <= floorY + epsilon) return null
        val interpolatedFeetY = previousFeetY + (feetY - previousFeetY) * partialTick
        return (interpolatedFeetY - floorY).coerceIn(0.0, heightOffset)
    }
}
