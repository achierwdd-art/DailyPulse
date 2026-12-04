# DailyPulse 项目交接日志（HANDOFF.md）

本文档记录项目当前阶段状态、实测环境版本、真实测试结果、抽样事实核验明细、架构决策及下一阶段待办，供不同 AI Agent 与开发者无缝接手。

---

## 1. 当前项目状态

- **已完成阶段**：
  - **阶段 0**：Git 仓库初始化、Schema v1 数据契约、项目文档与交接体系
  - **阶段 1（含收尾优化）**：Python 云端流水线、`gemini-3.5-flash-lite` 默认模型、503/429/超时有限重试与 180s 全局时间上限、跨媒体同事件去重、主/关联分类与事实/AI简评分离、结构化运行统计（`v1/status/latest_run.json`）及 12 条原文事实抽样核验
  - **阶段 2（全部验收完成）**：原生 HTML/CSS/JS 响应式网页阅读器（`web/`，加固仓库子路径 URL 解析防 404）、GitHub Actions 官方 Pages Artifact 双 Job 部署工作流（`actions/configure-pages@v6` + `upload-pages-artifact@v5` + `deploy-pages@v5`，保留 `gh-pages` 历史持久化 + `.git` 清理 + 密钥防泄漏门禁）、CI 检查工作流，以及真实云端 Ubuntu Linux 首跑与公网 GitHub Pages 上线验收通过
- **当前暂停点**：**阶段 2 全部结项停止**，等待用户指令启动阶段 3 Android 客户端开发。
- **远端仓库与代码基线**：
  - GitHub 仓库：`https://github.com/achierwdd-art/DailyPulse`（SSH 远端：`git@github.com:achierwdd-art/DailyPulse.git`）
  - 分支结构：`main`（源码与工作流）+ `gh-pages`（每日历史归档持久化存储）
  - 阶段 2 代码验证基线提交：`cb70a00`（`DailyPulse CI` 与 `DailyPulse Scheduled Publish` 双绿），最新文档基线见 `git log -n 1`
- **已上线默认数据源 Base URL（供阶段 3 Android 客户端默认配置）**：
  - 网页版阅读器：`https://achierwdd-art.github.io/DailyPulse/`
  - 静态 JSON 根目录：`https://achierwdd-art.github.io/DailyPulse/v1/`
  - 元数据心跳：`https://achierwdd-art.github.io/DailyPulse/v1/manifest.json`
  - 最新日报：`https://achierwdd-art.github.io/DailyPulse/v1/latest.json`
  - 月度归档目录：`https://achierwdd-art.github.io/DailyPulse/v1/archive/months.json`
  - 运行统计：`https://achierwdd-art.github.io/DailyPulse/v1/status/latest_run.json`

---

## 2. 已核实的运行环境与依赖版本（实测记录）

| 组件 | 实测版本 / 配置 | 核实方式 |
| :--- | :--- | :--- |
| Python | `3.12.0` (Windows) | `python --version` |
| `google-genai` | `3.6.1` | 虚拟环境安装并核实 `HttpOptions(retry_options=HttpRetryOptions(attempts=1))` 与 `interactions.create` |
| `feedparser` | `6.0.14` | 虚拟环境安装核实 |
| `pydantic` / `httpx` | `2.14.4` / `0.28.1` | 虚拟环境核实 |
| 默认模型 | `gemini-3.5-flash-lite`（`$0.30/1M in`, `$2.50/1M out`） | 官方 Docs 核实定价 + 实网运行通过 |
| 可选高级模型 | `gemini-4-hydrogen`（`$1.50/1M in`, `$7.50/1M out`） | 官方 Docs 核实定价；测试时段曾返回 `503 high demand`，保留配置可随时切换 |

---

## 3. 真实测试执行记录

### 3.1 单元测试、代码规范与前端语法检查（已执行，全部通过）
- **命令**：
  ```powershell
  pipeline\.venv\Scripts\python.exe -m pytest -v pipeline/tests
  python -m ruff check pipeline/src pipeline/tests
  node --check web/assets/app.js
  ```
- **真实结果**：
  - `pytest`: **22 passed in 1.55s**（覆盖：URL 规范化与跨日去重、跨媒体同事件去重、新闻时效性 `lookback_hours` 过滤与未来时间修正、HTML 与提示词注入逃逸防护、主/关联分类与标签清洗、503/429 有限重试上限、全局时间上限熔断、`DAILYPULSE_USE_SYSTEM_PROXY=false` 无代理直连、美元成本估算、防覆盖失败保护、同日幂等发布、运行统计与网页资产同步、官方 GitHub Pages Artifact 工作流规范与前端仓库子路径 URL 解析校验）
  - `ruff check`: **All checks passed!**
  - `node --check web/assets/app.js`: **JS syntax OK**

### 3.2 升级后真实 Gemini API 流水线与结构化运行统计（已执行，通过）
- **命令**：
  ```powershell
  pipeline\.venv\Scripts\python.exe -m dailypulse.main --output-dir sample-data --skip-history-dedup --save-candidates-snapshot pipeline/dist/candidates_snapshot.json
  ```
- **真实结果**（详见 `sample-data/v1/status/latest_run.json`）：
  - `run_id`: `2026-12-03-142440Z`（日报日期 `2026-12-03`, `Asia/Shanghai`）
  - **信源抓取**：`26/26` 成功（`100.0%`，耗时 `10.17s`），原始 `167` 条 ➔ 去重 `163` 条 ➔ 候选 `65` 条
  - **模型调用**：`gemini-3.5-flash-lite`（实测第 1 次遇 `503 high demand`，按可控有限重试策略等待 `2.0s` 后第 2 次成功，`retry_count=1`，LLM 耗时 `25.12s`）
  - **精选输出**：`20` 条（`ai: 5`, `semiconductor: 7`, `computing: 2`, `finance: 2`, `geopolitics: 2`, `science: 2`），总耗时 `37.27s`
  - **Token 与估算成本**：`input=10,430`, `output=5,606`, `thought=0`, `total=16,036`，估算成本 **`$0.017144`**
  - **防覆盖保护实测**：此前将 `thinking_level` 试设为 `minimal` 时模型仅返回 `15` 条（低于下限 `20`），流水线立即中止并报错，完好保留了上一期 `sample-data/v1/latest.json`。

### 3.3 12 条生成摘要与原始信源快照一对一事实核验（已执行）
抽样覆盖全部 6 大分类共 **12 条**，将 `sample-data/v1/latest.json` 与 `pipeline/dist/candidates_snapshot.json` 逐条比对：

| # | 主分类 / 关联 | 信源 & UTC 时间匹配 | 核心事实/数字核验结果 | 备注 |
| :-: | :--- | :---: | :---: | :--- |
| 1 | `geopolitics` / `finance, semiconductor` | CNBC Technology · `match=True` | **轻微偏差** | 原文为 `today before the Senate`（12-03 周四），模型自行补充了“周三”与“参议院银行委员会”（见下方遗留项） |
| 2 | `ai` / `computing` | The New Stack · `match=True` | **准确** | AWS Ergo 开源权重、Bedrock 价格 `$1/$3`、AI SWE 14.3 分钟/$1.41 与原文一致 |
| 3 | `finance` / `ai` | CNBC Technology · `match=True` | **准确** | 微软 60,000 人买断计划与 AI 重塑劳动力事实一致 |
| 4 | `semiconductor` / `ai` | Tom's Hardware · `match=True` | **准确** | GTC Washington、Nemotron 4 Super / Nemotron 3.5 及出口背景一致 |
| 5 | `science` / `semiconductor` | Phys.org · `match=True` | **准确** | 光的轨道角动量转移至超导体事实准确 |
| 6 | `computing` / `ai` | The New Stack · `match=True` | **准确** | OpenAI 与 SpaceX 结束 3 个月对峙、Astra 进 Grok Build 及额外收费准确 |
| 7 | `ai` / `computing` | Ars Technica AI · `match=True` | **准确** | Gemini 4 Live / Live Translate、0.39 秒延迟、3 倍以上提速准确 |
| 8 | `ai` / `geopolitics` | OpenAI News · `match=True` | **准确** | 8 家科技巨头联合支持 NIST 后量子密码标准准确 |
| 9 | `finance` / `geopolitics` | CNBC Technology · `match=True` | **准确** | 科技巨头响应 NSA 网络安全警告升级后量子加密准确 |
| 10 | `semiconductor` / `computing` | Tom's Hardware · `match=True` | **准确** | 开源 Linux Nvidia 驱动、Tesla V100 26% VRAM 带宽提升、卡间通信与遥测准确 |
| 11 | `geopolitics` / `science` | NPR World · `match=True` | **准确** | 11 月创纪录高温提前 7~8 年、科学家措辞准确 |
| 12 | `science` / `computing` | Phys.org · `match=True` | **准确** | 首次 4D 电子显微镜液体纳米颗粒视频准确 |

### 3.4 GitHub Actions Linux 真实云端首跑与公网 Pages 验收（已执行，全部通过）
- **云端工作流记录（commit `cb70a00`，Ubuntu Linux 原生无代理直连）**：
  - `DailyPulse Scheduled Publish`: **success**（https://github.com/achierwdd-art/DailyPulse/actions/runs/47332938890）
  - `DailyPulse CI`: **success**（https://github.com/achierwdd-art/DailyPulse/actions/runs/47332798041）
- **公网 GitHub Pages 实测访问结果**：
  - 网页版阅读器 `https://achierwdd-art.github.io/DailyPulse/`: **HTTP 200 OK**
  - 元数据清单 `https://achierwdd-art.github.io/DailyPulse/v1/manifest.json`: **HTTP 200 OK**，响应头实测包含标准 **`ETag: W/"6b12afb6-283"`**（满足阶段 3/4 Android 客户端条件请求需求）
  - 运行统计 `https://achierwdd-art.github.io/DailyPulse/v1/status/latest_run.json`: **HTTP 200 OK**
- **云端首跑真实指标（`run_id: 2026-12-04-121811Z`，日报日期 `2026-12-04`）**：
  - 信源抓取：**26/26 成功（100.0%）**，Linux 原生网络仅耗时 **`1.91s`**
  - 数据漏斗：原始 `185` 条 ➔ 去重 `177` 条 ➔ 候选 `65` 条 ➔ 入选 **`25` 条**（`ai: 6, semiconductor: 3, computing: 4, finance: 4, geopolitics: 5, science: 3`）
  - 模型与重试：`gemini-3.5-flash-lite`（云端实测触发 `retry_count=2` 有限退避重试后自动恢复成功，LLM 耗时 `33.71s`，总耗时 `37.93s`）
  - Token 与估算成本：`input=12,242`, `output=7,586`, `thought=0`, `total=19,828`，估算成本 **`$0.022638`**

---

## 4. 已知遗留问题与后续微调建议

1. **短摘要条目偶发时间/子机构外推**：抽样核验第 1 条发现，当单条 RSS 原始摘要很短且仅含 `today` / `the Senate` 时，轻量模型偶发根据记忆补全具体星期几或委员会名。后续可在 Prompt 中注入当日准确星期几，并强调“禁止补充原文未出现的具体机构子部门名与星期”。
2. **跨源同主题语义去重**：抽样第 8 条（OpenAI 官网联合声明）与第 9 条（CNBC 报道 NSA 后量子警告）标题词面差异较大但主题高度相关，后续可在 Prompt 中增加一条“避免在同一期日报内重复入选高度重叠的同一新闻事件”。
3. **次日定时触发与跨日去重实网观察**：首次 `workflow_dispatch` 与 `gh-pages` 初始化均已验证成功，待明日北京时间 06:00（UTC 22:00）首次 `schedule` 定时触发后，可顺带观察平台实际排队延迟及从 `gh-pages` 回读昨日数据进行跨日去重的线上表现。

---

## 5. 功能验证状态矩阵（已实际验证 vs 仍待验证）

| 模块 / 功能点 | 状态 | 验证证据或待验证说明 |
| :--- | :---: | :--- |
| 26 个全球 RSS/Atom 信源并发抓取与单源容错 | **已实际验证** | 本地与 GitHub Ubuntu Linux 均实测 26/26（100%），云端耗时 `1.91s` |
| URL 规范化、跨媒体同事件去重、时效过滤、防注入清洗 | **已实际验证** | `pytest` 22/22 全部通过（本地 + 云端 `DailyPulse CI`） |
| 防幻觉元数据隔离与事实/AI 简评分离 | **已实际验证** | 12 条样本一对一核验元数据 100% 匹配，11/12 事实完全准确（1 条存在轻微子机构/星期外推，见第 4 节） |
| `gemini-3.5-flash-lite` 结构化输出、503 有限重试与成本统计 | **已实际验证** | 本地与云端均实测触发 503 退避重试并自动恢复，单日成本约 `$0.017~$0.023` |
| 防覆盖保护与同日幂等发布 | **已实际验证** | 单元测试覆盖 + 本地 `thinking_level=minimal` 仅返回 15 条时真实触发中止保护 |
| GitHub Actions Linux 原生直连与官方 Pages Artifact 部署 | **已实际验证** | `workflow_dispatch` 首跑 `success`，公网页面与 JSON 均 `HTTP 200 OK` 且返回 `ETag` |
| 首次 `schedule` (`0 22 * * *`) 定时自动触发与排队延迟 | **待实际验证** | 首次上线通过手动 `workflow_dispatch` 完成，需在次日北京时间 06:00 后观察首次定时触发 |
| 云端 `gh-pages` 跨日回读真实历史归档去重 | **待实际验证** | 本地已通过单元测试覆盖，线上需在次日第 2 次云端运行后确认 `历史去重库 > 0` 且两日归档共存 |
| 可选高级模型 `gemini-4-hydrogen` 线上长时可用性 | **待实际验证** | 阶段 1 实测时段曾遇服务端 `503 high demand`，目前已切换默认 `gemini-3.5-flash-lite`，保留随时切换能力 |

---

## 6. 阶段 3 交接规范：Android 原生客户端（暂未开始）

### 6.1 技术选型与本机环境提示
- **核心栈**：Kotlin + Jetpack Compose + Material 3 + Navigation Compose + 精简 MVVM（`ViewModel` + `StateFlow` + `NewsRepository`）
- **本地存储**：`Room`（离线缓存期刊、文章与本地 `isRead` / `isBookmarked` 状态）+ `DataStore Preferences`（数据源 `base_url`、主题与配置）
- **网络与序列化**：`OkHttp`（或轻量 `Retrofit`）+ `kotlinx.serialization`（强制 `ignoreUnknownKeys = true`）
- **依赖注入**：轻量手动 `AppContainer` 构造函数注入，**禁止引入 Hilt/Dagger 或多层空壳 UseCase**
- **本机环境注意点**：本机已安装 `Android CLI` 插件，全局 `java` 为 Java 24，默认路径尚未初始化 Android SDK；启动阶段 3 前请先读取 `android-cli` 技能按需安装 Android SDK 与兼容 AGP 的 JDK 17/21。

### 6.2 开发约束与数据接口
- **严禁端侧密钥**：客户端绝不硬编码或请求任何大模型 API Key。
- **数据接口（严格遵循 `docs/SCHEMA.md` Schema v1）**：
  - 默认 Base URL：`https://achierwdd-art.github.io/DailyPulse/v1/`（支持在设置中切换自定义静态源 URL）
  - 入口文件：`manifest.json`、`latest.json`、`archive/months.json`、`archive/{YYYY-MM}.json`、`editions/{YYYY-MM}/{YYYY-MM-DD}.json`
  - **条件请求与缓存**：支持 `ETag` / `If-None-Match`（`304 Not Modified`）与 `content_sha256` 应用层比对，带有限失败重试。
- **核心展示与交互**：
  - 6 大分类筛选须同时匹配主分类 `category` 与关联分类 `related_categories`（关联匹配可加徽章提示）；
  - 卡片与详情页须视觉区分 **原始新闻事实摘要（`summary_zh` + `key_points`）** 与 **AI 技术/行业简评（`ai_insight`）**；
  - Room 入库合并策略必须保留本地 `isRead` / `isBookmarked`，云端刷新不可覆盖用户收藏；
  - 预留排序（`ArticleRanker`）与本地检索（`SearchProvider`）接口，**不开发**账户体系、商业化、语义搜索与复杂推荐；
  - `WorkManager` 非精确时间窗口同步与系统本地推送通知归属 **阶段 4**（阶段 3 先独立交付可编译、可离线阅读的完整 MVP）。

### 6.3 阶段 3 验收标准
1. `./gradlew testDebugUnitTest` 与 `./gradlew assembleDebug` 100% 真实通过（覆盖 JSON Schema v1 解析、ETag/缓存合并保留本地收藏、离线回退逻辑）。
2. 在模拟器或真机运行，联网成功加载 `https://achierwdd-art.github.io/DailyPulse/v1/` 的真实中文日报，支持分类筛选、历史归档切换、关键词本地搜索、收藏与 Custom Tabs / 浏览器打开原文。
3. 断网并杀进程重启后，已缓存的日报与收藏夹仍可完整离线阅读。
4. 同步更新 `README.md`、`START.md` 与 `docs/HANDOFF.md` 并如实记录测试结果。

---

## 7. 新 Agent 接手最短启动命令

```powershell
# 1. 确认分支、最新提交与工作区干净
git status -sb; git log --oneline -n 5

# 2. 验证现有 Python 流水线 22 项测试与 lint 全部通过
pipeline\.venv\Scripts\python.exe -m pytest -v pipeline/tests
pipeline\.venv\Scripts\python.exe -m ruff check --config pipeline/pyproject.toml pipeline/src pipeline/tests
```
