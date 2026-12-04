# DailyPulse 快速启动与云端上线手册（START.md）

---

## 1. 本地运行与测试（Windows PowerShell）

### 1.1 初始化环境与配置密钥

```powershell
# 1. 创建虚拟环境并安装依赖
python -m venv --system-site-packages pipeline/.venv
pipeline\.venv\Scripts\python.exe -m pip install -U "google-genai>=3.6.1" feedparser httpx pydantic PyYAML python-dotenv tzdata pytest ruff
Set-Content -Path pipeline\.venv\Lib\site-packages\dailypulse.pth -Value "$PWD\pipeline\src"

# 2. 复制并填写 Gemini API Key（pipeline/.env 已被 .gitignore 忽略，切勿提交）
Copy-Item pipeline\.env.example pipeline\.env
```

### 1.2 运行测试与代码检查

```powershell
pipeline\.venv\Scripts\python.exe -m pytest -v pipeline/tests
pipeline\.venv\Scripts\python.exe -m ruff check --config pipeline/pyproject.toml pipeline/src pipeline/tests
node --check web/assets/app.js
```

### 1.3 生成真实日报并在本地浏览器预览网页版阅读器

```powershell
# 运行真实流水线（默认使用 gemini-3.5-flash-lite，同时同步 web/ 到 sample-data/）
pipeline\.venv\Scripts\python.exe -m dailypulse.main --output-dir sample-data --skip-history-dedup

# 切换可选高级模型示例：
# $env:DAILYPULSE_LLM_MODEL='gemini-4-hydrogen'; pipeline\.venv\Scripts\python.exe -m dailypulse.main --output-dir sample-data --skip-history-dedup

# 启动本地静态服务器预览网页版阅读器
python -m http.server 8080 -d sample-data
# 打开浏览器访问: http://127.0.0.1:8080
```

---

## 2. GitHub Actions + GitHub Pages 上线操作步骤

只需 3 步即可完成全自动云端部署（Linux 原生直连，不依赖任何本地代理）：

### 步骤 A：创建 GitHub 仓库并推送代码
1. 登录 GitHub，点击右上角 **+** -> **New repository**，创建仓库（例如 `DailyPulse`，建议公开仓库以免费使用 GitHub Pages）。
2. 在本地仓库根目录 `e:\Antigravity\NewsPaper` 关联远端并推送 `main` 分支：
   ```powershell
   git remote add origin https://github.com/<你的GitHub用户名>/<仓库名>.git
   git push -u origin main
   ```

### 步骤 B：配置 `GEMINI_API_KEY` Secret 并启用 GitHub Actions Pages
1. 打开 GitHub 仓库页面 -> **Settings** -> 左侧 **Secrets and variables** -> **Actions**。
2. 点击 **New repository secret**：
   - Name: `GEMINI_API_KEY`
   - Secret: 填入你的 Gemini API Key
3. 点击 **Add secret** 保存。
4. 打开仓库 **Settings** -> 左侧 **Pages**：
   - **Build and deployment / Source**：选择 **`GitHub Actions`**（采用官方 `configure-pages` + `upload-pages-artifact` + `deploy-pages` 部署机制；`gh-pages` 分支仅用于每日持久化保存历史归档，不依赖分支推送触发构建）。

### 步骤 C：首次手动触发工作流并验证线上站点
1. 打开仓库 **Actions** 页面 -> 选择左侧 **DailyPulse Scheduled Publish** -> 点击 **Run workflow** -> 保持默认参数点击绿色 **Run workflow**。
2. 等待约 1 分钟，`build`（抓取、摘要、持久化历史到 `gh-pages`、上传 artifact）与 `deploy`（官方部署 Pages）两个 Job 依次完成后，可直接在工作流 Summary 中查看信源成功率、Token 成本与自动输出的线上访问地址：
   - 网页版阅读器：`https://<你的GitHub用户名>.github.io/<仓库名>/`
   - 最新元数据 API：`https://<你的GitHub用户名>.github.io/<仓库名>/v1/manifest.json`
   - 最新日报 API：`https://<你的GitHub用户名>.github.io/<仓库名>/v1/latest.json`
   - 运行统计 API：`https://<你的GitHub用户名>.github.io/<仓库名>/v1/status/latest_run.json`

> **定时说明**：此后每日北京时间 **06:00**（UTC `22:00`）自动运行。GitHub Actions 定时任务可能存在 5～30 分钟平台排队延迟，属正常现象。
