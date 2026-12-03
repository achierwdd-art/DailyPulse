"""防幻觉元数据隔离与组装校验测试。"""

import pytest

from dailypulse.llm.base import InsufficientArticlesError, assemble_verified_articles
from dailypulse.models import (
    CandidateArticle,
    CategoryId,
    LLMCuratedBatch,
    LLMCuratedItem,
)


def _candidates(n: int = 5) -> list[CandidateArticle]:
    return [
        CandidateArticle(
            candidate_id=f"C{i:02d}",
            article_id=f"art00000000000{i:02d}",
            default_category=CategoryId.AI,
            title_original=f"Real English Headline {i}",
            summary_clean=f"Real clean content {i}",
            source_name=f"Real Source {i}",
            source_url=f"https://real-source.example.com/news/{i}",
            published_at=f"2026-12-02T0{i}:00:00Z",
            score=1.5,
        )
        for i in range(1, n + 1)
    ]


def test_assemble_drops_hallucinated_and_duplicate_ids_and_preserves_real_metadata():
    cands = _candidates(4)
    batch = LLMCuratedBatch(
        headline_preview="今日速览",
        daily_overview="今日总览",
        items=[
            # 合法条 1（测试关联分类去重排除主分类、裸分类枚举从 tags 过滤、ai_insight 保留）
            LLMCuratedItem(
                candidate_id="C01",
                category=CategoryId.SEMICONDUCTOR,
                related_categories=[CategoryId.SEMICONDUCTOR, CategoryId.AI],
                title_zh="中文标题 1",
                summary_zh="基于原文提炼的摘要 1。",
                key_points=["要点 1", "要点 2"],
                ai_insight="独立 AI 技术价值简评 1。",
                importance=5,
                tags=["semiconductor", "CUDA", "GPU", "cuda"],
            ),
            # 虚构的不存在 ID -> 必须被拦截
            LLMCuratedItem(
                candidate_id="C99",
                category=CategoryId.AI,
                title_zh="AI 编造的新闻",
                summary_zh="这是一条捏造的新闻。",
                key_points=["假要点 1", "假要点 2"],
                importance=5,
                tags=["假标签"],
            ),
            # 重复引用 C01 -> 必须去重
            LLMCuratedItem(
                candidate_id="C01",
                category=CategoryId.AI,
                title_zh="重复标题 1",
                summary_zh="重复摘要。",
                key_points=["要点 1", "要点 2"],
                importance=4,
                tags=["AI"],
            ),
            # 合法条 2
            LLMCuratedItem(
                candidate_id="C03",
                category=CategoryId.COMPUTING,
                title_zh="中文标题 3",
                summary_zh="基于原文提炼的摘要 3。",
                key_points=["要点 A", "要点 B"],
                importance=4,
                tags=["开源"],
            ),
        ],
    )

    articles = assemble_verified_articles(batch, cands, min_total=2, max_total=10)
    assert len(articles) == 2

    a1 = articles[0]
    assert a1.id == "art0000000000001"
    assert a1.title_original == "Real English Headline 1"
    assert a1.source_name == "Real Source 1"
    assert a1.source_url == "https://real-source.example.com/news/1"
    assert a1.published_at == "2026-12-02T01:00:00Z"
    assert a1.category == CategoryId.SEMICONDUCTOR
    assert a1.related_categories == [CategoryId.AI]
    assert a1.ai_insight == "独立 AI 技术价值简评 1。"
    assert a1.tags == ["CUDA", "GPU"]


def test_assemble_raises_when_below_min_total():
    cands = _candidates(3)
    batch = LLMCuratedBatch(
        headline_preview="今日速览",
        daily_overview="今日总览",
        items=[
            LLMCuratedItem(
                candidate_id="C01",
                category=CategoryId.AI,
                title_zh="仅有一条有效",
                summary_zh="摘要。",
                key_points=["要点 1", "要点 2"],
                importance=5,
                tags=["AI"],
            ),
            LLMCuratedItem(
                candidate_id="C88",
                category=CategoryId.AI,
                title_zh="虚构条目",
                summary_zh="摘要。",
                key_points=["要点 1", "要点 2"],
                importance=5,
                tags=["AI"],
            ),
        ],
    )

    with pytest.raises(InsufficientArticlesError):
        assemble_verified_articles(batch, cands, min_total=2, max_total=5)
