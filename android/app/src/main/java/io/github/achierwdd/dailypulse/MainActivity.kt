package io.github.achierwdd.dailypulse

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.achierwdd.dailypulse.ui.feed.FeedScreen
import io.github.achierwdd.dailypulse.ui.feed.FeedViewModel
import io.github.achierwdd.dailypulse.ui.feed.ThemeMode
import io.github.achierwdd.dailypulse.ui.theme.DailyPulseTheme
import io.github.achierwdd.dailypulse.ui.util.LinkOpener

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        setContent {
            val viewModel: FeedViewModel = viewModel(factory = FeedViewModel.Factory)
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()
            val systemDark = isSystemInDarkTheme()
            val useDark = when (uiState.themeMode) {
                ThemeMode.SYSTEM -> systemDark
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }

            LaunchedEffect(useDark) {
                val transparent = Color.Transparent.toArgb()
                if (useDark) {
                    enableEdgeToEdge(
                        statusBarStyle = SystemBarStyle.dark(transparent),
                        navigationBarStyle = SystemBarStyle.dark(transparent)
                    )
                } else {
                    enableEdgeToEdge(
                        statusBarStyle = SystemBarStyle.light(transparent, transparent),
                        navigationBarStyle = SystemBarStyle.light(transparent, transparent)
                    )
                }
            }

            val context = LocalContext.current
            DailyPulseTheme(themeMode = uiState.themeMode) {
                FeedScreen(
                    uiState = uiState,
                    onRefresh = viewModel::refresh,
                    onSelectEdition = viewModel::selectEdition,
                    onToggleBookmarksOnly = viewModel::toggleBookmarksOnly,
                    onMarkArticleRead = viewModel::onMarkArticleRead,
                    onToggleBookmark = viewModel::onToggleBookmark,
                    onDismissError = viewModel::dismissError,
                    onCycleTheme = viewModel::cycleThemeMode,
                    onOpenArticleUrl = { url -> LinkOpener.openArticleUrl(context, url) }
                )
            }
        }
    }
}
