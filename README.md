# DailyPulse

**DailyPulse** 是一款面向个人长期自用、低成本且易于开源维护的每日全球 AI 与科技热点中文简报系统。采用 **Monorepo + Python 云端流水线 + GitHub Actions + 静态 JSON / 轻量网页版阅读器（GitHub Pages）+ Android 原生客户端（阶段 3+）** 架构，零常驻后端与数据库运维负担。

- **在线网页版日报**：https://achierwdd-art.github.io/DailyPulse/
- **静态 JSON 入口（Manifest）**：https://achierwdd-art.github.io/DailyPulse/v1/manifest.json
- **最新运行统计**：https://achierwdd-art.github.io/DailyPulse/v1/status/latest_run.json

---

## 核心特性与工程原则

1. **零常驻后端 & 端侧零密钥**：全部抓取、去重与 AI 摘要在 GitHub Actions 中完成，`GEMINI_API_KEY` 仅存于 GitHub Secrets，推送前执行密钥防泄漏扫描门禁。
2. **默认低成本高吞吐模型**：默认使用实测稳定的 `gemini-3.5-flash-lite`（单日全量约 1.6 万 Token，估算成本约 `$0.017/天`），保留 `gemini-4-hydrogen` 作为可选高级模型随时切换。
3. **防幻觉元数据隔离 & 事实/简评分离**：
   - URL、发布时间（UTC `Z`）、媒体来源与英文原标题 100% 由 Python 从原始 RSS 回填，绝不由大模型生成。
   - 数据结构与网页 UI 严格区分 **原始新闻事实摘要（`summary_zh` + `key_points`）** 与 **AI 技术/行业简评（`ai_insight`）**。
4. **主分类 + 关联分类 + 多标签**：6 大核心分类（人工智能、半导体、计算机技术、金融市场、国际政治、科学前沿），不强制凑满冷门分类配额，跨领域动态通过 `related_categories` 与多标签精准呈现。
5. **可控有限重试 & 防覆盖保护**：针对 `503`/`429`/网络超时执行有限重试（默认最多 2 次）并设置全局执行时间硬上限（默认 180 秒）；抓取不足或校验失败时中止发布，绝不覆盖上一期正常日报。
6. **原生零框架网页阅读器**：内置纯 HTML/CSS/JS 响应式阅读器，支持深浅色模式、分类筛选（含关联分类）、实时搜索、按月/日历史归档切换及原文直达。
7. **定时调度与 Pages 部署架构**：默认通过 GitHub Actions 在北京时间每日 **06:00**（UTC `22:00`）运行。采用**存储与发布职责分离**设计：`gh-pages` 分支负责持久化历史归档与跨日去重底座，实际站点发布采用官方 Pages Artifact 链路（`actions/configure-pages@v6` + `actions/upload-pages-artifact@v5` + `actions/deploy-pages@v5`），避免 `GITHUB_TOKEN` 推送分支不触发 Pages 构建的限制；注意定时队列在整点高峰可能存在 5～30 分钟延迟。

---

## 目录结构

```text
NewsPaper/
├── README.md
├── START.md                        # 本地启动、测试与 GitHub Pages 上线操作指南
├── .github/workflows/
│   ├── daily-pulse.yml             # 每日 06:00 (UTC+8) 定时发布至 gh-pages + 手动触发
│   └── ci.yml                      # 提交/PR 时的 Ubuntu Linux CI 检查
├── docs/
│   ├── SCHEMA.md                   # 静态 JSON 与运行统计协议规范（Schema v1）
│   ├── UI_DESIGN.md                # 阶段 3C.1 最终确认版（V3 Modern Editorial Tech）UI/UX 设计规范
│   ├── ui-prototype/               # V3 最终交互原型与高分辨率首页浅/深色预览图
│   └── HANDOFF.md                  # 阶段进度、实测记录、构建环境与交接日志
├── web/                            # 原生 HTML/CSS/JS 轻量网页版阅读器（零框架）
│   ├── .nojekyll
│   ├── index.html
│   └── assets/{style.css,app.js}
├── sample-data/                    # 本地完整静态站点样例（含网页与 v1/ 真实数据）
├── android/                        # Android 原生客户端（Kotlin + Jetpack Compose + Material 3 + MVVM + Room）
│   ├── gradlew / gradlew.bat       # Gradle 8.11.1 Wrapper（可复现构建）
│   ├── gradle/libs.versions.toml   # 稳定依赖版本目录（AGP 8.7.3 / Kotlin 2.0.21 / Room 2.6.1）
│   └── app/                        # 主应用模块（minSdk 26, targetSdk 35, 含 Room Schema 导出）
└── pipeline/                       # 云端 Python 数据生产流水线
    ├── pyproject.toml
    ├── .env.example
    ├── config/{pipeline.yaml,sources.yaml}
    ├── src/dailypulse/
    └── tests/
```

---

## 开发路线图

- [x] **阶段 0**：Git 仓库初始化、Schema v1 数据契约、项目文档与交接规范
- [x] **阶段 1**：云端 Python 抓取、跨媒体去重、防注入/防幻觉 Gemini 摘要、有限重试、运行统计与 12 条原文事实核验
- [x] **阶段 2**：原生轻量网页版阅读器、GitHub Actions 定时/手动部署（`gh-pages` 持久化 + 密钥门禁）与 CI 工作流
- [x] **阶段 3A**：Android 工程初始化与最小可用阅读器（Gradle Wrapper、Schema v1 DTO、OkHttp、Material 3 深浅色阅读流与公网数据源实机验证）
- [x] **阶段 3B**：Room 离线缓存、按数据源与资源 URL 隔离的 ETag 条件请求、SHA-256 校验、历史归档及收藏/已读状态持久化
- [x] **阶段 3C.1**：UI/UX 设计规范（V3 Modern Editorial Tech 定稿）、基于真实日报的高保真原型与首页浅/深色预览图
- [ ] **阶段 3C.2**：Jetpack Compose 正式界面实现（四栏底部导航、V3 首页、详情/归档/收藏/搜索/设置与 DataStore 配置）
- [ ] **阶段 3C.3**：真机视觉验收、交互优化与完整回归测试
- [ ] **阶段 4**：WorkManager 非精确窗口同步、后台条件更新与系统本地通知

---

## 相关文档

- 快速启动、本地预览与 GitHub 部署步骤：[`START.md`](START.md)
- 静态 JSON 数据契约规范：[`docs/SCHEMA.md`](docs/SCHEMA.md)
- 真实测试记录、事实核验与 Agent 交接日志：[`docs/HANDOFF.md`](docs/HANDOFF.md)
