"""新闻时效性过滤、有限重试控制、超时熔断与无代理直连测试。"""

from __future__ import annotations

from datetime import datetime, timedelta, timezone
import time

import pytest

from dailypulse.collector import _extract_published_utc, parse_feed_entries
from dailypulse.config import (
    CategoryQuotaConfig,
    HttpConfig,
    LLMConfig,
    ModelPricingConfig,
    PipelineConfig,
    SelectionConfig,
    SourceConfig,
    resolve_http_proxy,
)
from dailypulse.llm.base import PipelineTimeoutError, SummarizationError, estimate_cost_usd
from dailypulse.llm.gemini import GeminiProvider, _is_retryable_exception
from dailypulse.models import CandidateArticle, CategoryId, TokenUsageStats


def _make_config() -> PipelineConfig:
    return PipelineConfig(
        timezone="Asia/Shanghai",
        max_execution_seconds=180,
        http=HttpConfig(use_system_proxy=False),
        selection=SelectionConfig(
            min_candidate_articles=1,
            max_candidate_articles=10,
            min_total_articles=1,
            target_total_articles=2,
            max_total_articles=5,
            lookback_hours=36,
            category_quotas={
                CategoryId.AI: CategoryQuotaConfig(name="人工智能", target=2, max_candidates=5),
            },
        ),
        llm=LLMConfig(
            model="gemini-3.5-flash-lite",
            max_retries=2,
            retry_backoff_seconds=[0.01, 0.01],
            pricing_per_million_usd={
                "gemini-3.5-flash-lite": ModelPricingConfig(
                    input=0.30,
                    output=2.50,
                    cached_input=0.03,
                )
            },
        ),
    )


def test_future_timestamp_clamped_and_missing_timestamp_estimated():
    now = datetime(2026, 12, 3, 12, 0, tzinfo=timezone.utc)
    future_entry = {"published_parsed": (now + timedelta(days=3)).utctimetuple()}
    dt, estimated = _extract_published_utc(future_entry, now)
    assert dt == now
    assert estimated is True

    missing_dt, missing_est = _extract_published_utc({}, now)
    assert missing_dt == now
    assert missing_est is True


def test_collector_filters_out_stale_news_beyond_lookback_hours():
    now = datetime(2026, 12, 3, 12, 0, tzinfo=timezone.utc)
    cutoff = now - timedelta(hours=36)

    fresh_pub = "Thu, 03 Dec 2026 08:00:00 GMT"
    stale_pub = "Sun, 29 Nov 2026 08:00:00 GMT"
    rss_xml = f"""<?xml version="1.0" encoding="UTF-8"?>
    <rss version="2.0"><channel><title>Test</title>
      <item><title>Fresh AI News</title><link>https://example.com/fresh</link><pubDate>{fresh_pub}</pubDate></item>
      <item><title>Stale Old News</title><link>https://example.com/stale</link><pubDate>{stale_pub}</pubDate></item>
    </channel></rss>""".encode("utf-8")

    src = SourceConfig(
        id="test-rss",
        name="Test RSS",
        url="https://example.com/rss",
        category=CategoryId.AI,
    )
    entries, report = parse_feed_entries(
        content=rss_xml,
        source=src,
        now_utc=now,
        cutoff_utc=cutoff,
    )
    assert report.ok is True
    assert len(entries) == 1
    assert entries[0].title_original == "Fresh AI News"


def test_retryable_classification_and_deadline_abort():
    assert _is_retryable_exception(RuntimeError("HTTP 503 Service Unavailable")) is True
    assert _is_retryable_exception(RuntimeError("429 rate limit exceeded")) is True
    assert _is_retryable_exception(TimeoutError("request timed out")) is True
    assert _is_retryable_exception(ValueError("400 Invalid argument")) is False

    # 截止时间已到时，GeminiProvider 必须直接触发 PipelineTimeoutError，禁止发起请求
    cfg = _make_config()
    cand = CandidateArticle(
        candidate_id="C01",
        article_id="0123456789abcdef",
        default_category=CategoryId.AI,
        title_original="Test",
        summary_clean="Test summary",
        source_name="Source",
        source_url="https://example.com/1",
        published_at="2026-12-03T08:00:00Z",
    )
    provider = GeminiProvider(api_key="dummy-key-for-timeout-unit-test")
    with pytest.raises(PipelineTimeoutError):
        provider.curate_and_summarize(
            candidates=[cand],
            edition_date="2026-12-03",
            config=cfg,
            deadline_monotonic=time.monotonic() + 1.0,
        )


def test_gemini_provider_stops_after_limited_retries_on_503(monkeypatch):
    cfg = _make_config()
    calls = {"count": 0}

    class _FakeInteractions:
        def create(self, **kwargs):
            calls["count"] += 1
            raise RuntimeError("503 Service Unavailable")

    class _FakeClient:
        def __init__(self, **kwargs):
            self.interactions = _FakeInteractions()

    monkeypatch.setattr("dailypulse.llm.gemini.genai.Client", _FakeClient)

    cand = CandidateArticle(
        candidate_id="C01",
        article_id="0123456789abcdef",
        default_category=CategoryId.AI,
        title_original="Test",
        summary_clean="Test summary",
        source_name="Source",
        source_url="https://example.com/1",
        published_at="2026-12-03T08:00:00Z",
    )
    provider = GeminiProvider(api_key="dummy-key-for-retry-unit-test")
    with pytest.raises(SummarizationError):
        provider.curate_and_summarize([cand], "2026-12-03", cfg)

    # max_retries=2 -> 总计最多尝试 3 次（初始 1 次 + 重试 2 次），严禁无限重试
    assert calls["count"] == 3


def test_disable_system_proxy_returns_none(monkeypatch):
    for var in ("DAILYPULSE_HTTP_PROXY", "HTTPS_PROXY", "https_proxy", "HTTP_PROXY", "http_proxy"):
        monkeypatch.delenv(var, raising=False)
    http_cfg = HttpConfig(use_system_proxy=False, proxy=None)
    assert resolve_http_proxy(http_cfg) is None


def test_estimate_cost_usd_calculation():
    cfg = _make_config()
    usage = TokenUsageStats(input_tokens=10_000, output_tokens=4_000, thought_tokens=0, total_tokens=14_000)
    # 10_000 * 0.30 / 1e6 + 4_000 * 2.50 / 1e6 = 0.003 + 0.01 = 0.013
    assert estimate_cost_usd("gemini-3.5-flash-lite", usage, cfg.llm) == pytest.approx(0.013, abs=1e-6)
