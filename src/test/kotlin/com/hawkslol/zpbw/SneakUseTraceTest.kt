package com.hawkslol.zpbw

import kotlin.test.*

class SneakUseTraceTest {
    @Test fun eyeStudyUsesTheSameClickAndCountsOnlyPositionsAfterAnObservedPress() {
        val trace = SneakUseTrace {}
        trace.sentInput(false, false)
        trace.position()
        trace.sentInput(true, false)
        trace.click(42, true, false, true, false)
        assertNull(trace.atUse(41))
        assertEquals(0L, trace.atUse(42)?.positionsSincePress)
        trace.sentInput(true, false)
        trace.position()
        assertEquals(1L, trace.atUse(42)?.positionsSincePress)
        trace.sentInput(false, false)
        trace.sentInput(true, false)
        assertNull(trace.atUse(42))
        trace.click(43, true, false, true, true)
        assertNull(trace.atUse(43))
        trace.reset(8)
        trace.sentInput(true, false)
        trace.click(44, true, false, true, false)
        assertNull(assertNotNull(trace.atUse(44)).positionsSincePress)
        trace.sentInput(false, false)
        trace.sentInput(true, true)
        trace.click(45, true, true, true, false)
        assertNull(assertNotNull(trace.atUse(45)).positionsSincePress)
    }

    @Test fun releaseBeforeUseAndReleaseAfterUseHaveDifferentOrders() {
        val lines = mutableListOf<String>()
        val trace = SneakUseTrace(lines::add)
        trace.reset(3)
        trace.sentInput(true, false)
        trace.beginTick()
        trace.binding(false)
        trace.click(7, false, true, true, false)
        trace.use("item", 4, 7, false, true, true, false)
        trace.sentInput(false, false)
        trace.endTick()
        trace.sentInput(true, false)
        trace.beginTick()
        trace.sentInput(false, false)
        trace.position()
        trace.use("block", 5, null, false, false, false, false)
        assertContains(lines[1], "tick=1 phase=tick positions=0 binding")
        assertContains(lines[3], "tick=1 phase=tick positions=0 use_sent kind=item sequence=4 action=7 key=false sampled=true sent=true")
        assertContains(lines[4], "tick=1 phase=tick positions=0 input_sent previous=true down=false")
        assertContains(lines[5], "tick=1 phase=between")
        assertContains(lines[6], "tick=2 phase=tick positions=0 input_sent previous=true down=false")
        assertContains(lines[7], "tick=2 phase=tick positions=1 use_sent kind=block sequence=5")
    }

    @Test fun repeatedInputsAndPositionsDoNotFillTheReportAndSessionsStartUnknown() {
        val lines = mutableListOf<String>()
        val trace = SneakUseTrace(lines::add)
        trace.reset(4)
        repeat(200) { trace.binding(true); trace.sentInput(true, false); trace.position() }
        trace.reset(5)
        trace.binding(true)
        trace.sentInput(false, true)
        assertEquals(4, lines.size)
        assertContains(lines[2], "epoch=5 tick=0 phase=between positions=0 binding previous=null down=true")
        assertContains(lines[3], "input_sent previous=null down=false replay=true")
    }

    @Test fun onlyRecentTimingSurvivesAndWireNoiseDoesNotDisplaceIt() {
        val log = ZpbwLog()
        val trace = SneakUseTrace(log::record)
        repeat(300) { trace.use("item", it, null, false, true, true, false) }
        repeat(400) { log.record("NETTY_ADMITTED Pos") }
        val report = log.snapshot()
        assertFalse(report.contains("use_sent kind=item sequence=1 "))
        assertEquals(1, Regex("use_sent kind=item sequence=299 ").findAll(report).count())
        assertTrue(report.toByteArray().size <= ZpbwLog.MAX_SNAPSHOT_BYTES)
    }
}
