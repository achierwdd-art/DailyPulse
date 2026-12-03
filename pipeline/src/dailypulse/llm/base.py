"""多模型抽象协议、防幻觉元数据组装校验器与成本估算。"""

from __future__ import annotations

import logging
from dataclasses import dataclass
from typing import Protocol

from dailypulse.config import LLMConfig, PipelineConfig
from dailypulse.models import (
    Article,
    CandidateArticle,
    CategoryId,
    LLMCuratedBatch,
    TokenUsageStats,
)

logger = logging.getLogger(__name__)

_RAW_CATEGORY_ID_STRINGS = {c.value.lower() for c in CategoryId}


class SummarizationError(RuntimeError):
    """大模型摘要调用或结构化校验失败。"""


class InsufficientArticlesError(SummarizationError):
    """有效候选或精选文章数量未达到安全发布下限。"""


class PipelineTimeoutError(RuntimeError):
    """流水线执行超过配置的全局时间硬上限。"""


@dataclass
class SummarizationResult:
    headline_preview: str
    daily_overview: str
    articles: list[Article]
    provider: str
    model: str
    usage: TokenUsageStats
    retry_count: int = 0


class LLMProvider(Protocol):
    """未来接入其他大模型（DeepSeek / OpenAI / Claude 等）的统一扩展接口。"""

    def curate_and_summarize(
        self,
        candidates: list[CandidateArticle],
        edition_date: str,
        config: PipelineConfig,
        deadline_monotonic: float | None = None,
    ) -> SummarizationResult:
        ...


def estimate_cost_usd(model: str, usage: TokenUsageStats, llm_cfg: LLMConfig) -> float:
    """根据配置的官方单价估算单次调用美元成本（保留 6 位小数）。"""
    pricing = llm_cfg.pricing_per_million_usd.get(model)
    if pricing is None:
        return 0.0

    non_cached_input = max(0, usage.input_tokens - usage.cached_tokens)
    output_and_thought = usage.output_tokens + usage.thought_tokens
    cost = (
        (non_cached_input * pricing.input)
        + (usage.cached_tokens * pricing.cached_input)
        + (output_and_thought * pricing.output)
    ) / 1_000_000.0
    return round(cost, 6)


def _clean_tags(raw_tags: list[str]) -> list[str]:
    """清理模型输出标签：去空、去重、过滤掉裸英文分类 ID（如 geopolitics/finance）。"""
    cleaned: list[str] = []
    seen_lower: set[str] = set()
    for tag in raw_tags:
        t = tag.strip()
        if not t:
            continue
        low = t.lower()
        if low in _RAW_CATEGORY_ID_STRINGS or low in seen_lower:
            continue
        seen_lower.add(low)
        cleaned.append(t)
    return cleaned[:4]


def _clean_related_categories(
    primary: CategoryId,
    related: list[CategoryId],
) -> list[CategoryId]:
    """关联分类去重并排除主分类自身，最多保留 2 个。"""
    result: list[CategoryId] = []
    for cat in related:
        if cat != primary and cat not in result:
            result.append(cat)
    return result[:2]


def assemble_verified_articles(
    batch: LLMCuratedBatch,
    candidates: list[CandidateArticle],
    min_total: int,
    max_total: int,
) -> list[Article]:
    """防幻觉核心组装器：仅信任模型生成的中文内容，所有原始元数据强制由 Python 回填。"""
    candidate_map = {c.candidate_id: c for c in candidates}
    used_candidate_ids: set[str] = set()
    verified: list[Article] = []

    for item in batch.items:
        cid = item.candidate_id.strip()
        if cid not in candidate_map:
            logger.warning("拦截模型虚构的 candidate_id: %s", cid)
            continue
        if cid in used_candidate_ids:
            logger.warning("忽略模型重复引用的 candidate_id: %s", cid)
            continue

        title_zh = item.title_zh.strip()
        summary_zh = item.summary_zh.strip()
        ai_insight = item.ai_insight.strip()
        key_points = [kp.strip() for kp in item.key_points if kp and kp.strip()]
        tags = _clean_tags(item.tags)
        related_categories = _clean_related_categories(item.category, item.related_categories)

        if not title_zh or not summary_zh:
            logger.warning("跳过中文标题或摘要为空的条目: %s", cid)
            continue

        src = candidate_map[cid]
        used_candidate_ids.add(cid)
        verified.append(
            Article(
                id=src.article_id,
                category=item.category,
                related_categories=related_categories,
                title_zh=title_zh,
                title_original=src.title_original,
                summary_zh=summary_zh,
                key_points=key_points[:3] if key_points else [title_zh],
                ai_insight=ai_insight,
                source_name=src.source_name,
                source_url=src.source_url,
                published_at=src.published_at,
                importance=item.importance,
                tags=tags,
                extensions={},
            )
        )

    # 按重要性降序、发布时间降序排序，超过上限时截断
    verified.sort(key=lambda a: (a.importance, a.published_at), reverse=True)
    if len(verified) > max_total:
        verified = verified[:max_total]

    if len(verified) < min_total:
        raise InsufficientArticlesError(
            f"经防幻觉校验后的有效文章数为 {len(verified)}，低于配置下限 {min_total}，中止发布以防覆盖旧版。"
        )

    return verified
