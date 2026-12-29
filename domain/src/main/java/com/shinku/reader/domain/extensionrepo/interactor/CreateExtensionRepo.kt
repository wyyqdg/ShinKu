package com.shinku.reader.domain.extensionrepo.interactor

import com.shinku.reader.core.common.util.system.logcat
import com.shinku.reader.domain.extensionrepo.exception.SaveExtensionRepoException
import com.shinku.reader.domain.extensionrepo.model.ExtensionRepo
import com.shinku.reader.domain.extensionrepo.model.ExtensionRepoAddress
import com.shinku.reader.domain.extensionrepo.repository.ExtensionRepoRepository
import com.shinku.reader.domain.extensionrepo.service.ExtensionRepoService
import logcat.LogPriority

class CreateExtensionRepo(
    private val repository: ExtensionRepoRepository,
    private val service: ExtensionRepoService,
) {
    suspend fun await(indexUrl: String): Result {
        val address = ExtensionRepoAddress.parse(indexUrl) ?: return Result.InvalidUrl
        return await(address)
    }

    suspend fun await(address: ExtensionRepoAddress): Result {
        val repo = service.fetchRepoDetails(address.baseUrl, preferProtobuf = address.indexFile == "index.pb")
            ?: return Result.RepoFetchFailed
        return insert(repo)
    }

    private suspend fun insert(repo: ExtensionRepo): Result {
        return try {
            repository.insertRepo(
                repo.baseUrl,
                repo.name,
                repo.shortName,
                repo.website,
                repo.signingKeyFingerprint,
                repo.iconUrl,
            )
            Result.Success
        } catch (e: SaveExtensionRepoException) {
            logcat(LogPriority.WARN, e) { "SQL Conflict attempting to add new repository ${repo.baseUrl}" }
            return handleInsertionError(repo)
        }
    }

    /**
     * Error Handler for insert when there are trying to create new repositories
     *
     * SaveExtensionRepoException doesn't provide constraint info in exceptions.
     * First check if the conflict was on primary key. if so return RepoAlreadyExists
     * Then check if the conflict was on fingerprint. if so Return DuplicateFingerprint
     * If neither are found, there was some other Error, and return Result.Error
     *
     * @param repo Extension Repo holder for passing to DB/Error Dialog
     */
    private suspend fun handleInsertionError(repo: ExtensionRepo): Result {
        val repoExists = repository.getRepo(repo.baseUrl)
        if (repoExists != null) {
            return Result.RepoAlreadyExists
        }
        val matchingFingerprintRepo = repository.getRepoBySigningKeyFingerprint(repo.signingKeyFingerprint)
        if (matchingFingerprintRepo != null) {
            return Result.DuplicateFingerprint(matchingFingerprintRepo, repo)
        }
        return Result.Error
    }

    sealed interface Result {
        data class DuplicateFingerprint(val oldRepo: ExtensionRepo, val newRepo: ExtensionRepo) : Result
        data object InvalidUrl : Result
        data object RepoFetchFailed : Result
        data object RepoAlreadyExists : Result
        data object Success : Result
        data object Error : Result
    }
}
