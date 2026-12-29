package com.shinku.reader.extension.api

import android.content.Context
import com.shinku.reader.core.common.preference.Preference
import com.shinku.reader.core.common.preference.PreferenceStore
import com.shinku.reader.core.common.util.lang.withIOContext
import com.shinku.reader.core.common.util.system.logcat
import com.shinku.reader.data.diagnostics.DiagnosticsStore
import com.shinku.reader.domain.diagnostics.DiagnosticCheckStatus
import com.shinku.reader.domain.diagnostics.DiagnosticRedactor
import com.shinku.reader.domain.diagnostics.RepositoryHealthCheck
import com.shinku.reader.domain.extensionrepo.interactor.GetExtensionRepo
import com.shinku.reader.domain.extensionrepo.interactor.UpdateExtensionRepo
import com.shinku.reader.domain.extensionrepo.model.ExtensionRepo
import com.shinku.reader.domain.extensionrepo.model.ExtensionRepoAddress
import com.shinku.reader.domain.source.model.DiagnosticPhase
import com.shinku.reader.domain.source.model.HealthProbeType
import com.shinku.reader.domain.source.model.SourceHealthCategory
import com.shinku.reader.domain.source.model.SourceHealthClassifier
import com.shinku.reader.domain.source.service.SourcePreferences
import com.shinku.reader.exh.source.BlacklistedSources
import com.shinku.reader.extension.ExtensionManager
import com.shinku.reader.extension.model.Extension
import com.shinku.reader.extension.model.LoadResult
import com.shinku.reader.extension.util.ExtensionLoader
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.network.awaitSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.decodeFromByteArray
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.okio.decodeFromBufferedSource
import kotlinx.serialization.protobuf.ProtoBuf
import kotlinx.serialization.serializer
import logcat.LogPriority
import okhttp3.Response
import okio.BufferedSource
import okio.buffer
import okio.gzip
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import uy.kohesive.injekt.injectLazy
import java.io.IOException
import java.time.Instant
import kotlin.time.Duration.Companion.days

internal class ExtensionApi {

    private val networkService: NetworkHelper by injectLazy()
    private val preferenceStore: PreferenceStore by injectLazy()
    private val getExtensionRepo: GetExtensionRepo by injectLazy()
    private val updateExtensionRepo: UpdateExtensionRepo by injectLazy()
    private val extensionManager: ExtensionManager by injectLazy()
    private val protoBuf: ProtoBuf by injectLazy()

    // SY -->
    private val sourcePreferences: SourcePreferences by injectLazy()

    // SY <--
    private val json: Json by injectLazy()

    private val lastExtCheck: Preference<Long> by lazy {
        preferenceStore.getLong(Preference.appStateKey("last_ext_check"), 0)
    }

    suspend fun findExtensions(previous: Collection<Extension.Available> = emptyList()): List<Extension.Available> {
        return withIOContext {
            val extensions = getExtensionRepo.getAll()
                .map { repo ->
                    async {
                        getExtensions(repo) ?: previous.filter { it.repoUrl == repo.baseUrl }
                    }
                }
                .awaitAll()
                .flatten()

            extensions
                .groupBy { it.pkgName }
                .mapValues { (_, list) ->
                    list.maxWith(
                        compareBy<Extension.Available> { it.versionCode }
                            .thenBy { it.libVersion },
                    )
                }
                .values
                .toList()
        }
    }

    private suspend fun getExtensions(extRepo: ExtensionRepo): List<Extension.Available>? {
        val repoBaseUrl = extRepo.baseUrl
        return try {
            // Prefer protobuf index (Keiyoushi and modern repos stub/deprecate index.min.json)
            val requested = preferenceStore.requestedIndexFile(repoBaseUrl).get()
            val detected = preferenceStore.indexFile(repoBaseUrl).get()
            val extensions = loadExtensionIndex(
                expectProtobuf = detected == "index.pb" || indexFileToCopy(repoBaseUrl, detected, requested) == "index.pb",
                protobuf = {
                    fetchProtobufExtensions(extRepo).also { entries ->
                        if (entries.isNotEmpty()) preferenceStore.indexFile(repoBaseUrl).set("index.pb")
                    }
                },
                json = { fetchJsonExtensions(repoBaseUrl) },
            )
            recordPassiveRepoResult(extRepo, extensions.size, error = null)
            extensions
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e) { "Failed to get extensions from $repoBaseUrl" }
            recordPassiveRepoResult(extRepo, count = 0, error = e)
            null
        }
    }

    private fun recordPassiveRepoResult(repo: ExtensionRepo, count: Int, error: Throwable?) {
        runCatching {
            val store = Injekt.get<DiagnosticsStore>()
            val displayName = repo.shortName?.takeIf { it.isNotBlank() } ?: repo.name.ifBlank { "Repository" }
            val repoHost = DiagnosticRedactor.redactRepoUrl(repo.baseUrl)
            val now = System.currentTimeMillis()
            val check = if (error == null) {
                RepositoryHealthCheck(
                    repoName = displayName,
                    repoHost = repoHost,
                    status = DiagnosticCheckStatus.OK,
                    category = SourceHealthCategory.HEALTHY,
                    checkedAt = now,
                    phase = DiagnosticPhase.COMPLETED,
                    summary = "Repository index loaded ($count extensions)",
                    nextStep = SourceHealthClassifier.plainLanguageNextStep(SourceHealthCategory.HEALTHY, 0),
                )
            } else {
                val outcome = SourceHealthClassifier.classifyThrowable(
                    throwable = error,
                    isNetworkAvailable = true,
                    probeType = HealthProbeType.REPO_INDEX_FETCH,
                    phase = if (error is ExtensionIndexFormatException) DiagnosticPhase.INDEX_PARSE else DiagnosticPhase.REPOSITORY_FETCH,
                    targetUrl = repo.baseUrl,
                )
                RepositoryHealthCheck(
                    repoName = displayName,
                    repoHost = repoHost,
                    status = DiagnosticCheckStatus.FAILED,
                    category = outcome.category,
                    statusCode = outcome.statusCode,
                    checkedAt = now,
                    phase = outcome.phase,
                    summary = outcome.category.name,
                    nextStep = SourceHealthClassifier.plainLanguageNextStep(outcome.category, 1, outcome.statusCode),
                )
            }
            store.recordRepoCheck(repo.baseUrl, check)
        }
    }

    private suspend fun fetchProtobufExtensions(repo: ExtensionRepo): List<Extension.Available> {
        val repoBaseUrl = repo.baseUrl
        val response = networkService.client
            .newCall(GET("$repoBaseUrl/index.pb"))
            .awaitSuccess()

        val indexDto = decodeExtensionIndex { protoBuf.decodeFromByteArray<ExtensionIndexDto>(response.readProtobufIndexBytes()) }

        val extensions = indexDto.extensionEntries { path ->
            val listUrl = when {
                path.startsWith("http://") || path.startsWith("https://") -> path
                path.startsWith("/") -> "$repoBaseUrl$path"
                else -> "$repoBaseUrl/$path"
            }
            val listResponse = networkService.client.newCall(GET(listUrl)).awaitSuccess()
            decodeExtensionIndex {
                protoBuf.decodeFromByteArray<ExtensionIndexDto.ExtensionList>(listResponse.readProtobufIndexBytes())
            }.extensions
        }

        if (indexDto.iconUrl.isNotBlank() && repo.iconUrl != indexDto.iconUrl) {
            try {
                updateExtensionRepo.refreshIcon(repo, indexDto.signingKey, indexDto.iconUrl)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                logcat(LogPriority.WARN, failure) { "Unable to refresh repository icon" }
            }
        }
        return extensions.toAvailableExtensions(repoBaseUrl)
    }

    private suspend fun fetchJsonExtensions(repoBaseUrl: String): List<Extension.Available> {
        suspend fun read(file: String): List<Extension.Available> {
            val response = networkService.client.newCall(GET("$repoBaseUrl/$file")).awaitSuccess()
            return response.use {
                decodeExtensionIndex {
                    val source = it.body.source().decompressIfGzipped()
                    source.requireExtensionIndexSize()
                    json.decodeFromBufferedSource(serializer<List<ExtensionJsonObject>>(), source)
                }.toExtensions(repoBaseUrl)
            }
        }
        val (file, entries) = loadJsonIndex(::read)
        if (entries.isNotEmpty()) preferenceStore.indexFile(repoBaseUrl).set(file)
        return entries
    }

    suspend fun checkForUpdates(
        context: Context,
        fromAvailableExtensionList: Boolean = false,
    ): List<Extension.Installed>? {
        // Limit checks to once a day at most
        if (!fromAvailableExtensionList &&
            Instant.now().toEpochMilli() < lastExtCheck.get() + 1.days.inWholeMilliseconds
        ) {
            return null
        }

        // Update extension repo details
        updateExtensionRepo.awaitAll()

        val extensions = if (fromAvailableExtensionList) {
            extensionManager.availableExtensionsFlow.value
        } else {
            findExtensions().also { lastExtCheck.set(Instant.now().toEpochMilli()) }
        }

        // SY -->
        val blacklistEnabled = sourcePreferences.enableSourceBlacklist().get()
        // SY <--

        val installedExtensions = ExtensionLoader.loadExtensions(context)
            .filterIsInstance<LoadResult.Success>()
            .map { it.extension }
            // SY -->
            .filterNot { it.isBlacklisted(blacklistEnabled) }
        // SY <--

        val extensionsWithUpdate = mutableListOf<Extension.Installed>()
        for (installedExt in installedExtensions) {
            val pkgName = installedExt.pkgName
            val availableExt = extensions.find { it.pkgName == pkgName } ?: continue
            val hasUpdatedVer = availableExt.versionCode > installedExt.versionCode
            val hasUpdatedLib = availableExt.libVersion > installedExt.libVersion
            val hasUpdate = hasUpdatedVer || hasUpdatedLib
            if (hasUpdate) {
                extensionsWithUpdate.add(installedExt)
            }
        }

        if (extensionsWithUpdate.isNotEmpty()) {
            ExtensionUpdateNotifier(context).promptUpdates(extensionsWithUpdate.map { it.name })
        }

        return extensionsWithUpdate
    }

    private fun List<ExtensionJsonObject>.toExtensions(repoUrl: String): List<Extension.Available> {
        return this
            .filter {
                val libVersion = it.extractLibVersion()
                libVersion >= ExtensionLoader.LIB_VERSION_MIN && libVersion <= ExtensionLoader.LIB_VERSION_MAX
            }
            .map {
                val label = it.name
                val extName = label
                    .substringAfter("ShinKu: ")
                    .substringAfter("Mihon: ")
                    .substringAfter("Tachiyomi: ")
                    .substringAfter("tachiyomi:")
                    .substringAfter("extension_app")
                    .trim()
                Extension.Available(
                    name = extName,
                    pkgName = it.pkg,
                    versionName = it.version,
                    versionCode = it.code,
                    libVersion = it.extractLibVersion(),
                    lang = it.lang,
                    isNsfw = it.nsfw == 1,
                    sources = it.sources?.map(extensionSourceMapper).orEmpty(),
                    apkName = it.apk,
                    iconUrl = "$repoUrl/icon/${it.pkg}.png",
                    repoUrl = repoUrl,
                )
            }
    }

    fun getApkUrl(extension: Extension.Available): String {
        return extension.apkUrl?.takeIf { it.isNotEmpty() } ?: "${extension.repoUrl}/apk/${extension.apkName}"
    }

    private fun ExtensionJsonObject.extractLibVersion(): Double {
        return version.substringBeforeLast('.').toDoubleOrNull() ?: 0.0
    }

    // SY -->
    private fun Extension.isBlacklisted(
        blacklistEnabled: Boolean = sourcePreferences.enableSourceBlacklist().get(),
    ): Boolean {
        return pkgName in BlacklistedSources.BLACKLISTED_EXTENSIONS && blacklistEnabled
    }
    // SY <--
}

internal suspend fun ExtensionIndexDto.extensionEntries(
    fetch: suspend (String) -> List<ExtensionIndexDto.Extension>,
): List<ExtensionIndexDto.Extension> {
    val embedded = extensionList?.extensions
    if (!embedded.isNullOrEmpty()) return embedded
    val path = extensionListUrl?.trim()
    if (!path.isNullOrEmpty()) return fetch(path)
    return embedded ?: throw ExtensionIndexFormatException("Missing extension list in protobuf index")
}

internal fun List<ExtensionIndexDto.Extension>.toAvailableExtensions(repoUrl: String): List<Extension.Available> {
    return this
        .mapNotNull { ext ->
            val libVersion = ext.extensionLib.toDoubleOrNull()
                ?: ext.versionName.substringBeforeLast('.').toDoubleOrNull()
                ?: return@mapNotNull null
            if (libVersion < ExtensionLoader.LIB_VERSION_MIN || libVersion > ExtensionLoader.LIB_VERSION_MAX) {
                return@mapNotNull null
            }
            if (ext.packageName.isBlank()) return@mapNotNull null
            val resources = ext.resources ?: ExtensionIndexDto.Resources()
            val apkName = resources.apkUrl.substringAfterLast('/').ifEmpty { "${ext.packageName}-v${ext.versionName}.apk" }

            val languages = ext.sources.map { it.language }.toSet()
            val apkUrl = when {
                resources.apkUrl.startsWith("http://") || resources.apkUrl.startsWith("https://") -> resources.apkUrl
                resources.apkUrl.startsWith("/") -> "$repoUrl${resources.apkUrl}"
                resources.apkUrl.isNotEmpty() -> "$repoUrl/${resources.apkUrl}"
                else -> "$repoUrl/apk/$apkName"
            }
            val iconUrl = when {
                resources.iconUrl.startsWith("http://") || resources.iconUrl.startsWith("https://") -> resources.iconUrl
                resources.iconUrl.startsWith("/") -> "$repoUrl${resources.iconUrl}"
                resources.iconUrl.isNotEmpty() -> "$repoUrl/${resources.iconUrl}"
                else -> "$repoUrl/icon/${ext.packageName}.png"
            }

            val label = ext.name
            val extName = label
                .substringAfter("ShinKu: ")
                .substringAfter("Mihon: ")
                .substringAfter("Tachiyomi: ")
                .substringAfter("tachiyomi:")
                .substringAfter("extension_app")
                .trim()

            Extension.Available(
                name = extName,
                pkgName = ext.packageName,
                versionName = ext.versionName,
                versionCode = ext.versionCode,
                libVersion = libVersion,
                lang = if (languages.size == 1) languages.first() else "all",
                isNsfw = ext.contentWarning == ExtensionIndexDto.ContentWarning.NSFW ||
                    ext.contentWarning == ExtensionIndexDto.ContentWarning.MIXED,
                sources = ext.sources.map { source ->
                    Extension.Available.Source(
                        id = source.id,
                        lang = source.language,
                        name = source.name,
                        baseUrl = source.homeUrl,
                    )
                },
                apkName = apkName,
                iconUrl = iconUrl,
                repoUrl = repoUrl,
                apkUrl = apkUrl,
            )
        }
}

private fun PreferenceStore.indexFile(baseUrl: String) = getString(Preference.appStateKey("extension_index:$baseUrl"))

private fun PreferenceStore.requestedIndexFile(baseUrl: String) = getString(Preference.appStateKey("extension_index_input:$baseUrl"))

internal fun PreferenceStore.rememberExtensionIndex(baseUrl: String, file: String?) {
    requestedIndexFile(baseUrl).set(ExtensionRepoAddress.supportedIndexFile(file).orEmpty())
}

internal fun PreferenceStore.forgetExtensionIndex(baseUrl: String) {
    requestedIndexFile(baseUrl).delete()
    indexFile(baseUrl).delete()
}

internal fun PreferenceStore.extensionIndexUrl(baseUrl: String): String =
    extensionIndexUrl(baseUrl, indexFile(baseUrl).get(), requestedIndexFile(baseUrl).get())

private fun indexFileToCopy(baseUrl: String, file: String, requested: String?): String? =
    ExtensionRepoAddress.supportedIndexFile(requested)
        ?: ExtensionRepoAddress.supportedIndexFile(file)
        ?: when (baseUrl.trimEnd('/')) {
            "https://github.com/keiyoushi/extensions/raw/repo",
            "https://raw.githubusercontent.com/keiyoushi/extensions/repo",
            "https://cdn.jsdelivr.net/gh/keiyoushi/extensions@repo",
            -> "index.pb"
            else -> null
        }

internal fun extensionIndexUrl(baseUrl: String, file: String, requested: String? = null): String {
    val index = indexFileToCopy(baseUrl, file, requested)
    return if (index == null) baseUrl else "${baseUrl.trimEnd('/')}/$index"
}

internal const val MAX_EXTENSION_INDEX_BYTES = 16L * 1024 * 1024

internal open class ExtensionIndexFormatException(message: String, cause: Throwable? = null) : IOException(message, cause)

internal class ExtensionIndexTooLargeException : ExtensionIndexFormatException("Extension index exceeds 16 MiB")

internal suspend fun <Entry> loadJsonIndex(read: suspend (String) -> List<Entry>): Pair<String, List<Entry>> {
    val primary = "index.min.json"
    val fallback = "index.json"
    val firstFailure = try {
        val entries = read(primary)
        if (entries.isNotEmpty()) return primary to entries
        null
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        failure
    }
    return try {
        fallback to read(fallback)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        when (firstFailure) {
            null -> primary to emptyList()
            is ExtensionIndexFormatException -> throw firstFailure
            else -> throw failure
        }
    }
}

private inline fun <T> decodeExtensionIndex(decode: () -> T): T {
    try {
        return decode()
    } catch (e: SerializationException) {
        throw ExtensionIndexFormatException("Invalid extension index", e)
    }
}

internal suspend fun <T> loadExtensionIndex(
    protobuf: suspend () -> List<T>,
    json: suspend () -> List<T>,
    expectProtobuf: Boolean = false,
): List<T> {
    val protobufFailure = try {
        val entries = protobuf()
        if (entries.isNotEmpty()) return entries
        null
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        failure
    }
    val fallback = try {
        json()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        throw (protobufFailure as? ExtensionIndexFormatException ?: failure)
    }
    if (expectProtobuf && fallback.isEmpty() && protobufFailure != null) throw protobufFailure
    return fallback
}

internal fun BufferedSource.requireExtensionIndexSize() {
    if (request(MAX_EXTENSION_INDEX_BYTES + 1)) throw ExtensionIndexTooLargeException()
}

internal fun BufferedSource.readExtensionIndexBytes(): ByteArray {
    requireExtensionIndexSize()
    return readByteArray()
}

internal fun Response.readProtobufIndexBytes(): ByteArray = use { response ->
    val source = response.body.source()
    source.requireExtensionIndexSize()
    try {
        source.decompressIfGzipped().use { it.readExtensionIndexBytes() }
    } catch (e: ExtensionIndexFormatException) {
        throw e
    } catch (e: IOException) {
        // The complete network body was read above, so a read error here is in decoding it.
        throw ExtensionIndexFormatException("Invalid compressed extension index", e)
    }
}

internal fun BufferedSource.decompressIfGzipped(): BufferedSource {
    val isGzip = request(2) && buffer[0] == 0x1f.toByte() && buffer[1] == 0x8b.toByte()
    return if (isGzip) gzip().buffer() else this
}

@Serializable
internal data class ExtensionJsonObject(
    val name: String,
    val pkg: String,
    val apk: String,
    val lang: String,
    val code: Long,
    val version: String,
    val nsfw: Int = 0,
    val sources: List<ExtensionSourceJsonObject>? = null,
)

@Serializable
internal data class ExtensionSourceJsonObject(
    val id: Long,
    val lang: String,
    val name: String,
    val baseUrl: String = "",
)

private val extensionSourceMapper: (ExtensionSourceJsonObject) -> Extension.Available.Source = {
    Extension.Available.Source(
        id = it.id,
        lang = it.lang,
        name = it.name,
        baseUrl = it.baseUrl,
    )
}
