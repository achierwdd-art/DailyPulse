package io.github.achierwdd.dailypulse.data.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

val SchemaV1Json: Json = Json {
    ignoreUnknownKeys = true
    coerceInputValues = true
}

object CategoryLabels {
    private val labels = mapOf(
        "ai" to "人工智能",
        "semiconductor" to "半导体",
        "computing" to "计算机技术",
        "finance" to "金融市场",
        "geopolitics" to "国际政治",
        "science" to "科学前沿"
    )

    fun displayName(categoryId: String): String = labels[categoryId] ?: categoryId
}

@Serializable
data class ManifestDto(
    @SerialName("schema_version") val schemaVersion: Int = 1,
    @SerialName("updated_at") val updatedAt: String = "",
    @SerialName("timezone") val timezone: String = "Asia/Shanghai",
    @SerialName("latest_edition_id") val latestEditionId: String,
    @SerialName("latest_date") val latestDate: String,
    @SerialName("latest_path") val latestPath: String = "latest.json",
    @SerialName("latest_edition_path") val latestEditionPath: String = "",
    @SerialName("latest_archive_month") val latestArchiveMonth: String = "",
    @SerialName("months_index_path") val monthsIndexPath: String = "archive/months.json",
    @SerialName("status_path") val statusPath: String = "status/latest_run.json",
    @SerialName("article_count") val articleCount: Int = 0,
    @SerialName("headline_preview") val headlinePreview: String = "",
    @SerialName("content_sha256") val contentSha256: String = ""
)

@Serializable
data class EditionDto(
    @SerialName("schema_version") val schemaVersion: Int = 1,
    @SerialName("edition_id") val editionId: String,
    @SerialName("date") val date: String,
    @SerialName("timezone") val timezone: String = "Asia/Shanghai",
    @SerialName("generated_at") val generatedAt: String = "",
    @SerialName("headline_preview") val headlinePreview: String = "",
    @SerialName("daily_overview") val dailyOverview: String = "",
    @SerialName("stats") val stats: EditionStatsDto? = null,
    @SerialName("categories") val categories: List<CategoryCountDto> = emptyList(),
    @SerialName("articles") val articles: List<ArticleDto> = emptyList()
)

@Serializable
data class EditionStatsDto(
    @SerialName("sources_attempted") val sourcesAttempted: Int = 0,
    @SerialName("sources_succeeded") val sourcesSucceeded: Int = 0,
    @SerialName("selected_count") val selectedCount: Int = 0,
    @SerialName("llm_provider") val llmProvider: String = "",
    @SerialName("llm_model") val llmModel: String = "",
    @SerialName("usage") val usage: TokenUsageDto? = null,
    @SerialName("estimated_cost_usd") val estimatedCostUsd: Double? = null,
    @SerialName("duration_seconds") val durationSeconds: Double? = null
)

@Serializable
data class TokenUsageDto(
    @SerialName("input_tokens") val inputTokens: Int = 0,
    @SerialName("output_tokens") val outputTokens: Int = 0,
    @SerialName("thought_tokens") val thoughtTokens: Int = 0,
    @SerialName("cached_tokens") val cachedTokens: Int = 0,
    @SerialName("total_tokens") val totalTokens: Int = 0
)

@Serializable
data class CategoryCountDto(
    @SerialName("id") val id: String,
    @SerialName("name") val name: String,
    @SerialName("count") val count: Int = 0
)

@Serializable
data class ArticleDto(
    @SerialName("id") val id: String,
    @SerialName("category") val category: String,
    @SerialName("related_categories") val relatedCategories: List<String> = emptyList(),
    @SerialName("title_zh") val titleZh: String,
    @SerialName("title_original") val titleOriginal: String = "",
    @SerialName("summary_zh") val summaryZh: String,
    @SerialName("key_points") val keyPoints: List<String> = emptyList(),
    @SerialName("ai_insight") val aiInsight: String = "",
    @SerialName("source_name") val sourceName: String,
    @SerialName("source_url") val sourceUrl: String,
    @SerialName("published_at") val publishedAt: String = "",
    @SerialName("importance") val importance: Int = 3,
    @SerialName("tags") val tags: List<String> = emptyList(),
    @SerialName("extensions") val extensions: JsonObject = JsonObject(emptyMap())
)

@Serializable
data class MonthsIndexDto(
    @SerialName("schema_version") val schemaVersion: Int = 1,
    @SerialName("updated_at") val updatedAt: String = "",
    @SerialName("months") val months: List<String> = emptyList()
)

@Serializable
data class MonthArchiveDto(
    @SerialName("schema_version") val schemaVersion: Int = 1,
    @SerialName("month") val month: String,
    @SerialName("updated_at") val updatedAt: String = "",
    @SerialName("editions") val editions: List<ArchiveEditionEntryDto> = emptyList()
)

@Serializable
data class ArchiveEditionEntryDto(
    @SerialName("edition_id") val editionId: String,
    @SerialName("date") val date: String,
    @SerialName("generated_at") val generatedAt: String = "",
    @SerialName("article_count") val articleCount: Int = 0,
    @SerialName("headline_preview") val headlinePreview: String = "",
    @SerialName("edition_path") val editionPath: String,
    @SerialName("content_sha256") val contentSha256: String = ""
)
