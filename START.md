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

---

## 3. Android 客户端本地构建、测试与安装（阶段 3A+）

### 3.1 环境前置要求
- **JDK**：需要兼容 AGP 8.7.x 的 **JDK 17 或 JDK 21**（若系统全局 `JAVA_HOME` 为更高版本如 JDK 24，可在构建终端临时设置 `$env:JAVA_HOME` 指向本地 JDK 17/21，无需修改系统全局环境变量）。
- **Android SDK**：安装 `platforms;android-35` 与 `build-tools;35.0.0`（或通过环境变量 `ANDROID_HOME` 指定，或在已被 Git 忽略的 `android/local.properties` 中写入 `sdk.dir=<你的SDK路径>`）。

### 3.2 运行单元测试与构建 Debug APK

```powershell
# 进入 android 目录（按需在当前会话指定 JDK 17/21 路径）
Set-Location android
# 示例：$env:JAVA_HOME = "$env:USERPROFILE\.gradle\jdks\<你的JDK21目录>"

# 1. 执行 JVM 单元测试（Schema v1 解析、ETag/304 条件请求、SHA-256 校验与 Offline-First 测试）
.\gradlew.bat testDebugUnitTest

# 2. 执行 Room SQLite 仪器测试（需连接模拟器或真机，建议通过 ANDROID_SERIAL 指定目标设备）
# $env:ANDROID_SERIAL = "emulator-5554"
.\gradlew.bat connectedDebugAndroidTest

# 3. 构建 Debug APK
.\gradlew.bat assembleDebug
```

- 构建产物路径：`android/app/build/outputs/apk/debug/app-debug.apk`

### 3.3 安装至模拟器或真机

```powershell
# 确认设备在线（USB 调试真机或已启动的 Android 模拟器）
adb devices

# 覆盖安装并启动 DailyPulse
adb install -r app\build\outputs\apk\debug\app-debug.apk
adb shell am start -n io.github.achierwdd.dailypulse/.MainActivity
```
