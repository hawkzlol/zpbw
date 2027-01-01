package com.hawkslol.zpbw

import java.util.concurrent.CompletableFuture
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.io.TempDir
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class ClipboardReportTest {
    private val report = "ZPBW troubleshooting report v1\nVersion: 1.0.3\nPosition: -1.5, 100.05, 12.5\n"

    @Test fun supplementaryCharactersEitherFitOrAreOmittedWholeAtEveryCap(@TempDir game: Path) {
        val rocket = "\uD83D\uDE80"
        for (limit in listOf(160, 2_048, 12_000)) {
            for (start in limit - 2..limit) {
                val prefix = "x".repeat(start)
                val clipped = (prefix + rocket + "x").reportPrefix(limit)
                assertEquals(if (start + 2 <= limit) prefix + rocket else prefix, clipped)
                assertEquals(clipped, Files.readString(ClipboardReport.saveLatest(game, clipped)))
            }
        }
    }

    @Test fun longEventWithSupplementaryCharactersRoundTripsAsUtf8(@TempDir game: Path) {
        val prefix = "PREPARED "
        val rocket = "\uD83D\uDE80"
        for (start in 2_046..2_048) {
            val log = ZpbwLog()
            log.record(prefix + "x".repeat(start - prefix.length) + rocket + "tail")
            val snapshot = log.snapshot()
            assertTrue("[truncated]" in snapshot)
            assertEquals(start == 2_046, rocket in snapshot)
            assertEquals(snapshot, Files.readString(ClipboardReport.saveLatest(game, snapshot)))
        }
    }

    @Test fun largeUnicodeExportAndItsShorterReplacementAreComplete(@TempDir game: Path) {
        val large = report + "α → 🌍\r\n".repeat(24_000)
        val path = ClipboardReport.saveLatest(game, large)
        assertEquals(game.resolve("logs/zpbw/latest.txt"), path)
        assertTrue(large.toByteArray().contentEquals(Files.readAllBytes(path)))
        assertEquals(path, ClipboardReport.saveLatest(game, report))
        assertEquals(report, Files.readString(path))
        Files.list(path.parent).use { assertEquals(listOf(path), it.toList()) }
    }

    @Test fun chatLinksOnlyToAReportThatWasActuallySaved(@TempDir game: Path) {
        val file = game.resolve("logs/zpbw/latest.txt")
        for (copied in listOf(true, false)) {
            val message = ZpbwMessages.exportedLogs(LogExportResult(copied, file))
            val link = message.siblings.last()
            assertEquals("[Open report]", link.string)
            assertEquals(file.toFile(), (link.style.clickEvent as net.minecraft.network.chat.ClickEvent.OpenFile).file())
            val noFile = ZpbwMessages.exportedLogs(LogExportResult(copied, null))
            assertFalse(noFile.string.contains("Open report"))
            if (!copied) assertTrue(noFile.string.contains("Pasted logs to console instead."))
        }
    }

    @Test fun clipboardAndFileFeedbackAreIndependent(@TempDir game: Path) {
        val path = game.resolve(ClipboardReport.RELATIVE_PATH)
        for (copied in listOf(false, true)) for (saved in listOf(false, true)) {
            val result = LogExportResult(copied, path.takeIf { saved })
            val chat = ZpbwMessages.exportedLogs(result).string
            assertEquals(!copied || !saved, result.warning)
            assertEquals(copied, result.notice.startsWith("Copied to clipboard"))
            assertEquals(copied, chat.contains("Copied ZPBW logs to clipboard."))
            assertEquals(!copied, chat.contains("Pasted logs to console instead."))
            assertEquals(saved, result.notice.contains("saved to", ignoreCase = true))
            assertEquals(saved, chat.contains("[Open report]"))
            assertEquals(!saved, chat.contains("Couldn’t update ${ClipboardReport.RELATIVE_PATH}"))
            assertEquals(!saved, chat.contains("out of date"))
            assertFalse(chat.contains(game.toString()))
        }
    }

    @Test fun failedExportKeepsPreviousReportAndWarnsEvenWhenCopied(@TempDir game: Path) {
        val old = ClipboardReport.saveLatest(game, "previous report")
        // Invalid UTF-16 forces a staging write failure on every filesystem.
        assertFailsWith<java.nio.charset.CharacterCodingException> { ClipboardReport.saveLatest(game, "\uD800") }
        assertEquals("previous report", Files.readString(old))
        Files.list(old.parent).use { assertEquals(listOf(old), it.toList()) }
        val result = LogExportResult(copied = true, file = null)
        assertEquals("Copied to clipboard. Couldn’t update latest.txt.", result.notice)
        assertTrue(result.warning)
        assertFalse(ZpbwMessages.exportedLogs(result).string.contains("[Open report]"))
    }

    @Test fun exactLinuxAndMacTextMatches() = assertTrue(ClipboardReport.matches(report, report))
    @Test fun windowsReadbackMatchesSubmittedReport() = assertTrue(ClipboardReport.matches(report, report.replace("\n", "\r\n")))
    @Test fun mixedNativeNewlinesMatch() = assertTrue(ClipboardReport.matches(report, report.replaceFirst("\n", "\r\n")))
    @Test fun expectedNativeNewlinesAlsoMatch() = assertTrue(ClipboardReport.matches(report.replace("\n", "\r\n"), report))
    @Test fun truncatedReadbackFails() = assertFalse(ClipboardReport.matches(report, report.dropLast(1)))
    @Test fun changedReportDataFails() = assertFalse(ClipboardReport.matches(report, report.replace("100.05", "100.5")))
    @Test fun unrelatedClipboardFails() = assertFalse(ClipboardReport.matches(report, "previous clipboard content"))
    @Test fun bareCarriageReturnAndNulAreNotDiscarded() {
        assertFalse(ClipboardReport.matches(report, report.replace("\n", "\r")))
        assertFalse(ClipboardReport.matches(report, report + '\u0000'))
    }
    @Test fun verifiedCopyDoesNotPrintToConsole() {
        val written = mutableListOf<String>(); val console = mutableListOf<String>()
        assertTrue(ClipboardReport.copyOrLog(report, written::add, { report }, console::add) {
            error("Desktop fallback must not run after a confirmed native copy")
        }.join())
        assertEquals(listOf(report), written); assertTrue(console.isEmpty())
    }
    @Test fun windowsCopyDoesNotProduceAnUnnecessaryConsoleDump() {
        val console = mutableListOf<String>()
        assertTrue(ClipboardReport.copyOrLog(report, {}, { report.replace("\n", "\r\n") }, console::add).join())
        assertTrue(console.isEmpty())
    }
    @Test fun mismatchedCopyPrintsTheCompleteUnchangedReportOnce() {
        val console = mutableListOf<String>()
        assertFalse(ClipboardReport.copyOrLog(report, {}, { report.dropLast(1) }, console::add).join())
        assertEquals(listOf(report), console)
    }
    @Test fun failedClipboardWriteStillPrintsTheReportWithoutReadingTheClipboard() {
        val console = mutableListOf<String>(); var reads = 0
        assertFalse(ClipboardReport.copyOrLog(report, { error("clipboard unavailable") }, { reads++; report }, console::add).join())
        assertEquals(0, reads); assertEquals(listOf(report), console)
    }
    @Test fun failedClipboardReadStillPrintsTheReport() {
        val console = mutableListOf<String>()
        assertFalse(ClipboardReport.copyOrLog(report, {}, { error("clipboard unavailable") }, console::add).join())
        assertEquals(listOf(report), console)
    }

    @Test fun desktopFallbackCanRecoverANativeReadbackMismatch() {
        val console = mutableListOf<String>()
        val desktop = CompletableFuture<Boolean>()
        val result = ClipboardReport.copyOrLog(report, {}, { "old clipboard" }, console::add) { received ->
            assertEquals(report, received)
            desktop
        }
        assertFalse(result.isDone)
        desktop.complete(true)
        assertTrue(result.join())
        assertTrue(console.isEmpty())
    }

    @Test fun desktopFailureStillPreservesTheFullReport() {
        val console = mutableListOf<String>()
        val result = ClipboardReport.copyOrLog(report, {}, { "" }, console::add) {
            CompletableFuture.failedFuture(IllegalStateException("desktop clipboard unavailable"))
        }
        assertFalse(result.join())
        assertEquals(listOf(report), console)
    }
}
