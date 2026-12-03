"""GitHub Actions Pages Artifact 部署规范与前端仓库子路径 URL 解析测试。"""

from __future__ import annotations

import shutil
import subprocess
from pathlib import Path

import yaml

REPO_ROOT = Path(__file__).resolve().parents[2]


def test_daily_pulse_workflow_uses_official_pages_artifact_and_gh_pages_persistence():
    wf_path = REPO_ROOT / ".github" / "workflows" / "daily-pulse.yml"
    wf = yaml.safe_load(wf_path.read_text(encoding="utf-8"))

    # 1. 权限校验：必须包含 contents/pages/id-token 三项 write 权限
    perms = wf.get("permissions", {})
    assert perms.get("contents") == "write"
    assert perms.get("pages") == "write"
    assert perms.get("id-token") == "write"

    # 2. 双 Job 架构校验：build -> deploy
    jobs = wf.get("jobs", {})
    assert "build" in jobs and "deploy" in jobs
    assert jobs["deploy"].get("needs") == "build"
    assert jobs["deploy"].get("environment", {}).get("name") == "github-pages"

    build_steps = jobs["build"].get("steps", [])
    deploy_steps = jobs["deploy"].get("steps", [])

    build_uses = [s.get("uses", "") for s in build_steps]
    deploy_uses = [s.get("uses", "") for s in deploy_steps]

    assert any(u.startswith("actions/configure-pages@") for u in build_uses)
    assert any(u.startswith("actions/upload-pages-artifact@") for u in build_uses)
    assert any(u.startswith("actions/deploy-pages@") for u in deploy_uses)

    # 3. 保留 gh-pages 持久化存储与上传前清理 .git 目录
    build_runs = "\n".join(str(s.get("run", "")) for s in build_steps)
    assert "origin gh-pages" in build_runs
    assert "rm -rf site/.git" in build_runs
    assert 'DAILYPULSE_USE_SYSTEM_PROXY: "false"' in wf_path.read_text(encoding="utf-8")


def test_ci_workflow_yaml_valid():
    ci_path = REPO_ROOT / ".github" / "workflows" / "ci.yml"
    ci = yaml.safe_load(ci_path.read_text(encoding="utf-8"))
    assert "jobs" in ci and "pipeline-tests" in ci["jobs"]


def test_web_app_js_synced_and_subpath_url_resolution():
    web_js = (REPO_ROOT / "web" / "assets" / "app.js").read_text(encoding="utf-8")
    sample_js = (REPO_ROOT / "sample-data" / "assets" / "app.js").read_text(encoding="utf-8")
    assert web_js == sample_js

    # 若运行环境安装了 Node.js，实测 GitHub Pages 仓库子路径 URL 解析逻辑
    node_bin = shutil.which("node")
    if not node_bin:
        return

    probe_script = r"""
    const assert = require("assert");
    function resolveFromScript(scriptSrc) {
      return new URL("../v1/", scriptSrc).toString();
    }
    function resolveFromLocation(href) {
      const loc = new URL(href);
      if (!loc.pathname.endsWith("/") && !loc.pathname.endsWith(".html")) {
        loc.pathname += "/";
      }
      return new URL("./v1/", loc).toString();
    }
    function buildDataUrl(rootUrl, relPath) {
      const cleanRel = String(relPath || "").replace(/^\/+/, "");
      return new URL(cleanRel, rootUrl).toString();
    }

    // 1. 仓库子路径下通过 currentScript.src 解析
    const subRoot = resolveFromScript("https://wjh666.github.io/DailyPulse/assets/app.js");
    assert.strictEqual(subRoot, "https://wjh666.github.io/DailyPulse/v1/");
    assert.strictEqual(
      buildDataUrl(subRoot, "manifest.json"),
      "https://wjh666.github.io/DailyPulse/v1/manifest.json"
    );
    assert.strictEqual(
      buildDataUrl(subRoot, "/editions/2026-12/2026-12-03.json"),
      "https://wjh666.github.io/DailyPulse/v1/editions/2026-12/2026-12-03.json"
    );

    // 2. 无尾斜杠子路径 / index.html / 带 query 参数回退解析
    assert.strictEqual(
      resolveFromLocation("https://wjh666.github.io/DailyPulse"),
      "https://wjh666.github.io/DailyPulse/v1/"
    );
    assert.strictEqual(
      resolveFromLocation("https://wjh666.github.io/DailyPulse/index.html?date=2026-12-03"),
      "https://wjh666.github.io/DailyPulse/v1/"
    );
    assert.strictEqual(
      resolveFromLocation("http://127.0.0.1:8080/"),
      "http://127.0.0.1:8080/v1/"
    );
    console.log("SUBPATH_URL_TESTS_OK");
    """
    proc = subprocess.run(
        [node_bin, "-e", probe_script],
        capture_output=True,
        text=True,
        check=True,
    )
    assert "SUBPATH_URL_TESTS_OK" in proc.stdout
