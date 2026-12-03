"""静态 JSON 安全发布器（月度独立归档 + 运行统计 + 网页资产同步 + 防覆盖保护）。"""

from __future__ import annotations

import hashlib
import json
import os
import shutil
from dataclasses import dataclass
from pathlib import Path
from typing import Protocol

from dailypulse.models import (
    ArchiveMonthsIndex,
    DailyEdition,
    Manifest,
    MonthlyArchiveEntry,
    MonthlyArchiveIndex,
    MonthlyRunStatsIndex,
    PipelineRunStats,
)


class PublishValidationError(RuntimeError):
    """发布前校验失败，中止写入以保护上一期线上正常日报。"""


@dataclass
class PublishResult:
    edition_file: Path
    latest_file: Path
    manifest_file: Path
    month_archive_file: Path
    months_index_file: Path
    latest_run_file: Path | None
    month_runs_file: Path | None
    content_sha256: str


class StoragePublisher(Protocol):
    """静态数据源发布抽象接口（当前默认 GitHub Pages 静态目录，保留数据源切换能力）。"""

    def publish(
        self,
        edition: DailyEdition,
        min_articles: int,
        max_articles: int,
        run_stats: PipelineRunStats | None = None,
        web_source_dir: Path | None = None,
    ) -> PublishResult:
        ...


def _atomic_write_json(target: Path, payload_text: str) -> None:
    """先验证 JSON 合法性并写入临时文件，再原子替换目标文件。"""
    json.loads(payload_text)

    target.parent.mkdir(parents=True, exist_ok=True)
    tmp_path = target.with_suffix(target.suffix + ".tmp")
    tmp_path.write_text(payload_text, encoding="utf-8")
    os.replace(tmp_path, target)


def validate_edition_for_publish(
    edition: DailyEdition,
    min_articles: int,
    max_articles: int,
) -> None:
    """发布前强校验：任何条件不满足即拒绝写入，绝不覆盖上一期正常日报。"""
    count = len(edition.articles)
    if count < min_articles:
        raise PublishValidationError(
            f"精选文章数 ({count}) 低于安全发布下限 ({min_articles})，拒绝覆盖已有日报。"
        )
    if count > max_articles:
        raise PublishValidationError(
            f"精选文章数 ({count}) 超过上限 ({max_articles})，拒绝发布。"
        )
    if not edition.headline_preview.strip() or not edition.daily_overview.strip():
        raise PublishValidationError("headline_preview 或 daily_overview 为空，拒绝发布。")
    if not edition.generated_at.endswith("Z"):
        raise PublishValidationError(f"generated_at 必须为 UTC Z 格式: {edition.generated_at}")

    seen_ids: set[str] = set()
    for art in edition.articles:
        if art.id in seen_ids:
            raise PublishValidationError(f"存在重复文章 ID: {art.id}")
        seen_ids.add(art.id)
        if not art.title_zh.strip() or not art.summary_zh.strip() or not art.source_url.strip():
            raise PublishValidationError(f"文章字段不完整: {art.id}")


def sync_web_assets(web_source_dir: Path, output_dir: Path) -> None:
    """将原生 HTML/CSS/JS 静态阅读器同步到发布根目录（不影响 v1/ 数据目录）。"""
    if not web_source_dir.exists() or not web_source_dir.is_dir():
        return

    output_dir.mkdir(parents=True, exist_ok=True)
    for item in web_source_dir.iterdir():
        if item.name == "v1":
            continue
        dest = output_dir / item.name
        if item.is_dir():
            if dest.exists():
                shutil.rmtree(dest)
            shutil.copytree(item, dest)
        elif item.is_file():
            tmp_dest = dest.with_suffix(dest.suffix + ".tmp")
            shutil.copy2(item, tmp_dest)
            os.replace(tmp_dest, dest)


class StaticSitePublisher:
    """面向 GitHub Pages 的静态站点与 JSON 目录发布器（写入 <output_dir>/v1/）。"""

    def __init__(self, output_dir: Path) -> None:
        self.output_dir = output_dir
        self.v1_dir = output_dir / "v1"

    def publish(
        self,
        edition: DailyEdition,
        min_articles: int = 20,
        max_articles: int = 30,
        run_stats: PipelineRunStats | None = None,
        web_source_dir: Path | None = None,
    ) -> PublishResult:
        validate_edition_for_publish(edition, min_articles=min_articles, max_articles=max_articles)

        month_str = edition.date[:7]  # YYYY-MM
        edition_rel_path = f"editions/{month_str}/{edition.date}.json"

        edition_json = (
            json.dumps(
                edition.model_dump(mode="json"),
                ensure_ascii=False,
                indent=2,
            )
            + "\n"
        )
        content_sha256 = hashlib.sha256(edition_json.encode("utf-8")).hexdigest()

        edition_file = self.v1_dir / edition_rel_path
        latest_file = self.v1_dir / "latest.json"
        month_archive_file = self.v1_dir / "archive" / f"{month_str}.json"
        months_index_file = self.v1_dir / "archive" / "months.json"
        manifest_file = self.v1_dir / "manifest.json"

        # 1. 构造月度独立归档索引（仅包含当月，同日重复运行幂等覆盖，最多 31 条）
        existing_entries: list[MonthlyArchiveEntry] = []
        if month_archive_file.exists():
            try:
                old_month = MonthlyArchiveIndex.model_validate_json(
                    month_archive_file.read_text(encoding="utf-8")
                )
                existing_entries = [e for e in old_month.editions if e.date != edition.date]
            except Exception:
                existing_entries = []

        new_entry = MonthlyArchiveEntry(
            edition_id=edition.edition_id,
            date=edition.date,
            generated_at=edition.generated_at,
            article_count=len(edition.articles),
            headline_preview=edition.headline_preview,
            edition_path=edition_rel_path,
            content_sha256=content_sha256,
        )
        merged_entries = sorted(
            [new_entry, *existing_entries],
            key=lambda e: e.date,
            reverse=True,
        )
        month_index = MonthlyArchiveIndex(
            schema_version=1,
            month=month_str,
            updated_at=edition.generated_at,
            editions=merged_entries,
        )

        # 2. 构造全局月份索引（仅保存 YYYY-MM 字符串列表）
        existing_months: set[str] = set()
        if months_index_file.exists():
            try:
                old_months = ArchiveMonthsIndex.model_validate_json(
                    months_index_file.read_text(encoding="utf-8")
                )
                existing_months.update(old_months.months)
            except Exception:
                pass
        existing_months.add(month_str)
        months_index = ArchiveMonthsIndex(
            schema_version=1,
            updated_at=edition.generated_at,
            months=sorted(existing_months, reverse=True),
        )

        # 3. 构造轻量 manifest.json（仅保存最新版本元数据，永不膨胀）
        manifest = Manifest(
            schema_version=1,
            updated_at=edition.generated_at,
            timezone=edition.timezone,
            latest_edition_id=edition.edition_id,
            latest_date=edition.date,
            latest_path="latest.json",
            latest_edition_path=edition_rel_path,
            latest_archive_month=month_str,
            months_index_path="archive/months.json",
            status_path="status/latest_run.json",
            article_count=len(edition.articles),
            headline_preview=edition.headline_preview,
            content_sha256=content_sha256,
        )

        # 4. 构造结构化运行统计（v1/status/latest_run.json 与按月分片 runs-YYYY-MM.json）
        latest_run_file: Path | None = None
        month_runs_file: Path | None = None
        latest_run_json: str | None = None
        month_runs_json: str | None = None

        if run_stats is not None:
            latest_run_file = self.v1_dir / "status" / "latest_run.json"
            month_runs_file = self.v1_dir / "status" / f"runs-{month_str}.json"
            latest_run_json = (
                json.dumps(run_stats.model_dump(mode="json"), ensure_ascii=False, indent=2) + "\n"
            )

            existing_runs: list[PipelineRunStats] = []
            if month_runs_file.exists():
                try:
                    old_runs = MonthlyRunStatsIndex.model_validate_json(
                        month_runs_file.read_text(encoding="utf-8")
                    )
                    existing_runs = [r for r in old_runs.runs if r.run_id != run_stats.run_id]
                except Exception:
                    existing_runs = []

            merged_runs = sorted(
                [run_stats, *existing_runs],
                key=lambda r: r.started_at,
                reverse=True,
            )[:100]
            month_runs_index = MonthlyRunStatsIndex(
                schema_version=1,
                month=month_str,
                updated_at=run_stats.finished_at,
                runs=merged_runs,
            )
            month_runs_json = (
                json.dumps(month_runs_index.model_dump(mode="json"), ensure_ascii=False, indent=2) + "\n"
            )

        # 5. 全部序列化就绪后，按安全顺序原子写盘（最后更新 latest.json 与 manifest.json）
        _atomic_write_json(edition_file, edition_json)
        _atomic_write_json(
            month_archive_file,
            json.dumps(month_index.model_dump(mode="json"), ensure_ascii=False, indent=2) + "\n",
        )
        _atomic_write_json(
            months_index_file,
            json.dumps(months_index.model_dump(mode="json"), ensure_ascii=False, indent=2) + "\n",
        )
        if latest_run_file and month_runs_file and latest_run_json and month_runs_json:
            _atomic_write_json(month_runs_file, month_runs_json)
            _atomic_write_json(latest_run_file, latest_run_json)
        _atomic_write_json(latest_file, edition_json)
        _atomic_write_json(
            manifest_file,
            json.dumps(manifest.model_dump(mode="json"), ensure_ascii=False, indent=2) + "\n",
        )

        # 6. 同步轻量网页版阅读器静态资产（如有）
        if web_source_dir is not None:
            sync_web_assets(web_source_dir, self.output_dir)

        return PublishResult(
            edition_file=edition_file,
            latest_file=latest_file,
            manifest_file=manifest_file,
            month_archive_file=month_archive_file,
            months_index_file=months_index_file,
            latest_run_file=latest_run_file,
            month_runs_file=month_runs_file,
            content_sha256=content_sha256,
        )
