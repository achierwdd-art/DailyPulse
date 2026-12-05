package io.github.achierwdd.dailypulse.ui.feed

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.achierwdd.dailypulse.DailyPulseApplication
import io.github.achierwdd.dailypulse.data.local.CachedArticle
import io.github.achierwdd.dailypulse.data.local.CachedEdition
import io.github.achierwdd.dailypulse.data.repository.NewsDataSource
import io.github.achierwdd.dailypulse.data.repository.SyncResult
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class ThemeMode {
    SYSTEM,
    LIGHT,
    DARK
}

data class FeedUiState(
    val isInitialLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val isOfflineMode: Boolean = false,
    val availableEditions: List<CachedEdition> = emptyList(),
    val selectedEditionId: String? = null,
    val currentEdition: CachedEdition? = null,
    val articles: List<CachedArticle> = emptyList(),
    val showBookmarksOnly: Boolean = false,
    val bookmarkedCount: Int = 0,
    val errorMessage: String? = null,
    val themeMode: ThemeMode = ThemeMode.SYSTEM
)

private data class ControlState(
    val isInitialLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val isOfflineMode: Boolean = false,
    val selectedEditionId: String? = null,
    val showBookmarksOnly: Boolean = false,
    val errorMessage: String? = null,
    val themeMode: ThemeMode = ThemeMode.SYSTEM
)

@OptIn(ExperimentalCoroutinesApi::class)
class FeedViewModel(
    private val repository: NewsDataSource
) : ViewModel() {

    private val controlState = MutableStateFlow(ControlState())
    private var syncJob: Job? = null

    private val editionsFlow: Flow<List<CachedEdition>> = repository.observeEditions()
    private val bookmarkedCountFlow: Flow<Int> = repository.observeBookmarkedCount()

    private val effectiveEditionIdFlow: Flow<String?> = combine(
        editionsFlow,
        controlState
    ) { editions, ctrl ->
        ctrl.selectedEditionId
            ?: editions.firstOrNull { it.isFullContentLoaded }?.editionId
            ?: editions.firstOrNull()?.editionId
    }

    private val currentEditionFlow: Flow<CachedEdition?> = effectiveEditionIdFlow.flatMapLatest { id ->
        if (id.isNullOrBlank()) flowOf(null) else repository.observeEdition(id)
    }

    private val displayedArticlesFlow: Flow<List<CachedArticle>> = combine(
        effectiveEditionIdFlow,
        controlState
    ) { editionId, ctrl ->
        editionId to ctrl.showBookmarksOnly
    }.flatMapLatest { (editionId, bookmarksOnly) ->
        when {
            bookmarksOnly -> repository.observeBookmarkedArticles()
            !editionId.isNullOrBlank() -> repository.observeArticles(editionId)
            else -> flowOf(emptyList())
        }
    }

    val uiState: StateFlow<FeedUiState> = combine(
        controlState,
        editionsFlow,
        currentEditionFlow,
        displayedArticlesFlow,
        bookmarkedCountFlow
    ) { ctrl, editions, currentEdition, articles, bookmarkedCount ->
        val effectiveId = currentEdition?.editionId ?: ctrl.selectedEditionId
        val stillInitialLoading =
            ctrl.isInitialLoading && currentEdition == null && articles.isEmpty()
        FeedUiState(
            isInitialLoading = stillInitialLoading,
            isRefreshing = ctrl.isRefreshing,
            isOfflineMode = ctrl.isOfflineMode,
            availableEditions = editions,
            selectedEditionId = effectiveId,
            currentEdition = currentEdition,
            articles = articles,
            showBookmarksOnly = ctrl.showBookmarksOnly,
            bookmarkedCount = bookmarkedCount,
            errorMessage = ctrl.errorMessage,
            themeMode = ctrl.themeMode
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = FeedUiState()
    )

    init {
        bootstrap()
    }

    private fun bootstrap() {
        syncJob = viewModelScope.launch {
            val cachedLatestId = repository.getLatestCachedEditionId()
            if (cachedLatestId != null) {
                controlState.update {
                    it.copy(
                        selectedEditionId = it.selectedEditionId ?: cachedLatestId,
                        isInitialLoading = false
                    )
                }
            }
            syncLatestAndArchiveInternal(switchToLatestIfAvailable = cachedLatestId == null)
        }
    }

    fun refresh() {
        if (syncJob?.isActive == true) return

        val state = uiState.value
        val hasContent = state.currentEdition != null || state.articles.isNotEmpty()
        controlState.update {
            it.copy(
                isInitialLoading = !hasContent,
                isRefreshing = hasContent,
                errorMessage = null
            )
        }

        syncJob = viewModelScope.launch {
            val selectedId = state.selectedEditionId
            val latestCachedId = state.availableEditions.firstOrNull()?.editionId
            if (!state.showBookmarksOnly && selectedId != null && selectedId != latestCachedId) {
                val res = repository.loadOrFetchEdition(selectedId, forceRefresh = true)
                applySyncResult(res, switchSelected = false)
            } else {
                syncLatestAndArchiveInternal(switchToLatestIfAvailable = true)
            }
        }
    }

    fun selectEdition(editionId: String) {
        if (editionId.isBlank()) return
        controlState.update {
            it.copy(
                selectedEditionId = editionId,
                showBookmarksOnly = false,
                errorMessage = null
            )
        }

        syncJob?.cancel()
        syncJob = viewModelScope.launch {
            controlState.update { it.copy(isRefreshing = true) }
            val result = repository.loadOrFetchEdition(editionId, forceRefresh = false)
            applySyncResult(result, switchSelected = true)
        }
    }

    fun toggleBookmarksOnly() {
        controlState.update {
            it.copy(showBookmarksOnly = !it.showBookmarksOnly)
        }
    }

    fun onMarkArticleRead(articleId: String) {
        viewModelScope.launch {
            repository.markArticleRead(articleId)
        }
    }

    fun onToggleBookmark(articleId: String) {
        viewModelScope.launch {
            repository.toggleBookmark(articleId)
        }
    }

    fun dismissError() {
        controlState.update { it.copy(errorMessage = null) }
    }

    fun cycleThemeMode() {
        controlState.update { state ->
            val next = when (state.themeMode) {
                ThemeMode.SYSTEM -> ThemeMode.LIGHT
                ThemeMode.LIGHT -> ThemeMode.DARK
                ThemeMode.DARK -> ThemeMode.SYSTEM
            }
            state.copy(themeMode = next)
        }
    }

    private suspend fun syncLatestAndArchiveInternal(switchToLatestIfAvailable: Boolean) {
        val latestResult = repository.syncLatestEdition()
        applySyncResult(latestResult, switchSelected = switchToLatestIfAvailable)
        // 后台同步历史月份归档索引，失败时静默保留现有本地缓存列表
        if (latestResult !is SyncResult.Error || !latestResult.isNetworkError) {
            repository.syncArchiveIndex()
        }
    }

    private fun applySyncResult(result: SyncResult, switchSelected: Boolean) {
        when (result) {
            is SyncResult.Updated -> {
                controlState.update { state ->
                    state.copy(
                        isInitialLoading = false,
                        isRefreshing = false,
                        isOfflineMode = false,
                        selectedEditionId = if (switchSelected || state.selectedEditionId == null) {
                            result.editionId
                        } else {
                            state.selectedEditionId
                        },
                        errorMessage = null
                    )
                }
            }

            is SyncResult.UpToDate -> {
                controlState.update { state ->
                    state.copy(
                        isInitialLoading = false,
                        isRefreshing = false,
                        isOfflineMode = false,
                        selectedEditionId = if (switchSelected || state.selectedEditionId == null) {
                            result.editionId
                        } else {
                            state.selectedEditionId
                        },
                        errorMessage = null
                    )
                }
            }

            is SyncResult.Error -> {
                controlState.update { state ->
                    state.copy(
                        isInitialLoading = false,
                        isRefreshing = false,
                        isOfflineMode = result.isNetworkError,
                        errorMessage = result.message
                    )
                }
            }
        }
    }

    companion object {
        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY]
                    as DailyPulseApplication
                FeedViewModel(repository = app.container.newsRepository)
            }
        }
    }
}
