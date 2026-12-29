package com.shinku.reader.domain.extensionrepo.service

import com.shinku.reader.core.common.util.lang.withIOContext
import com.shinku.reader.core.common.util.system.logcat
import com.shinku.reader.domain.extensionrepo.model.ExtensionRepo
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.network.awaitSuccess
import eu.kanade.tachiyomi.network.parseAs
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.decodeFromByteArray
import kotlinx.serialization.json.Json
import kotlinx.serialization.protobuf.ProtoBuf
import logcat.LogPriority
import okio.Buffer
import okio.BufferedSource
import okio.buffer
import okio.gzip

private const val MAX_REPO_INDEX_BYTES = 16L * 1024 * 1024

@OptIn(ExperimentalSerializationApi::class)
class ExtensionRepoService(
    networkHelper: NetworkHelper,
    private val json: Json,
    private val protoBuf: ProtoBuf,
) {
    private val client = networkHelper.client.newBuilder()
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    suspend fun fetchRepoDetails(
        repo: String,
        preferProtobuf: Boolean = false,
    ): ExtensionRepo? {
        return withIOContext {
            if (preferProtobuf) {
                fetchProtobufRepoDetails(repo) ?: fetchJsonRepoDetails(repo)
            } else {
                fetchJsonRepoDetails(repo) ?: fetchProtobufRepoDetails(repo)
            }
        }
    }

    private suspend fun fetchJsonRepoDetails(repo: String): ExtensionRepo? {
        return try {
            with(json) {
                client.newCall(GET("$repo/repo.json"))
                    .awaitSuccess()
                    .parseAs<ExtensionRepoMetaDto>()
                    .toExtensionRepo(baseUrl = repo)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e) { "Failed to fetch repo details" }
            null
        }
    }

    private suspend fun fetchProtobufRepoDetails(repo: String): ExtensionRepo? {
        return try {
            val bytes = client.newCall(GET("$repo/index.pb"))
                .awaitSuccess()
                .use { response -> response.body.source().readIndexBytes() }
                ?: return null
            protoBuf.decodeFromByteArray<ExtensionRepoIndexMetaDto>(bytes).toExtensionRepo(baseUrl = repo)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e) { "Failed to fetch repo index metadata" }
            null
        }
    }

    private fun BufferedSource.readIndexBytes(): ByteArray? {
        val payload = if (request(2) && buffer[0] == 0x1f.toByte() && buffer[1] == 0x8b.toByte()) {
            gzip()
        } else {
            this
        }
        val source = payload.buffer()
        val out = Buffer()
        while (true) {
            val read = source.read(out, 8192)
            if (read == -1L) break
            if (out.size > MAX_REPO_INDEX_BYTES) return null
        }
        return out.readByteArray()
    }
}
