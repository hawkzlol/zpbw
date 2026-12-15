package com.hawkslol.zpbw

import java.nio.file.Files
import org.objectweb.asm.ClassReader
import org.objectweb.asm.Opcodes
import org.objectweb.asm.tree.ClassNode
import org.objectweb.asm.tree.FieldInsnNode
import kotlin.test.*

class RecordedClosedBowHoldTest {
    private val player = Any()
    private fun active(ticks: Long = 4, physicalDown: Boolean = false) = RetainedBowUseGate<Any>().also {
        it.drawStarted(player, true, ticks)
        assertTrue(it.beginRecordedClosedHold(player, physicalDown))
    }

    @Test fun defaultRecordedTapStillGivesPhysicalReleasePriority() {
        val gate = RetainedBowUseGate<Any>()
        gate.drawStarted(player, true, 4)
        gate.tickEndSent(player, 1)
        gate.inputStarted(player, true)
        assertFalse(gate.releaseKeyDown(player, false))
        assertTrue(gate.canRelease(player))
    }

    @Test fun explicitClosedEpisodeNeedsEveryActualFollowingEndBeforeRelease() {
        for (duration in listOf(2L, 4L, 20L)) {
            val gate = active(duration)
            for (step in 0L..duration) {
                if (step > 0) gate.tickEndSent(player, 100 + step)
                gate.inputStarted(player, true)
                assertEquals(step < duration, gate.releaseKeyDown(player, false))
                assertEquals(step >= duration, gate.canRelease(player))
                gate.inputFinished()
            }
        }
    }

    @Test fun incompleteOrAlreadyStartedTimingCannotOptInAfterTheFact() {
        val gate = RetainedBowUseGate<Any>()
        gate.drawStarted(player, false, 4)
        assertFalse(gate.beginRecordedClosedHold(player, false))
        gate.drawStarted(player, true, 1)
        assertFalse(gate.beginRecordedClosedHold(player, false))
        gate.drawStarted(player, true, 4)
        gate.tickEndSent(player, 1)
        assertFalse(gate.beginRecordedClosedHold(player, false))
        assertFalse(gate.beginRecordedClosedHold(Any(), false))
    }

    @Test fun duplicateBackwardOrForeignEndsCannotPayRecordedDuration() {
        val gate = active(2)
        gate.tickEndSent(player, 100)
        gate.tickEndSent(player, 100)
        gate.tickEndSent(player, 99)
        gate.tickEndSent(Any(), 101)
        gate.inputStarted(player, true)
        assertTrue(gate.releaseKeyDown(player, false))
        gate.tickEndSent(player, 101)
        assertFalse(gate.releaseKeyDown(player, false))
    }

    @Test fun onlyOneRealConsumedCreditCanUseTheObservedDownEdge() {
        val gate = active()
        gate.tickEndSent(player, 100)
        gate.inputStarted(player, true)
        assertTrue(gate.releaseKeyDown(player, true))
        assertFalse(gate.consumedRecordedPress(player, true, false, true))
        assertTrue(gate.consumedRecordedPress(player, true, true, true))
        assertFalse(gate.consumedRecordedPress(player, true, true, true))
        gate.inputFinished()
        gate.inputStarted(player, true)
        gate.releaseKeyDown(player, true)
        assertFalse(gate.consumedRecordedPress(player, true, true, true))
    }

    @Test fun downEdgeWithoutAContemporaneousCreditCannotAuthorizeALaterOne() {
        val gate = active()
        gate.tickEndSent(player, 100)
        gate.inputStarted(player, true)
        gate.releaseKeyDown(player, true)
        gate.inputFinished()
        gate.inputStarted(player, true)
        gate.releaseKeyDown(player, true)
        assertFalse(gate.consumedRecordedPress(player, true, true, true))
    }

    @Test fun continuingHeldCreditWithoutPhysicalUpRemainsDiscarded() {
        val gate = active(physicalDown = true)
        gate.tickEndSent(player, 100)
        gate.inputStarted(player, true)
        gate.releaseKeyDown(player, true)
        assertFalse(gate.consumedRecordedPress(player, true, true, true))
        assertFalse(gate.consumedUse(player, true, true))
    }

    @Test fun actualLaterUpRearmsExactlyOneMoreNativePress() {
        val gate = active(physicalDown = true)
        gate.tickEndSent(player, 100)
        gate.inputStarted(player, true)
        gate.releaseKeyDown(player, false)
        assertFalse(gate.consumedRecordedPress(player, true, true, false))
        gate.inputFinished()
        gate.inputStarted(player, true)
        gate.releaseKeyDown(player, true)
        assertTrue(gate.consumedRecordedPress(player, true, true, true))
        assertFalse(gate.consumedRecordedPress(player, true, true, true))
    }

    @Test fun foreignPlayerWrongKeyOrUnselectedInputCannotClaimAPress() {
        val gate = active()
        gate.tickEndSent(player, 100)
        assertFalse(gate.consumedRecordedPress(player, true, true, true))
        gate.inputStarted(player, true)
        gate.releaseKeyDown(player, true)
        assertFalse(gate.consumedRecordedPress(Any(), true, true, true))
        assertFalse(gate.consumedRecordedPress(player, false, true, true))
        assertTrue(gate.consumedRecordedPress(player, true, true, true))
    }

    @Test fun replacementActivationCannotInheritHoldOrFreshPressPermission() {
        val gate = active()
        gate.tickEndSent(player, 100)
        gate.inputStarted(player, true)
        gate.releaseKeyDown(player, true)
        gate.activationChanged(player, false)
        gate.activationChanged(player, true)
        gate.inputStarted(player, true)
        assertFalse(gate.replayingClosedHold)
        assertFalse(gate.consumedRecordedPress(player, true, true, true))
        assertFalse(gate.releaseKeyDown(player, false))
    }

    @Test fun movementOrHistoryInterruptionRestoresPhysicalPriorityWithoutFakeRelease() {
        for (gap in listOf(false, true)) {
            val gate = active()
            gate.tickEndSent(player, 100)
            gate.inputStarted(player, true)
            if (gap) gate.inputGap() else gate.cancelRecordedClosedHold()
            gate.inputStarted(player, true)
            assertTrue(gate.drawing)
            assertFalse(gate.replayingClosedHold)
            assertFalse(gate.releaseKeyDown(player, false))
            assertFalse(gate.consumedRecordedPress(player, true, true, true))
        }
    }

    @Test fun headFDoesNotPayOrExtendTheEarlierClosedHold() {
        val gate = active(2)
        gate.tickEndSent(player, 100)
        assertFalse(gate.canRelease(player, false))
        assertFalse(gate.canRelease(player, true))
        gate.tickEndSent(player, 101)
        assertTrue(gate.canRelease(player, false))
        assertFalse(gate.canRelease(player, true))
    }

    @Test fun actualNativeClickCountFieldAndConsumptionMatchTheNewReadOnlyAccessor() {
        val node = ClassNode()
        javaClass.classLoader.getResourceAsStream("net/minecraft/client/KeyMapping.class").use {
            assertNotNull(it)
            ClassReader(it).accept(node, 0)
        }
        assertEquals("I", node.fields.single { it.name == "clickCount" }.desc)
        val consume = node.methods.single { it.name == "consumeClick" && it.desc == "()Z" }.instructions.toArray()
        assertTrue(consume.filterIsInstance<FieldInsnNode>().any { it.name == "clickCount" && it.opcode == Opcodes.PUTFIELD })
        assertTrue(consume.any { it.opcode == Opcodes.ISUB })
        val accessor = Files.readString(EffectiveSources.path("src/main/java/com/hawkslol/zpbw/mixin/ZpbwKeyMappingAccessor.java"))
        assertContains(accessor, "@Accessor(\"clickCount\")")
        assertFalse(accessor.contains("void "))
        assertContains(Files.readString(EffectiveSources.path("src/main/resources/zpbw.mixins.json")), "ZpbwKeyMappingAccessor")
    }

    @Test fun runtimeOptInBindsTheSealedSuccessorAndNoExistingClickDebt() {
        val runtime = Files.readString(EffectiveSources.path("src/main/kotlin/com/hawkslol/zpbw/ZpbwRuntime.kt"))
        val dispatch = runtime.substringAfter("fun dispatchWaitingInput()").substringBefore("private fun instantAirBow")
        assertContains(dispatch, "!next.airBow")
        assertContains(dispatch, "waitingInputs.firstOrNull()?.captureId == next.quickTap.successorCaptureId")
        assertContains(dispatch, "physicalUsePass.matchesTail(nativeInputOccurrence, mc.options.keyUse.isDown)")
        val observe = runtime.substringAfter("fun observeQueuedBowUseQuery(").substringBefore("fun dispatchWaitingInput(")
        assertTrue(observe.indexOf("physicalUsePass.observe(nativeInputOccurrence, down)") < observe.indexOf("val input = waitingInputs.lastOrNull()"))
        assertContains(observe, "input.captureId != inputHeadCapture || !queuedBowOwnsCurrentInput(input)")
        assertContains(dispatch, "`zpbw\$getClickCount`() == 0")
        assertTrue(dispatch.indexOf("next.action.run()") < dispatch.indexOf("beginRecordedClosedHold"))
        val context = runtime.substringAfter("private fun recordedClosedHoldContext()").substringBefore("private fun validateRecordedClosedHold")
        assertContains(context, "waitingInputs.firstOrNull() !== successor")
        assertContains(context, "!queuedBowOwnsCurrentInput(successor)")
        assertContains(context, "instantAirBow(player, player.mainHandItem, player.offhandItem)")
        assertContains(context, "mc.options.keyUp.isDown")
        assertContains(context, "retainedBowMetadataFence.pending")
    }
}
