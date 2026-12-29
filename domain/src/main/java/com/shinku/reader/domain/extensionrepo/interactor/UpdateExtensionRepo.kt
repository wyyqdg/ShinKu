package com.shinku.reader.domain.extensionrepo.interactor

import com.shinku.reader.domain.extensionrepo.model.ExtensionRepo
import com.shinku.reader.domain.extensionrepo.model.hasPendingSigningKey
import com.shinku.reader.domain.extensionrepo.model.normalizeSigningKeyFingerprint
import com.shinku.reader.domain.extensionrepo.repository.ExtensionRepoRepository
import com.shinku.reader.domain.extensionrepo.service.ExtensionRepoService
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

class UpdateExtensionRepo(
    private val repository: ExtensionRepoRepository,
    private val service: ExtensionRepoService,
) {

    suspend fun awaitAll() = coroutineScope {
        repository.getAll()
            .map { async { await(it) } }
            .awaitAll()
    }

    suspend fun refreshIcon(repo: ExtensionRepo, signingKey: String, iconUrl: String) {
        val expected = normalizeSigningKeyFingerprint(repo.signingKeyFingerprint) ?: return
        if (normalizeSigningKeyFingerprint(signingKey) != expected || iconUrl.isBlank()) return
        val url = iconUrl.trim()
        if (repo.iconUrl != url) {
            repository.updateDetailsIfCurrent(repo, repo.copy(iconUrl = url))
        }
    }

    suspend fun await(repo: ExtensionRepo) {
        if (repo.hasPendingSigningKey) {
            refreshPendingSigningKey(repo)
            return
        }
        val newRepo = service.fetchRepoDetails(repo.baseUrl) ?: return
        if (normalizeSigningKeyFingerprint(repo.signingKeyFingerprint) == newRepo.signingKeyFingerprint) {
            // Keep the stored key for existing repositories, including databases with old key spellings.
            val updated = newRepo.copy(signingKeyFingerprint = repo.signingKeyFingerprint, iconUrl = newRepo.iconUrl ?: repo.iconUrl)
            if (repo != updated) repository.updateDetailsIfCurrent(repo, updated)
        }
    }

    suspend fun refreshPendingSigningKeys(): Boolean {
        var pinnedAny = false
        for (repo in repository.getAll().filter { it.hasPendingSigningKey }) {
            if (refreshPendingSigningKey(repo)) pinnedAny = true
        }
        return pinnedAny
    }

    private suspend fun refreshPendingSigningKey(repo: ExtensionRepo): Boolean {
        if (repo.baseUrl.toHttpUrlOrNull()?.isHttps != true) return false
        val refreshed = service.fetchRepoDetails(repo.baseUrl) ?: return false
        return repository.pinPendingSigningKey(repo, refreshed)
    }
}
