package com.hawkslol.zpbw

import java.nio.file.Files
import net.minecraft.world.phys.Vec3
import kotlin.test.*

class ClickIntentYawContinuityTest {
    @Test fun unchangedAzimuthKeepsTheCapturedMultiTurnFrame() {
        for (reference in listOf(-1080f,-720f,-360f,0f,360f,720f,1080f)) {
            val aim=assertNotNull(ClickIntentAim.toward(Vec3.ZERO,Vec3(0.0,-1.0,3.0),reference))
            assertEquals(reference,aim.first)
            assertEquals(ClickIntentAim.toward(Vec3.ZERO,Vec3(0.0,-1.0,3.0))!!.second,aim.second)
        }
    }
    @Test fun realTurnsRemainRealWithinTheSameInputFrame() {
        assertEquals(-450f,ClickIntentAim.toward(Vec3.ZERO,Vec3(3.0,0.0,0.0),-360f)!!.first)
        assertEquals(-270f,ClickIntentAim.toward(Vec3.ZERO,Vec3(-3.0,0.0,0.0),-360f)!!.first)
        assertEquals(450f,ClickIntentAim.toward(Vec3.ZERO,Vec3(-3.0,0.0,0.0),360f)!!.first)
        // A target across atan2's boundary needs a small real turn, not a full revolution.
        assertTrue(ClickIntentAim.toward(Vec3.ZERO,Vec3(-.01,0.0,-3.0),-181f)!!.first in -181f..-179f)
    }
    @Test fun changedOriginsStillAimAtTheOriginalWorldPointUsingNativeGeometry() {
        val point=Vec3(.5,110.33571964858264,19.375000125)
        for(origin in listOf(Vec3(.5,111.62000000476837,17.5),Vec3(.65,111.5,17.25)))
            for(reference in listOf(-1080f,-720f,-360f,0f,360f,720f,1080f)) {
                val aim=assertNotNull(ClickIntentAim.toward(origin,point,reference))
                val direction=Vec3.directionFromRotation(aim.second,aim.first).normalize()
                assertTrue(direction.dot(point.subtract(origin).normalize())>.9999999,"origin=$origin reference=$reference aim=$aim")
                assertTrue(kotlin.math.abs(aim.first-reference)<=180f)
            }
    }
    @Test fun nonfiniteReferenceOrInvalidPointDoesNotCreateInput() {
        for(reference in listOf(Float.NaN,Float.POSITIVE_INFINITY,Float.NEGATIVE_INFINITY))
            assertNull(ClickIntentAim.toward(Vec3.ZERO,Vec3(1.0,1.0,1.0),reference))
        assertNull(ClickIntentAim.toward(Vec3.ZERO,Vec3.ZERO,-360f))
        assertNull(ClickIntentAim.toward(Vec3.ZERO,Vec3(Double.NaN,0.0,0.0),-360f))
    }
    @Test fun queuedPointCallerUsesTheActualCurrentInputYaw() {
        val source=Files.readString(EffectiveSources.path("src/main/kotlin/com/hawkslol/zpbw/ZpbwRuntime.kt"))
        val method=source.substringAfter("private fun aimAtClickedPoint(").substringBefore("/** Retain the complete native block click")
        assertContains(method,"ClickIntentAim.toward(player.eyePosition, point, player.yRot)")
        assertContains(method,"player.yRot = it.first; player.xRot = it.second")
        assertContains(method,"queuedTickAim = it")
    }
}
