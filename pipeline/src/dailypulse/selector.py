"""候选新闻评分、6 大分类配额初筛与临时编号分配模块。"""

from __future__ import annotations

from collections import defaultdict
from datetime import datetime, timezone

from dailypulse.config import SelectionConfig
from dailypulse.models import CandidateArticle, CategoryId, RawFeedEntry, format_utc_iso
from dailypulse.sanitizer import sanitize_untrusted_text


def score_entry(
    entry: RawFeedEntry,
    focus_keywords: list[str],
    now_utc: datetime,
    lookback_hours: int,
) -> float:
    """结合信源权重、时效性与硬核科技焦点关键词计算候选得分。"""
    age_hours = max(0.0, (now_utc - entry.published_at).total_seconds() / 3600.0)
    freshness = max(0.0, 1.0 - (age_hours / max(1.0, float(lookback_hours))))

    haystack = f"{entry.title_original} {entry.summary_raw[:400]}".lower()
    keyword_hits = sum(1 for kw in focus_keywords if kw.lower() in haystack)
    keyword_bonus = min(1.5, keyword_hits * 0.25)

    # 原始摘要有一定长度说明信息充实度更好
    richness_bonus = 0.2 if len(entry.summary_raw.strip()) >= 80 else 0.0
    # 若时间是估算出来的略微降权
    estimated_penalty = -0.25 if entry.published_at_estimated else 0.0

    return round(entry.source_weight + freshness * 0.8 + keyword_bonus + richness_bonus + estimated_penalty, 4)


def build_candidate_pool(
    deduped: list[tuple[RawFeedEntry, str, str]],
    selection_cfg: SelectionConfig,
    max_input_chars: int = 1000,
    now_utc: datetime | None = None,
) -> list[CandidateArticle]:
    """按 6 大分类配额与综合得分构建送审候选池，并分配唯一临时编号 C01..CN。"""
    current_utc = now_utc or datetime.now(timezone.utc)

    scored_by_cat: dict[CategoryId, list[tuple[float, RawFeedEntry, str, str]]] = defaultdict(list)
    for entry, canon_url, article_id in deduped:
        s = score_entry(entry, selection_cfg.focus_keywords, current_utc, selection_cfg.lookback_hours)
        scored_by_cat[entry.default_category].append((s, entry, canon_url, article_id))

    for cat in scored_by_cat:
        scored_by_cat[cat].sort(key=lambda item: item[0], reverse=True)

    selected: list[tuple[float, RawFeedEntry, str, str]] = []
    overflow: list[tuple[float, RawFeedEntry, str, str]] = []

    # 第一轮：按各分类 max_candidates 拿满配额
    for cat in CategoryId:
        quota = selection_cfg.category_quotas.get(cat)
        limit = quota.max_candidates if quota else 10
        cat_items = scored_by_cat.get(cat, [])
        selected.extend(cat_items[:limit])
        overflow.extend(cat_items[limit:])

    # 第二轮：若未达到总候选上限，用高分剩余项补齐
    if len(selected) < selection_cfg.max_candidate_articles and overflow:
        overflow.sort(key=lambda item: item[0], reverse=True)
        need = selection_cfg.max_candidate_articles - len(selected)
        selected.extend(overflow[:need])

    # 若超出总候选上限，按综合得分截断
    selected.sort(key=lambda item: item[0], reverse=True)
    selected = selected[: selection_cfg.max_candidate_articles]

    candidates: list[CandidateArticle] = []
    for idx, (s, entry, canon_url, article_id) in enumerate(selected, start=1):
        clean_title = sanitize_untrusted_text(entry.title_original, max_chars=240)
        clean_summary = sanitize_untrusted_text(entry.summary_raw, max_chars=max_input_chars)
        if not clean_summary:
            clean_summary = clean_title
        candidates.append(
            CandidateArticle(
                candidate_id=f"C{idx:02d}",
                article_id=article_id,
                default_category=entry.default_category,
                title_original=clean_title,
                summary_clean=clean_summary,
                source_name=entry.source_name,
                source_url=canon_url,
                published_at=format_utc_iso(entry.published_at),
                score=s,
            )
        )

    return candidates
