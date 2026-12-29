package com.shinku.reader.presentation.more.settings.screen.browse

import androidx.compose.runtime.Immutable
import cafe.adriel.voyager.core.model.StateScreenModel
import cafe.adriel.voyager.core.model.screenModelScope
import com.shinku.reader.core.common.preference.PreferenceStore
import com.shinku.reader.core.common.util.lang.launchIO
import com.shinku.reader.data.diagnostics.DiagnosticsStore
import com.shinku.reader.domain.diagnostics.DiagnosticCheckStatus
import com.shinku.reader.domain.extensionrepo.interactor.CreateExtensionRepo
import com.shinku.reader.domain.extensionrepo.interactor.DeleteExtensionRepo
import com.shinku.reader.domain.extensionrepo.interactor.GetExtensionRepo
import com.shinku.reader.domain.extensionrepo.interactor.ReplaceExtensionRepo
import com.shinku.reader.domain.extensionrepo.interactor.UpdateExtensionRepo
import com.shinku.reader.domain.extensionrepo.model.ExtensionRepo
import com.shinku.reader.domain.extensionrepo.model.ExtensionRepoAddress
import com.shinku.reader.domain.source.model.SourceHealthCategory
import com.shinku.reader.extension.ExtensionManager
import com.shinku.reader.extension.api.forgetExtensionIndex
import com.shinku.reader.extension.api.rememberExtensionIndex
import com.shinku.reader.i18n.MR
import dev.icerock.moko.resources.StringResource
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.collections.immutable.ImmutableSet
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.toImmutableMap
import kotlinx.collections.immutable.toImmutableSet
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

class ExtensionReposScreenModel(
    private val getExtensionRepo: GetExtensionRepo = Injekt.get(),
    private val createExtensionRepo: CreateExtensionRepo = Injekt.get(),
    private val deleteExtensionRepo: DeleteExtensionRepo = Injekt.get(),
    private val replaceExtensionRepo: ReplaceExtensionRepo = Injekt.get(),
    private val updateExtensionRepo: UpdateExtensionRepo = Injekt.get(),
    private val extensionManager: ExtensionManager = Injekt.get(),
    private val diagnosticsStore: DiagnosticsStore = Injekt.get(),
    private val preferenceStore: PreferenceStore = Injekt.get(),
) : StateScreenModel<RepoScreenState>(RepoScreenState.Loading) {

    private val _events: Channel<RepoEvent> = Channel(Int.MAX_VALUE)
    val events = _events.receiveAsFlow()

    init {
        screenModelScope.launchIO {
            combine(getExtensionRepo.subscribeAll(), diagnosticsStore.repoHealthChecks) { repos, checks ->
                val failures = checks.filterValues { it.status == DiagnosticCheckStatus.FAILED }
                    .mapValues { (_, check) -> check.category }
                    .toImmutableMap()
                repos.toImmutableSet() to failures
            }.collectLatest { (repos, failures) ->
                mutableState.update { current ->
                    RepoScreenState.Success(
                        repos = repos,
                        dialog = (current as? RepoScreenState.Success)?.dialog,
                        indexFailures = failures,
                    )
                }
            }
        }
    }

    /**
     * Creates and adds a new repo to the database.
     *
     * @param baseUrl The baseUrl of the repo to create.
     */
    fun createRepo(baseUrl: String) {
        screenModelScope.launchIO {
            val address = ExtensionRepoAddress.parse(baseUrl)
            if (address == null) {
                _events.send(RepoEvent.InvalidUrl)
                return@launchIO
            }
            when (val result = createExtensionRepo.await(address)) {
                CreateExtensionRepo.Result.Success -> {
                    preferenceStore.rememberExtensionIndex(address.baseUrl, address.indexFile)
                    refreshExtensionList()
                }
                CreateExtensionRepo.Result.InvalidUrl -> _events.send(RepoEvent.InvalidUrl)
                CreateExtensionRepo.Result.RepoFetchFailed -> _events.send(RepoEvent.RepoFetchFailed)
                CreateExtensionRepo.Result.RepoAlreadyExists -> _events.send(RepoEvent.RepoAlreadyExists)
                is CreateExtensionRepo.Result.DuplicateFingerprint -> {
                    showDialog(RepoDialog.Conflict(result.oldRepo, result.newRepo, address.indexFile))
                }
                CreateExtensionRepo.Result.Error -> _events.send(RepoEvent.SaveFailed)
            }
        }
    }

    fun replaceRepo(conflict: RepoDialog.Conflict) {
        screenModelScope.launchIO {
            replaceExtensionRepo.await(conflict.newRepo)
            preferenceStore.forgetExtensionIndex(conflict.oldRepo.baseUrl)
            preferenceStore.rememberExtensionIndex(conflict.newRepo.baseUrl, conflict.indexFile)
            refreshExtensionList()
        }
    }

    private suspend fun refreshExtensionList() {
        extensionManager.reloadNewlyTrustedExtensions()
        extensionManager.findAvailableExtensions()
    }

    /**
     * Refreshes information for each repository.
     */
    fun refreshRepos() {
        val status = state.value

        if (status is RepoScreenState.Success) {
            screenModelScope.launchIO {
                updateExtensionRepo.awaitAll()
                refreshExtensionList()
            }
        }
    }

    /**
     * Deletes the given repo from the database
     */
    fun deleteRepo(baseUrl: String) {
        screenModelScope.launchIO {
            deleteExtensionRepo.await(baseUrl)
            preferenceStore.forgetExtensionIndex(baseUrl)
            extensionManager.findAvailableExtensions()
        }
    }

    fun showDialog(dialog: RepoDialog) {
        mutableState.update {
            when (it) {
                RepoScreenState.Loading -> it
                is RepoScreenState.Success -> it.copy(dialog = dialog)
            }
        }
    }

    fun dismissDialog() {
        mutableState.update {
            when (it) {
                RepoScreenState.Loading -> it
                is RepoScreenState.Success -> it.copy(dialog = null)
            }
        }
    }
}

sealed class RepoEvent {
    sealed class LocalizedMessage(val stringRes: StringResource) : RepoEvent()
    data object InvalidUrl : LocalizedMessage(MR.strings.invalid_repo_name)
    data object RepoFetchFailed : LocalizedMessage(MR.strings.error_repo_fetch_failed)
    data object RepoAlreadyExists : LocalizedMessage(MR.strings.error_repo_exists)
    data object SaveFailed : LocalizedMessage(MR.strings.shinku_repo_save_failed)
}

sealed class RepoDialog {
    data object Create : RepoDialog()
    data class Delete(val repo: String) : RepoDialog()
    data class Conflict(val oldRepo: ExtensionRepo, val newRepo: ExtensionRepo, val indexFile: String?) : RepoDialog()
    data class Confirm(val url: String) : RepoDialog()
}

sealed class RepoScreenState {

    @Immutable
    data object Loading : RepoScreenState()

    @Immutable
    data class Success(
        val repos: ImmutableSet<ExtensionRepo>,
        val oldRepos: ImmutableSet<String>? = null,
        val dialog: RepoDialog? = null,
        val indexFailures: ImmutableMap<String, SourceHealthCategory> = persistentMapOf(),
    ) : RepoScreenState() {

        val isEmpty: Boolean
            get() = repos.isEmpty()
    }
}
