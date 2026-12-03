"""DailyPulse 核心数据模型（严格对齐 docs/SCHEMA.md Schema v1）。"""

from __future__ import annotations

from datetime import datetime, timezone
from enum import Enum
from typing import Any

from pydantic import BaseModel, Field, field_validator


class CategoryId(str, Enum):
    AI = "ai"
    SEMICONDUCTOR = "semiconductor"
    COMPUTING = "computing"
    FINANCE = "finance"
    GEOPOLITICS = "geopolitics"
    SCIENCE = "science"


CATEGORY_DISPLAY_NAMES: dict[CategoryId, str] = {
    CategoryId.AI: "人工智能",
    CategoryId.SEMICONDUCTOR: "半导体",
    CategoryId.COMPUTING: "计算机技术",
    CategoryId.FINANCE: "金融市场",
    CategoryId.GEOPOLITICS: "国际政治",
    CategoryId.SCIENCE: "科学前沿",
}


def format_utc_iso(dt: datetime) -> str:
    """将 datetime 统一转换为 UTC ISO-8601 字符串（Z 结尾）。"""
    if dt.tzinfo is None:
        dt = dt.replace(tzinfo=timezone.utc)
    else:
        dt = dt.astimezone(timezone.utc)
    return dt.replace(microsecond=0).isoformat().replace("+00:00", "Z")


class RawFeedEntry(BaseModel):
    """RSS/Atom 抓取得到的原始新闻条目。"""

    source_id: str
    source_name: str
    source_weight: float = 1.0
    default_category: CategoryId
    title_original: str
    summary_raw: str = ""
    source_url: str
    published_at: datetime
    published_at_estimated: bool = False


class CandidateArticle(BaseModel):
    """清洗、去重并分配临时编号后，送入大模型的候选资讯。"""

    candidate_id: str  # 如 C01..C65，仅在本次推理内部使用
    article_id: str  # 规范化 URL 的 SHA-256 前 16 位
    default_category: CategoryId
    title_original: str
    summary_clean: str
    source_name: str
    source_url: str
    published_at: str  # UTC ISO-8601 (Z)
    score: float = 0.0


# ==================== LLM 结构化输出模型（防幻觉隔离） ====================
# 注意：此模型故意不包含 source_url / published_at / source_name / title_original，
# 所有原始元数据均由 Python 通过 candidate_id 从 CandidateArticle 字典强制回填。


class LLMCuratedItem(BaseModel):
    """大模型针对单条候选新闻返回的精选、主/关联分类与客观事实/AI分析分离结果。"""

    candidate_id: str = Field(
        description="输入候选池中对应的唯一编号（如 C01），必须严格匹配输入，严禁编造。"
    )
    category: CategoryId = Field(
        description="从 6 个固定分类中选择的唯一最核心主分类 ID。"
    )
    related_categories: list[CategoryId] = Field(
        default_factory=list,
        max_length=2,
        description="0~2 个跨领域关联分类 ID（不得包含主分类 category 本身；单一领域新闻可留空数组）。",
    )
    title_zh: str = Field(
        description="准确、克制、专业的中文新闻标题（15~40 字），严格忠实于原文事实。"
    )
    summary_zh: str = Field(
        description=(
            "纯客观事实中文摘要（80~160 字）：仅陈述原文明确包含的事件主体、核心数据、版本号、"
            "技术参数或基准结果；严禁编造原文未提及的数字/结论，严禁使用空泛套话或夹带主观评论。"
        )
    )
    key_points: list[str] = Field(
        min_length=2,
        max_length=3,
        description="2~3 条客观核心数据或事实要点，每条不超过 45 字，忠于原文。",
    )
    ai_insight: str = Field(
        default="",
        description=(
            "独立的 AI 技术/行业价值简评（30~75 字）：明确与原始新闻事实分离，仅基于原文信息"
            "克制说明其技术意义、工程影响或产业链信号；若原文信息过少可简短概括核心关注点，禁止空洞套话。"
        ),
    )
    importance: int = Field(
        ge=1,
        le=5,
        description="重要性评分：5 为行业重大里程碑，4 为高价值动态，3 为值得关注，2 为常规动态，1 为次要资讯。",
    )
    tags: list[str] = Field(
        min_length=1,
        max_length=4,
        description="1~4 个干净的中文或专业英文术语标签（如 大模型、CUDA、AI Infra、开源、芯片管制；不要填写裸分类ID如 geopolitics）。",
    )


class LLMCuratedBatch(BaseModel):
    """大模型单次批处理返回的结构化日报精选结果。"""

    headline_preview: str = Field(
        description="用于通知栏与列表页展示的一句话今日客观速览（不超过 60 字）。"
    )
    daily_overview: str = Field(
        description="今日全球科技与宏观客观总览（100~180 字），简明串联当日核心事实与技术动态，避免空泛形容词。"
    )
    items: list[LLMCuratedItem] = Field(
        description="精选后的高价值资讯列表，按重要性从高到低排序。"
    )


# ==================== 对外发布的静态 JSON 模型（Schema v1） ====================


class TokenUsageStats(BaseModel):
    input_tokens: int = 0
    output_tokens: int = 0
    thought_tokens: int = 0
    cached_tokens: int = 0
    total_tokens: int = 0


class EditionStats(BaseModel):
    sources_attempted: int
    sources_succeeded: int
    raw_fetched_count: int
    deduplicated_count: int
    candidates_sent_count: int
    selected_count: int
    llm_provider: str
    llm_model: str
    usage: TokenUsageStats = Field(default_factory=TokenUsageStats)
    estimated_cost_usd: float = 0.0
    duration_seconds: float = 0.0


class CategorySummary(BaseModel):
    id: CategoryId
    name: str
    count: int


class Article(BaseModel):
    id: str
    category: CategoryId
    related_categories: list[CategoryId] = Field(default_factory=list)
    title_zh: str
    title_original: str
    summary_zh: str
    key_points: list[str]
    ai_insight: str = ""
    source_name: str
    source_url: str
    published_at: str  # UTC ISO-8601 (Z)
    importance: int = Field(ge=1, le=5)
    tags: list[str] = Field(default_factory=list)
    extensions: dict[str, Any] = Field(default_factory=dict)

    @field_validator("published_at")
    @classmethod
    def _validate_utc_z(cls, v: str) -> str:
        if not v.endswith("Z"):
            raise ValueError(f"published_at 必须以 UTC 'Z' 结尾，当前值: {v}")
        return v


class DailyEdition(BaseModel):
    schema_version: int = 1
    edition_id: str
    date: str  # YYYY-MM-DD (Asia/Shanghai)
    timezone: str = "Asia/Shanghai"
    generated_at: str  # UTC ISO-8601 (Z)
    headline_preview: str
    daily_overview: str
    stats: EditionStats
    categories: list[CategorySummary]
    articles: list[Article]


class Manifest(BaseModel):
    """v1/manifest.json：仅保存最新版本元数据，不包含历史列表。"""

    schema_version: int = 1
    updated_at: str  # UTC ISO-8601 (Z)
    timezone: str = "Asia/Shanghai"
    latest_edition_id: str
    latest_date: str
    latest_path: str = "latest.json"
    latest_edition_path: str
    latest_archive_month: str
    months_index_path: str = "archive/months.json"
    status_path: str = "status/latest_run.json"
    article_count: int
    headline_preview: str
    content_sha256: str


class ArchiveMonthsIndex(BaseModel):
    """v1/archive/months.json：可用归档月份列表。"""

    schema_version: int = 1
    updated_at: str
    months: list[str]


class MonthlyArchiveEntry(BaseModel):
    edition_id: str
    date: str
    generated_at: str
    article_count: int
    headline_preview: str
    edition_path: str
    content_sha256: str


class MonthlyArchiveIndex(BaseModel):
    """v1/archive/YYYY-MM.json：单月独立归档索引。"""

    schema_version: int = 1
    month: str
    updated_at: str
    editions: list[MonthlyArchiveEntry]


# ==================== 结构化运行统计模型（v1/status/） ====================


class FailedSourceRecord(BaseModel):
    source_id: str
    category: str
    error: str


class StageDurations(BaseModel):
    fetch_seconds: float = 0.0
    dedup_select_seconds: float = 0.0
    llm_seconds: float = 0.0
    publish_seconds: float = 0.0


class PipelineRunStats(BaseModel):
    """单次流水线运行的结构化统计记录（v1/status/latest_run.json）。"""

    schema_version: int = 1
    run_id: str
    edition_date: str
    timezone: str = "Asia/Shanghai"
    status: str = "succeeded"  # succeeded | failed_kept_previous
    started_at: str  # UTC ISO-8601 (Z)
    finished_at: str  # UTC ISO-8601 (Z)
    duration_seconds: float
    stage_durations: StageDurations = Field(default_factory=StageDurations)
    llm_provider: str
    llm_model: str
    retry_count: int = 0
    sources_attempted: int
    sources_succeeded: int
    source_success_rate: float
    failed_sources: list[FailedSourceRecord] = Field(default_factory=list)
    raw_fetched_count: int
    deduplicated_count: int
    candidates_sent_count: int
    selected_count: int
    category_counts: dict[str, int] = Field(default_factory=dict)
    usage: TokenUsageStats = Field(default_factory=TokenUsageStats)
    estimated_cost_usd: float = 0.0


class MonthlyRunStatsIndex(BaseModel):
    """按月独立存储的运行统计日志（v1/status/runs-YYYY-MM.json）。"""

    schema_version: int = 1
    month: str
    updated_at: str
    runs: list[PipelineRunStats]
