"""DailyPulse 命令行入口。"""

from __future__ import annotations

import argparse
import asyncio
import json
import logging
import sys
import time
from collections import Counter
from datetime import datetime, timezone
from pathlib import Path
from zoneinfo import ZoneInfo

from dailypulse.collector import collect_feeds
from dailypulse.config import default_pipeline_root, load_pipeline_config, load_sources_config
from dailypulse.deduplicator import deduplicate_entries, load_recent_published_ids
from dailypulse.llm.base import (
    InsufficientArticlesError,
    PipelineTimeoutError,
    estimate_cost_usd,
)
from dailypulse.llm.gemini import GeminiProvider, MockLLMProvider
from dailypulse.models import (
    CATEGORY_DISPLAY_NAMES,
    CategoryId,
    CategorySummary,
    DailyEdition,
    EditionStats,
    FailedSourceRecord,
    PipelineRunStats,
    StageDurations,
    format_utc_iso,
)
from dailypulse.publisher import StaticSitePublisher
from dailypulse.selector import build_candidate_pool


def _default_web_dir() -> Path:
    return default_pipeline_root().parent / "web"


def _build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(
        prog="dailypulse",
        description="DailyPulse 云端新闻抓取、去重与中文摘要生成流水线",
    )
    parser.add_argument("--config", type=Path, default=None, help="pipeline.yaml 路径")
    parser.add_argument("--sources", type=Path, default=None, help="sources.yaml 路径")
    parser.add_argument(
        "--output-dir",
        type=Path,
        default=Path("sample-data"),
        help="静态站点输出根目录（将在其下生成 v1/ 与网页资产，默认: sample-data）",
    )
    parser.add_argument(
        "--web-dir",
        type=Path,
        default=None,
        help="原生网页版阅读器静态目录（默认自动定位仓库 web/）",
    )
    parser.add_argument(
        "--no-sync-web",
        action="store_true",
        help="发布时不同步 web/ 静态阅读器文件",
    )
    parser.add_argument(
        "--edition-date",
        type=str,
        default=None,
        help="指定日报归属日期 YYYY-MM-DD（默认按 Asia/Shanghai 当前日期计算）",
    )
    parser.add_argument(
        "--save-candidates-snapshot",
        type=Path,
        default=None,
        help="将送审候选池原始文本快照保存到指定本地路径（用于人工事实抽样核验）",
    )
    parser.add_argument(
        "--mock-ai",
        action="store_true",
        help="使用离线抽取预览模式（不调用 Gemini API，仅用于无密钥验证）",
    )
    parser.add_argument(
        "--dry-run",
        action="store_true",
        help="仅执行抓取、去重与筛选/摘要，不写入目标输出目录",
    )
    parser.add_argument(
        "--skip-history-dedup",
        action="store_true",
        help="跳过历史已发布日报去重（便于本地重复调试生成当日样例）",
    )
    parser.add_argument("-v", "--verbose", action="store_true", help="输出详细调试日志")
    return parser


def _check_deadline(deadline_mono: float, stage_name: str) -> None:
    if time.monotonic() >= deadline_mono:
        raise PipelineTimeoutError(f"流水线在阶段 [{stage_name}] 超过全局执行时间上限，已中止且未覆盖线上数据。")


def run_pipeline(args: argparse.Namespace) -> int:
    logging.basicConfig(
        level=logging.DEBUG if args.verbose else logging.INFO,
        format="%(asctime)s [%(levelname)s] %(name)s: %(message)s",
    )
    logging.getLogger("httpx").setLevel(logging.WARNING)
    logging.getLogger("httpx2").setLevel(logging.WARNING)
    logging.getLogger("httpcore").setLevel(logging.WARNING)
    logger = logging.getLogger("dailypulse")

    t_start = time.monotonic()
    started_utc = datetime.now(timezone.utc)

    config = load_pipeline_config(config_path=args.config)
    sources = load_sources_config(sources_path=args.sources)
    deadline_mono = t_start + float(config.max_execution_seconds)

    tz = ZoneInfo(config.timezone)
    edition_date = args.edition_date or started_utc.astimezone(tz).strftime("%Y-%m-%d")
    run_id = f"{edition_date}-{started_utc.strftime('%H%M%SZ')}"

    logger.info(
        "启动 DailyPulse 流水线 | run_id=%s | 日报日期=%s (%s) | 启用信源=%d | 模型=%s | 时间上限=%ds",
        run_id,
        edition_date,
        config.timezone,
        len(sources),
        "mock-extractive-preview" if args.mock_ai else config.llm.model,
        config.max_execution_seconds,
    )

    # 1. 并发抓取 RSS/Atom
    t_fetch_start = time.monotonic()
    collection = asyncio.run(
        collect_feeds(
            sources=sources,
            http_config=config.http,
            lookback_hours=config.selection.lookback_hours,
            now_utc=started_utc,
        )
    )
    fetch_seconds = round(time.monotonic() - t_fetch_start, 2)
    _check_deadline(deadline_mono, "collect_feeds")

    failed_reports = [r for r in collection.reports if not r.ok]
    success_rate = (
        round(collection.sources_succeeded / collection.sources_attempted, 4)
        if collection.sources_attempted > 0
        else 0.0
    )
    logger.info(
        "抓取完成：成功 %d/%d 个信源 (%.1f%%)，原始条目 %d 条，耗时 %.2fs",
        collection.sources_succeeded,
        collection.sources_attempted,
        success_rate * 100.0,
        len(collection.entries),
        fetch_seconds,
    )
    for r in failed_reports:
        logger.warning("信源异常 [%s / %s]: %s", r.category, r.source_id, r.error)

    # 2. 跨日历史去重 + URL 精确去重 + 跨媒体同事件标题去重
    t_dedup_start = time.monotonic()
    historical_ids: set[str] = set()
    if not args.skip_history_dedup:
        historical_ids = load_recent_published_ids(
            output_dir=args.output_dir,
            timezone_name=config.timezone,
            lookback_days=config.selection.history_dedup_days,
            current_edition_date=edition_date,
        )

    deduped = deduplicate_entries(
        entries=collection.entries,
        historical_ids=historical_ids,
        title_similarity_threshold=config.selection.title_similarity_threshold,
    )
    logger.info(
        "去重完成：%d -> %d 条（历史去重库 %d 条）",
        len(collection.entries),
        len(deduped),
        len(historical_ids),
    )

    # 3. 防覆盖保护：有效候选不足时中止任务
    if len(deduped) < config.selection.min_candidate_articles:
        raise InsufficientArticlesError(
            f"去重后有效文章仅 {len(deduped)} 条，低于安全下限 {config.selection.min_candidate_articles} 条，中止任务以保护上一期日报。"
        )

    # 4. 构建 6 大分类弹性配额加权候选池
    candidates = build_candidate_pool(
        deduped=deduped,
        selection_cfg=config.selection,
        max_input_chars=config.llm.max_input_chars_per_article,
        now_utc=started_utc,
    )
    dedup_select_seconds = round(time.monotonic() - t_dedup_start, 2)
    cand_cat_counts = Counter(c.default_category.value for c in candidates)
    logger.info("候选池就绪：共 %d 条，各分类分布=%s", len(candidates), dict(cand_cat_counts))

    if args.save_candidates_snapshot:
        args.save_candidates_snapshot.parent.mkdir(parents=True, exist_ok=True)
        args.save_candidates_snapshot.write_text(
            json.dumps(
                [c.model_dump(mode="json") for c in candidates],
                ensure_ascii=False,
                indent=2,
            )
            + "\n",
            encoding="utf-8",
        )
        logger.info("已保存候选池原文快照用于事实核验：%s", args.save_candidates_snapshot)

    _check_deadline(deadline_mono, "pre_llm")

    # 5. 调用 LLM 精选、主/关联分类与客观事实/AI简评分离摘要
    t_llm_start = time.monotonic()
    provider = MockLLMProvider() if args.mock_ai else GeminiProvider()
    summary_result = provider.curate_and_summarize(
        candidates=candidates,
        edition_date=edition_date,
        config=config,
        deadline_monotonic=deadline_mono,
    )
    llm_seconds = round(time.monotonic() - t_llm_start, 2)
    _check_deadline(deadline_mono, "post_llm")

    est_cost = estimate_cost_usd(summary_result.model, summary_result.usage, config.llm)
    final_cat_counts = Counter(a.category for a in summary_result.articles)
    categories = [
        CategorySummary(
            id=cat,
            name=CATEGORY_DISPLAY_NAMES[cat],
            count=final_cat_counts.get(cat, 0),
        )
        for cat in CategoryId
    ]

    finished_utc = datetime.now(timezone.utc)
    total_duration = round(time.monotonic() - t_start, 2)

    edition = DailyEdition(
        schema_version=1,
        edition_id=edition_date,
        date=edition_date,
        timezone=config.timezone,
        generated_at=format_utc_iso(finished_utc),
        headline_preview=summary_result.headline_preview,
        daily_overview=summary_result.daily_overview,
        stats=EditionStats(
            sources_attempted=collection.sources_attempted,
            sources_succeeded=collection.sources_succeeded,
            raw_fetched_count=len(collection.entries),
            deduplicated_count=len(deduped),
            candidates_sent_count=len(candidates),
            selected_count=len(summary_result.articles),
            llm_provider=summary_result.provider,
            llm_model=summary_result.model,
            usage=summary_result.usage,
            estimated_cost_usd=est_cost,
            duration_seconds=total_duration,
        ),
        categories=categories,
        articles=summary_result.articles,
    )

    logger.info(
        "精选完成：最终 %d 条 | 分类=%s | 模型=%s (重试 %d 次, %.2fs) | Token: in=%d, out=%d, thought=%d, total=%d | 估算成本=$%.6f",
        len(edition.articles),
        {c.id.value: c.count for c in categories},
        summary_result.model,
        summary_result.retry_count,
        llm_seconds,
        summary_result.usage.input_tokens,
        summary_result.usage.output_tokens,
        summary_result.usage.thought_tokens,
        summary_result.usage.total_tokens,
        est_cost,
    )

    if args.dry_run:
        logger.info("--dry-run 模式：跳过磁盘写入。")
        return 0

    t_pub_start = time.monotonic()
    run_stats = PipelineRunStats(
        schema_version=1,
        run_id=run_id,
        edition_date=edition_date,
        timezone=config.timezone,
        status="succeeded",
        started_at=format_utc_iso(started_utc),
        finished_at=format_utc_iso(finished_utc),
        duration_seconds=total_duration,
        stage_durations=StageDurations(
            fetch_seconds=fetch_seconds,
            dedup_select_seconds=dedup_select_seconds,
            llm_seconds=llm_seconds,
            publish_seconds=0.0,
        ),
        llm_provider=summary_result.provider,
        llm_model=summary_result.model,
        retry_count=summary_result.retry_count,
        sources_attempted=collection.sources_attempted,
        sources_succeeded=collection.sources_succeeded,
        source_success_rate=success_rate,
        failed_sources=[
            FailedSourceRecord(
                source_id=r.source_id,
                category=r.category,
                error=r.error or "unknown",
            )
            for r in failed_reports
        ],
        raw_fetched_count=len(collection.entries),
        deduplicated_count=len(deduped),
        candidates_sent_count=len(candidates),
        selected_count=len(edition.articles),
        category_counts={c.id.value: c.count for c in categories},
        usage=summary_result.usage,
        estimated_cost_usd=est_cost,
    )

    web_dir = None if args.no_sync_web else (args.web_dir or _default_web_dir())
    publisher = StaticSitePublisher(args.output_dir)
    result = publisher.publish(
        edition=edition,
        min_articles=config.selection.min_total_articles,
        max_articles=config.selection.max_total_articles,
        run_stats=run_stats,
        web_source_dir=web_dir,
    )
    pub_seconds = round(time.monotonic() - t_pub_start, 2)
    logger.info(
        "发布成功：%s (sha256=%s..., 写盘耗时 %.2fs)",
        result.manifest_file,
        result.content_sha256[:12],
        pub_seconds,
    )
    return 0


def main() -> None:
    parser = _build_parser()
    args = parser.parse_args()
    try:
        code = run_pipeline(args)
    except Exception as exc:
        logging.getLogger("dailypulse").error("流水线执行中止：%s", exc)
        sys.exit(1)
    sys.exit(code)


if __name__ == "__main__":
    main()
