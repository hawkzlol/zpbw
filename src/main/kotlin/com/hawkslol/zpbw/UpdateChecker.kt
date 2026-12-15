package com.hawkslol.zpbw

import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.StringReader
import java.net.URI
import java.net.SocketTimeoutException
import java.nio.charset.StandardCharsets.UTF_8
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.HttpsURLConnection

data class UpdateResponse(val statusCode: Int, val body: String = "", val hasNextPage: Boolean = false)

data class UpdateRequest(val path: String, val deadlineNanos: Long)

enum class UpdateCheckStatus {
    AVAILABLE, CURRENT, NO_RELEASE, IGNORED_RELEASE, INVALID_VERSION,
    INVALID_RESPONSE, TOO_LARGE, HTTP_ERROR, NETWORK_ERROR, NO_COMPATIBLE_ASSETS
}

data class UpdateCheckResult(
    val status: UpdateCheckStatus,
    val version: String? = null,
    val url: String? = null,
    val prerelease: Boolean = false
)

/** A single anonymous release lookup for this client process; failures never affect gameplay. */
class UpdateChecker(
    private val currentVersion: String,
    private val nativeTarget: String,
    private val fetch: (UpdateRequest) -> UpdateResponse = ::fetchRelease
) {
    private val started = AtomicBoolean()
    @Volatile private var result: UpdateCheckResult? = null

    val status: String
        get() = result?.status?.name?.lowercase() ?: if (started.get()) "checking" else "not_started"

    fun snapshot(): UpdateCheckResult? = result

    fun start() {
        if (!started.compareAndSet(false, true)) return
        // No persistent executor or reconnect retry: this daemon exits after the one lookup.
        Thread({
            result = try {
                val local = ReleaseVersion.parse(currentVersion)
                val deadline = System.nanoTime() + 10_000_000_000L
                when {
                    local == null -> UpdateCheckResult(UpdateCheckStatus.INVALID_VERSION)
                    nativeTarget in STABLE_GAMES -> release(local, "/releases/latest", null, deadline)
                    nativeTarget in PREVIEW_GAMES -> preview(local, deadline)
                    else -> UpdateCheckResult(UpdateCheckStatus.NO_COMPATIBLE_ASSETS)
                }
            } catch (_: ResponseTooLarge) {
                UpdateCheckResult(UpdateCheckStatus.TOO_LARGE)
            } catch (_: InvalidResponse) {
                UpdateCheckResult(UpdateCheckStatus.INVALID_RESPONSE)
            } catch (_: Exception) {
                // Deliberately exclude URLs, response bodies, and exception text from diagnostics.
                UpdateCheckResult(UpdateCheckStatus.NETWORK_ERROR)
            }
        }, "ZPBW update check").apply { isDaemon = true }.start()
    }

    private fun request(path: String, deadline: Long): UpdateResponse {
        remainingMillis(deadline)
        val response = fetch(UpdateRequest(path, deadline))
        remainingMillis(deadline)
        if (response.body.length > MAX_RESPONSE_BYTES || response.body.toByteArray(UTF_8).size > MAX_RESPONSE_BYTES)
            throw ResponseTooLarge()
        return response
    }

    private fun preview(local: ReleaseVersion, deadline: Long): UpdateCheckResult {
        val prefix = "mc$nativeTarget-v"
        val response = request("/git/matching-refs/tags/$prefix", deadline)
        response.failure()?.let { return it }
        if (response.hasNextPage) return UpdateCheckResult(UpdateCheckStatus.TOO_LARGE)
        val candidates = parseJson(response.body) { readPreviewRefs(it, prefix) }
            .filterValues { it > local }
            .entries.sortedWith(compareByDescending<Map.Entry<String, ReleaseVersion>> { it.value }.thenBy { it.key })
        if (candidates.isEmpty()) return UpdateCheckResult(UpdateCheckStatus.NO_RELEASE)
        for ((tag, _) in candidates.take(MAX_RELEASE_LOOKUPS)) {
            val update = release(local, "/releases/tags/$tag", tag, deadline)
            when (update.status) {
                UpdateCheckStatus.NO_RELEASE, UpdateCheckStatus.NO_COMPATIBLE_ASSETS,
                UpdateCheckStatus.IGNORED_RELEASE -> continue
                else -> return update
            }
        }
        return UpdateCheckResult(UpdateCheckStatus.NO_COMPATIBLE_ASSETS)
    }

    private fun release(local: ReleaseVersion, path: String, requestedTag: String?, deadline: Long): UpdateCheckResult {
        val response = request(path, deadline)
        response.failure()?.let { return it }
        val root = parseJson(response.body, ::readRelease)
        val draft = root.draft ?: throw InvalidResponse()
        val prerelease = root.prerelease ?: throw InvalidResponse()
        val tag = root.tag ?: throw InvalidResponse()
        if (draft || prerelease != (requestedTag != null)) return UpdateCheckResult(UpdateCheckStatus.IGNORED_RELEASE)
        if (requestedTag != null && tag != requestedTag) return UpdateCheckResult(UpdateCheckStatus.IGNORED_RELEASE)
        val version = if (requestedTag == null) tag.removePrefix("v") else tag.removePrefix("mc$nativeTarget-v")
        val remote = ReleaseVersion.parseProduct(version)
            ?: return UpdateCheckResult(UpdateCheckStatus.INVALID_VERSION)
        if (requestedTag == null) {
            if (remote.prerelease.isNotEmpty()) return UpdateCheckResult(UpdateCheckStatus.IGNORED_RELEASE)
            // Stable 1.0.4 was published without the usual v prefix.
            if (tag != "v$version" && tag != "1.0.4") return UpdateCheckResult(UpdateCheckStatus.NO_COMPATIBLE_ASSETS)
        }
        val name = "zpbw-mc$nativeTarget-$version.jar"
        val asset = root.assets.singleOrNull { it.name == name }
        val expectedUrl = "https://github.com/hawkzlol/zpbw/releases/download/$tag/$name"
        if (asset?.state != "uploaded" || (asset.size ?: 0L) <= 0 || asset.url != expectedUrl)
            return UpdateCheckResult(UpdateCheckStatus.NO_COMPATIBLE_ASSETS)
        if (remote <= local) return UpdateCheckResult(UpdateCheckStatus.CURRENT)
        return UpdateCheckResult(UpdateCheckStatus.AVAILABLE, version, expectedUrl, prerelease)
    }

    companion object {
        const val MAX_RESPONSE_BYTES = 65_536
        const val MAX_RELEASE_ASSETS = 64
        const val MAX_PREVIEW_REFS = 32
        const val MAX_RELEASE_LOOKUPS = 3
        private val STABLE_GAMES = setOf("26.3", "26.4")
        private val PREVIEW_GAMES = setOf("26.4-pre-2", "26.4-rc-1")
    }
}

private fun UpdateResponse.failure(): UpdateCheckResult? = when (statusCode) {
    200 -> null
    404 -> UpdateCheckResult(UpdateCheckStatus.NO_RELEASE)
    else -> UpdateCheckResult(UpdateCheckStatus.HTTP_ERROR)
}

private data class ReleaseMetadata(var tag: String? = null, var draft: Boolean? = null,
                                   var prerelease: Boolean? = null, val assets: MutableList<ReleaseAsset> = mutableListOf())

private data class ReleaseAsset(var name: String? = null, var state: String? = null,
                                var size: Long? = null, var url: String? = null)

@Suppress("DEPRECATION")
private fun <T> parseJson(body: String, read: (JsonReader) -> T): T = try {
    JsonReader(StringReader(body)).use { reader ->
        reader.isLenient = false
        read(reader).also { require(reader.peek() == JsonToken.END_DOCUMENT) }
    }
} catch (e: ResponseTooLarge) {
    throw e
} catch (_: Exception) {
    throw InvalidResponse()
}

private fun readPreviewRefs(reader: JsonReader, tagPrefix: String): Map<String, ReleaseVersion> {
    val prefix = "refs/tags/$tagPrefix"
    val candidates = mutableMapOf<String, ReleaseVersion>()
    var count = 0
    reader.beginArray()
    while (reader.hasNext()) {
        if (++count > UpdateChecker.MAX_PREVIEW_REFS) throw ResponseTooLarge()
        var ref: String? = null
        reader.beginObject()
        while (reader.hasNext()) {
            if (reader.nextName() == "ref") {
                require(ref == null && reader.peek() == JsonToken.STRING)
                ref = reader.nextString()
            } else reader.skipValue()
        }
        reader.endObject()
        if (ref == null || !ref.startsWith(prefix)) continue
        val version = ref.substring(prefix.length)
        val parsed = ReleaseVersion.parseProduct(version) ?: continue
        candidates[tagPrefix + version] = parsed
    }
    reader.endArray()
    return candidates
}

private fun readRelease(reader: JsonReader): ReleaseMetadata {
    val value = ReleaseMetadata()
    val seen = HashSet<String>()
    reader.beginObject()
    while (reader.hasNext()) {
        val name = reader.nextName()
        when (name) {
            "tag_name" -> {
                require(seen.add(name) && reader.peek() == JsonToken.STRING)
                value.tag = reader.nextString().also { require(it.length <= 96) }
            }
            "draft", "prerelease" -> {
                require(seen.add(name) && reader.peek() == JsonToken.BOOLEAN)
                if (name == "draft") value.draft = reader.nextBoolean() else value.prerelease = reader.nextBoolean()
            }
            "assets" -> {
                require(seen.add(name))
                reader.beginArray()
                while (reader.hasNext()) {
                    if (value.assets.size >= UpdateChecker.MAX_RELEASE_ASSETS) throw ResponseTooLarge()
                    value.assets += readAsset(reader)
                }
                reader.endArray()
            }
            else -> reader.skipValue()
        }
    }
    reader.endObject()
    return value
}

private fun readAsset(reader: JsonReader): ReleaseAsset {
    val asset = ReleaseAsset()
    val seen = HashSet<String>()
    reader.beginObject()
    while (reader.hasNext()) {
        val name = reader.nextName()
        when (name) {
            "name", "state", "browser_download_url" -> {
                require(seen.add(name))
                if (reader.peek() == JsonToken.STRING) {
                    val text = reader.nextString()
                    when (name) {
                        "name" -> asset.name = text.takeIf { it.length <= 256 }
                        "state" -> asset.state = text.takeIf { it.length <= 32 }
                        else -> asset.url = text.takeIf { it.length <= 2_048 }
                    }
                } else reader.skipValue()
            }
            "size" -> {
                require(seen.add(name))
                if (reader.peek() == JsonToken.NUMBER) {
                    asset.size = try { reader.nextString().toBigDecimal().longValueExact() }
                        catch (_: ArithmeticException) { null }
                        catch (_: NumberFormatException) { null }
                } else reader.skipValue()
            }
            else -> reader.skipValue()
        }
    }
    reader.endObject()
    return asset
}

/** Strict SemVer. Core numbers compare by magnitude without an integer overflow limit. */
private data class ReleaseVersion(val core: List<String>, val prerelease: List<String>) : Comparable<ReleaseVersion> {
    override fun compareTo(other: ReleaseVersion): Int {
        for (i in core.indices) {
            val lengthOrder = core[i].length.compareTo(other.core[i].length)
            if (lengthOrder != 0) return lengthOrder
            val valueOrder = core[i].compareTo(other.core[i])
            if (valueOrder != 0) return valueOrder
        }
        if (prerelease.isEmpty() || other.prerelease.isEmpty())
            return prerelease.isEmpty().compareTo(other.prerelease.isEmpty())
        for (i in 0 until minOf(prerelease.size, other.prerelease.size)) {
            val a = prerelease[i]; val b = other.prerelease[i]
            val an = a.all(Char::isDigit); val bn = b.all(Char::isDigit)
            val order = when {
                an && bn -> a.length.compareTo(b.length).takeIf { it != 0 } ?: a.compareTo(b)
                an != bn -> if (an) -1 else 1
                else -> a.compareTo(b)
            }
            if (order != 0) return order
        }
        return prerelease.size.compareTo(other.prerelease.size)
    }

    companion object {
        fun parseProduct(value: String): ReleaseVersion? =
            if (value.startsWith("v")) null else parse(value)

        private val pattern = Regex("^v?(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)(?:-([0-9A-Za-z-]+(?:\\.[0-9A-Za-z-]+)*))?(?:\\+([0-9A-Za-z-]+(?:\\.[0-9A-Za-z-]+)*))?$")
        fun parse(value: String): ReleaseVersion? {
            if (value.length > 64) return null
            val match = pattern.matchEntire(value) ?: return null
            val pre = match.groupValues[4]
            if (pre.split('.').any { it.length > 1 && it[0] == '0' && it.all(Char::isDigit) }) return null
            // Project preN names are ordered numerically, like the equivalent pre.N spelling.
            val identifiers = if (pre.matches(Regex("pre[1-9][0-9]*"))) listOf("pre", pre.removePrefix("pre"))
                else if (pre.isEmpty()) emptyList() else pre.split('.')
            return ReleaseVersion((1..3).map { match.groupValues[it] }, identifiers)
        }
    }
}

private class ResponseTooLarge : IOException()
private class InvalidResponse : IOException()

private fun remainingMillis(deadline: Long): Int {
    val nanos = deadline - System.nanoTime()
    if (nanos <= 0) throw SocketTimeoutException()
    return (nanos / 1_000_000L).coerceIn(1, 5_000).toInt()
}

private fun fetchRelease(request: UpdateRequest): UpdateResponse {
    val connection = URI("https://api.github.com/repos/hawkzlol/zpbw${request.path}")
        .toURL().openConnection() as HttpsURLConnection
    connection.apply {
        requestMethod = "GET"
        instanceFollowRedirects = false
        connectTimeout = remainingMillis(request.deadlineNanos)
        readTimeout = remainingMillis(request.deadlineNanos)
        useCaches = false
        setRequestProperty("Accept", "application/vnd.github+json")
        setRequestProperty("X-GitHub-Api-Version", "2026-03-10")
        setRequestProperty("User-Agent", "ZPBW-update-checker")
    }
    try {
        connection.connect()
        connection.readTimeout = remainingMillis(request.deadlineNanos)
        val code = connection.responseCode
        if (code != 200) return UpdateResponse(code)
        if (connection.contentLengthLong > UpdateChecker.MAX_RESPONSE_BYTES) throw ResponseTooLarge()
        connection.inputStream.use { input ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(4_096)
            while (true) {
                connection.readTimeout = remainingMillis(request.deadlineNanos)
                val read = input.read(buffer, 0, minOf(buffer.size, UpdateChecker.MAX_RESPONSE_BYTES + 1 - output.size()))
                if (read == -1) break
                output.write(buffer, 0, read)
                if (output.size() > UpdateChecker.MAX_RESPONSE_BYTES) throw ResponseTooLarge()
            }
            val hasNextPage = connection.getHeaderField("Link")?.contains("rel=\"next\"", ignoreCase = true) == true
            return UpdateResponse(code, output.toString(UTF_8), hasNextPage)
        }
    } finally {
        connection.disconnect()
    }
}
