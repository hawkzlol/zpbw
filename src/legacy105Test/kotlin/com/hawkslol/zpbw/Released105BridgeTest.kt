package com.hawkslol.zpbw

import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/** Compile and run against the immutable released 1.0.5 JAR on its own classpath. */
class Released105BridgeTest {
    private val olderGames = listOf("26.2", "26.3")
    private val preview = "26.4-pre-2"
    private val gameTag = "mc$preview-v1.0.6-pre.10"

    private fun release(tag: String, version: String, prerelease: Boolean, games: List<String>): String {
        val assets = games.joinToString(",") { game ->
            val name = "zpbw-mc$game-$version.jar"
            """{"name":"$name","state":"uploaded","size":123,"browser_download_url":"https://github.com/hawkzlol/zpbw/releases/download/$tag/$name"}"""
        }
        return """{"tag_name":"$tag","draft":false,"prerelease":$prerelease,"assets":[$assets]}"""
    }

    private fun verify(body: String, version: String?, pre: Boolean = false, tag: String = "v$version") {
        for (game in olderGames) {
            val checker = UpdateChecker("1.0.5", game) { UpdateResponse(200, body) }
            checker.start()
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
            while (checker.snapshot() == null && System.nanoTime() < deadline) Thread.sleep(1)
            val result = assertNotNull(checker.snapshot())
            assertEquals(version, result.version, game)
            assertEquals(version?.let { "https://github.com/hawkzlol/zpbw/releases/download/$tag/zpbw-mc$game-$it.jar" }, result.url, game)
            assertEquals(pre, result.prerelease, game)
        }
    }

    @Test fun previewOnlyAndMissingStableCompanionsAreInvisible() {
        verify("[${release(gameTag, "1.0.6-pre.10", true, listOf(preview))}]", null)
        // Even accidentally attached stable assets cannot make the qualified tag parse as SemVer.
        verify("[${release(gameTag, "1.0.6-pre.10", true, olderGames)}]", null)
        for (game in olderGames) verify("[${release("v1.0.7", "1.0.7", false, listOf(game))}]", null)
        verify("[${release("v1.0.7", "1.0.7", false, listOf("26.3", "26.4"))}]", null)
    }

    @Test fun stableBridgeAndFinalWithMaintainedPairReachBothOldClients() {
        val previewOnly = release(gameTag, "1.0.6-pre.10", true, listOf(preview))
        val bridge = release("v1.0.6", "1.0.6", false, olderGames)
        verify("[$previewOnly,$bridge]", "1.0.6")
        verify("[${release("v1.0.7", "1.0.7", false, olderGames + "26.4")}]", "1.0.7")
        verify("[${release("v1.0.7", "1.0.7", false, listOf("26.3", "26.4"))},$bridge]", "1.0.6")
    }

    @Test fun conventionalPrereleaseWithBothCompanionsStillReachesOldClients() {
        verify("[${release("v1.0.6-pre.10", "1.0.6-pre.10", true, olderGames)}]", "1.0.6-pre.10", true)
    }

    @Test fun oldLookupCanMissABridgeOutsideItsBoundedPageOrByteBudget() {
        val recent = (1..10).map {
            val version = "1.0.6-pre.$it"
            release("mc$preview-v$version", version, true, listOf(preview))
        }
        verify(recent.joinToString(",", "[", "]"), null)
        val bridge = release("v1.0.6", "1.0.6", false, olderGames)
        verify(" ".repeat(65_536) + "[$bridge]", null)
    }
}
