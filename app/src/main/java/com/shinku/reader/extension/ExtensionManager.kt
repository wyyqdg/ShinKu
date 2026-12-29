package com.shinku.reader.extension

import android.content.Context
import android.graphics.drawable.Drawable
import androidx.core.content.ContextCompat
import com.shinku.reader.R
import com.shinku.reader.core.common.util.lang.withIOContext
import com.shinku.reader.core.common.util.lang.withUIContext
import com.shinku.reader.core.common.util.system.logcat
import com.shinku.reader.domain.diagnostics.DiagnosticRedactor
import com.shinku.reader.domain.diagnostics.ExtensionLoadFailureReason
import com.shinku.reader.domain.diagnostics.ExtensionLoadIssue
import com.shinku.reader.domain.extension.interactor.TrustExtension
import com.shinku.reader.domain.source.model.StubSource
import com.shinku.reader.domain.source.service.SourcePreferences
import com.shinku.reader.exh.source.BlacklistedSources
import com.shinku.reader.exh.source.MERGED_SOURCE_ID
import com.shinku.reader.extension.api.ExtensionApi
import com.shinku.reader.extension.api.ExtensionUpdateNotifier
import com.shinku.reader.extension.model.Extension
import com.shinku.reader.extension.model.InstallStep
import com.shinku.reader.extension.model.LoadResult
import com.shinku.reader.extension.util.ExtensionInstallReceiver
import com.shinku.reader.extension.util.ExtensionInstaller
import com.shinku.reader.extension.util.ExtensionLoader
import com.shinku.reader.i18n.MR
import com.shinku.reader.util.system.toast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import logcat.LogPriority
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.util.Locale

/**
 * The manager of extensions installed as another apk which extend the available sources. It handles
 * the retrieval of remotely available extensions as well as installing, updating and removing them.
 * To avoid malicious distribution, every extension must be signed and it will only be loaded if its
 * signature is trusted, otherwise the user will be prompted with a warning to trust it before being
 * loaded.
 */
class ExtensionManager(
    private val context: Context,
    private val preferences: SourcePreferences = Injekt.get(),
    private val trustExtension: TrustExtension = Injekt.get(),
) {

    val scope = CoroutineScope(SupervisorJob())

    private val _isInitialized = MutableStateFlow(false)
    val isInitialized: StateFlow<Boolean> = _isInitialized.asStateFlow()

    /**
     * API where all the available extensions can be found.
     */
    private val api = ExtensionApi()

    /**
     * The installer which installs, updates and uninstalls the extensions.
     */
    private val installer by lazy { ExtensionInstaller(context) }

    private val iconMap = java.util.concurrent.ConcurrentHashMap<String, Drawable>()

    private val installedExtensionMapFlow = MutableStateFlow(emptyMap<String, Extension.Installed>())
    val installedExtensionsFlow = installedExtensionMapFlow.mapExtensionsOnceInitialized()

    private val availableExtensionMapFlow = MutableStateFlow(emptyMap<String, Extension.Available>())

    // SY -->
    val availableExtensionsFlow = combine(availableExtensionMapFlow, preferences.enableSourceBlacklist().changes()) { extensions, enabled ->
        extensions.values.filterNot { it.isBlacklisted(enabled) }
    }.stateIn(scope, SharingStarted.Eagerly, emptyList())
    // SY <--

    fun getAvailableExtension(pkgName: String): Extension.Available? {
        return availableExtensionMapFlow.value[pkgName]
    }

    private val untrustedExtensionMapFlow = MutableStateFlow(emptyMap<String, Extension.Untrusted>())
    val untrustedExtensionsFlow = untrustedExtensionMapFlow.mapExtensionsOnceInitialized()

    private val failedExtensionMapFlow = MutableStateFlow(emptyMap<String, ExtensionLoadIssue>())
    val failedExtensionsFlow: StateFlow<List<ExtensionLoadIssue>> = failedExtensionMapFlow
        .map { map -> map.values.sortedBy { it.name.lowercase(Locale.ROOT) } }
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    private val findAvailableExtensionsMutex = Mutex()
    private val installedMutex = Mutex()
    private val packageStamps = mutableMapOf<String, ExtensionLoader.PackageStamp>()
    private val foregroundRechecks = Channel<Unit>(Channel.CONFLATED)

    init {
        scope.launch(Dispatchers.IO) {
            while (isActive) {
                foregroundRechecks.receive()
                delay(250)
                foregroundRechecks.tryReceive()
                try {
                    refreshInstalledExtensions()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    logcat(LogPriority.WARN, failure) { "Extension recheck failed" }
                }
            }
        }
        scope.launch(Dispatchers.IO) {
            try {
                ExtensionInstallReceiver { packageName ->
                    scope.launch(Dispatchers.IO) {
                        delay(250)
                        refreshPackages(setOf(packageName))
                    }
                }.register(context)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: RuntimeException) {
                logcat(LogPriority.WARN, failure) { "Extension broadcasts unavailable; using foreground checks" }
            }
            try {
                refreshInstalledExtensions()
            } finally {
                _isInitialized.value = true
            }
            combine(preferences.showNsfwSource().changes(), preferences.enableSourceBlacklist().changes()) { showNsfw, blacklist ->
                showNsfw to blacklist
            }.distinctUntilChanged().drop(1).collect { refreshPackages(null, force = true) }
        }
    }

    fun refreshPendingRepositoryKeys() {
        scope.launch(Dispatchers.IO) {
            if (Injekt.get<com.shinku.reader.domain.extensionrepo.interactor.UpdateExtensionRepo>().refreshPendingSigningKeys()) {
                reloadNewlyTrustedExtensions()
            }
        }
    }

    internal suspend fun reloadNewlyTrustedExtensions() {
        isInitialized.first { it }
        val packages = untrustedExtensionMapFlow.value.keys
        if (packages.isNotEmpty()) refreshPackages(packages, force = true)
    }

    private var subLanguagesEnabledOnFirstRun = preferences.enabledLanguages().isSet()

    fun getExtensionPackage(sourceId: Long): String? {
        return installedExtensionMapFlow.value.values.find { extension ->
            extension.sources.any { it.id == sourceId }
        }
            ?.pkgName
    }

    fun getExtensionPackageAsFlow(sourceId: Long): Flow<String?> {
        return installedExtensionsFlow.map { extensions ->
            extensions.find { extension ->
                extension.sources.any { it.id == sourceId }
            }
                ?.pkgName
        }
    }

    fun getAppIconForSource(sourceId: Long): Drawable? {
        val pkgName = getExtensionPackage(sourceId)

        if (pkgName != null) {
            val cached = iconMap[pkgName]
            if (cached != null) {
                return cached
            }
            try {
                val icon = ExtensionLoader.getExtensionPackageInfoFromPkgName(context, pkgName)
                    ?.applicationInfo
                    ?.loadIcon(context.packageManager)
                if (icon != null) {
                    iconMap[pkgName] = icon
                    return icon
                }
            } catch (e: Exception) {
                logcat(LogPriority.ERROR, e) { "Failed to load icon for package $pkgName" }
            }
        }

        // SY -->
        return when (sourceId) {
            MERGED_SOURCE_ID -> ContextCompat.getDrawable(context, R.mipmap.ic_merged_source)
            else -> null
        }
        // SY <--
    }

    private var availableExtensionsSourcesData: Map<Long, StubSource> = emptyMap()

    private fun setupAvailableExtensionsSourcesDataMap(extensions: List<Extension.Available>) {
        availableExtensionsSourcesData = extensions
            .flatMap { ext -> ext.sources.map { it.toStubSource() } }
            .associateBy { it.id }
    }

    fun getSourceData(id: Long) = availableExtensionsSourcesData[id]

    fun onAppResumed() {
        foregroundRechecks.trySend(Unit)
    }

    suspend fun refreshInstalledExtensions() = refreshPackages(null)

    private suspend fun refreshPackages(only: Set<String>?, force: Boolean = false): Unit = withIOContext {
        installedMutex.withLock {
            val packages = try {
                if (only == null) {
                    ExtensionLoader.discoverExtensions(context)
                } else {
                    only.mapNotNull { name ->
                        ExtensionLoader.getExtensionInfoFromPkgName(context, name)?.let { name to it }
                    }.toMap()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                logcat(LogPriority.WARN, failure) { "Could not refresh installed extensions" }
                return@withLock
            }
            val stamps = packages.mapValues { it.value.stamp() }
            val showNsfw = preferences.showNsfwSource().get()
            val invalidated = changedExtensionPackages(packageStamps, stamps, only) { name ->
                force || failedExtensionMapFlow.value[name]?.reason == ExtensionLoadFailureReason.UNKNOWN ||
                    (!showNsfw && installedExtensionMapFlow.value[name]?.isNsfw == true) ||
                    (showNsfw && failedExtensionMapFlow.value[name]?.reason == ExtensionLoadFailureReason.NSFW_DISABLED)
            }
            if (invalidated.isEmpty()) return@withLock
            val results = ExtensionLoader.loadDiscoveredExtensions(context, invalidated.mapNotNull(packages::get))
            val installed = (installedExtensionMapFlow.value - invalidated).toMutableMap()
            val untrusted = (untrustedExtensionMapFlow.value - invalidated).toMutableMap()
            val failures = (failedExtensionMapFlow.value - invalidated).toMutableMap()
            for (result in results) {
                when (result) {
                    is LoadResult.Success -> installed[result.extension.pkgName] = result.extension.withRepositoryStatus()
                    is LoadResult.Untrusted -> if (!result.extension.isBlacklisted()) {
                        untrusted[result.extension.pkgName] = result.extension
                    }
                    is LoadResult.Error -> {
                        val name = result.pkgName ?: continue
                        failures[name] = ExtensionLoadIssue(
                            pkgName = name,
                            name = result.name ?: name,
                            reason = result.reason,
                            detail = result.detail?.let(DiagnosticRedactor::redact),
                        )
                    }
                }
            }
            invalidated.forEach {
                iconMap.remove(it)
                packageStamps.remove(it)
            }
            packageStamps.putAll(stamps)
            installedExtensionMapFlow.value = installed
            untrustedExtensionMapFlow.value = untrusted
            failedExtensionMapFlow.value = failures
            if (_isInitialized.value || availableExtensionMapFlow.value.isNotEmpty()) updatePendingUpdatesCount()
        }
    }

    // EXH -->
    private fun Extension.isBlacklisted(blacklistEnabled: Boolean = preferences.enableSourceBlacklist().get()): Boolean {
        return pkgName in BlacklistedSources.BLACKLISTED_EXTENSIONS && blacklistEnabled
    }
    // EXH <--

    /**
     * Finds the available extensions in the [api] and updates [availableExtensionMapFlow].
     */
    suspend fun findAvailableExtensions() {
        findAvailableExtensionsMutex.withLock {
            val extensions: List<Extension.Available> = try {
                api.findExtensions(availableExtensionMapFlow.value.values)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                logcat(LogPriority.ERROR, e)
                withUIContext { context.toast(MR.strings.extension_api_error) }
                return
            }

            enableAdditionalSubLanguages(extensions)

            installedMutex.withLock {
                availableExtensionMapFlow.value = extensions.associateBy { it.pkgName }
                installedExtensionMapFlow.update { installed -> installed.mapValues { it.value.withRepositoryStatus() } }
                updatePendingUpdatesCount()
            }
            setupAvailableExtensionsSourcesDataMap(extensions)
        }
    }

    /**
     * Enables the additional sub-languages in the app first run. This addresses
     * the issue where users still need to enable some specific languages even when
     * the device language is inside that major group. As an example, if a user
     * has a zh device language, the app will also enable zh-Hans and zh-Hant.
     *
     * If the user have already changed the enabledLanguages preference value once,
     * the new languages will not be added to respect the user enabled choices.
     */
    private fun enableAdditionalSubLanguages(extensions: List<Extension.Available>) {
        if (subLanguagesEnabledOnFirstRun || extensions.isEmpty()) {
            return
        }

        // Use the source lang as some aren't present on the extension level.
        val availableLanguages = extensions
            .flatMap(Extension.Available::sources)
            .distinctBy(Extension.Available.Source::lang)
            .map(Extension.Available.Source::lang)

        val deviceLanguage = Locale.getDefault().language
        val defaultLanguages = preferences.enabledLanguages().defaultValue()
        val languagesToEnable = availableLanguages.filter {
            it != deviceLanguage && it.startsWith(deviceLanguage)
        }

        preferences.enabledLanguages().set(defaultLanguages + languagesToEnable)
        subLanguagesEnabledOnFirstRun = true
    }

    private fun Extension.Installed.withRepositoryStatus(): Extension.Installed =
        withListing(availableExtensionMapFlow.value[pkgName], isBlacklisted())

    /**
     * Returns a flow of the installation process for the given extension. It will complete
     * once the extension is installed or throws an error. The process will be canceled if
     * unsubscribed before its completion.
     *
     * @param extension The extension to be installed.
     */
    fun installExtension(extension: Extension.Available): Flow<InstallStep> {
        return installer.downloadAndInstall(api.getApkUrl(extension), extension)
    }

    /**
     * Returns a flow of the installation process for the given extension. It will complete
     * once the extension is updated or throws an error. The process will be canceled if
     * unsubscribed before its completion.
     *
     * @param extension The extension to be updated.
     */
    fun updateExtension(extension: Extension.Installed): Flow<InstallStep> {
        val availableExt = availableExtensionMapFlow.value[extension.pkgName] ?: return emptyFlow()
        return installExtension(availableExt)
    }

    fun cancelInstallUpdateExtension(extension: Extension) {
        installer.cancelInstall(extension.installPackageName)
    }

    /**
     * Sets to "installing" status of an extension installation.
     *
     * @param downloadId The id of the download.
     */
    fun setInstalling(downloadId: Long) {
        installer.updateInstallStep(downloadId, InstallStep.Installing)
    }

    fun updateInstallStep(downloadId: Long, step: InstallStep) {
        installer.updateInstallStep(downloadId, step)
    }

    /**
     * Uninstalls the extension that matches the given package name.
     *
     * @param extension The extension to uninstall.
     */
    fun uninstallExtension(extension: Extension) {
        installer.uninstallApk(extension.pkgName)
    }

    /**
     * Adds the given extension to the list of trusted extensions. It also loads in background the
     * now trusted extensions.
     *
     * @param extension the extension to trust
     */
    suspend fun trust(extension: Extension.Untrusted) {
        if (untrustedExtensionMapFlow.value[extension.pkgName] != extension) return
        trustExtension.trust(extension.pkgName, extension.versionCode, extension.signatureHash)
        refreshPackages(setOf(extension.pkgName), force = true)
    }

    private fun updatePendingUpdatesCount() {
        val pendingUpdateCount = installedExtensionMapFlow.value.values.count { it.hasUpdate }
        preferences.extensionUpdatesCount().set(pendingUpdateCount)
        if (pendingUpdateCount == 0) {
            ExtensionUpdateNotifier(context).dismiss()
        }
    }

    /**
     * Extensions are loaded in the background, and [stateIn] would replay the empty list it was
     * seeded with at construction, so this only starts emitting once that finished.
     */
    private fun <T : Extension> StateFlow<Map<String, T>>.mapExtensionsOnceInitialized(): Flow<List<T>> {
        return onStart { isInitialized.first { it } }.map { it.values.toList() }
    }
}

internal fun changedExtensionPackages(
    known: Map<String, ExtensionLoader.PackageStamp>,
    discovered: Map<String, ExtensionLoader.PackageStamp>,
    queried: Set<String>? = null,
    retry: (String) -> Boolean = { false },
): Set<String> {
    val candidates = queried ?: (known.keys + discovered.keys)
    return candidates.filterTo(mutableSetOf()) { name ->
        known[name] != discovered[name] || (name in discovered && retry(name))
    }
}

internal fun Extension.Installed.withListing(listing: Extension.Available?, redundant: Boolean): Extension.Installed {
    val match = listing?.takeIf { it.installPackageName == pkgName }
        ?: return copy(hasUpdate = false, repoUrl = null, isRedundant = redundant)
    val update = !redundant && (match.versionCode > versionCode || match.libVersion > libVersion)
    return copy(hasUpdate = update, repoUrl = match.repoUrl, isRedundant = redundant, isObsolete = false)
}
