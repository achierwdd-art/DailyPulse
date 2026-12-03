"""静态 JSON 发布器测试：月度独立归档、manifest 恒定体积与防覆盖保护。"""

import json
from pathlib import Path

import pytest

from dailypulse.models import (
    Article,
    CategoryId,
    CategorySummary,
    DailyEdition,
    EditionStats,
    PipelineRunStats,
    TokenUsageStats,
)
from dailypulse.publisher import PublishValidationError, StaticSitePublisher


def _make_edition(date_str: str, article_count: int) -> DailyEdition:
    articles = [
        Article(
            id=f"{date_str.replace('-', '')}{i:08d}",
            category=CategoryId.AI,
            title_zh=f"测试中文标题 {i}",
            title_original=f"Original Title {i}",
            summary_zh=f"这是基于原文提炼的第 {i} 条中文客观摘要。",
            key_points=[f"要点 A-{i}", f"要点 B-{i}"],
            source_name="Test Source",
            source_url=f"https://example.com/{date_str}/{i}",
            published_at=f"{date_str}T08:00:00Z",
            importance=4,
            tags=["大模型", "AI Infra"],
        )
        for i in range(article_count)
    ]
    return DailyEdition(
        schema_version=1,
        edition_id=date_str,
        date=date_str,
        timezone="Asia/Shanghai",
        generated_at=f"{date_str}T15:00:00Z",
        headline_preview=f"{date_str} 今日科技速览",
        daily_overview=f"{date_str} 全球科技与宏观总览导语。",
        stats=EditionStats(
            sources_attempted=20,
            sources_succeeded=19,
            raw_fetched_count=150,
            deduplicated_count=120,
            candidates_sent_count=60,
            selected_count=article_count,
            llm_provider="gemini",
            llm_model="gemini-4-hydrogen",
            usage=TokenUsageStats(input_tokens=1000, output_tokens=500, total_tokens=1500),
        ),
        categories=[CategorySummary(id=CategoryId.AI, name="人工智能", count=article_count)],
        articles=articles,
    )


def test_monthly_archive_and_compact_manifest(tmp_path: Path):
    pub = StaticSitePublisher(tmp_path)
    pub.publish(_make_edition("2026-11-30", 22), min_articles=20, max_articles=30)
    pub.publish(_make_edition("2026-12-01", 24), min_articles=20, max_articles=30)
    pub.publish(_make_edition("2026-12-02", 25), min_articles=20, max_articles=30)

    # 1. manifest.json 仅保存最新版本元数据，不含历史日期列表
    manifest = json.loads((tmp_path / "v1" / "manifest.json").read_text(encoding="utf-8"))
    assert manifest["latest_date"] == "2026-12-02"
    assert manifest["latest_archive_month"] == "2026-12"
    assert "available_dates" not in manifest
    assert "editions" not in manifest

    # 2. 月份索引包含两个月，按倒序排列
    months = json.loads((tmp_path / "v1" / "archive" / "months.json").read_text(encoding="utf-8"))
    assert months["months"] == ["2026-12", "2026-11"]

    # 3. 12 月与 11 月归档索引独立存储
    dec = json.loads((tmp_path / "v1" / "archive" / "2026-12.json").read_text(encoding="utf-8"))
    nov = json.loads((tmp_path / "v1" / "archive" / "2026-11.json").read_text(encoding="utf-8"))
    assert [e["date"] for e in dec["editions"]] == ["2026-12-02", "2026-12-01"]
    assert [e["date"] for e in nov["editions"]] == ["2026-11-30"]


def test_failsafe_does_not_overwrite_existing_latest_on_validation_error(tmp_path: Path):
    pub = StaticSitePublisher(tmp_path)
    pub.publish(_make_edition("2026-12-01", 22), min_articles=20, max_articles=30)

    before_latest = (tmp_path / "v1" / "latest.json").read_text(encoding="utf-8")
    before_manifest = (tmp_path / "v1" / "manifest.json").read_text(encoding="utf-8")

    # 模拟第二天产出文章数不足（仅 5 条 < 下限 20）
    bad_edition = _make_edition("2026-12-02", 5)
    with pytest.raises(PublishValidationError):
        pub.publish(bad_edition, min_articles=20, max_articles=30)

    # 验证上一期正常日报与 manifest 完好无损，且未产生残缺的 12-02 文件
    assert (tmp_path / "v1" / "latest.json").read_text(encoding="utf-8") == before_latest
    assert (tmp_path / "v1" / "manifest.json").read_text(encoding="utf-8") == before_manifest
    assert not (tmp_path / "v1" / "editions" / "2026-12" / "2026-12-02.json").exists()


def test_same_day_idempotency_run_stats_and_web_sync(tmp_path: Path):
    web_dir = tmp_path / "web_src"
    (web_dir / "assets").mkdir(parents=True)
    (web_dir / "index.html").write_text("<html>DailyPulse</html>", encoding="utf-8")
    (web_dir / "assets" / "app.js").write_text("console.log('ok');", encoding="utf-8")

    out_dir = tmp_path / "site_out"
    pub = StaticSitePublisher(out_dir)

    stats = PipelineRunStats(
        run_id="2026-12-03-060000Z",
        edition_date="2026-12-03",
        started_at="2026-12-03T06:00:00Z",
        finished_at="2026-12-03T06:00:25Z",
        duration_seconds=25.0,
        llm_provider="gemini",
        llm_model="gemini-3.5-flash-lite",
        sources_attempted=26,
        sources_succeeded=26,
        source_success_rate=1.0,
        raw_fetched_count=160,
        deduplicated_count=150,
        candidates_sent_count=65,
        selected_count=23,
        usage=TokenUsageStats(input_tokens=10000, output_tokens=4500, total_tokens=14500),
        estimated_cost_usd=0.01425,
    )

    # 同日重复发布两次 -> 归档中只能有 1 条 2026-12-03 记录，且同步生成运行统计与网页文件
    pub.publish(_make_edition("2026-12-03", 22), min_articles=20, max_articles=30, run_stats=stats, web_source_dir=web_dir)
    pub.publish(_make_edition("2026-12-03", 23), min_articles=20, max_articles=30, run_stats=stats, web_source_dir=web_dir)

    dec = json.loads((out_dir / "v1" / "archive" / "2026-12.json").read_text(encoding="utf-8"))
    assert len(dec["editions"]) == 1
    assert dec["editions"][0]["article_count"] == 23

    latest_run = json.loads((out_dir / "v1" / "status" / "latest_run.json").read_text(encoding="utf-8"))
    assert latest_run["estimated_cost_usd"] == 0.01425
    assert (out_dir / "index.html").exists()
    assert (out_dir / "assets" / "app.js").exists()
