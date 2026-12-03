# DailyPulse 静态 JSON 数据契约（Schema v1）

本文档定义云端 Python 流水线（生产端）与 Android 客户端（消费端）之间的唯一数据接口契约。所有文件均为纯静态 JSON，默认托管于 GitHub Pages（并保留无缝切换至其他静态主机 / CDN / R2 的能力）。

---

## 1. 全局通用约定

1. **协议版本**：所有 JSON 文件顶层均包含 `"schema_version": 1`。客户端反序列化必须开启 `ignoreUnknownKeys = true`，确保未来新增可选字段不破坏旧版客户端。
2. **时区与时间规范**：
   - **所有时间戳字段**（`updated_at`、`generated_at`、`published_at`）统一使用 **UTC ISO-8601** 格式并以 `Z` 结尾（例如：`2026-12-02T15:30:00Z`）。
   - **日报归属日期**（`date`：`YYYY-MM-DD`）与**归档月份**（`month`：`YYYY-MM`）以及定时计划默认以 `Asia/Shanghai` 时区计算。
3. **元数据源头真实性约束（防幻觉）**：
   - `id`、`title_original`、`source_name`、`source_url`、`published_at` 由 Python 程序基于真实抓取的 RSS/Atom 原始数据直接写入，**禁止由大模型生成或改写**。
   - `id` 为规范化后的 `source_url` 的 SHA-256 哈希前 16 位小写十六进制字符串，保证跨日刷新幂等性。
4. **数据源可切换与条件请求（ETag）**：
   - 所有路径字段均为相对于数据源版本根目录（如 `https://<user>.github.io/<repo>/v1/`）的相对路径，客户端仅需切换 `base_url` 即可切换数据源。
   - 消费端请求 `manifest.json`、`latest.json` 及归档文件时，应优先携带 `If-None-Match`（对应 GitHub Pages 原生返回的 `ETag`）或 `If-Modified-Since` 发起条件请求，命中 `304 Not Modified` 时直接复用本地缓存。
   - 若部署在不支持 `ETag` 的静态源上，客户端可回退使用 `manifest.json` 中的 `latest_edition_id` 与 `content_sha256` 进行应用层增量校验。

---

## 2. 固定新闻分类定义（6 大分类）

| `id` | 中文名称 (`name`) | 重点关注方向 |
| :--- | :--- | :--- |
| `ai` | 人工智能 | 大模型（LLM）、AI Agent、多模态、推理优化、开源模型与评测 |
| `semiconductor` | 半导体 | GPU、CUDA、AI 芯片、HBM、先进制程、晶圆代工、EDA |
| `computing` | 计算机技术 | AI Infra、分布式系统、Linux/内核、编译器、数据库、高价值开源项目 |
| `finance` | 金融市场 | 科技财报、算力资本开支、宏观利率、AI 投融资与全球市场动态 |
| `geopolitics` | 国际政治 | 出口管制、科技监管法规、国际关系与全球地缘动态 |
| `science` | 科学前沿 | 物理、材料、能源突破、量子计算、太空探索与生命科学 |

---

## 3. 静态文件目录布局（反膨胀设计）

```text
v1/
├── manifest.json                   # 仅保存最新一期元数据（体积恒定 < 1 KB，永不膨胀）
├── latest.json                     # 最新一期完整日报（与最新 editions 文件内容一致）
├── archive/
│   ├── months.json                 # 可用归档月份列表（按月倒序）
│   └── 2026-12.json                # 按月独立存储的归档索引（每月最多 31 条轻量记录）
├── editions/
│   └── 2026-12/
│       └── 2026-12-03.json         # 单日完整日报归档
└── status/
    ├── latest_run.json             # 最近一次流水线结构化运行统计（耗时、信源成功率、Token、估算成本）
    └── runs-2026-12.json           # 按月独立存储的运行统计日志
```

---

## 4. 各文件字段规范

### 4.1 `v1/manifest.json`（轻量最新版本元数据）

供客户端后台 `WorkManager`（非精确时间窗口）低流量检查更新。**严禁在此文件中追加历史日期数组**。

```json
{
  "schema_version": 1,
  "updated_at": "2026-12-02T15:30:00Z",
  "timezone": "Asia/Shanghai",
  "latest_edition_id": "2026-12-02",
  "latest_date": "2026-12-02",
  "latest_path": "latest.json",
  "latest_edition_path": "editions/2026-12/2026-12-02.json",
  "latest_archive_month": "2026-12",
  "months_index_path": "archive/months.json",
  "status_path": "status/latest_run.json",
  "article_count": 25,
  "headline_preview": "今日聚焦：开源推理框架突破、新一代 GPU 互连架构与美联储政策动向等 25 条精选",
  "content_sha256": "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"
}
```

### 4.2 `v1/archive/months.json`（可用归档月份索引）

```json
{
  "schema_version": 1,
  "updated_at": "2026-12-02T15:30:00Z",
  "months": [
    "2026-12",
    "2026-11"
  ]
}
```

### 4.3 `v1/archive/YYYY-MM.json`（月度归档索引）

按月份独立切分，客户端按需懒加载指定月份的历史日报列表。

```json
{
  "schema_version": 1,
  "month": "2026-12",
  "updated_at": "2026-12-02T15:30:00Z",
  "editions": [
    {
      "edition_id": "2026-12-02",
      "date": "2026-12-02",
      "generated_at": "2026-12-02T15:30:00Z",
      "article_count": 25,
      "headline_preview": "今日聚焦：...",
      "edition_path": "editions/2026-12/2026-12-02.json",
      "content_sha256": "..."
    }
  ]
}
```

### 4.4 `v1/latest.json` 与 `v1/editions/YYYY-MM/YYYY-MM-DD.json`（完整日报）

```json
{
  "schema_version": 1,
  "edition_id": "2026-12-02",
  "date": "2026-12-02",
  "timezone": "Asia/Shanghai",
  "generated_at": "2026-12-02T15:30:00Z",
  "headline_preview": "用于通知栏与列表页展示的一句话今日速览（不超过 60 字）",
  "daily_overview": "今日全球科技与宏观总览导语（100~200 字，串联当日最重要趋势）",
  "stats": {
    "sources_attempted": 25,
    "sources_succeeded": 23,
    "raw_fetched_count": 210,
    "deduplicated_count": 164,
    "candidates_sent_count": 60,
    "selected_count": 25,
    "llm_provider": "gemini",
    "llm_model": "gemini-3.5-flash-lite",
    "usage": {
      "input_tokens": 10430,
      "output_tokens": 5606,
      "thought_tokens": 0,
      "cached_tokens": 0,
      "total_tokens": 16036
    },
    "estimated_cost_usd": 0.017144,
    "duration_seconds": 37.27
  },
  "categories": [
    { "id": "ai", "name": "人工智能", "count": 5 },
    { "id": "semiconductor", "name": "半导体", "count": 7 },
    { "id": "computing", "name": "计算机技术", "count": 2 },
    { "id": "finance", "name": "金融市场", "count": 2 },
    { "id": "geopolitics", "name": "国际政治", "count": 2 },
    { "id": "science", "name": "科学前沿", "count": 2 }
  ],
  "articles": [
    {
      "id": "a9f3c18b4e201d7f",
      "category": "geopolitics",
      "related_categories": ["semiconductor", "finance"],
      "title_zh": "忠实于原文的专业中文标题",
      "title_original": "Original English Headline From Feed",
      "summary_zh": "纯客观事实中文摘要（80~160 字），仅陈述原文包含的事件、核心数字与参数，不夹带主观分析。",
      "key_points": [
        "客观核心数据或事实要点 1",
        "客观核心数据或事实要点 2"
      ],
      "ai_insight": "独立于原文事实的 AI 技术或行业价值简评（30~75 字），前端视觉上与原文事实严格区分。",
      "source_name": "Hugging Face Blog",
      "source_url": "https://huggingface.co/blog/example",
      "published_at": "2026-12-03T10:15:00Z",
      "importance": 5,
      "tags": ["芯片管制", "NVIDIA"],
      "extensions": {}
    }
  ]
}
```

### 4.5 `v1/status/latest_run.json` 与 `v1/status/runs-YYYY-MM.json`（结构化运行统计）

记录每次执行的真实模型、重试次数、信源连通率、分阶段耗时、Token 明细及按官方单价估算的美元成本：

```json
{
  "schema_version": 1,
  "run_id": "2026-12-03-142440Z",
  "edition_date": "2026-12-03",
  "timezone": "Asia/Shanghai",
  "status": "succeeded",
  "started_at": "2026-12-03T14:24:40Z",
  "finished_at": "2026-12-03T14:25:18Z",
  "duration_seconds": 37.27,
  "stage_durations": {
    "fetch_seconds": 10.17,
    "dedup_select_seconds": 1.95,
    "llm_seconds": 25.12,
    "publish_seconds": 0.0
  },
  "llm_provider": "gemini",
  "llm_model": "gemini-3.5-flash-lite",
  "retry_count": 1,
  "sources_attempted": 26,
  "sources_succeeded": 26,
  "source_success_rate": 1.0,
  "failed_sources": [],
  "raw_fetched_count": 167,
  "deduplicated_count": 163,
  "candidates_sent_count": 65,
  "selected_count": 20,
  "category_counts": { "ai": 5, "semiconductor": 7, "computing": 2, "finance": 2, "geopolitics": 2, "science": 2 },
  "usage": { "input_tokens": 10430, "output_tokens": 5606, "thought_tokens": 0, "cached_tokens": 0, "total_tokens": 16036 },
  "estimated_cost_usd": 0.017144
}
```

---

## 5. 发布防覆盖保护规则

云端 `Publisher` 在写出目标目录前强制执行以下校验，**任何一项不通过即中止任务，严禁覆盖上一期已发布的 `latest.json` 与 `manifest.json`**：
1. 去重后有效候选文章数 `>= min_candidate_articles`（默认 `25`）。
2. 模型精选并经 Python 真实元数据回填后的有效文章数落在 `[min_total_articles, max_total_articles]`（默认 `[20, 30]`）。
3. 每条文章的 `id`、`title_zh`、`title_original`、`summary_zh`、`source_name`、`source_url`、`published_at` 均非空且 `category` 属于 6 大合法枚举。
4. JSON 临时文件写入并重新反序列化校验无误后，再执行原子替换。
