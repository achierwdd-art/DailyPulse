"""候选新闻配额筛选与关键词加权测试。"""

from datetime import datetime, timezone

from dailypulse.config import CategoryQuotaConfig, SelectionConfig
from dailypulse.deduplicator import canonicalize_url, compute_article_id
from dailypulse.models import CategoryId, RawFeedEntry
from dailypulse.selector import build_candidate_pool


def _selection_cfg() -> SelectionConfig:
    return SelectionConfig(
        min_candidate_articles=2,
        max_candidate_articles=6,
        min_total_articles=2,
        target_total_articles=4,
        max_total_articles=6,
        lookback_hours=36,
        category_quotas={
            CategoryId.AI: CategoryQuotaConfig(name="人工智能", target=2, max_candidates=2),
            CategoryId.SEMICONDUCTOR: CategoryQuotaConfig(name="半导体", target=1, max_candidates=2),
            CategoryId.COMPUTING: CategoryQuotaConfig(name="计算机技术", target=1, max_candidates=2),
            CategoryId.FINANCE: CategoryQuotaConfig(name="金融市场", target=1, max_candidates=1),
            CategoryId.GEOPOLITICS: CategoryQuotaConfig(name="国际政治", target=1, max_candidates=1),
            CategoryId.SCIENCE: CategoryQuotaConfig(name="科学前沿", target=1, max_candidates=1),
        },
        focus_keywords=["cuda", "llm", "agent", "gpu"],
    )


def test_keyword_boost_and_candidate_ids():
    now = datetime(2026, 12, 2, 12, 0, tzinfo=timezone.utc)
    entries = []
    for i, (cat, title) in enumerate(
        [
            (CategoryId.AI, "General tech commentary"),
            (CategoryId.AI, "Open-source LLM Agent benchmark on GPU"),
            (CategoryId.AI, "Another AI blog post"),
            (CategoryId.SEMICONDUCTOR, "New CUDA compiler optimization for HBM GPUs"),
            (CategoryId.COMPUTING, "Linux kernel scheduler update"),
        ]
    ):
        url = f"https://example.com/{i}"
        canon = canonicalize_url(url)
        e = RawFeedEntry(
            source_id=f"s{i}",
            source_name="Source",
            source_weight=1.0,
            default_category=cat,
            title_original=title,
            summary_raw="Detailed engineering summary " * 5,
            source_url=url,
            published_at=now,
        )
        entries.append((e, canon, compute_article_id(canon)))

    candidates = build_candidate_pool(entries, _selection_cfg(), now_utc=now)
    assert len(candidates) == 5
    assert candidates[0].candidate_id == "C01"
    # 命中 LLM/Agent/GPU 或 CUDA/GPU 的高价值条目应排在最前面
    top_titles = {candidates[0].title_original, candidates[1].title_original}
    assert "Open-source LLM Agent benchmark on GPU" in top_titles
    assert "New CUDA compiler optimization for HBM GPUs" in top_titles
