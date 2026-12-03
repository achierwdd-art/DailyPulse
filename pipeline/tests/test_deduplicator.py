"""URL 规范化、跨日历史去重与相似标题折叠测试。"""

from datetime import datetime, timezone
import json
from pathlib import Path

from dailypulse.deduplicator import (
    canonicalize_url,
    compute_article_id,
    deduplicate_entries,
    load_recent_published_ids,
    title_similarity,
)
from dailypulse.models import CategoryId, RawFeedEntry


def _make_entry(
    url: str,
    title: str,
    weight: float = 1.0,
    summary: str = "summary text",
) -> RawFeedEntry:
    return RawFeedEntry(
        source_id="src-1",
        source_name="Test Source",
        source_weight=weight,
        default_category=CategoryId.AI,
        title_original=title,
        summary_raw=summary,
        source_url=url,
        published_at=datetime(2026, 12, 2, 10, 0, tzinfo=timezone.utc),
    )


def test_canonicalize_url_strips_tracking_params():
    u1 = "https://WWW.Example.com/news/ai-model/?utm_source=rss&utm_medium=feed&id=42#top"
    u2 = "https://example.com/news/ai-model?id=42&fbclid=xyz"
    assert canonicalize_url(u1) == "https://example.com/news/ai-model?id=42"
    assert canonicalize_url(u1) == canonicalize_url(u2)
    assert compute_article_id(canonicalize_url(u1)) == compute_article_id(canonicalize_url(u2))


def test_deduplicate_keeps_higher_weight_and_merges_similar_titles():
    e1 = _make_entry(
        "https://a.com/nvidia-cuda-13?utm_source=x",
        "NVIDIA releases CUDA 13 with major Blackwell inference speedup",
        weight=1.1,
    )
    e2 = _make_entry(
        "https://b.com/cuda-13-release",
        "NVIDIA releases CUDA 13 with major Blackwell inference speedup!",
        weight=1.4,
    )
    e3 = _make_entry(
        "https://c.com/tsmc-2nm",
        "TSMC expands 2nm wafer capacity for AI accelerators",
        weight=1.2,
    )

    kept = deduplicate_entries([e1, e2, e3], title_similarity_threshold=0.72)
    assert len(kept) == 2
    urls = {u for _, u, _ in kept}
    assert "https://b.com/cuda-13-release" in urls
    assert "https://c.com/tsmc-2nm" in urls
    assert title_similarity(e1.title_original, e2.title_original) > 0.9


def test_cross_media_same_event_dedup_and_different_events_preserved():
    # 同一事件被两家媒体以不同句式报道 -> 应合并并保留权重更高者
    a1 = _make_entry(
        "https://arstechnica.com/google-gemini-4-live",
        "Google reveals Gemini 4 Live voice translate model major latency boost",
        weight=1.3,
        summary="Ars detailed coverage",
    )
    a2 = _make_entry(
        "https://theverge.com/google-voice-update",
        "Google launches Gemini 4 Live voice translate model with lower latency",
        weight=1.1,
        summary="Verge coverage",
    )
    # 同公司不同事件 -> 绝不可误合并
    b1 = _make_entry(
        "https://cnbc.com/nvidia-senate-hearing",
        "Nvidia CEO Jensen Huang faces Senate questions on China export controls",
        weight=1.2,
    )
    b2 = _make_entry(
        "https://tomshardware.com/nvidia-linux-driver",
        "Open-source Linux Nvidia GPU driver unlocks 26 percent VRAM bandwidth",
        weight=1.2,
    )

    kept = deduplicate_entries([a1, a2, b1, b2], title_similarity_threshold=0.72)
    kept_urls = {u for _, u, _ in kept}
    assert len(kept) == 3
    assert "https://arstechnica.com/google-gemini-4-live" in kept_urls
    assert "https://theverge.com/google-voice-update" not in kept_urls
    assert "https://cnbc.com/nvidia-senate-hearing" in kept_urls
    assert "https://tomshardware.com/nvidia-linux-driver" in kept_urls


def test_load_recent_published_ids(tmp_path: Path):
    edition_dir = tmp_path / "v1" / "editions" / "2026-12"
    edition_dir.mkdir(parents=True)
    (edition_dir / "2026-12-01.json").write_text(
        json.dumps({"articles": [{"id": "abcd1234ef567890"}]}),
        encoding="utf-8",
    )

    hist = load_recent_published_ids(
        output_dir=tmp_path,
        timezone_name="Asia/Shanghai",
        lookback_days=3,
        current_edition_date="2026-12-02",
    )
    assert "abcd1234ef567890" in hist

    # 验证历史 ID 会被过滤掉
    url = "https://example.com/old"
    aid = compute_article_id(canonicalize_url(url))
    e = _make_entry(url, "Old news")
    kept = deduplicate_entries([e], historical_ids={aid})
    assert kept == []
