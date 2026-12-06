# DailyPulse 项目交接日志（HANDOFF.md）

本文档记录项目当前阶段状态、实测环境与构建命令、数据库与缓存架构、V3 视觉定稿，以及下一阶段（3C.2）详细实施与验收标准，供新会话 / 新 Agent 无缝接手。

---

## 1. 当前项目状态

- **已完成阶段**：
  - **阶段 0 / 1 / 2**：Python 云端流水线、Schema v1 静态 JSON 契约、原生网页版阅读器、GitHub Actions 官方 Pages 部署与定时多日归档均已上线稳定运行（线上现已自动累积 `2026-12-06`、`2026-12-05`、`2026-12-04` 多期归档）。
  - **阶段 3A**（已推送 `c80a863`，`DailyPulse CI` 通过）：`android/` 工程、Gradle `8.11.1` Wrapper、Version Catalog、Schema v1 基础 DTO、OkHttp 与最简 MVVM 阅读器。
  - **阶段 3B**（已推送 `d766f8e`，`DailyPulse CI` run `47640015695` 通过）：Room 四表（`editions`、`articles`、`user_article_states`、`http_cache_meta`）与 Schema 导出（`android/app/schemas/.../1.json`，禁用默认破坏性迁移）、Offline-First SSOT（Room `Flow` + `StateFlow`）、按数据源与完整资源 URL 隔离的 ETag / `If-None-Match` / HTTP 304 条件请求与无缓存回退、`manifest.content_sha256` 比对与原始字节 SHA-256 校验、Room 事务原子写入、独立收藏/已读状态持久化、历史归档按需加载，并通过 JVM 单测 10/10 + Room SQLite 仪器测试 3/3 + 模拟器飞行模式强杀进程重启验收。
  - **阶段 3C.1（设计迭代完成定稿）**：完成 UI/UX 三轮迭代并最终确立 **V3 Modern Editorial Tech** 视觉方向，输出完整设计规范 [`docs/UI_DESIGN.md`](UI_DESIGN.md)、基于真实 `2026-12-06` 数据的可交互原型 [`docs/ui-prototype/index.html`](ui-prototype/index.html) 及 2x 高分辨率独立首页浅/深色预览图 [`docs/ui-prototype/previews/`](ui-prototype/previews/)，并完成 `user_article_states` 跨数据源共享语义审计。
- **当前暂停点**：**阶段 3C.1 全部结项并已推送至 `origin/main`**，准备在新会话中启动 **阶段 3C.2（Jetpack Compose 正式界面实现及功能完善）**。
- **已上线默认数据源 Base URL**：`https://achierwdd-art.github.io/DailyPulse/v1/`

---

## 2. Android 构建环境、Gradle Wrapper 与模拟器操作手册

> **严禁污染规则**：不修改系统全局 JDK 24；严禁在任何受 Git 跟踪的文件中硬编码本机 JDK 或 Android SDK 绝对路径。

| 组件 | 已验证版本 / 配置方式 |
| :--- | :--- |
| Gradle Wrapper | `8.11.1`（已提交完整 `android/gradlew`、`android/gradlew.bat`、`android/gradle/wrapper/gradle-wrapper.jar`） |
| AGP / Kotlin / KSP | AGP `8.7.3` / Kotlin `2.0.21` / KSP `2.0.21-1.0.28`（`compileSdk 35`, `minSdk 26`, `targetSdk 35`） |
| Compose BOM / Room / OkHttp | Compose BOM `2024.12.01` / Room `2.6.1` / OkHttp `4.12.0` / `kotlinx-serialization-json` `1.7.3` |
| 构建用 JDK 21（会话隔离） | 使用用户缓存目录下的便携版 Temurin OpenJDK 21 LTS（`$env:USERPROFILE\.gradle\jdks\<jdk-21目录>`），仅在构建终端临时设置 `$env:JAVA_HOME`，不改动系统全局 JDK 24 |
| Android SDK | 本地通过已被 `.gitignore` 忽略的 `android/local.properties`（`sdk.dir=...`）或 `ANDROID_HOME` 指定，已安装 `platforms;android-35`、`build-tools;35.0.0`、`platform-tools`、`cmdline-tools;latest`、`emulator` 与 `system-images;android-35;default;x86_64` |
| 虚拟设备（AVD） | `dailypulse_api35`（Pixel 7 配置，Android 15 x86_64，本机 WHPX 硬件加速可用） |

### 常用构建与模拟器命令（Windows PowerShell）
```powershell
# 1. 在当前会话指定便携 JDK 21 并执行单测与打包
$env:JAVA_HOME = (Get-ChildItem "$env:USERPROFILE\.gradle\jdks" -Directory | Select-Object -First 1 -ExpandProperty FullName)
Set-Location android
.\gradlew.bat testDebugUnitTest assembleDebug

# 2. 启动模拟器（在 Windows 代理环境中须以守护进程/独立窗口模式运行，避免命令退出时回收进程树）
# 若本机同时连接了个人真机与模拟器，务必用 ANDROID_SERIAL / -s 精确锁定模拟器！
emulator -avd dailypulse_api35 -no-boot-anim -no-audio
$env:ANDROID_SERIAL = "emulator-5554"
.\gradlew.bat connectedDebugAndroidTest

# 3. 覆盖安装与启动
adb -s emulator-5554 install -r app\build\outputs\apk\debug\app-debug.apk
adb -s emulator-5554 shell am start -n io.github.achierwdd.dailypulse/.MainActivity
```

---

## 3. 阶段 3B 已稳定运行的数据库与缓存架构（3C.2 严禁破坏）

- **Room 数据库（Schema v1，导出文件 `android/app/schemas/.../1.json`）**：
  - `editions`：复合主键 `(source_key, edition_id)`，含 `is_full_content_loaded`；
  - `articles`：复合主键 `(source_key, edition_id, article_id)` + `CASCADE` 外键关联 `editions`；
  - `user_article_states`：独立主键 `article_id`（跨数据源共享，无级联删除外键，云端刷新绝不覆盖收藏/已读）；
  - `http_cache_meta`：复合主键 `(source_key, resource_url)`（按数据源和完整 URL 双重隔离 ETag/Last-Modified）。
- **已验证测试基线**：
  - Python 流水线：`pytest` **22/22 passed**；
  - Android JVM 单元测试：`Phase3AUnitTests`（6）+ `Phase3BUnitTests`（4）= **10/10 passed**；
  - Android Room 仪器测试（`emulator-5554`）：`DailyPulseDatabaseTest` **3/3 passed**；
  - 模拟器端到端：联网加载 → 收藏 → 历史切换 → 飞行模式断网 + `am force-stop` 强杀重启离线阅读与收藏持久化均已实测通过。

---

## 4. 阶段 3C.2 详细实施要求与验收标准（下一会话执行）

### 4.1 实施要求（严格遵循 `docs/UI_DESIGN.md` V3 最终采用版）
1. **依赖增量**：按需引入稳定版 `androidx.navigation:navigation-compose` 与 `androidx.datastore:datastore-preferences`（继续严禁引入 Hilt/Dagger 或多余依赖）。
2. **视觉与主题系统**：完整落地 V3 Modern Editorial Tech 浅色（纯白 `#FFFFFF` + 低饱和蓝灰 `#EFF3FA` + 品牌蓝 `#2554C7`）与深色（柔和石墨 `#12151C` + 蓝灰层次 `#1B2230` + 雾蓝 `#7AA2F7`）色板、唯一 AI 注释辅色（暖琥珀 `#A16207` / `#D4A054`）、现代无衬线字阶及 `0.9x ~ 1.3x` 阅读字号持久化（DataStore）。
3. **四栏底部导航与六大页面**：
   - **今日首页（Today）**：V3 脉冲品牌 Logo + 搜索按钮、日期与同步时间辅助行、吸顶精简分类栏（支持主分类 + `related_categories` 联合匹配）、**1 条高权重头条（仅在原文存在真实量化数据时显示核心数据模块，严禁编造）+ 2 条简洁次级要闻（「你还需要知道」）+ 去重紧凑「更多资讯」列表（支持 `ArticleRanker` 重要度/时间排序）**；
   - **新闻详情页（Detail）**：标题 → 来源时间 → 原始新闻事实摘要 → 核心要点（精炼不堆叠）→ 原文链接（Custom Tabs）→ **降权注释型 AI 行业简评（左侧 `2dp` 琥珀细线，无大色块）+ 明确免责声明“AI 生成，可能存在误差，请以原始信源为准”**；进入详情自动标记已读；
   - **历史归档页（Archive）**：按月展示 `months.json` / `archive/{YYYY-MM}.json`，支持懒加载与离线缓存状态标识；
   - **收藏页（Bookmarks）**：跨期离线收藏列表，并在 DAO 查询层将收藏角标计数对齐当前 `sourceKey`（零数据库 Schema 变更）；
   - **全屏本地搜索（Search）**：基于 `SearchProvider` 接口离线检索标题、原文标题、摘要、要点、简评、来源与标签，支持关键词高亮与范围切换；
   - **设置页（Settings）**：去开发者术语化分组（阅读与外观、离线存储、高级设置——自定义数据源 `base_url` 校验/切换/恢复默认与隐私说明放入高级设置，清理缓存绝不清除已收藏文章）。
4. **全状态体验**：落地骨架加载、空数据、断网离线条、刷新失败提示与缓存超 24 小时提醒。
5. **不越界**：不修改 Schema v1、Room 表结构与云端 Python 流水线；不提前开发阶段 4 的 WorkManager 后台同步与系统通知。

### 4.2 阶段 3C.2 / 3C.3 验收标准
1. `./gradlew testDebugUnitTest`（覆盖新增 `SearchProvider`、`ArticleRanker`、主/关联分类筛选、DataStore 设置与头条去重逻辑）、`./gradlew connectedDebugAndroidTest` 与 `./gradlew assembleDebug` 100% 通过；
2. 模拟器与真机视觉验收（3C.3）：验证浅/深色首页、详情页（事实/AI 分区）、归档、收藏、搜索、设置与 360dp 小屏 / 大字号 / 断网强杀重启全链路，输出完整实机截图；
3. 复跑 Python 流水线 `pytest` 确保 22/22 零回归。
