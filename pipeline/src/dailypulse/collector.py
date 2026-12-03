"""异步并发 RSS/Atom 资讯抓取与时间标准化模块。"""

from __future__ import annotations

import asyncio
import calendar
import logging
from dataclasses import dataclass, field
from datetime import datetime, timedelta, timezone

import feedparser
import httpx

from dailypulse.config import HttpConfig, SourceConfig, resolve_http_proxy
from dailypulse.models import RawFeedEntry

logger = logging.getLogger(__name__)


@dataclass
class SourceFetchReport:
    source_id: str
    source_name: str
    category: str
    ok: bool
    fetched_count: int = 0
    error: str | None = None


@dataclass
class CollectionResult:
    entries: list[RawFeedEntry] = field(default_factory=list)
    reports: list[SourceFetchReport] = field(default_factory=list)

    @property
    def sources_attempted(self) -> int:
        return len(self.reports)

    @property
    def sources_succeeded(self) -> int:
        return sum(1 for r in self.reports if r.ok)


def _extract_published_utc(entry: dict, fallback_utc: datetime) -> tuple[datetime, bool]:
    """解析 feedparser 条目发布时间并统一为 UTC datetime。"""
    for key in ("published_parsed", "updated_parsed", "created_parsed"):
        parsed = entry.get(key)
        if parsed:
            try:
                ts = calendar.timegm(parsed)
                dt = datetime.fromtimestamp(ts, tz=timezone.utc)
                # 防范极端未来时间戳
                if dt > fallback_utc + timedelta(hours=2):
                    return fallback_utc, True
                return dt, False
            except (OverflowError, OSError, ValueError):
                continue
    return fallback_utc, True


def _extract_raw_summary(entry: dict) -> str:
    """从 RSS/Atom 条目中提取尽可能完整的原始摘要文本。"""
    parts: list[str] = []
    summary = entry.get("summary") or entry.get("description") or ""
    if isinstance(summary, str) and summary.strip():
        parts.append(summary)

    content_list = entry.get("content")
    if isinstance(content_list, list):
        for item in content_list:
            if isinstance(item, dict) and item.get("value"):
                val = str(item["value"]).strip()
                if val and val not in parts:
                    parts.append(val)
                break

    return "\n".join(parts)


def parse_feed_entries(
    content: bytes,
    source: SourceConfig,
    now_utc: datetime,
    cutoff_utc: datetime,
) -> tuple[list[RawFeedEntry], SourceFetchReport]:
    """解析 RSS/Atom 字节流并按 lookback_hours 过滤超期旧闻。"""
    parsed = feedparser.parse(content)
    if not parsed.entries:
        err = str(parsed.bozo_exception) if getattr(parsed, "bozo", False) else "空订阅源"
        return [], SourceFetchReport(
            source_id=source.id,
            source_name=source.name,
            category=source.category.value,
            ok=False,
            error=err,
        )

    entries: list[RawFeedEntry] = []
    for item in parsed.entries[: source.max_items]:
        title = (item.get("title") or "").strip()
        link = (item.get("link") or "").strip()
        if not title or not link:
            continue

        published_utc, is_estimated = _extract_published_utc(item, now_utc)
        if published_utc < cutoff_utc:
            continue

        entries.append(
            RawFeedEntry(
                source_id=source.id,
                source_name=source.name,
                source_weight=source.weight,
                default_category=source.category,
                title_original=title,
                summary_raw=_extract_raw_summary(item),
                source_url=link,
                published_at=published_utc,
                published_at_estimated=is_estimated,
            )
        )

    return entries, SourceFetchReport(
        source_id=source.id,
        source_name=source.name,
        category=source.category.value,
        ok=True,
        fetched_count=len(entries),
    )


async def _fetch_one_source(
    client: httpx.AsyncClient,
    semaphore: asyncio.Semaphore,
    source: SourceConfig,
    now_utc: datetime,
    cutoff_utc: datetime,
    hard_timeout: float,
) -> tuple[list[RawFeedEntry], SourceFetchReport]:
    async with semaphore:
        try:
            async def _do_fetch() -> bytes:
                resp = await client.get(source.url, follow_redirects=True)
                resp.raise_for_status()
                return resp.content

            raw_bytes = await asyncio.wait_for(_do_fetch(), timeout=hard_timeout)
            return await asyncio.to_thread(
                parse_feed_entries, raw_bytes, source, now_utc, cutoff_utc
            )
        except asyncio.TimeoutError:
            logger.warning("抓取信源超时 [%s] (>%.0fs)", source.id, hard_timeout)
            return [], SourceFetchReport(
                source_id=source.id,
                source_name=source.name,
                category=source.category.value,
                ok=False,
                error=f"timeout > {hard_timeout:.0f}s",
            )
        except Exception as exc:
            err_msg = f"{type(exc).__name__}: {exc}" if str(exc) else type(exc).__name__
            logger.warning("抓取信源失败 [%s]: %s", source.id, err_msg)
            return [], SourceFetchReport(
                source_id=source.id,
                source_name=source.name,
                category=source.category.value,
                ok=False,
                error=err_msg,
            )


async def collect_feeds(
    sources: list[SourceConfig],
    http_config: HttpConfig,
    lookback_hours: int = 36,
    now_utc: datetime | None = None,
) -> CollectionResult:
    """并发抓取所有启用的 RSS/Atom 源，单源异常不阻塞全局。"""
    current_utc = now_utc or datetime.now(timezone.utc)
    cutoff_utc = current_utc - timedelta(hours=lookback_hours)

    semaphore = asyncio.Semaphore(http_config.max_concurrency)
    headers = {
        "User-Agent": http_config.user_agent,
        "Accept": "application/rss+xml, application/atom+xml, application/xml, text/xml, */*;q=0.8",
    }

    proxy_url = resolve_http_proxy(http_config)
    if proxy_url:
        logger.info("RSS 抓取使用 HTTP 代理: %s", proxy_url)

    hard_timeout = http_config.timeout_seconds + 5.0
    async with httpx.AsyncClient(
        timeout=httpx.Timeout(http_config.timeout_seconds),
        headers=headers,
        proxy=proxy_url,
    ) as client:
        tasks = [
            _fetch_one_source(client, semaphore, src, current_utc, cutoff_utc, hard_timeout)
            for src in sources
        ]
        results = await asyncio.gather(*tasks)

    collection = CollectionResult()
    for items, report in results:
        collection.entries.extend(items)
        collection.reports.append(report)

    return collection
