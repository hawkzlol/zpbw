package com.hawkslol.zpbw

import com.google.gson.Gson
import com.hawkslol.zpbw.gui.*
import com.hawkslol.zpbw.nativebridge.NativeIdentity
import java.io.IOException
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UpdateCheckerTest {
    private fun asset(target: String, version: String = "1.0.1", tag: String = "v$version",
                      name: String = "zpbw-mc$target-$version.jar", state: String = "uploaded",
                      size: String = "123", url: String = "https://github.com/hawkzlol/zpbw/releases/download/$tag/$name"): String =
        """{"name":${Gson().toJson(name)},"state":${Gson().toJson(state)},"size":$size,"browser_download_url":${Gson().toJson(url)}}"""

    private fun pair(version: String = "1.0.1", tag: String = "v$version") =
        listOf(asset("26.3",version,tag),asset("26.4",version,tag)).joinToString(",", "[", "]")

    private fun release(tag: String = "v1.0.1", draft: Boolean = false, prerelease: Boolean = false,
                        assets: String? = pair(tag.removePrefix("v"),tag)) = UpdateResponse(200,
        """{"tag_name":"$tag","draft":$draft,"prerelease":$prerelease${assets?.let { ",\"assets\":$it" } ?: ""}}""")

    private fun await(checker: UpdateChecker): UpdateCheckResult {
        val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
        while (checker.snapshot() == null && System.nanoTime() < end) Thread.sleep(1)
        return assertNotNull(checker.snapshot(), "The single background check did not complete")
    }

    private fun result(local: String = "1.0.0", response: UpdateResponse = release(), target: String = "26.3"): UpdateCheckResult {
        val checker = UpdateChecker(local,target) { response }
        checker.start()
        return await(checker)
    }

    @Test fun generalRefreshesWhenSingleCheckFinishesInEitherQuietMode() {
        for (reduced in listOf(false, true)) {
            val releaseReady = CountDownLatch(1)
            val requests = AtomicInteger()
            val checker = UpdateChecker("1.0.7", NativeIdentity.TARGET) {
                requests.incrementAndGet()
                check(releaseReady.await(5, TimeUnit.SECONDS))
                release("v1.0.8")
            }
            fun frame() = ClickGuiFrame(GuiPage.GENERAL,
                ClickGuiValues(true, false, 3, 20, reducedChatLogs = reduced, disableChatLogs = !reduced,
                    updateResult = checker.snapshot()), "1.0.7")
            ClickGuiSurface(640, 400, ByteBuffer.allocateDirect(640 * 400 * 4)).use { surface ->
                checker.start()
                val pending = frame()
                assertEquals("Checking for updates…", ClickGuiView.updateLabel(pending.values.updateResult))
                surface.update(pending) { _, _ -> }
                releaseReady.countDown()
                assertEquals(UpdateCheckStatus.AVAILABLE, await(checker).status)
                val available = frame()
                assertEquals("Update available · v1.0.8", ClickGuiView.updateLabel(available.values.updateResult))
                var uploads = 0
                surface.update(available) { _, _ -> uploads++ }
                assertTrue(uploads > 0)
                surface.update(frame()) { _, _ -> error("Repeated an unchanged frame") }
                assertEquals(1, requests.get())
            }
        }
    }

    @Test fun oneLookupEvenForConcurrentStartsAndReconnects() {
        val called = CountDownLatch(1)
        val finish = CountDownLatch(1)
        val calls = AtomicInteger()
        var workerDaemon = false
        val caller = Thread.currentThread()
        var background = false
        val checker = UpdateChecker("1.0.0","26.4") {
            calls.incrementAndGet()
            workerDaemon = Thread.currentThread().isDaemon
            background = Thread.currentThread() !== caller
            called.countDown()
            check(finish.await(3, TimeUnit.SECONDS))
            release()
        }
        assertNull(checker.snapshot())
        assertEquals("not_started", checker.status)
        try {
            val callers = (1..16).map { Thread { checker.start() }.apply { start() } }
            callers.forEach { it.join(1_000); assertFalse(it.isAlive) }
            assertTrue(called.await(1, TimeUnit.SECONDS))
            assertEquals("checking", checker.status)
            assertNull(checker.snapshot())
        } finally { finish.countDown() }
        assertEquals(UpdateCheckStatus.AVAILABLE, await(checker).status)
        repeat(10) { checker.start() }
        assertEquals(1, calls.get())
        assertTrue(workerDaemon)
        assertTrue(background)
        assertEquals("available", checker.status)
    }

    @Test fun comparesCoreVersionsNumericallyAndIgnoresBuildMetadata() {
        val cases = listOf(
            Triple("1.0.0", "v1.0.1", true),
            Triple("1.9.9", "v1.10.0", true),
            Triple("1.0.0", "v2.0.0", true),
            Triple("v1.0.0", "v1.0.0", false),
            Triple("1.0.1", "v1.0.0", false),
            Triple("1.10.0", "v1.9.99", false),
            Triple("1.0.0+build.6", "v1.0.0+build.7", false),
            Triple("1.0.0-rc.1", "v1.0.0", true),
            Triple("1.1.0-rc.1", "v1.0.9", false),
            Triple("1.999999999999999999999.0", "v1.1000000000000000000000.0", true)
        )
        for ((local, remote, newer) in cases) {
            assertEquals(if (newer) UpdateCheckStatus.AVAILABLE else UpdateCheckStatus.CURRENT,
                result(local, release(remote)).status, "$local compared to $remote")
        }
    }

    @Test fun availableResultContainsOnlyValidatedVersionAndLink() {
        for (target in listOf("26.3","26.4")) {
            val update = result(target=target)
            assertEquals(UpdateCheckStatus.AVAILABLE, update.status)
            assertEquals("1.0.1", update.version)
            assertEquals("https://github.com/hawkzlol/zpbw/releases/download/v1.0.1/zpbw-mc$target-1.0.1.jar", update.url)
        }
        val current = result("1.0.1")
        assertNull(current.version)
        assertNull(current.url)
    }

    @Test fun stable104CanUseItsOwnTagAlongsideTheLegacyPrerelease() {
        for (target in listOf("26.3", "26.4")) {
            val update = result("1.0.4-pre3", release("1.0.4"), target)
            assertEquals("1.0.4", update.version)
            assertFalse(update.prerelease)
            assertEquals("https://github.com/hawkzlol/zpbw/releases/download/1.0.4/zpbw-mc$target-1.0.4.jar", update.url)
            assertEquals(UpdateCheckStatus.CURRENT, result("1.0.4", release("1.0.4"), target).status)
        }
        assertEquals(UpdateCheckStatus.NO_COMPATIBLE_ASSETS,
            result("1.0.3", release("1.0.4", assets = pair("1.0.4", "v1.0.4"))).status)
    }

    @Test fun stableRejectsDraftsAndPrereleasesEvenWithBothAssets() {
        for (response in listOf(release(draft = true), release(prerelease = true), release("v2.0.0-rc.1"),
            release("v1.0.4", prerelease = true), release("mc26.4-pre-2-v2.0.0", prerelease = true),
            release("mc26.4-rc-1-v2.0.0", prerelease = true))) {
            assertEquals(UpdateCheckStatus.IGNORED_RELEASE, result(response = response).status)
        }
    }

    @Test fun stableUsesOnlyTheLatestEndpointAndInstalledGame() {
        for (game in listOf("26.3", "26.4")) {
            val requests = mutableListOf<String>()
            val checker = UpdateChecker("1.0.5", game) {
                requests += it.path
                release("v1.0.6", assets = "[${asset(game, "1.0.6")}]")
            }
            checker.start()
            assertEquals("1.0.6", await(checker).version)
            assertEquals(listOf("/releases/latest"), requests)
        }
    }

    private val previewGame = "26.4-pre-2"
    private val previewPrefix = "mc$previewGame-v"
    private val refsPath = "/git/matching-refs/tags/$previewPrefix"

    private fun refs(vararg tags: String): UpdateResponse = UpdateResponse(200, tags.joinToString(",", "[", "]") {
        """{"ref":${Gson().toJson("refs/tags/$it")},"url":"https://untrusted.invalid/unused"}"""
    })

    private fun previewRelease(version: String, tag: String = previewPrefix + version, draft: Boolean = false,
                               prerelease: Boolean = true, assets: String = "[${asset(previewGame, version, tag)}]") =
        release(tag, draft, prerelease, assets)

    private fun previewResult(refs: UpdateResponse, byTag: Map<String, UpdateResponse> = emptyMap(),
                              local: String = "1.0.6-pre.1", game: String = previewGame): Pair<UpdateCheckResult, List<String>> {
        val requests = mutableListOf<UpdateRequest>()
        val checker = UpdateChecker(local, game) { request ->
            requests += request
            if (request.path == "/git/matching-refs/tags/mc$game-v") refs
            else byTag[request.path.removePrefix("/releases/tags/")] ?: UpdateResponse(404)
        }
        checker.start()
        val result = await(checker)
        assertEquals(1, requests.map { it.deadlineNanos }.distinct().size)
        return result to requests.map { it.path }
    }

    @Test fun previewUsesHighestExactGameSemverAndOnlyLocallyConstructedRequests() {
        val two = previewPrefix + "1.0.6-pre.2"
        val ten = previewPrefix + "1.0.6-pre.10"
        val (result, requests) = previewResult(refs(two, "mc26.4-pre-3-v2.0.0", "v9.0.0", ten,
            "mc26.4-v2.0.0", previewPrefix + "v4.0.0", previewPrefix + "3.0.0-01",
            previewPrefix + "2.0.0/../x", previewPrefix + "1.0.6-pre.1"),
            mapOf(two to previewRelease("1.0.6-pre.2"), ten to previewRelease("1.0.6-pre.10")))
        assertEquals(UpdateCheckStatus.AVAILABLE, result.status)
        assertEquals("1.0.6-pre.10", result.version)
        assertTrue(result.prerelease)
        assertEquals("https://github.com/hawkzlol/zpbw/releases/download/$ten/zpbw-mc$previewGame-1.0.6-pre.10.jar", result.url)
        assertEquals(listOf(refsPath, "/releases/tags/$ten"), requests)
    }

    @Test fun pre2AndRc1DiscoverOnlyTheirOwnTagAndOfferOnlyTheirOwnAsset() {
        val version = "1.0.6-pre.2"
        for ((game, peer) in listOf(previewGame to "26.4-rc-1", "26.4-rc-1" to previewGame)) {
            val tag = "mc$game-v$version"
            val own = asset(game, version, tag)
            val foreign = asset(peer, version, tag)
            val metadata = release(tag, prerelease = true, assets = "[$foreign,$own]")
            val (update, paths) = previewResult(refs("mc$peer-v9.0.0", "v10.0.0", "mc26.4-rc-2-v11.0.0", tag),
                mapOf(tag to metadata), game = game)
            val filename = "zpbw-mc$game-$version.jar"
            assertEquals(UpdateCheckResult(UpdateCheckStatus.AVAILABLE, version,
                "https://github.com/hawkzlol/zpbw/releases/download/$tag/$filename", true), update)
            assertEquals(listOf("/git/matching-refs/tags/mc$game-v", "/releases/tags/$tag"), paths)
        }
    }

    @Test fun previewCannotSwitchGamesOrChannelsWhenOwnReleaseIsMissingOrMislabeled() {
        val version = "1.0.6-pre.2"
        for ((game, peer) in listOf(previewGame to "26.4-rc-1", "26.4-rc-1" to previewGame)) {
            val tag = "mc$game-v$version"
            val peerTag = "mc$peer-v$version"
            val own = "[${asset(game, version, tag)}]"
            val refsPath = "/git/matching-refs/tags/mc$game-v"
            val (absent, requests) = previewResult(refs(peerTag, "v2.0.0"), game = game)
            assertEquals(UpdateCheckStatus.NO_RELEASE, absent.status)
            assertEquals(listOf(refsPath), requests)
            for (bad in listOf(release(peerTag, prerelease = true, assets = own),
                release(tag, prerelease = true, assets = "[${asset(peer, version, tag)}]"),
                release(tag, prerelease = false, assets = own), release("v2.0.0"))) {
                val (update, paths) = previewResult(refs(tag, peerTag), mapOf(tag to bad), game = game)
                assertEquals(UpdateCheckResult(UpdateCheckStatus.NO_COMPATIBLE_ASSETS), update)
                assertEquals(listOf(refsPath, "/releases/tags/$tag"), paths)
            }
        }
    }

    @Test fun previewRequiresMatchingPublishedTagAndUniqueUploadedOwnAsset() {
        val version = "1.0.6-pre.10"
        val tag = previewPrefix + version
        val fallback = previewPrefix + "1.0.6-pre.2"
        val own = asset(previewGame, version, tag)
        val invalid = listOf(UpdateResponse(404), previewRelease(version, draft = true),
            previewRelease(version, prerelease = false), previewRelease(version, tag = "mc26.4-pre-3-v$version"),
            previewRelease(version, tag = fallback), previewRelease(version, assets = "[]"),
            previewRelease(version, assets = "[$own,$own]"),
            previewRelease(version, assets = "[${asset(previewGame, version, tag, state = "uploading")}]"),
            previewRelease(version, assets = "[${asset(previewGame, version, tag, size = "0")}]"),
            previewRelease(version, assets = "[${asset("26.4", version, tag)}]"),
            previewRelease(version, assets = "[${asset(previewGame, version, tag, url = "https://untrusted.invalid/x")}]"))
        for (bad in invalid) {
            val (result, requests) = previewResult(refs(fallback, tag), mapOf(
                tag to bad, fallback to previewRelease("1.0.6-pre.2")))
            assertEquals("1.0.6-pre.2", result.version)
            assertEquals(listOf(refsPath, "/releases/tags/$tag", "/releases/tags/$fallback"), requests)
        }
    }

    @Test fun previewStopsAtThreeReleasesAndNeverReportsAnIncompleteLookupAsCurrent() {
        val tags = (2..5).map { previewPrefix + "1.0.6-pre.$it" }
        val (result, requests) = previewResult(refs(*tags.toTypedArray()), mapOf(tags.first() to previewRelease("1.0.6-pre.2")))
        assertEquals(UpdateCheckResult(UpdateCheckStatus.NO_COMPATIBLE_ASSETS), result)
        assertEquals(listOf(refsPath) + tags.reversed().take(3).map { "/releases/tags/$it" }, requests)
        val tooLarge = previewResult(refs(*Array(33) { tags.first() }))
        assertEquals(UpdateCheckStatus.TOO_LARGE, tooLarge.first.status)
        assertEquals(listOf(refsPath), tooLarge.second)
        val partial = previewResult(refs(tags.first()).copy(hasNextPage = true))
        assertEquals(UpdateCheckStatus.TOO_LARGE, partial.first.status)
        assertEquals(listOf(refsPath), partial.second)
        assertEquals(UpdateCheckStatus.TOO_LARGE, previewResult(UpdateResponse(200, "x".repeat(65_537))).first.status)
        assertEquals(UpdateCheckStatus.INVALID_RESPONSE, previewResult(UpdateResponse(200, "{}")).first.status)
        assertEquals(UpdateCheckStatus.INVALID_RESPONSE, previewResult(UpdateResponse(200, """[{"ref":"x","ref":"y"}]""")).first.status)
        assertEquals(UpdateCheckStatus.HTTP_ERROR, previewResult(UpdateResponse(429)).first.status)
    }

    @Test fun previewIgnoresEqualOrOlderRefsAndOtherGameOrFinalTags() {
        val (_, requests) = previewResult(refs("mc26.4-pre-3-v1.0.6-pre.2", "v2.0.0", "mc26.4-v2.0.0",
            previewPrefix + "1.0.6-pre.1", previewPrefix + "1.0.6-pre1+other", previewPrefix + "1.0.5"))
        assertEquals(listOf(refsPath), requests)
    }

    @Test fun invalidInstalledVersionDoesNotMakeAnyNetworkRequest() {
        for (version in listOf("unknown", "1.0", "01.0.0", "1.0.0-01", "1.0.0+", "1.0.0\n", "9".repeat(129))) {
            val calls = AtomicInteger()
            val checker = UpdateChecker(version,"26.3") { calls.incrementAndGet(); release() }
            checker.start()
            assertEquals(UpdateCheckStatus.INVALID_VERSION, await(checker).status, version)
            assertEquals(0, calls.get())
        }
    }

    @Test fun invalidRemoteVersionsAreQuiet() {
        for (version in listOf("latest", "2", "2.0", "2.00.0", "2.0.0-01", "2.0.0+", "2.0.0-"))
            assertEquals(UpdateCheckStatus.INVALID_VERSION, result(response = release(version)).status, version)
    }

    @Test fun noReleaseRateLimitsHttpErrorsAndRedirectsDoNotYieldUpdate() {
        assertEquals(UpdateCheckStatus.NO_RELEASE, result(response = UpdateResponse(404)).status)
        for (code in listOf(301, 302, 401, 403, 429, 500, 503)) {
            val value = result(response = UpdateResponse(code, "untrusted server details"))
            assertEquals(UpdateCheckStatus.HTTP_ERROR, value.status)
            assertNull(value.version)
            assertNull(value.url)
        }
    }

    @Test fun malformedOrUnexpectedPayloadsAreQuiet() {
        val bodies = listOf("", "<html>oops</html>", "null", "{}",
            """{"tag_name":2,"draft":false,"prerelease":false}""",
            """{"tag_name":"2.0.0","draft":"false","prerelease":false}""",
            """{"tag_name":"2.0.0","draft":false}""",
            """{tag_name:"2.0.0",draft:false,prerelease:false}""",
            """{"tag_name":"2.0.0","draft":false,"prerelease":false} {}""",
            """{"tag_name":"2.0.0","tag_name":"3.0.0","draft":false,"prerelease":false}""")
        for (body in bodies)
            assertEquals(UpdateCheckStatus.INVALID_RESPONSE, result(response = UpdateResponse(200, body)).status, body)
    }

    @Test fun boundsTheResponseByUtf8BytesNotJustCharacters() {
        for (body in listOf("x".repeat(UpdateChecker.MAX_RESPONSE_BYTES + 1), "é".repeat(32_769)))
            assertEquals(UpdateCheckStatus.TOO_LARGE, result(response = UpdateResponse(200, body)).status)
    }

    @Test fun networkFailureDoesNotLeakExceptionTextOrRetry() {
        val calls = AtomicInteger()
        val checker = UpdateChecker("1.0.0","26.3") { calls.incrementAndGet(); throw IOException("private proxy details") }
        checker.start()
        val value = await(checker)
        assertEquals(UpdateCheckResult(UpdateCheckStatus.NETWORK_ERROR), value)
        checker.start()
        assertEquals(1, calls.get())
        assertEquals("network_error", checker.status)
    }

    @Test fun remoteUrlMustBeTheExactCanonicalNativeAssetWithoutAnyFallback() {
        val expected="https://github.com/hawkzlol/zpbw/releases/download/v1.0.1/zpbw-mc26.3-1.0.1.jar"
        val unsafe = listOf(
            expected.replace("https:","http:"), expected.replace("github.com","github.com.evil.invalid"),
            expected.replace("github.com","github.com@evil.invalid"),expected.replace("github.com","user@github.com"),
            expected.replace("github.com","github.com:443"),expected.replace("github.com","github.com:"),
            expected.replace("hawkzlol/zpbw","other/repo"),
            expected.replace("/v1.0.1/","/v1.0.0/"), expected.replace("mc26.3","mc26.4"),
            expected.replace("/download/","/download/../download/"), expected.replace("/download/","/download/%2e%2e/download/"),
            expected.replace("/download/","/download\\"),expected.replace("mc26.3","mc26%2e2"),
            "$expected?redirect=elsewhere", "$expected#fragment", "$expected/extra", "$expected/",
            "https://github.com/hawkzlol/zpbw/releases/latest",
            "https://github.com/hawkzlol/zpbw/releases/tag/v1.0.1",
            "javascript:alert(1)", "//github.com/hawkzlol/zpbw/releases/latest", "garbage")
        for (url in unsafe) {
            val response = release(assets = "[${asset("26.3", url = url)},${asset("26.4")}]")
            assertEquals(UpdateCheckResult(UpdateCheckStatus.NO_COMPATIBLE_ASSETS), result(response = response), url)
            assertEquals(UpdateCheckStatus.AVAILABLE, result(response = response, target = "26.4").status, url)
        }
    }

    @Test fun validatesOnlyTheInstalledLanesExactAsset() {
        for (game in listOf("26.3", "26.4")) {
            val other = if (game == "26.3") "26.4" else "26.3"
            val invalid = listOf(null, "[]", "[${asset(other)}]", "[${asset(game)},${asset(game)}]",
                "[${asset(game, version = "1.0.0")}]", "[${asset(game, name = "zpbw-1.0.1.jar")}]",
                "[${asset(game, name = "zpbw-mc$game-1.0.1-sources.jar")}]", "[${asset(game, state = "uploading")}]") +
                listOf("0", "-1", "1.5", "null", "true", "\"123\"", "9223372036854775808").map { "[${asset(game, size = it)}]" }
            for (assets in invalid)
                assertEquals(UpdateCheckResult(UpdateCheckStatus.NO_COMPATIBLE_ASSETS), result(response = release(assets = assets), target = game), assets)
        }
        assertEquals(UpdateCheckStatus.NO_COMPATIBLE_ASSETS, result(response = release("1.0.1")).status)
    }

    @Test fun unrelatedAssetsDoNotReplaceOrInvalidateACompletePair() {
        val assets="[${asset("26.3")},${asset("26.4")},${asset("26.3",name="zpbw-mc26.3-1.0.1-sources.jar")}]"
        for (target in listOf("26.3","26.4"))
            assertEquals(UpdateCheckStatus.AVAILABLE,result(response=release(assets=assets),target=target).status)
    }

    @Test fun releaseNotesAndGenericPageUrlCannotReplaceNativeAssetIdentity() {
        val response=release()
        val withUntrustedMetadata=response.copy(body=response.body.dropLast(1)+
            ""","body":"private release notes","html_url":"https://untrusted.invalid/redirect"}""")
        for (target in listOf("26.3","26.4")) {
            val value=result(response=withUntrustedMetadata,target=target)
            assertEquals(UpdateCheckStatus.AVAILABLE,value.status)
            assertEquals("https://github.com/hawkzlol/zpbw/releases/download/v1.0.1/zpbw-mc$target-1.0.1.jar",value.url)
            assertFalse(value.toString().contains("private"))
        }
        val overlongUrl="https://github.com/"+"x".repeat(2_049)
        assertEquals(UpdateCheckStatus.NO_COMPATIBLE_ASSETS,
            result(response=release(assets="[${asset("26.3",url=overlongUrl)},${asset("26.4")}]" )).status)
    }

    @Test fun unsupportedNativeTargetDoesNotFetchOrChooseAnotherLane() {
        for (target in listOf("26.1","26.4.1","26.2","26.4-pre-3","26.4-rc.1","26.4-rc-2","26.3 ","unknown","")) {
            val calls=AtomicInteger()
            val checker=UpdateChecker("1.0.0",target) { calls.incrementAndGet(); release() }
            checker.start()
            assertEquals(UpdateCheckResult(UpdateCheckStatus.NO_COMPATIBLE_ASSETS),await(checker),target)
            assertEquals(0,calls.get(),target)
        }
    }

    @Test fun boundsAssetCountEvenWhenTheResponseByteLimitIsNotReached() {
        val assets=List(UpdateChecker.MAX_RELEASE_ASSETS+1) { "{}" }.joinToString(",","[","]")
        assertEquals(UpdateCheckStatus.TOO_LARGE,result(response=release(assets=assets)).status)
        val allowed=List(UpdateChecker.MAX_RELEASE_ASSETS) { "{}" }.joinToString(",","[","]")
        assertEquals(UpdateCheckStatus.NO_COMPATIBLE_ASSETS,result(response=release(assets=allowed)).status)
    }

    @Test fun malformedDuplicateAssetMetadataIsRejectedWithoutDisclosure() {
        for (assets in listOf("null","{}","[null]","[\"asset\"]","[{\"name\":\"a\",\"name\":\"b\"}]",
            "[{\"state\":\"uploaded\",\"state\":\"uploaded\"}]","[{\"size\":1,\"size\":2}]"))
            assertEquals(UpdateCheckResult(UpdateCheckStatus.INVALID_RESPONSE),result(response=release(assets=assets)))
    }

    @Test fun timeoutFailureIsBoundedQuietAndDoesNotRetry() {
        val calls=AtomicInteger()
        val checker=UpdateChecker("1.0.0","26.4") { calls.incrementAndGet(); throw SocketTimeoutException("private timeout") }
        checker.start()
        assertEquals(UpdateCheckResult(UpdateCheckStatus.NETWORK_ERROR),await(checker))
        checker.start(); assertEquals(1,calls.get())
    }
}
