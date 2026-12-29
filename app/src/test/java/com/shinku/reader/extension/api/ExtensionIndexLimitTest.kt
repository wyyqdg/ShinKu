package com.shinku.reader.extension.api

import com.shinku.reader.domain.extensionrepo.model.ExtensionRepo
import com.shinku.reader.presentation.more.settings.screen.browse.components.repositoryIconUrls
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.decodeFromByteArray
import kotlinx.serialization.protobuf.ProtoBuf
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.GzipSink
import okio.buffer
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ExtensionIndexLimitTest {
    @Test
    fun `protobuf icon and embedded extensions use their wire field numbers`() {
        val payload = byteArrayOf(
            0x2a, 0x05, 0x69, 0x2e, 0x70, 0x6e, 0x67,
            0xaa.toByte(), 0x06, 0x0f, 0x0a, 0x0d,
            0x12, 0x04, 0x64, 0x65, 0x6d, 0x6f,
            0x22, 0x03, 0x31, 0x2e, 0x36, 0x38, 0x03,
        )
        val index = ProtoBuf.decodeFromByteArray<ExtensionIndexDto>(payload)
        assertEquals("i.png", index.iconUrl)
        val extension = checkNotNull(index.extensionList).extensions.single()
        assertEquals("demo", extension.packageName)
        assertEquals("1.6", extension.extensionLib)
        assertEquals(ExtensionIndexDto.ContentWarning.NSFW, extension.contentWarning)
    }

    @Test
    fun `repository links keep the supported index and resolve the icon relative to the repository`() {
        val base = "https://repo.example/files"
        val repo = ExtensionRepo(base, "Demo", null, "https://site.example/about", "", "assets/demo.png")
        assertEquals(listOf("$base/assets/demo.png", "https://site.example/favicon.ico"), repositoryIconUrls(repo))
        assertEquals(listOf("https://site.example/favicon.ico"), repositoryIconUrls(repo.copy(iconUrl = null)))
        for (file in listOf("index.pb", "index.min.json", "index.json")) {
            assertEquals("$base/$file", extensionIndexUrl("$base/", file))
        }
        assertEquals(base, extensionIndexUrl(base, ""))
        assertEquals("$base/index.pb", extensionIndexUrl(base, "", "index.pb"))
        assertEquals("$base/index.pb", extensionIndexUrl(base, "index.min.json", "index.pb"))
        assertEquals("$base/index.json", extensionIndexUrl(base, "index.pb", "index.json"))
        assertEquals("$base/index.pb", extensionIndexUrl(base, "index.pb", "../invalid"))
        assertEquals(base, extensionIndexUrl(base, "../invalid", "unknown"))
    }

    @Test
    fun `legacy Keiyoushi links without format history are usable even before refreshing`() {
        val base = "https://github.com/keiyoushi/extensions/raw/repo"
        assertEquals("$base/index.pb", extensionIndexUrl(base, ""))
        assertEquals("$base/index.pb", extensionIndexUrl("$base/", ""))
        assertEquals("$base/index.json", extensionIndexUrl(base, "", "index.json"))
        assertEquals("$base/index.min.json", extensionIndexUrl(base, "index.min.json"))
        assertEquals("$base-other", extensionIndexUrl("$base-other", ""))
    }

    @Test
    fun `missing or empty minified index tries the full JSON without swallowing cancellation`() = runTest {
        val resolved = loadJsonIndex { file -> if (file == "index.min.json") emptyList() else listOf("demo") }
        assertEquals("index.json" to listOf("demo"), resolved)
        val fallback = loadJsonIndex { file ->
            if (file == "index.min.json") throw ExtensionIndexFormatException("Wrong format")
            listOf("demo")
        }
        assertEquals(resolved, fallback)
        val cancelled = CancellationException("Stop")
        val result = runCatching {
            loadJsonIndex<String> { file ->
                if (file == "index.min.json") throw cancelled
                error("Cancelled fetch must not start another request")
            }
        }
        assertSame(cancelled, result.exceptionOrNull())
    }

    @Test
    fun `plain and gzip index payloads return the same bytes`() {
        val payload = byteArrayOf(0x0a, 0x03, 0x61, 0x62, 0x63)
        val compressed = Buffer()
        GzipSink(compressed).buffer().use { it.write(payload) }

        assertArrayEquals(payload, response(payload).readProtobufIndexBytes())
        assertArrayEquals(payload, response(compressed.readByteArray()).readProtobufIndexBytes())
    }

    @Test
    fun metadataOnlyIsNotAnEmptyCatalogueAndAnExplicitEmptyListIsValid() = runTest {
        val metadata = ExtensionIndexDto(name = "Index")
        val failure = runCatching {
            loadExtensionIndex(
                protobuf = { metadata.extensionEntries { error("No URL") } },
                json = { emptyList() },
                expectProtobuf = true,
            )
        }
        assertTrue(failure.exceptionOrNull() is ExtensionIndexFormatException)
        val empty = metadata.copy(extensionList = ExtensionIndexDto.ExtensionList())
        assertTrue(empty.extensionEntries { error("No URL") }.isEmpty())
        val item = ExtensionIndexDto.Extension(packageName = "extension.test")
        val indirect = metadata.copy(extensionListUrl = " list.pb ")
        assertEquals(
            listOf(item),
            indirect.extensionEntries { path ->
                assertEquals("list.pb", path)
                listOf(item)
            },
        )
        val direct = indirect.copy(extensionList = ExtensionIndexDto.ExtensionList(listOf(item)))
        assertEquals(listOf(item), direct.extensionEntries { error("Do not request a second copy") })
    }

    @Test
    fun `a good JSON fallback recovers an unreadable protobuf index`() = runTest {
        assertEquals(
            listOf("extension"),
            loadExtensionIndex(
                protobuf = { throw ExtensionIndexFormatException("Unreadable index") },
                json = { listOf("extension") },
            ),
        )
    }

    @Test
    fun `empty JSON stubs cannot erase a protobuf repository on a network failure`() = runTest {
        val offline = java.io.IOException("offline")
        val unavailable = runCatching {
            loadExtensionIndex<String>(protobuf = { throw offline }, json = { emptyList() }, expectProtobuf = true)
        }
        assertSame(offline, unavailable.exceptionOrNull())
        assertEquals(
            listOf("working"),
            loadExtensionIndex(protobuf = { throw offline }, json = { listOf("working") }, expectProtobuf = true),
        )
        assertTrue(loadExtensionIndex<String>(protobuf = { throw offline }, json = { emptyList() }).isEmpty())
    }

    @Test
    fun `index errors remain distinct when the fallback is unavailable`() = runTest {
        val formatFailure = ExtensionIndexFormatException("Unreadable index")
        val networkFailure = java.io.IOException("Connection unavailable")
        val invalid = runCatching {
            loadExtensionIndex<String>(protobuf = { throw formatFailure }, json = { throw networkFailure })
        }
        val unavailable = runCatching {
            loadExtensionIndex<String>(protobuf = { throw networkFailure }, json = { throw networkFailure })
        }
        assertSame(formatFailure, invalid.exceptionOrNull())
        assertSame(networkFailure, unavailable.exceptionOrNull())
    }

    @Test
    fun `index size is enforced for raw and decoded payloads`() {
        val bytes = ByteArray(MAX_EXTENSION_INDEX_BYTES.toInt() + 1)
        val compressed = Buffer()
        GzipSink(compressed).buffer().use { it.write(bytes) }

        assertThrows(ExtensionIndexTooLargeException::class.java) { response(bytes).readProtobufIndexBytes() }
        assertThrows(ExtensionIndexTooLargeException::class.java) {
            response(compressed.readByteArray()).readProtobufIndexBytes()
        }
    }

    private fun response(bytes: ByteArray) = Response.Builder()
        .request(Request.Builder().url("https://example.test/index.pb").build())
        .protocol(Protocol.HTTP_1_1)
        .code(200)
        .message("OK")
        .body(bytes.toResponseBody())
        .build()
}
