"""URL 规范化、跨日历史窗口去重与跨媒体同事件标题去重模块。"""

from __future__ import annotations

import difflib
import hashlib
import json
import re
from datetime import datetime, timedelta
from pathlib import Path
from urllib.parse import parse_qsl, urlencode, urlsplit, urlunsplit
from zoneinfo import ZoneInfo

from dailypulse.models import RawFeedEntry

# 需要剥离的常见追踪查询参数
_TRACKING_PARAM_PREFIXES = (
    "utm_",
    "mc_",
    "fbclid",
    "gclid",
    "yclid",
    "igshid",
    "spm",
    "ref",
    "source",
    "rss",
)
_TITLE_CLEAN_RE = re.compile(r"[^0-9a-zA-Z\u4e00-\u9fff]+")

# 英文高频功能词与常见新闻套话动词（用于跨媒体同事件核心实词比对）
_STOPWORDS = {
    "the", "a", "an", "to", "of", "in", "on", "for", "with", "at", "by", "from",
    "as", "is", "are", "was", "were", "be", "been", "being", "and", "or", "but",
    "its", "it", "this", "that", "their", "his", "her", "over", "into", "after",
    "about", "under", "more", "most", "up", "out", "now", "says", "said", "report",
    "reports", "reportedly", "new", "latest", "announces", "announced", "launches",
    "launched", "reveals", "revealed", "unveils", "unveiled", "debuts", "introduces",
    "releases", "released", "will", "can", "may", "could", "would", "just", "how",
    "why", "what", "who", "updates", "update", "live", "news",
}


def canonicalize_url(url: str) -> str:
    """规范化 URL：统一小写域名、去除 fragment 与追踪参数。"""
    parts = urlsplit(url.strip())
    scheme = (parts.scheme or "https").lower()
    netloc = parts.netloc.lower()
    if netloc.startswith("www."):
        netloc = netloc[4:]
    path = parts.path.rstrip("/") or "/"

    kept_params = [
        (k, v)
        for k, v in parse_qsl(parts.query, keep_blank_values=False)
        if not any(k.lower().startswith(prefix) for prefix in _TRACKING_PARAM_PREFIXES)
    ]
    kept_params.sort(key=lambda kv: kv[0])
    query = urlencode(kept_params)

    return urlunsplit((scheme, netloc, path, query, ""))


def compute_article_id(canonical_url: str) -> str:
    """基于规范化 URL 生成确定性 16 位十六进制文章 ID。"""
    return hashlib.sha256(canonical_url.encode("utf-8")).hexdigest()[:16]


def _normalize_title_tokens(title: str) -> tuple[str, set[str], set[str]]:
    lowered = title.lower().strip()
    compact = _TITLE_CLEAN_RE.sub(" ", lowered).strip()
    all_tokens = {t for t in compact.split() if len(t) > 1}
    content_tokens = {t for t in all_tokens if t not in _STOPWORDS}
    return compact, all_tokens, content_tokens


def title_similarity(title_a: str, title_b: str) -> float:
    """综合字符序列、全词 Jaccard 与去停用词核心实词重叠度判断跨媒体同事件报道。"""
    norm_a, all_a, core_a = _normalize_title_tokens(title_a)
    norm_b, all_b, core_b = _normalize_title_tokens(title_b)
    if not norm_a or not norm_b:
        return 0.0
    if norm_a == norm_b:
        return 1.0

    seq_ratio = difflib.SequenceMatcher(None, norm_a, norm_b).ratio()
    jaccard = len(all_a & all_b) / len(all_a | all_b) if (all_a and all_b) else 0.0

    # 跨媒体同事件判断：去除停用词与新闻套话动词后，若至少共享 4 个核心实体/实词
    # 且较短标题的核心实词覆盖率高（Overlap Coefficient），判定为同一事件的不同媒体报道
    core_overlap_score = 0.0
    if core_a and core_b:
        shared_core = core_a & core_b
        min_core_len = min(len(core_a), len(core_b))
        if len(shared_core) >= 4 and min_core_len >= 4:
            overlap = len(shared_core) / min_core_len
            core_jaccard = len(shared_core) / len(core_a | core_b)
            # 兼顾短标题覆盖率与整体核心词一致度，避免不同事件因共享公司名误合并
            if overlap >= 0.72 and core_jaccard >= 0.45:
                core_overlap_score = overlap

    return max(seq_ratio, jaccard, core_overlap_score)


def load_recent_published_ids(
    output_dir: Path,
    timezone_name: str,
    lookback_days: int = 5,
    current_edition_date: str | None = None,
) -> set[str]:
    """回读最近 N 天（不含当天）已发布日报中的 article id 集合，实现零数据库跨天去重与同日幂等。"""
    v1_dir = output_dir / "v1"
    editions_root = v1_dir / "editions"
    if not editions_root.exists() or lookback_days <= 0:
        return set()

    tz = ZoneInfo(timezone_name)
    if current_edition_date:
        anchor = datetime.strptime(current_edition_date, "%Y-%m-%d").replace(tzinfo=tz)
    else:
        anchor = datetime.now(tz)

    seen_ids: set[str] = set()
    for delta in range(1, lookback_days + 1):
        day = anchor - timedelta(days=delta)
        month_str = day.strftime("%Y-%m")
        date_str = day.strftime("%Y-%m-%d")
        edition_file = editions_root / month_str / f"{date_str}.json"
        if not edition_file.exists():
            continue
        try:
            data = json.loads(edition_file.read_text(encoding="utf-8"))
            for article in data.get("articles", []):
                aid = article.get("id")
                if isinstance(aid, str) and aid:
                    seen_ids.add(aid)
        except Exception:
            continue
    return seen_ids


def deduplicate_entries(
    entries: list[RawFeedEntry],
    historical_ids: set[str] | None = None,
    title_similarity_threshold: float = 0.72,
) -> list[tuple[RawFeedEntry, str, str]]:
    """执行三级去重：历史已发过滤 -> URL 精确去重 -> 跨媒体同事件标题折叠。

    返回列表元素为 (entry, canonical_url, article_id)。
    """
    hist = historical_ids or set()
    # 先按信源权重降序、摘要长度降序、发布时间降序排序，保证重复时保留质量最高的版本
    ordered = sorted(
        entries,
        key=lambda e: (e.source_weight, len(e.summary_raw), e.published_at.timestamp()),
        reverse=True,
    )

    seen_ids: set[str] = set(hist)
    kept: list[tuple[RawFeedEntry, str, str]] = []
    kept_titles: list[str] = []

    for entry in ordered:
        canon_url = canonicalize_url(entry.source_url)
        article_id = compute_article_id(canon_url)
        if article_id in seen_ids:
            continue

        is_similar = any(
            title_similarity(entry.title_original, existing_title) >= title_similarity_threshold
            for existing_title in kept_titles
        )
        if is_similar:
            continue

        seen_ids.add(article_id)
        kept.append((entry, canon_url, article_id))
        kept_titles.append(entry.title_original)

    return kept
