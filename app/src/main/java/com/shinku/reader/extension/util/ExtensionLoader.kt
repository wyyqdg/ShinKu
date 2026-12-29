package com.shinku.reader.extension.util

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.pm.PackageInfoCompat
import com.shinku.reader.core.common.i18n.stringResource
import com.shinku.reader.core.common.util.system.logcat
import com.shinku.reader.domain.diagnostics.ExtensionLoadFailureReason
import com.shinku.reader.domain.extension.interactor.TrustExtension
import com.shinku.reader.domain.source.service.SourcePreferences
import com.shinku.reader.extension.model.Extension
import com.shinku.reader.extension.model.LoadResult
import com.shinku.reader.i18n.MR
import com.shinku.reader.util.lang.Hash
import com.shinku.reader.util.storage.copyAndSetReadOnlyTo
import com.shinku.reader.util.system.ChildFirstPathClassLoader
import eu.kanade.tachiyomi.source.CatalogueSource
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.SourceFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import logcat.LogPriority
import uy.kohesive.injekt.injectLazy
import java.io.File
import java.io.IOException

/**
 * Class that handles the loading of the extensions. Supports two kinds of extensions:
 *
 * 1. Shared extension: This extension is installed to the system with package
 * installer, so other variants of Tachiyomi and its forks can also use this extension.
 *
 * 2. Private extension: This extension is put inside private data directory of the
 * running app, so this extension can only be used by the running app and not shared
 * with other apps.
 *
 * When both kinds of extensions are installed with a same package name, shared
 * extension will be used unless the version codes are different. In that case the
 * one with higher version code will be used.
 */
internal object ExtensionLoader {

    private val preferences: SourcePreferences by injectLazy()
    private val trustExtension: TrustExtension by injectLazy()

    private const val EXTENSION_FEATURE = "tachiyomi.extension"
    private const val METADATA_SOURCE_CLASS = "tachiyomi.extension.class"
    private const val METADATA_SOURCE_FACTORY = "tachiyomi.extension.factory"
    private const val METADATA_NSFW = "tachiyomi.extension.nsfw"
    const val LIB_VERSION_MIN = 1.4
    const val LIB_VERSION_MAX = 1.6

    @Suppress("DEPRECATION")
    private val PACKAGE_FLAGS = PackageManager.GET_CONFIGURATIONS or
        PackageManager.GET_META_DATA or
        PackageManager.GET_SIGNATURES or
        (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) PackageManager.GET_SIGNING_CERTIFICATES else 0)

    private const val PRIVATE_EXTENSION_EXTENSION = "ext"

    private fun getPrivateExtensionDir(context: Context) = File(context.filesDir, "exts")

    fun installPrivateExtensionFile(context: Context, file: File): Boolean {
        val extension = context.packageManager.getPackageArchiveInfo(file.absolutePath, PACKAGE_FLAGS)
            ?.takeIf { isPackageAnExtension(it) } ?: return false
        val currentExtension = getExtensionPackageInfoFromPkgName(context, extension.packageName)

        if (currentExtension != null) {
            if (PackageInfoCompat.getLongVersionCode(extension) <
                PackageInfoCompat.getLongVersionCode(currentExtension)
            ) {
                logcat(LogPriority.ERROR) { "Installed extension version is higher. Downgrading is not allowed." }
                return false
            }

            val extensionSignatures = getSignatures(extension)
            if (extensionSignatures.isNullOrEmpty()) {
                logcat(LogPriority.ERROR) { "Extension to be installed is not signed." }
                return false
            }

            val currentSignatures = getSignatures(currentExtension)
            if (currentSignatures.isNullOrEmpty() || !extensionSignatures.containsAll(currentSignatures)) {
                logcat(LogPriority.ERROR) { "Installed extension signature is not matched." }
                return false
            }
        }

        val target = File(getPrivateExtensionDir(context), "${extension.packageName}-${PackageInfoCompat.getLongVersionCode(extension)}.$PRIVATE_EXTENSION_EXTENSION")
        val staged = File(target.parentFile, "${target.name}.part")
        return try {
            file.copyAndSetReadOnlyTo(staged, overwrite = true)
            if (!staged.renameTo(target)) throw IOException("Unable to replace ${target.name}")
            getPrivateExtensionDir(context).listFiles()
                ?.filter { it != target && (it.name == "${extension.packageName}.$PRIVATE_EXTENSION_EXTENSION" || (it.name.startsWith("${extension.packageName}-") && it.name.endsWith(".$PRIVATE_EXTENSION_EXTENSION"))) }
                ?.forEach { it.delete() }
            if (currentExtension != null) {
                ExtensionInstallReceiver.notifyReplaced(context, extension.packageName)
            } else {
                ExtensionInstallReceiver.notifyAdded(context, extension.packageName)
            }
            true
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e) { "Failed to copy extension file." }
            target.delete()
            false
        } finally {
            staged.delete()
        }
    }

    fun uninstallPrivateExtension(context: Context, pkgName: String) {
        getPrivateExtensionDir(context).listFiles()
            ?.filter { it.name == "$pkgName.$PRIVATE_EXTENSION_EXTENSION" || (it.name.startsWith("$pkgName-") && it.name.endsWith(".$PRIVATE_EXTENSION_EXTENSION")) }
            ?.forEach { it.delete() }
    }

    /**
     * Return a list of all the available extensions initialized concurrently.
     *
     * @param context The application context.
     */
    fun loadExtensions(context: Context): List<LoadResult> = runBlocking(Dispatchers.IO) {
        loadDiscoveredExtensions(context, discoverExtensions(context).values)
    }

    fun discoverExtensions(context: Context): Map<String, ExtensionInfo> {
        val pkgManager = context.packageManager

        val installedPkgs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pkgManager.getInstalledPackages(PackageManager.PackageInfoFlags.of(PACKAGE_FLAGS.toLong()))
        } else {
            pkgManager.getInstalledPackages(PACKAGE_FLAGS)
        }

        val packages = installedPkgs
            .asSequence()
            .filter { isPackageAnExtension(it) }
            .associateTo(mutableMapOf()) { it.packageName to ExtensionInfo(packageInfo = it, isShared = true) }

        for ((name, extension) in privateExtensions(context)) {
            packages[name] = selectExtensionPackage(packages[name], extension) ?: extension
        }
        return packages
    }

    suspend fun loadDiscoveredExtensions(context: Context, packages: Collection<ExtensionInfo>): List<LoadResult> = coroutineScope {
        packages.map { info ->
            async(Dispatchers.IO) {
                try {
                    loadExtension(context, info)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Throwable) {
                    if (failure is VirtualMachineError || failure is ThreadDeath) throw failure
                    LoadResult.Error(pkgName = info.packageInfo.packageName, detail = failure.message)
                }
            }
        }.awaitAll()
    }

    /**
     * Attempts to load an extension from the given package name. It checks if the extension
     * contains the required feature flag before trying to load it.
     */
    suspend fun loadExtensionFromPkgName(context: Context, pkgName: String): LoadResult {
        val extensionPackage = getExtensionInfoFromPkgName(context, pkgName)
        if (extensionPackage == null) {
            logcat(LogPriority.ERROR) { "Extension package is not found ($pkgName)" }
            return LoadResult.Error(
                pkgName = pkgName,
                reason = ExtensionLoadFailureReason.MISSING_PACKAGE,
                detail = context.stringResource(MR.strings.shinku_ext_package_missing),
            )
        }
        return loadExtension(context, extensionPackage)
    }

    fun getExtensionPackageInfoFromPkgName(context: Context, pkgName: String): PackageInfo? {
        return getExtensionInfoFromPkgName(context, pkgName)?.packageInfo
    }

    private fun privateExtensions(context: Context, packageName: String? = null): Map<String, ExtensionInfo> {
        val candidates = getPrivateExtensionDir(context).listFiles().orEmpty()
        val packages = mutableMapOf<String, ExtensionInfo>()
        for (file in candidates) {
            if (!file.isFile || file.extension != PRIVATE_EXTENSION_EXTENSION) continue
            if (packageName != null && file.nameWithoutExtension != packageName && !file.name.startsWith("$packageName-")) continue
            val info = try {
                if (file.canWrite()) file.setReadOnly()
                context.packageManager.getPackageArchiveInfo(file.absolutePath, PACKAGE_FLAGS) ?: continue
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: RuntimeException) {
                logcat(LogPriority.WARN, failure) { "Could not read one private extension archive" }
                continue
            }
            if (packageName != null && info.packageName != packageName) continue
            if (!isPackageAnExtension(info)) continue
            val applicationInfo = info.applicationInfo ?: continue
            applicationInfo.fixBasePaths(file.absolutePath)
            val extension = ExtensionInfo(info, isShared = false)
            val previous = packages[info.packageName]
            if (previous == null || extension.stamp().isPreferredPrivateCopyTo(previous.stamp())) {
                packages[info.packageName] = extension
            }
        }
        return packages
    }

    fun getExtensionInfoFromPkgName(context: Context, pkgName: String): ExtensionInfo? {
        val privatePkg = privateExtensions(context, pkgName)[pkgName]

        val sharedPkg = try {
            context.packageManager.getPackageInfo(pkgName, PACKAGE_FLAGS)
                .takeIf { isPackageAnExtension(it) }
                ?.let {
                    ExtensionInfo(
                        packageInfo = it,
                        isShared = true,
                    )
                }
        } catch (error: PackageManager.NameNotFoundException) {
            null
        }

        return selectExtensionPackage(sharedPkg, privatePkg)
    }

    /**
     * Loads an extension
     *
     * @param context The application context.
     * @param extensionInfo The extension to load.
     */
    private suspend fun loadExtension(context: Context, extensionInfo: ExtensionInfo): LoadResult {
        val pkgManager = context.packageManager
        val pkgInfo = extensionInfo.packageInfo
        val appInfo = pkgInfo.applicationInfo!!
        val pkgName = pkgInfo.packageName

        val label = pkgManager.getApplicationLabel(appInfo).toString()
        val extName = label
            .substringAfter("ShinKu: ")
            .substringAfter("Mihon: ")
            .substringAfter("Tachiyomi: ")
            .substringAfter("tachiyomi:")
            .substringAfter("extension_app")
            .trim()
        val versionName = pkgInfo.versionName
        val versionCode = PackageInfoCompat.getLongVersionCode(pkgInfo)

        if (versionName.isNullOrEmpty()) {
            logcat(LogPriority.WARN) { "Missing versionName for extension $extName" }
            return LoadResult.Error(
                pkgName = pkgName,
                name = extName,
                reason = ExtensionLoadFailureReason.MISSING_VERSION,
                detail = context.stringResource(MR.strings.shinku_ext_version_missing),
            )
        }

        // Validate lib version
        val libVersion = versionName.substringBeforeLast('.').toDoubleOrNull()
        if (libVersion == null || libVersion < LIB_VERSION_MIN || libVersion > LIB_VERSION_MAX) {
            logcat(LogPriority.WARN) {
                "Lib version is $libVersion, while only versions " +
                    "$LIB_VERSION_MIN to $LIB_VERSION_MAX are allowed"
            }
            return LoadResult.Error(
                pkgName = pkgName,
                name = extName,
                reason = ExtensionLoadFailureReason.INCOMPATIBLE_LIB,
                detail = context.stringResource(
                    MR.strings.shinku_ext_api_range,
                    libVersion?.toString() ?: versionName,
                    LIB_VERSION_MIN.toString(),
                    LIB_VERSION_MAX.toString(),
                ),
            )
        }

        val signatures = getSignatures(pkgInfo)
        if (signatures.isNullOrEmpty()) {
            logcat(LogPriority.WARN) { "Package $pkgName isn't signed" }
            return LoadResult.Error(
                pkgName = pkgName,
                name = extName,
                reason = ExtensionLoadFailureReason.UNSIGNED,
                detail = context.stringResource(MR.strings.shinku_ext_unsigned_apk),
            )
        } else if (!trustExtension.isTrusted(pkgInfo, signatures)) {
            val extension = Extension.Untrusted(
                extName,
                pkgName,
                versionName,
                versionCode,
                libVersion,
                signatures.last(),
            )
            logcat(LogPriority.WARN) { "Extension $pkgName isn't trusted" }
            return LoadResult.Untrusted(extension)
        }

        val isNsfw = appInfo.metaData?.getInt(METADATA_NSFW) == 1
        if (isNsfw && !preferences.showNsfwSource().get()) {
            logcat(LogPriority.WARN) { "NSFW extension $pkgName not allowed" }
            return LoadResult.Error(
                pkgName = pkgName,
                name = extName,
                reason = ExtensionLoadFailureReason.NSFW_DISABLED,
                detail = context.stringResource(MR.strings.shinku_ext_disabled_adult),
            )
        }

        val classLoader = try {
            ChildFirstPathClassLoader(appInfo.sourceDir, null, context.classLoader)
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e) { "Extension load error: $extName ($pkgName)" }
            return LoadResult.Error(
                pkgName = pkgName,
                name = extName,
                reason = ExtensionLoadFailureReason.CLASSLOADER_ERROR,
                detail = e.message ?: e::class.simpleName,
            )
        }

        val sourceClassMetadata = appInfo.metaData?.getString(METADATA_SOURCE_CLASS)
        if (sourceClassMetadata.isNullOrBlank()) {
            return LoadResult.Error(
                pkgName = pkgName,
                name = extName,
                reason = ExtensionLoadFailureReason.INSTANTIATION_ERROR,
                detail = context.stringResource(MR.strings.shinku_ext_missing_metadata, METADATA_SOURCE_CLASS),
            )
        }

        val sources = sourceClassMetadata
            .split(";")
            .map {
                val sourceClass = it.trim()
                if (sourceClass.startsWith(".")) {
                    pkgInfo.packageName + sourceClass
                } else {
                    sourceClass
                }
            }
            .flatMap {
                try {
                    when (val obj = Class.forName(it, false, classLoader).getDeclaredConstructor().newInstance()) {
                        is Source -> listOf(obj)
                        is SourceFactory -> obj.createSources()
                        else -> throw IllegalArgumentException(
                            context.stringResource(MR.strings.shinku_ext_invalid_source_type, obj.javaClass.name),
                        )
                    }
                } catch (e: Throwable) {
                    logcat(LogPriority.ERROR, e) { "Extension load error: $extName ($it)" }
                    return LoadResult.Error(
                        pkgName = pkgName,
                        name = extName,
                        reason = ExtensionLoadFailureReason.INSTANTIATION_ERROR,
                        detail = e.message?.takeIf { message -> message.isNotBlank() }
                            ?: context.stringResource(MR.strings.shinku_ext_init_failed, it),
                    )
                }
            }

        val langs = sources.filterIsInstance<CatalogueSource>()
            .map { it.lang }
            .toSet()
        val lang = when (langs.size) {
            0 -> ""
            1 -> langs.first()
            else -> "all"
        }

        val extension = Extension.Installed(
            name = extName,
            pkgName = pkgName,
            versionName = versionName,
            versionCode = versionCode,
            libVersion = libVersion,
            lang = lang,
            isNsfw = isNsfw,
            sources = sources,
            pkgFactory = appInfo.metaData?.getString(METADATA_SOURCE_FACTORY),
            icon = appInfo.loadIcon(pkgManager),
            isShared = extensionInfo.isShared,
        )
        return LoadResult.Success(extension)
    }

    /**
     * Choose which extension package to use based on version code
     *
     * @param shared extension installed to system
     * @param private extension installed to data directory
     */
    private fun selectExtensionPackage(shared: ExtensionInfo?, private: ExtensionInfo?): ExtensionInfo? {
        when {
            private == null && shared != null -> return shared
            shared == null && private != null -> return private
            shared == null && private == null -> return null
        }

        return if (PackageInfoCompat.getLongVersionCode(shared!!.packageInfo) >=
            PackageInfoCompat.getLongVersionCode(private!!.packageInfo)
        ) {
            shared
        } else {
            private
        }
    }

    /**
     * Returns true if the given package is an extension.
     *
     * @param pkgInfo The package info of the application.
     */
    private fun isPackageAnExtension(pkgInfo: PackageInfo): Boolean {
        val packageName = pkgInfo.packageName
        if (packageName.isNullOrBlank()) return false
        return pkgInfo.reqFeatures.orEmpty().any { it.name == EXTENSION_FEATURE } ||
            packageName.startsWith("eu.kanade.tachiyomi.extension") ||
            packageName.startsWith("mihon.extension") ||
            pkgInfo.applicationInfo?.metaData?.containsKey(METADATA_SOURCE_CLASS) == true
    }

    /**
     * Returns the signatures of the package or null if it's not signed.
     *
     * @param pkgInfo The package info of the application.
     * @return List SHA256 digest of the signatures
     */
    private fun getSignatures(pkgInfo: PackageInfo): List<String>? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val signingInfo = pkgInfo.signingInfo ?: return null
            if (signingInfo.hasMultipleSigners()) {
                signingInfo.apkContentsSigners
            } else {
                signingInfo.signingCertificateHistory
            }
        } else {
            @Suppress("DEPRECATION")
            pkgInfo.signatures
        }
            ?.map { Hash.sha256(it.toByteArray()) }
            ?.toList()
    }

    /**
     * On Android 13+ the ApplicationInfo generated by getPackageArchiveInfo doesn't
     * have sourceDir which breaks assets loading (used for getting icon here).
     */
    private fun ApplicationInfo.fixBasePaths(apkPath: String) {
        if (sourceDir == null) {
            sourceDir = apkPath
        }
        if (publicSourceDir == null) {
            publicSourceDir = apkPath
        }
    }

    data class ExtensionInfo(
        val packageInfo: PackageInfo,
        val isShared: Boolean,
    ) {
        fun stamp(): PackageStamp {
            val path = packageInfo.applicationInfo?.sourceDir.orEmpty()
            return PackageStamp(
                PackageInfoCompat.getLongVersionCode(packageInfo),
                isShared,
                if (isShared) packageInfo.lastUpdateTime else File(path).lastModified(),
                path,
            )
        }
    }

    data class PackageStamp(val version: Long, val shared: Boolean, val updated: Long, val path: String) {
        internal fun isPreferredPrivateCopyTo(other: PackageStamp): Boolean =
            compareValuesBy(this, other, PackageStamp::version, PackageStamp::updated, PackageStamp::path) > 0
    }
}
