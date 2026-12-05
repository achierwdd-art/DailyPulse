# DailyPulse 项目交接日志（HANDOFF.md）

本文档记录项目当前阶段状态、实测环境版本、真实测试结果、抽样事实核验明细、架构决策及下一阶段待办，供不同 AI Agent 与开发者无缝接手。

---

## 1. 当前项目状态

- **已完成阶段**：
  - **阶段 0**：Git 仓库初始化、Schema v1 数据契约、项目文档与交接体系
  - **阶段 1（含收尾优化）**：Python 云端流水线、`gemini-3.5-flash-lite` 默认模型、503/429/超时有限重试与 180s 全局时间上限、跨媒体同事件去重、主/关联分类与事实/AI简评分离、结构化运行统计（`v1/status/latest_run.json`）及 12 条原文事实抽样核验
  - **阶段 2（全部验收完成）**：原生 HTML/CSS/JS 响应式网页阅读器（`web/`）、GitHub Actions 官方 Pages Artifact 双 Job 部署工作流、CI 检查工作流，以及真实云端 Ubuntu Linux 首跑与定时发布验收通过
  - **阶段 3A（全部验收完成）**：`android/` 工程与完整 Gradle 8.11.1 Wrapper 初始化、Version Catalog 稳定版本锁定、Schema v1 基础 DTO（`kotlinx.serialization` 开启 `ignoreUnknownKeys = true`）、OkHttp 有限重试客户端、最简 MVVM（`AppContainer` + `NewsRepository` + `FeedViewModel`）、Material 3 深浅色原生阅读界面，以及连接真实公网数据源的单元测试、APK 构建与 Android 35 模拟器安装截图验收
- **当前暂停点**：**阶段 3A 全部结项停止**，等待用户指令启动阶段 3B（Room 离线缓存、ETag 条件请求、历史归档、收藏与已读持久化）。
- **远端仓库与代码基线**：
  - GitHub 仓库：`https://github.com/achierwdd-art/DailyPulse`（SSH 远端：`git@github.com:achierwdd-art/DailyPulse.git`）
  - 分支结构：`main`（源码与工作流）+ `gh-pages`（每日历史归档持久化存储）
- **已上线默认数据源 Base URL（Android 客户端默认配置）**：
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
| `google-genai` / `feedparser` | `3.6.1` / `6.0.14` | 虚拟环境安装核实 |
| `pydantic` / `httpx` | `2.14.4` / `0.28.1` | 虚拟环境核实 |
| 默认模型 | `gemini-3.5-flash-lite`（`$0.30/1M in`, `$2.50/1M out`） | 官方 Docs 核实定价 + 实网运行通过 |
| Android 构建 JDK（会话隔离） | Temurin OpenJDK `21.0.13.1+2` LTS（不修改系统全局 JDK 24） | 用户缓存目录隔离调用，Git 仓库零硬编码路径 |
| Gradle Wrapper / AGP | Gradle `8.11.1` / AGP `8.7.3`（`compileSdk 35`, `minSdk 26`, `targetSdk 35`） | `.\gradlew.bat testDebugUnitTest assembleDebug` 实测通过 |
| Kotlin / Compose BOM | Kotlin `2.0.21` / Compose BOM `2024.12.01` | 官方稳定版本矩阵验证 |
| OkHttp / Kotlinx Serialization | `4.12.0` / `1.7.3` | 单元测试与模拟器实网验证通过 |

---

## 3. 真实测试执行记录

### 3.1 Python 流水线单元测试、代码规范与前端语法检查（已执行，全部通过）
- `pipeline\.venv\Scripts\python.exe -m pytest -v pipeline/tests`: **22 passed**
- `ruff check`: **All checks passed!**
- `node --check web/assets/app.js`: **JS syntax OK**

### 3.2 12 条生成摘要与原始信源快照一对一事实核验（阶段 1 已执行）
- 覆盖全部 6 大分类共 **12 条**，元数据（URL、UTC 时间、来源名、英文原标题）100% 匹配，11/12 核心事实与数字完全准确，1 条存在短摘要星期/子机构外推（见第 4 节）。

### 3.3 GitHub Actions 真实云端首跑与定时触发验收（已执行，全部通过）
- **云端手动首跑（`2026-12-04` 期）**：26/26 信源成功，入选 25 条，总耗时 `37.93s`，成本 `$0.022638`。
- **云端首次 `schedule` 定时运行（`run_id: 2026-12-05-224752Z`，日报日期 `2026-12-05`）**：
  - UTC `2026-12-04T22:47:52Z`（北京时间 `06:47:52`，平台排队延迟约 48 分钟）自动触发成功；
  - 信源抓取 `26/26`（100%，耗时 `1.59s`），`retry_count=0`，总耗时 `21.35s`，入选 `24` 条，估算成本 `$0.018543`；
  - `archive/2026-12.json` 已验证 `2026-12-05`（24 条）与 `2026-12-04`（25 条）多期归档共存，且 `manifest.json` 正常返回标准 `ETag`。

### 3.4 阶段 3A Android 客户端单元测试、构建与模拟器实网验证（已执行，全部通过）
- **命令**：
  ```powershell
  Set-Location android
  .\gradlew.bat testDebugUnitTest assembleDebug --console=plain
  ```
- **单元测试结果**：`Phase3AUnitTests` **6/6 passed（0 failures, 耗时 0.455s）**，覆盖：
  - 真实 `sample-data/v1/manifest.json` 与 `latest.json` Schema v1 反序列化；
  - `ignoreUnknownKeys = true` 未来未知字段兼容；
  - `StaticFeedClient` + `MockWebServer` 正常拉取与 `503` 瞬态错误有限退避重试恢复；
  - `404` 快速失败与 `..` 路径穿越安全拦截；
  - `FeedViewModel` 首次加载失败重试、刷新失败保留已有日报内容并提示错误、深浅色主题状态循环切换；
  - UTC ISO-8601 `Z` 时间戳转北京时间格式化与 6 大分类中文名称映射。
- **APK 打包产物**：`android/app/build/outputs/apk/debug/app-debug.apk`（`10,424,899` bytes，约 `9.94 MB`）。
- **Android 35 模拟器（`dailypulse_api35`, x86_64, WHPX 硬件加速）实机安装与公网加载验收**：
  - 安装启动 `io.github.achierwdd.dailypulse/.MainActivity` 后，成功直连 `https://achierwdd-art.github.io/DailyPulse/v1/` 加载线上 `2026-12-05` 期 24 条真实中文简报；
  - 实机验证并截图确认：日报日期徽章、更新时间、一句话速览、今日总览导语、主分类徽章、中英文标题、客观事实中文摘要、来源名称、深浅色主题实时切换（含系统状态栏/导航栏 Edge-to-Edge 联动）、手动刷新以及点击“阅读原文”调起浏览器访问原文链接均工作正常。

---

## 4. 已知遗留问题与后续阶段说明

1. **阶段 3A 范围边界内的待演进项（按计划留待阶段 3B / 3C / 阶段 4）**：
   - **离线持久化与 ETag 条件请求（阶段 3B）**：阶段 3A 仅作内存态展示，冷启动断网时展示错误提示页并提供重试按钮，尚未接入 Room 本地数据库与 `If-None-Match` / `304` 缓存；
   - **多栏导航、分类筛选、搜索、详情页与 AI 简评独立展示（阶段 3C）**：阶段 3A 为单页最小可用阅读器，仅展示纯客观新闻事实摘要 `summary_zh`，`key_points`、`ai_insight` 独立分区卡片、6 大分类（含 `related_categories`）筛选、关键词搜索与自定义数据源设置将在阶段 3C 实现；
   - **后台同步与本地通知（阶段 4）**：`WorkManager` 非精确窗口同步与通知栏推送归属阶段 4。
2. **本地 SDK 目录提示**：若本地 Android SDK 的 `platforms` 下存在带后缀的历史目录（如 `android-37.0-2`），Gradle / `avdmanager` 会打印一条无害的 `Observed package id ... in inconsistent location` 警告，不影响 `compileSdk 35` 编译与模拟器运行。
3. **云端流水线微调备忘（非阻塞）**：短 RSS 原文偶发星期/子机构外推与同主题跨源语义重叠，后续按需微调 Prompt 即可。

---

## 5. 功能验证状态矩阵（已实际验证 vs 仍待验证）

| 模块 / 功能点 | 状态 | 验证证据或待验证说明 |
| :--- | :---: | :--- |
| 26 个全球 RSS/Atom 信源并发抓取与单源容错 | **已实际验证** | 本地与 GitHub Ubuntu Linux 多次实测 26/26（100%） |
| URL 规范化、跨媒体同事件去重、时效过滤、防注入清洗 | **已实际验证** | `pytest` 22/22 全部通过（本地 + 云端 `DailyPulse CI`） |
| 防幻觉元数据隔离与事实/AI 简评分离 | **已实际验证** | 12 条样本一对一核验元数据 100% 匹配，11/12 事实完全准确 |
| GitHub Actions 官方 Pages 部署、`schedule` 定时触发与多日归档共存 | **已实际验证** | `2026-12-04`（手动）与 `2026-12-05`（定时 `0 22 * * *`）双期在线共存，返回标准 `ETag` |
| 阶段 3A：Android 最小可用阅读器（DTO + OkHttp + MVVM + Material 3 深浅色） | **已实际验证** | `testDebugUnitTest` 6/6 通过、`assembleDebug` 成功、Android 35 模拟器加载公网 `2026-12-05` 日报并完成浅色/深色/原文跳转截图验证 |
| 阶段 3B：Room 离线缓存、按源与 URL 隔离的 ETag/304 校验、历史归档与收藏/已读持久化 | **待开发验证** | 下一阶段（3B）实施目标 |
| 阶段 3C：四栏底部导航、主/关联分类筛选、实时搜索、详情页、AI 简评独立区与数据源配置 | **待开发验证** | 阶段 3B 验收通过后进入阶段 3C |
| 阶段 4：WorkManager 后台同步与系统通知 | **待开发验证** | 阶段 3C 验收通过后进入阶段 4 |

---

## 6. 后续阶段交接规范（阶段 3B / 3C / 阶段 4）

1. **阶段 3B（下一阶段目标）**：
   - 引入稳定版 `Room`（KSP）与 `DataStore Preferences`；
   - 实现日报期刊、文章及用户本地 `isRead` / `isBookmarked` 状态持久化（云端刷新或覆盖入库严禁丢失本地收藏与已读状态）；
   - 实现 `ETag` / `If-None-Match` 条件请求与 `content_sha256` 校验：**缓存元数据必须按数据源 `base_url` 与资源完整 URL 隔离，且仅当本地对应缓存记录真实有效时才发送条件请求或采信 `304 Not Modified`**；
   - 实现按月/按日历史归档数据拉取与离线缓存。
2. **阶段 3C**：
   - 完善 **今日、归档、收藏、设置** 四个底部导航入口；
   - 实现 6 大分类筛选（同时匹配 `category` 与 `related_categories`）、实时本地关键词搜索、新闻详情页、`ai_insight` 视觉独立展示、可配置静态数据源 URL 及完整客户端测试。
3. **阶段 4**：
   - `WorkManager` 非精确窗口后台同步、自动更新与系统本地通知。

---

## 7. 新 Agent 接手最短启动命令

```powershell
# 1. 确认分支、最新提交与工作区状态
git status -sb; git log --oneline -n 5

# 2. 验证 Python 流水线 22 项单元测试
pipeline\.venv\Scripts\python.exe -m pytest -v pipeline/tests

# 3. 验证 Android 客户端单元测试与 Debug 构建（在会话中指定兼容的本地 JDK 17/21 路径）
# $env:JAVA_HOME = "<你的本地JDK17或JDK21目录>"
Set-Location android; .\gradlew.bat testDebugUnitTest assembleDebug
```
