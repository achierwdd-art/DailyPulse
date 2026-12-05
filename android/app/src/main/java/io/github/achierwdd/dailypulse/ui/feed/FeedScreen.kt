package io.github.achierwdd.dailypulse.ui.feed

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.achierwdd.dailypulse.R
import io.github.achierwdd.dailypulse.data.local.CachedArticle
import io.github.achierwdd.dailypulse.data.local.CachedEdition
import io.github.achierwdd.dailypulse.data.model.CategoryLabels
import io.github.achierwdd.dailypulse.ui.util.TimeFormatter

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FeedScreen(
    uiState: FeedUiState,
    onRefresh: () -> Unit,
    onSelectEdition: (String) -> Unit,
    onToggleBookmarksOnly: () -> Unit,
    onMarkArticleRead: (String) -> Unit,
    onToggleBookmark: (String) -> Unit,
    onDismissError: () -> Unit,
    onCycleTheme: () -> Unit,
    onOpenArticleUrl: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            Column {
                TopAppBar(
                    title = {
                        Column {
                            Text(
                                text = "DailyPulse",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            val subtitle = when {
                                uiState.showBookmarksOnly ->
                                    "离线收藏夹 · 共 ${uiState.articles.size} 条"
                                uiState.currentEdition != null -> {
                                    val offlineTag = if (uiState.isOfflineMode) " · 离线缓存" else ""
                                    "${uiState.currentEdition.date} · 共 ${uiState.articles.size} 条精选$offlineTag"
                                }
                                else -> "全球 AI 与科技每日简报"
                            }
                            Text(
                                text = subtitle,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    },
                    actions = {
                        IconButton(
                            onClick = onCycleTheme,
                            modifier = Modifier.testTag("theme_toggle_button")
                        ) {
                            val (iconRes, desc) = when (uiState.themeMode) {
                                ThemeMode.SYSTEM -> R.drawable.ic_theme_auto to "当前主题：跟随系统（点击切换浅色）"
                                ThemeMode.LIGHT -> R.drawable.ic_light_mode to "当前主题：浅色模式（点击切换深色）"
                                ThemeMode.DARK -> R.drawable.ic_dark_mode to "当前主题：深色模式（点击切换跟随系统）"
                            }
                            Icon(painter = painterResource(id = iconRes), contentDescription = desc)
                        }
                        IconButton(
                            onClick = onRefresh,
                            enabled = !uiState.isInitialLoading && !uiState.isRefreshing,
                            modifier = Modifier.testTag("refresh_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = "手动刷新日报"
                            )
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surface,
                        titleContentColor = MaterialTheme.colorScheme.onSurface
                    )
                )

                if (uiState.availableEditions.isNotEmpty() || uiState.bookmarkedCount > 0) {
                    ArchiveAndBookmarkStrip(
                        editions = uiState.availableEditions,
                        selectedEditionId = uiState.selectedEditionId,
                        showBookmarksOnly = uiState.showBookmarksOnly,
                        bookmarkedCount = uiState.bookmarkedCount,
                        onSelectEdition = onSelectEdition,
                        onToggleBookmarksOnly = onToggleBookmarksOnly
                    )
                }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            when {
                uiState.isInitialLoading && uiState.currentEdition == null && uiState.articles.isEmpty() -> {
                    LoadingStateView()
                }

                !uiState.showBookmarksOnly &&
                    uiState.errorMessage != null &&
                    uiState.currentEdition == null &&
                    uiState.articles.isEmpty() -> {
                    FullErrorStateView(
                        message = uiState.errorMessage,
                        onRetry = onRefresh
                    )
                }

                else -> {
                    PullToRefreshBox(
                        isRefreshing = uiState.isRefreshing,
                        onRefresh = onRefresh,
                        modifier = Modifier.fillMaxSize()
                    ) {
                        EditionFeedContent(
                            uiState = uiState,
                            onRetry = onRefresh,
                            onDismissError = onDismissError,
                            onToggleBookmark = onToggleBookmark,
                            onOpenArticle = { article ->
                                onMarkArticleRead(article.articleId)
                                onOpenArticleUrl(article.sourceUrl)
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ArchiveAndBookmarkStrip(
    editions: List<CachedEdition>,
    selectedEditionId: String?,
    showBookmarksOnly: Boolean,
    bookmarkedCount: Int,
    onSelectEdition: (String) -> Unit,
    onToggleBookmarksOnly: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 1.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                item(key = "bookmarks_filter_chip") {
                    FilterChip(
                        selected = showBookmarksOnly,
                        onClick = onToggleBookmarksOnly,
                        label = {
                            Text(
                                text = "收藏 ($bookmarkedCount)",
                                style = MaterialTheme.typography.labelMedium
                            )
                        },
                        leadingIcon = {
                            Icon(
                                painter = painterResource(
                                    id = if (showBookmarksOnly) R.drawable.ic_bookmark else R.drawable.ic_bookmark_border
                                ),
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    )
                }

                items(
                    items = editions,
                    key = { it.editionId }
                ) { edition ->
                    val isSelected = !showBookmarksOnly && edition.editionId == selectedEditionId
                    val suffix = if (edition.isFullContentLoaded) " · 已缓存" else ""
                    FilterChip(
                        selected = isSelected,
                        onClick = { onSelectEdition(edition.editionId) },
                        label = {
                            Text(
                                text = "${edition.date}$suffix",
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                    )
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
    }
}

@Composable
private fun LoadingStateView() {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        CircularProgressIndicator()
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = "正在同步最新一期全球科技简报…",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun FullErrorStateView(
    message: String,
    onRetry: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Card(
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.errorContainer
            ),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "无法加载最新日报",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onErrorContainer
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onErrorContainer
                )
                Spacer(modifier = Modifier.height(16.dp))
                Button(onClick = onRetry) {
                    Text(text = "重新加载")
                }
            }
        }
    }
}

@Composable
private fun EditionFeedContent(
    uiState: FeedUiState,
    onRetry: () -> Unit,
    onDismissError: () -> Unit,
    onToggleBookmark: (String) -> Unit,
    onOpenArticle: (CachedArticle) -> Unit
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("article_list"),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (uiState.isOfflineMode || uiState.errorMessage != null) {
            item(key = "status_banner") {
                StatusBannerCard(
                    isOffline = uiState.isOfflineMode,
                    message = uiState.errorMessage ?: "当前处于离线模式，正在阅读本地缓存内容。",
                    onRetry = onRetry,
                    onDismiss = onDismissError
                )
            }
        }

        if (!uiState.showBookmarksOnly && uiState.currentEdition != null) {
            item(key = "edition_overview_${uiState.currentEdition.editionId}") {
                EditionOverviewCard(edition = uiState.currentEdition)
            }
        }

        if (uiState.articles.isEmpty()) {
            item(key = "empty_list_placeholder") {
                EmptyStateCard(
                    showBookmarksOnly = uiState.showBookmarksOnly,
                    isFullLoaded = uiState.currentEdition?.isFullContentLoaded ?: false,
                    onRetry = onRetry
                )
            }
        } else {
            items(
                items = uiState.articles,
                key = { article -> "${article.editionId}_${article.articleId}" }
            ) { article ->
                ArticleItemCard(
                    article = article,
                    showEditionTag = uiState.showBookmarksOnly,
                    onToggleBookmark = { onToggleBookmark(article.articleId) },
                    onOpenArticle = { onOpenArticle(article) }
                )
            }
        }
    }
}

@Composable
private fun StatusBannerCard(
    isOffline: Boolean,
    message: String,
    onRetry: () -> Unit,
    onDismiss: () -> Unit
) {
    val containerColor = if (isOffline) {
        MaterialTheme.colorScheme.secondaryContainer
    } else {
        MaterialTheme.colorScheme.errorContainer
    }
    val contentColor = if (isOffline) {
        MaterialTheme.colorScheme.onSecondaryContainer
    } else {
        MaterialTheme.colorScheme.onErrorContainer
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = containerColor),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (isOffline) {
                    Icon(
                        painter = painterResource(id = R.drawable.ic_cloud_off),
                        contentDescription = "离线状态",
                        tint = contentColor,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                }
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = contentColor
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                TextButton(onClick = onDismiss) {
                    Text("忽略", color = contentColor)
                }
                TextButton(onClick = onRetry) {
                    Text("重试", color = contentColor)
                }
            }
        }
    }
}

@Composable
private fun EmptyStateCard(
    showBookmarksOnly: Boolean,
    isFullLoaded: Boolean,
    onRetry: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            val title = when {
                showBookmarksOnly -> "暂无收藏文章"
                !isFullLoaded -> "该历史期日报尚未离线缓存"
                else -> "当前暂无可展示的文章"
            }
            val desc = when {
                showBookmarksOnly -> "点击任意新闻卡片右上角的书签按钮，即可永久保存到本地收藏夹。"
                !isFullLoaded -> "请连接网络后点击重试，将该期历史日报完整下载至本地。"
                else -> "请尝试下拉刷新获取最新数据。"
            }
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = desc,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (!showBookmarksOnly) {
                Spacer(modifier = Modifier.height(12.dp))
                Button(onClick = onRetry) {
                    Text("重新下载")
                }
            }
        }
    }
}

@Composable
private fun EditionOverviewCard(edition: CachedEdition) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.primary,
                    shape = RoundedCornerShape(6.dp)
                ) {
                    Text(
                        text = "${edition.date} 日报",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }

                val updatedText = TimeFormatter.formatUtcIso(edition.generatedAt)
                if (updatedText.isNotEmpty()) {
                    Text(
                        text = "更新于 $updatedText",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (edition.headlinePreview.isNotBlank()) {
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = edition.headlinePreview,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }

            if (edition.dailyOverview.isNotBlank()) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "今日总览",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = edition.dailyOverview,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }
    }
}

@Composable
private fun ArticleItemCard(
    article: CachedArticle,
    showEditionTag: Boolean,
    onToggleBookmark: () -> Unit,
    onOpenArticle: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        shape = RoundedCornerShape(6.dp)
                    ) {
                        Text(
                            text = CategoryLabels.displayName(article.category),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }

                    if (showEditionTag) {
                        Surface(
                            color = MaterialTheme.colorScheme.primaryContainer,
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Text(
                                text = article.editionId,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp)
                            )
                        }
                    }

                    if (article.isRead) {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Text(
                                text = "已读",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp)
                            )
                        }
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    val pubTime = TimeFormatter.formatUtcIso(article.publishedAt)
                    Text(
                        text = pubTime,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    IconButton(
                        onClick = onToggleBookmark,
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            painter = painterResource(
                                id = if (article.isBookmarked) R.drawable.ic_bookmark else R.drawable.ic_bookmark_border
                            ),
                            contentDescription = if (article.isBookmarked) "取消收藏" else "收藏文章",
                            tint = if (article.isBookmarked) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            val titleColor = if (article.isRead) {
                MaterialTheme.colorScheme.onSurfaceVariant
            } else {
                MaterialTheme.colorScheme.onSurface
            }

            Text(
                text = article.titleZh.ifBlank { article.titleOriginal },
                style = MaterialTheme.typography.titleMedium,
                color = titleColor,
                modifier = Modifier.clickable(onClick = onOpenArticle)
            )

            if (article.titleOriginal.isNotBlank() && article.titleOriginal != article.titleZh) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = article.titleOriginal,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = article.summaryZh,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface
            )

            Spacer(modifier = Modifier.height(12.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Spacer(modifier = Modifier.height(6.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "来源：${article.sourceName}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )

                TextButton(
                    onClick = onOpenArticle,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = "阅读原文",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.size(4.dp))
                    Icon(
                        painter = painterResource(id = R.drawable.ic_open_in_new),
                        contentDescription = null,
                        modifier = Modifier.size(15.dp)
                    )
                }
            }
        }
    }
}
