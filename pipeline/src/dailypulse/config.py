"""配置加载与环境变量覆盖模块。"""

from __future__ import annotations

import os
from pathlib import Path
from urllib.request import getproxies

import yaml
from dotenv import load_dotenv
from pydantic import BaseModel, Field

from dailypulse.models import CategoryId


class HttpConfig(BaseModel):
    timeout_seconds: float = 15.0
    max_concurrency: int = 8
    user_agent: str = "DailyPulse/0.2 (+https://github.com/dailypulse)"
    use_system_proxy: bool = True
    proxy: str | None = None


def resolve_http_proxy(http_cfg: HttpConfig) -> str | None:
    """按优先级解析代理：显式配置 > 环境变量 > 系统代理（Windows/macOS）。"""
    raw = (
        http_cfg.proxy
        or os.getenv("DAILYPULSE_HTTP_PROXY")
        or os.getenv("HTTPS_PROXY")
        or os.getenv("https_proxy")
        or os.getenv("HTTP_PROXY")
        or os.getenv("http_proxy")
    )
    if not raw and http_cfg.use_system_proxy:
        sys_proxies = getproxies()
        raw = sys_proxies.get("https") or sys_proxies.get("http")
    if not raw:
        return None
    raw = raw.strip()
    if raw and "://" not in raw:
        raw = f"http://{raw}"
    return raw or None


class CategoryQuotaConfig(BaseModel):
    name: str
    target: int = Field(ge=1)
    max_candidates: int = Field(ge=1)


class SelectionConfig(BaseModel):
    min_candidate_articles: int = 25
    max_candidate_articles: int = 65
    min_total_articles: int = 20
    target_total_articles: int = 25
    max_total_articles: int = 30
    lookback_hours: int = 36
    history_dedup_days: int = 5
    title_similarity_threshold: float = 0.72
    category_quotas: dict[CategoryId, CategoryQuotaConfig]
    focus_keywords: list[str] = Field(default_factory=list)


class ModelPricingConfig(BaseModel):
    input: float = 0.0
    output: float = 0.0
    cached_input: float = 0.0


class LLMConfig(BaseModel):
    provider: str = "gemini"
    model: str = "gemini-3.5-flash-lite"
    api_version: str = "v1"
    thinking_level: str = "minimal"
    max_output_tokens: int = 16384
    max_input_chars_per_article: int = 1000
    store: bool = False
    timeout_seconds: int = 60
    max_retries: int = 2
    retry_backoff_seconds: list[float] = Field(default_factory=lambda: [2.0, 5.0])
    pricing_per_million_usd: dict[str, ModelPricingConfig] = Field(default_factory=dict)


class PipelineConfig(BaseModel):
    timezone: str = "Asia/Shanghai"
    max_execution_seconds: int = 180
    http: HttpConfig = Field(default_factory=HttpConfig)
    selection: SelectionConfig
    llm: LLMConfig = Field(default_factory=LLMConfig)


class SourceConfig(BaseModel):
    id: str
    name: str
    url: str
    category: CategoryId
    max_items: int = 12
    weight: float = 1.0
    enabled: bool = True


class SourcesFile(BaseModel):
    sources: list[SourceConfig]


def default_pipeline_root() -> Path:
    return Path(__file__).resolve().parents[2]


def _parse_bool_env(val: str) -> bool:
    return val.strip().lower() in {"1", "true", "yes", "on"}


def load_pipeline_config(
    config_path: Path | None = None,
    env_file: Path | None = None,
) -> PipelineConfig:
    """加载 pipeline.yaml 并应用环境变量覆盖。"""
    root = default_pipeline_root()
    env_path = env_file or (root / ".env")
    if env_path.exists():
        load_dotenv(env_path, override=False)

    cfg_path = config_path or (root / "config" / "pipeline.yaml")
    raw = yaml.safe_load(cfg_path.read_text(encoding="utf-8")) or {}
    cfg = PipelineConfig.model_validate(raw)

    # 支持通过环境变量覆盖核心运行参数
    if tz := os.getenv("DAILYPULSE_TIMEZONE"):
        cfg.timezone = tz.strip()
    if max_exec := os.getenv("DAILYPULSE_MAX_EXECUTION_SECONDS"):
        cfg.max_execution_seconds = int(max_exec.strip())
    if use_sys_proxy := os.getenv("DAILYPULSE_USE_SYSTEM_PROXY"):
        cfg.http.use_system_proxy = _parse_bool_env(use_sys_proxy)
    if model := os.getenv("DAILYPULSE_LLM_MODEL"):
        cfg.llm.model = model.strip()
    if api_version := os.getenv("DAILYPULSE_LLM_API_VERSION"):
        cfg.llm.api_version = api_version.strip()
    if thinking := os.getenv("DAILYPULSE_LLM_THINKING_LEVEL"):
        cfg.llm.thinking_level = thinking.strip()
    if max_out := os.getenv("DAILYPULSE_LLM_MAX_OUTPUT_TOKENS"):
        cfg.llm.max_output_tokens = int(max_out.strip())

    return cfg


def load_sources_config(sources_path: Path | None = None) -> list[SourceConfig]:
    """加载 sources.yaml 并返回所有启用的信源。"""
    root = default_pipeline_root()
    src_path = sources_path or (root / "config" / "sources.yaml")
    raw = yaml.safe_load(src_path.read_text(encoding="utf-8")) or {}
    parsed = SourcesFile.model_validate(raw)
    return [s for s in parsed.sources if s.enabled]
