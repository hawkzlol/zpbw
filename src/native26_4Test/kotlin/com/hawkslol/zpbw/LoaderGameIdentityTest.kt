package com.hawkslol.zpbw

import com.hawkslol.zpbw.nativebridge.NativeIdentity
import net.fabricmc.api.EnvType
import net.fabricmc.loader.api.Version
import net.fabricmc.loader.api.metadata.ModDependency
import net.fabricmc.loader.impl.game.minecraft.McVersionLookup
import net.fabricmc.loader.impl.metadata.ModDependencyImpl
import net.fabricmc.loader.impl.metadata.DependencyOverrides
import net.fabricmc.loader.impl.metadata.ModMetadataParser
import net.fabricmc.loader.impl.metadata.VersionOverrides
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.util.HexFormat
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.jupiter.api.io.TempDir
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LoaderGameIdentityTest {
    private fun dependency(predicate: String) = ModDependencyImpl(ModDependency.Kind.DEPENDS, "minecraft", listOf(predicate))

    @Test fun loaderReadsTheExpandedProductDescriptor(@TempDir emptyConfig: Path) {
        val descriptor = Path.of(System.getProperty("zpbw.previewDescriptor"))
        val meta = Files.newInputStream(descriptor).use { stream ->
            ModMetadataParser.parseMetadata(stream, descriptor.toString(), emptyList(), VersionOverrides(),
                DependencyOverrides(emptyConfig), false)
        }
        assertEquals("zpbw", meta.id)
        assertEquals(System.getProperty("zpbw.previewProductVersion"), meta.version.friendlyString)
        assertTrue(meta.loadsInEnvironment(EnvType.CLIENT))
        assertFalse(meta.loadsInEnvironment(EnvType.SERVER))
        assertTrue(meta.jars.isEmpty())
        assertEquals(listOf("com.hawkslol.zpbw.ZpbwClient"), meta.getEntrypoints("client").map { it.value })
        assertEquals(listOf("zpbw.mixins.json"), meta.getMixinConfigs(EnvType.CLIENT).toList())
        val minecraft = meta.dependencies.single { it.modId == "minecraft" }
        val game = McVersionLookup.getVersionExceptClassVersion(Path.of(System.getProperty("zpbw.previewClient")))
        assertTrue(minecraft.matches(Version.parse(game.normalized)))
        for (different in listOf("26.4-pre.1", "26.4-pre.3", "26.4"))
            assertFalse(minecraft.matches(Version.parse(different)), different)
    }

    // Use Loader's actual version.json discovery and mod dependency matcher. Only pre2 uses
    // shipped bytes. Neighboring version.json documents are synthetic comparison fixtures.
    @Test fun exactLauncherIdentityAndLoaderDependencyRemainDistinct(@TempDir temporary: Path) {
        val rawId = System.getProperty("zpbw.previewGameId")
        val predicate = System.getProperty("zpbw.previewLoaderPredicate")
        assertEquals("26.4-pre-2", rawId)
        assertEquals(rawId, NativeIdentity.TARGET)
        assertEquals("=26.4-pre.2", predicate)
        val rawClient = Path.of(System.getProperty("zpbw.previewClient"))
        val sha = MessageDigest.getInstance("SHA-256")
        Files.newInputStream(rawClient).use { stream ->
            java.security.DigestInputStream(stream, sha).transferTo(java.io.OutputStream.nullOutputStream())
        }
        assertEquals("4f77fa8865287d764790947d441ce49ef4c3e7d1f9c68f200b00cee6aad4b900", HexFormat.of().formatHex(sha.digest()))
        val game = McVersionLookup.getVersionExceptClassVersion(rawClient)
        assertEquals(rawId, game.id)
        assertEquals(rawId, game.raw)
        assertEquals("26.4-pre.2", game.normalized)
        val installed = Version.parse(game.normalized)
        val required = dependency(predicate)
        assertTrue(required.matches(installed))
        assertFalse(dependency(rawId).matches(installed))

        for ((id, name, normalized) in listOf(
            Triple("26.4-pre-1", "26.4 Pre-Release 1", "26.4-pre.1"),
            Triple("26.4-pre-3", "26.4 Pre-Release 3", "26.4-pre.3"),
            Triple("26.4", "26.4", "26.4")
        )) {
            val fixture = temporary.resolve("$id.jar")
            ZipOutputStream(Files.newOutputStream(fixture)).use { zip ->
                zip.putNextEntry(ZipEntry("version.json"))
                zip.write("""{"id":"$id","name":"$name","stable":${id == "26.4"}}""".toByteArray())
            }
            val neighbor = McVersionLookup.getVersionExceptClassVersion(fixture)
            assertEquals(normalized, neighbor.normalized)
            assertFalse(required.matches(Version.parse(neighbor.normalized)), id)
        }
        for (equivalent in listOf("26.4-pre.2+local", "26.4.0-pre.2", "26.4.0.0-pre.2"))
            assertTrue(required.matches(Version.parse(equivalent)), equivalent)
        for (different in listOf("26.4-pre.02", "26.4-pre.2.0", "26.4-pre.20", "26.4-rc.2"))
            assertFalse(required.matches(Version.parse(different)), different)
    }
}
