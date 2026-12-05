# DailyPulse 项目交接日志（HANDOFF.md）

本文档记录项目当前阶段状态、实测环境版本、数据库与缓存架构、真实测试结果及下一阶段待办，供不同 AI Agent 与开发者无缝接手。

---

## 1. 当前项目状态

- **已完成阶段**：
  - **阶段 0**：Git 仓库初始化、Schema v1 数据契约、项目文档与交接体系
  - **阶段 1**：Python 云端流水线、`gemini-3.5-flash-lite` 默认模型、503/429/超时有限重试、跨媒体同事件去重、结构化运行统计及 12 条原文事实核验
  - **阶段 2**：原生轻量网页阅读器（`web/`）、GitHub Actions 官方 Pages Artifact 双 Job 部署工作流、CI 检查工作流及线上 `schedule` 定时多日归档共存验收通过
  - **阶段 3A**（已推送远端 `c80a863`，`DailyPulse CI` 通过）：`android/` 工程与完整 Gradle 8.11.1 Wrapper 初始化、Schema v1 基础 DTO、OkHttp、最简 MVVM 及 Material 3 深浅色阅读器
  - **阶段 3B（全部验收完成）**：Room 数据库（4 张核心表 + 显式 Schema JSON 导出、禁用默认破坏性迁移）、Offline-First SSOT 架构（Room `Flow` + `StateFlow`）、按数据源与完整资源 URL 隔离的 ETag / `If-None-Match` / HTTP 304 条件请求与无缓存回退、`manifest.content_sha256` 比对与数据完整性校验、Room 事务原子写入、独立用户状态表（收藏/已读持久化）、`months.json` + 月度归档按需下载与历史日期切换、离线提示，以及单元测试 + Room 仪器测试 + 模拟器断网强杀重启验收通过
- **当前暂停点**：**阶段 3B 全部结项停止**，等待用户指令启动阶段 3C（四栏底部导航、6 大主/关联分类筛选、实时搜索、新闻详情、AI 简评独立展示与可配置数据源）。
- **远端仓库与代码基线**：
  - GitHub 仓库：`https://github.com/achierwdd-art/DailyPulse`
  - 分支结构：`main`（源码与工作流）+ `gh-pages`（每日历史归档持久化存储）
- **已上线默认数据源 Base URL**：
  - 静态 JSON 根目录：`https://achierwdd-art.github.io/DailyPulse/v1/`

---

## 2. 已核实的运行环境与依赖版本（实测记录）

| 组件 | 实测版本 / 配置 | 核实方式 |
| :--- | :--- | :--- |
| Python | `3.12.0` (Windows) | `python --version` |
| `google-genai` / `feedparser` / `pydantic` / `httpx` | `3.6.1` / `6.0.14` / `2.14.4` / `0.28.1` | 虚拟环境核实 |
| Android 构建 JDK（会话隔离） | Temurin OpenJDK `21.0.13.1+2` LTS（系统全局 JDK 24 未修改） | 隔离目录调用，Git 仓库零硬编码路径 |
| Gradle Wrapper / AGP | Gradle `8.11.1` / AGP `8.7.3`（`compileSdk 35`, `minSdk 26`, `targetSdk 35`） | `gradlew` 构建验证 |
| Kotlin / KSP / Compose BOM | Kotlin `2.0.21` / KSP `2.0.21-1.0.28` / Compose BOM `2024.12.01` | 官方稳定兼容矩阵 |
| Room / OkHttp / Serialization | Room `2.6.1` / OkHttp `4.12.0` / `kotlinx-serialization-json` `1.7.3` | 单测 + 模拟器仪器测试通过 |

---

## 3. 阶段 3B 数据库结构与缓存策略

### 3.1 Room 数据库表结构（Schema v1，导出路径 `android/app/schemas/.../1.json`）
- **`editions` (`EditionEntity`)**：复合主键 `(source_key, edition_id)`，索引 `(source_key, date)` 与 `(source_key, cached_at_epoch_ms)`；通过 `is_full_content_loaded` 区分“月度归档占位记录”与“完整下载期刊”，月度索引同步绝不降级已完整缓存的期刊。
- **`articles` (`ArticleEntity`)**：复合主键 `(source_key, edition_id, article_id)`，外键关联 `editions(source_key, edition_id)`（`ON DELETE CASCADE`），索引 `(source_key, edition_id, position)` 与 `(article_id)`。
- **`user_article_states` (`UserArticleStateEntity`)**：独立主键 `article_id`，索引 `(is_bookmarked, bookmarked_at_epoch_ms)`，**不与 `articles` 建立级联删除外键**；云端内容刷新、重建文章表或跨期同步绝不覆盖用户的 `is_read`、`read_at_epoch_ms`、`is_bookmarked` 与 `bookmarked_at_epoch_ms`。
- **`http_cache_meta` (`HttpCacheMetaEntity`)**：复合主键 `(source_key, resource_url)`，严格按数据源和完整资源 URL 双重隔离保存 `etag`、`last_modified`、`content_sha256`、`edition_id`。
- **升级策略**：`DailyPulseDatabase.create()` 禁用 `fallbackToDestructiveMigration()`，后续变更必须显式编写 `Migration` 并配合导出 Schema 校验。

### 3.2 条件请求、完整性校验与 Offline-First 策略
1. **SSOT**：Room 为客户端唯一可信数据源，UI 通过 `Flow` -> `StateFlow` 实时响应数据变更；冷启动优先展示本地缓存，无需等待网络。
2. **安全 304 条件请求**：仅当对应 `editionId` 在 Room 中真实存在且 `is_full_content_loaded = 1` 且文章数 > 0 时才携带 `If-None-Match` / `If-Modified-Since`；若本地缓存缺失或无效，或收到 304 后校验缓存无效，强制降级发起无条件请求拉取完整 HTTP 200 正文。
3. **SHA-256 与完整性门禁**：先比对 `manifest.content_sha256`（一致且本地有效时短路跳过正文下载）；下载正文后对原始 UTF-8 字节流计算 SHA-256 校验（与云端 `publisher.py` 逐字节对齐）并检查 `schema_version`、非空文章与必填字段，任何校验失败、网络异常或事务异常均拒绝覆盖且保留旧缓存。
4. **原子写入**：通过 `database.withTransaction` 原子写入 `editions`、`articles` 与 `http_cache_meta`，中途失败自动回滚。

---

## 4. 真实测试执行记录

### 4.1 Python 流水线与云端 CI 回归验证（已执行，全部通过）
- 阶段 3A 推送 `c80a863` 后，GitHub Actions `DailyPulse CI`（run `47534181115`）状态 `completed / success`，线上 GitHub Pages `manifest.json` 与 `latest.json` 均返回 `HTTP 200`。
- 本地 `pipeline\.venv\Scripts\python.exe -m pytest -v pipeline/tests`：**22 passed**。

### 4.2 阶段 3B Android JVM 单元测试（已执行，10/10 全部通过）
- **命令**：`Set-Location android; .\gradlew.bat testDebugUnitTest assembleDebug --console=plain`
- **结果**：`Phase3AUnitTests`（6/6）+ `Phase3BUnitTests`（4/4）= **10/10 passed**，覆盖：
  - Schema v1 真实 `sample-data/v1/` 反序列化与未知字段容错；
  - HTTP 200/304 条件请求、无本地缓存时拒绝采信 304 自动回退无条件请求；
  - `sourceKey` + `resourceUrl` 双重隔离缓存元数据；
  - `manifest.content_sha256` 不匹配、损坏 JSON、数据库事务失败时保留旧缓存；
  - 重复同步保留收藏与已读状态、`months.json` + 月度归档按需拉取与历史日期切换。

### 4.3 Room SQLite 仪器测试（已执行，3/3 全部通过）
- **命令**：`$env:ANDROID_SERIAL = "emulator-5554"; Set-Location android; .\gradlew.bat connectedDebugAndroidTest --console=plain`
- **目标设备**：`dailypulse_api35(AVD) - Android 15`
- **结果**：`DailyPulseDatabaseTest` **3/3 passed**：
  - `transactionRollbackPreservesExistingEditionAndArticles`（验证真实 SQLite 事务中途异常回滚后旧缓存完好）；
  - `repeatedSyncPreservesUserBookmarkAndReadStateInRealSqlite`（验证多次覆盖入库完整保留 `user_article_states` 收藏/已读与时间戳）；
  - `multiEditionCoexistenceAndArchiveStubDoesNotDowngradeFullEdition`（验证多期共存、归档占位不降级完整缓存及跨期收藏去重）。

### 4.4 模拟器端到端离线与杀进程验收（已执行，全部通过）
- **APK 产物**：`android/app/build/outputs/apk/debug/app-debug.apk`（`10,689,816` 字节，约 `10.19 MB`）。
- **实机步骤与结果**：
  1. 在 `emulator-5554` 上干净安装启动，联网拉取公网 `2026-12-05` 日报（24 条）及 `archive/months.json`、`archive/2026-12.json`；
  2. 收藏 `2026-12-05` 首篇文章（顶部实时更新为 `收藏 (1)`），并点击 `2026-12-04` 芯片按需下载并切换展示 `2026-12-04` 历史日报（25 条，芯片更新为 `2026-12-04 · 已缓存`）；
  3. 开启模拟器飞行模式并关闭 Wi-Fi/移动数据，执行 `adb shell am force-stop io.github.achierwdd.dailypulse` 强杀进程后冷启动重启；
  4. 实机截图证实：断网冷启动秒开已缓存的 `2026-12-05` 日报（顶部显示 `离线缓存`），`2026-12-05` 与 `2026-12-04` 均标记 `已缓存`，已收藏文章实心书签完好保留，点击 `收藏 (1)` 成功离线展示收藏夹并给出温和离线提示横幅。

---

## 5. 功能验证状态矩阵

| 模块 / 功能点 | 状态 | 验证证据或待验证说明 |
| :--- | :---: | :--- |
| 云端 Python 流水线、GitHub Pages 部署与定时多日归档 | **已实际验证** | `pytest` 22/22 + 云端 `DailyPulse CI` 通过 + 线上双期归档共存 |
| 阶段 3A：Android 工程骨架、Gradle Wrapper 与最小阅读器 | **已实际验证** | 已推送 `c80a863`，单测与模拟器验证通过 |
| 阶段 3B：Room 四表、Schema 导出、ETag/304、SHA-256、历史归档与离线收藏持久化 | **已实际验证** | JVM 单测 10/10 + Room 仪器测试 3/3 + 模拟器飞行模式强杀重启截图验证通过 |
| 阶段 3C：四栏底部导航（今日/归档/收藏/设置）、主/关联分类筛选、实时搜索、详情页、AI 简评独立区与数据源配置 | **待开发验证** | 下一阶段（3C）实施目标 |
| 阶段 4：WorkManager 后台同步、自动更新与系统通知 | **待开发验证** | 阶段 3C 验收通过后进入阶段 4 |

---

## 6. 已知遗留问题与阶段 3C 交接要点

1. **阶段 3B 刻意保留的极简 UI 范围**：当前在单页顶部以横向芯片条提供历史日期切换与收藏筛选，未引入底部导航、6 大分类筛选、关键词搜索、独立详情页与 `ai_insight` 视觉独立区块，以及 DataStore 自定义数据源设置页——这些均按计划留待 **阶段 3C** 实施。
2. **多月归档懒加载扩展**：当前 `syncArchiveIndex(maxMonths = 3)` 默认自动同步最近 3 个月的归档索引；阶段 3C 构建独立“归档”页面时，可基于同一套 `months.json` 与 `archive/{YYYY-MM}.json` 机制扩展按月点击懒加载更早月份。
3. **本机既有 SDK 目录提示**：若本地 SDK 目录包含带后缀的历史平台目录，Gradle 会打印无害的 `inconsistent location` 警告，不影响构建与运行。
