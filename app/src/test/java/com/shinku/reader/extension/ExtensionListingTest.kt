package com.shinku.reader.extension

import com.shinku.reader.extension.api.ExtensionIndexDto
import com.shinku.reader.extension.api.toAvailableExtensions
import com.shinku.reader.extension.model.Extension
import com.shinku.reader.extension.util.ExtensionLoader
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ExtensionListingTest {
    private val installed = Extension.Installed(
        name = "Demo",
        pkgName = "example.demo",
        versionName = "1.6.2",
        versionCode = 2,
        libVersion = 1.6,
        lang = "all",
        isNsfw = false,
        pkgFactory = null,
        sources = emptyList(),
        icon = null,
        isShared = true,
    )
    private val available = Extension.Available(
        name = installed.name,
        pkgName = "example.demo-123",
        versionName = "1.6.3",
        versionCode = 3,
        libVersion = 1.6,
        lang = "en",
        isNsfw = false,
        sources = emptyList(),
        apkName = "demo.apk",
        iconUrl = "icon.png",
        repoUrl = "https://repo.example",
    )

    @Test
    fun `health checks respect source languages and ratings while retaining installed sources`() {
        val catalog = available.copy(
            sources = listOf(
                Extension.Available.Source(1, "zh", "Chinese", "https://zh.example"),
                Extension.Available.Source(2, "en", "English", "https://en.example"),
                Extension.Available.Source(3, "all", "Multi", "https://all.example"),
                Extension.Available.Source(4, "ja", "Installed", "https://ja.example"),
                Extension.Available.Source(5, "zh", "Missing URL", ""),
            ),
        )
        val restricted = available.copy(
            isNsfw = true,
            sources = listOf(Extension.Available.Source(6, "zh", "Restricted", "https://restricted.example")),
        )
        val entries = listOf(catalog, restricted)
        val languages = setOf("zh", "all")
        val installedIds = setOf(4L)
        assertEquals(listOf(1L, 3L, 4L), entries.sourcesForHealth(languages, installedIds, false).map { it.id })
        assertEquals(listOf(1L, 3L, 4L, 6L), entries.sourcesForHealth(languages, installedIds, true).map { it.id })
        assertEquals(listOf(2L), entries.sourcesForHealth(setOf("en"), emptySet(), false).map { it.id })
    }

    @Test
    fun `no listing is not proof of obsolescence`() {
        val listed = installed.withListing(available, redundant = false)
        assertTrue(listed.hasUpdate)
        assertEquals(available.repoUrl, listed.repoUrl)
        for (missing in listOf(null, available.copy(pkgName = "another.package"))) {
            val result = listed.withListing(missing, redundant = false)
            assertFalse(result.hasUpdate)
            assertFalse(result.isObsolete)
            assertNull(result.repoUrl)
        }
    }

    @Test
    fun `explicit flags and private installs remain independent of index availability`() {
        val privateCopy = installed.copy(isShared = false, isObsolete = true)
        assertTrue(privateCopy.withListing(null, redundant = false).isObsolete)
        val redundant = privateCopy.withListing(available, redundant = true)
        assertFalse(redundant.isObsolete)
        assertTrue(redundant.isRedundant)
        assertFalse(redundant.isShared)
        assertFalse(redundant.hasUpdate)
        assertFalse(installed.withListing(available.copy(versionCode = 2), redundant = false).hasUpdate)
    }

    @Test
    fun `foreground recheck reconciles missed events without reloading unchanged packages`() {
        val original = ExtensionLoader.PackageStamp(5L, true, 10L, "/shared")
        val before = mapOf("unchanged" to original, "removed" to original, "replaced" to original, "fallback" to original)
        val after = mapOf(
            "unchanged" to original,
            "added" to original,
            "replaced" to original.copy(updated = 11L),
            "fallback" to original.copy(shared = false, path = "/private"),
        )
        assertEquals(setOf("added", "removed", "replaced", "fallback"), changedExtensionPackages(before, after))
        assertTrue(changedExtensionPackages(after, after).isEmpty())
        assertEquals(setOf("unchanged"), changedExtensionPackages(after, after) { it == "unchanged" })
    }

    @Test
    fun privateDiscoveryAndPackageEventsPreferTheSameApk() {
        val current = ExtensionLoader.PackageStamp(106003L, false, 10L, "/private/new.ext")
        val oldRestoredLater = ExtensionLoader.PackageStamp(106002L, false, 30L, "/private/old.ext")
        assertTrue(current.isPreferredPrivateCopyTo(oldRestoredLater))
        assertFalse(oldRestoredLater.isPreferredPrivateCopyTo(current))
        assertTrue(current.copy(updated = 20L).isPreferredPrivateCopyTo(current))
        assertFalse(current.isPreferredPrivateCopyTo(current))
    }

    @Test
    fun `a targeted broadcast never evicts unrelated extensions`() {
        val stamp = ExtensionLoader.PackageStamp(1L, true, 10L, "/shared")
        val known = mapOf("other" to stamp, "target" to stamp)
        assertEquals(setOf("target"), changedExtensionPackages(known, emptyMap(), setOf("target")))
        assertTrue(changedExtensionPackages(known, emptyMap(), setOf("not.an.extension")).isEmpty())
    }

    @Test
    fun `missing and restored multi-source listings do not mark a working plugin obsolete`() {
        val installedCopy = installed.copy(
            name = "Manga18Me",
            pkgName = "eu.kanade.tachiyomi.extension.all.manga18me",
            versionCode = 106002,
            isNsfw = true,
        )
        val entry = ExtensionIndexDto.Extension(
            name = installedCopy.name,
            packageName = installedCopy.pkgName,
            versionName = "1.6.3",
            versionCode = 106003,
            extensionLib = "1.6",
            contentWarning = ExtensionIndexDto.ContentWarning.NSFW,
            resources = ExtensionIndexDto.Resources("https://download.example/demo.apk", "https://icons.example/icon.png"),
            sources = listOf(
                ExtensionIndexDto.Source(11, installedCopy.name, "all", "https://demo.example"),
                ExtensionIndexDto.Source(12, installedCopy.name, "en", "https://demo.example/en"),
            ),
        )
        val listing = listOf(entry).toAvailableExtensions("https://github.com/keiyoushi/extensions/raw/repo").single()
        assertEquals("all", listing.lang)
        assertTrue(listing.isNsfw)
        assertEquals("https://download.example/demo.apk", listing.apkUrl)
        assertEquals("https://icons.example/icon.png", listing.iconUrl)
        val missing = installedCopy.withListing(null, redundant = false)
        assertFalse(missing.isObsolete)
        assertFalse(missing.hasUpdate)
        val restored = missing.withListing(listing, redundant = false)
        assertFalse(restored.isObsolete)
        assertTrue(restored.hasUpdate)
        for (source in listing.sources) {
            val row = listing.copy(pkgName = "${listing.pkgName}-${source.id}", lang = source.lang)
            assertEquals(restored, missing.withListing(row, redundant = false))
        }
        assertFalse(restored.copy(isObsolete = true).withListing(listing, redundant = false).isObsolete)
    }
}
