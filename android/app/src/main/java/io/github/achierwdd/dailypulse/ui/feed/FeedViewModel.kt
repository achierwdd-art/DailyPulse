package io.github.achierwdd.dailypulse.ui.feed

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.achierwdd.dailypulse.DailyPulseApplication
import io.github.achierwdd.dailypulse.data.model.EditionDto
import io.github.achierwdd.dailypulse.data.repository.NewsDataSource
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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
    val edition: EditionDto? = null,
    val errorMessage: String? = null,
    val themeMode: ThemeMode = ThemeMode.SYSTEM
)

class FeedViewModel(
    private val repository: NewsDataSource
) : ViewModel() {

    private val _uiState = MutableStateFlow(FeedUiState())
    val uiState: StateFlow<FeedUiState> = _uiState.asStateFlow()

    private var fetchJob: Job? = null

    init {
        refresh()
    }

    fun refresh() {
        if (fetchJob?.isActive == true) return

        val hasContent = _uiState.value.edition != null
        _uiState.update { state ->
            state.copy(
                isInitialLoading = !hasContent,
                isRefreshing = hasContent,
                errorMessage = null
            )
        }

        fetchJob = viewModelScope.launch {
            val result = repository.loadLatestEdition()
            result.fold(
                onSuccess = { edition ->
                    _uiState.update { state ->
                        state.copy(
                            isInitialLoading = false,
                            isRefreshing = false,
                            edition = edition,
                            errorMessage = null
                        )
                    }
                },
                onFailure = { error ->
                    _uiState.update { state ->
                        state.copy(
                            isInitialLoading = false,
                            isRefreshing = false,
                            errorMessage = error.message ?: "加载日报失败，请稍后重试。"
                        )
                    }
                }
            )
        }
    }

    fun dismissError() {
        _uiState.update { it.copy(errorMessage = null) }
    }

    fun cycleThemeMode() {
        _uiState.update { state ->
            val next = when (state.themeMode) {
                ThemeMode.SYSTEM -> ThemeMode.LIGHT
                ThemeMode.LIGHT -> ThemeMode.DARK
                ThemeMode.DARK -> ThemeMode.SYSTEM
            }
            state.copy(themeMode = next)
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
