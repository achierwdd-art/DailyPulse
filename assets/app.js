(() => {
  "use strict";

  // 基于当前脚本绝对地址（<site_root>/assets/app.js）反推 <site_root>/v1/，
  // 无论部署在根域名、GitHub Pages 仓库子路径 (/<repo>/)、/index.html 或无尾斜杠路径下均不会 404。
  function resolveDataRootUrl() {
    if (document.currentScript && document.currentScript.src) {
      return new URL("../v1/", document.currentScript.src).toString();
    }
    const loc = new URL(window.location.href);
    if (!loc.pathname.endsWith("/") && !loc.pathname.endsWith(".html")) {
      loc.pathname += "/";
    }
    return new URL("./v1/", loc).toString();
  }

  const DATA_ROOT_URL = resolveDataRootUrl();

  function buildDataUrl(relPath) {
    const cleanRel = String(relPath || "").replace(/^\/+/, "");
    if (!cleanRel || cleanRel.includes("..")) {
      throw new Error(`非法数据路径: ${relPath}`);
    }
    return new URL(cleanRel, DATA_ROOT_URL).toString();
  }

  const CATEGORY_NAMES = {
    ai: "人工智能",
    semiconductor: "半导体",
    computing: "计算机技术",
    finance: "金融市场",
    geopolitics: "国际政治",
    science: "科学前沿",
  };
  const CATEGORY_ORDER = [
    "ai",
    "semiconductor",
    "computing",
    "finance",
    "geopolitics",
    "science",
  ];

  const state = {
    edition: null,
    months: [],
    monthCache: new Map(),
    selectedCategory: "all",
    searchQuery: "",
  };

  const els = {
    monthSelect: document.getElementById("monthSelect"),
    dateSelect: document.getElementById("dateSelect"),
    themeToggle: document.getElementById("themeToggle"),
    themeIcon: document.getElementById("themeIcon"),
    editionDateBadge: document.getElementById("editionDateBadge"),
    editionTimeMeta: document.getElementById("editionTimeMeta"),
    headlinePreview: document.getElementById("headlinePreview"),
    dailyOverview: document.getElementById("dailyOverview"),
    searchInput: document.getElementById("searchInput"),
    clearSearchBtn: document.getElementById("clearSearchBtn"),
    categoryBar: document.getElementById("categoryBar"),
    resultMeta: document.getElementById("resultMeta"),
    statusBanner: document.getElementById("statusBanner"),
    articleList: document.getElementById("articleList"),
    runStatsLine: document.getElementById("runStatsLine"),
  };

  function initTheme() {
    const saved = localStorage.getItem("dailypulse_theme");
    const prefersDark =
      window.matchMedia && window.matchMedia("(prefers-color-scheme: dark)").matches;
    const theme = saved || (prefersDark ? "dark" : "light");
    applyTheme(theme);

    els.themeToggle.addEventListener("click", () => {
      const next = document.documentElement.dataset.theme === "dark" ? "light" : "dark";
      localStorage.setItem("dailypulse_theme", next);
      applyTheme(next);
    });
  }

  function applyTheme(theme) {
    document.documentElement.dataset.theme = theme;
    els.themeIcon.textContent = theme === "dark" ? "☀" : "☾";
  }

  function showError(message) {
    els.statusBanner.textContent = message;
    els.statusBanner.classList.remove("hidden");
  }

  function clearError() {
    els.statusBanner.textContent = "";
    els.statusBanner.classList.add("hidden");
  }

  async function fetchJson(relPath) {
    const url = buildDataUrl(relPath);
    const resp = await fetch(url, { cache: "no-cache" });
    if (!resp.ok) {
      throw new Error(`加载 ${relPath} 失败（HTTP ${resp.status}）`);
    }
    return resp.json();
  }

  function formatLocalTime(isoUtc) {
    if (!isoUtc) return "";
    const d = new Date(isoUtc);
    if (Number.isNaN(d.getTime())) return isoUtc;
    return d.toLocaleString("zh-CN", {
      month: "2-digit",
      day: "2-digit",
      hour: "2-digit",
      minute: "2-digit",
      hour12: false,
    });
  }

  function safeHref(url) {
    try {
      const parsed = new URL(url);
      if (parsed.protocol === "https:" || parsed.protocol === "http:") {
        return parsed.href;
      }
    } catch {
      return "#";
    }
    return "#";
  }

  function matchesCategory(article, catId) {
    if (catId === "all") return true;
    if (article.category === catId) return true;
    const related = Array.isArray(article.related_categories) ? article.related_categories : [];
    return related.includes(catId);
  }

  function matchesSearch(article, query) {
    if (!query) return true;
    const q = query.toLowerCase();
    const parts = [
      article.title_zh,
      article.title_original,
      article.summary_zh,
      article.ai_insight,
      article.source_name,
      ...(Array.isArray(article.key_points) ? article.key_points : []),
      ...(Array.isArray(article.tags) ? article.tags : []),
    ];
    return parts.some((p) => typeof p === "string" && p.toLowerCase().includes(q));
  }

  function renderCategoryBar() {
    els.categoryBar.textContent = "";
    const articles = state.edition ? state.edition.articles || [] : [];

    const pills = [{ id: "all", label: "全部", count: articles.length }];
    for (const catId of CATEGORY_ORDER) {
      const count = articles.filter((a) => matchesCategory(a, catId)).length;
      pills.push({ id: catId, label: CATEGORY_NAMES[catId] || catId, count });
    }

    for (const pill of pills) {
      const btn = document.createElement("button");
      btn.type = "button";
      btn.className = `cat-pill${state.selectedCategory === pill.id ? " active" : ""}`;
      btn.setAttribute("role", "tab");
      btn.setAttribute("aria-selected", String(state.selectedCategory === pill.id));
      btn.textContent = `${pill.label} (${pill.count})`;
      btn.addEventListener("click", () => {
        state.selectedCategory = pill.id;
        renderCategoryBar();
        renderArticles();
      });
      els.categoryBar.appendChild(btn);
    }
  }

  function buildArticleCard(article) {
    const card = document.createElement("article");
    card.className = "article-card";

    // Top row: badges + importance
    const top = document.createElement("div");
    top.className = "card-top";

    const badges = document.createElement("div");
    badges.className = "card-badges";

    const primaryBadge = document.createElement("span");
    primaryBadge.className = "badge badge-primary";
    primaryBadge.textContent = CATEGORY_NAMES[article.category] || article.category;
    badges.appendChild(primaryBadge);

    const related = Array.isArray(article.related_categories) ? article.related_categories : [];
    for (const rel of related) {
      const relBadge = document.createElement("span");
      relBadge.className = "badge badge-related";
      relBadge.textContent = `关联 · ${CATEGORY_NAMES[rel] || rel}`;
      badges.appendChild(relBadge);
    }

    const imp = document.createElement("span");
    imp.className = "importance";
    const stars = Math.max(1, Math.min(5, Number(article.importance) || 3));
    imp.title = `重要度 ${stars}/5`;
    imp.textContent = "★".repeat(stars) + "☆".repeat(5 - stars);

    top.appendChild(badges);
    top.appendChild(imp);
    card.appendChild(top);

    // Titles
    const titleEl = document.createElement("h3");
    titleEl.className = "card-title-zh";
    const titleLink = document.createElement("a");
    titleLink.href = safeHref(article.source_url);
    titleLink.target = "_blank";
    titleLink.rel = "noopener noreferrer";
    titleLink.textContent = article.title_zh || article.title_original;
    titleEl.appendChild(titleLink);
    card.appendChild(titleEl);

    if (article.title_original) {
      const origEl = document.createElement("p");
      origEl.className = "card-title-orig";
      origEl.textContent = article.title_original;
      card.appendChild(origEl);
    }

    // Objective Fact Block
    const factBlock = document.createElement("div");
    factBlock.className = "fact-block";

    const factLabel = document.createElement("span");
    factLabel.className = "section-label";
    factLabel.textContent = "原始新闻事实摘要";
    factBlock.appendChild(factLabel);

    const summaryEl = document.createElement("p");
    summaryEl.className = "card-summary";
    summaryEl.textContent = article.summary_zh || "";
    factBlock.appendChild(summaryEl);

    if (Array.isArray(article.key_points) && article.key_points.length > 0) {
      const ul = document.createElement("ul");
      ul.className = "key-points";
      for (const kp of article.key_points) {
        const li = document.createElement("li");
        li.textContent = kp;
        ul.appendChild(li);
      }
      factBlock.appendChild(ul);
    }
    card.appendChild(factBlock);

    // Separate AI Insight Block
    if (article.ai_insight && article.ai_insight.trim()) {
      const insightBox = document.createElement("div");
      insightBox.className = "insight-box";

      const insightTitle = document.createElement("span");
      insightTitle.className = "insight-title";
      insightTitle.textContent = "AI 技术与行业简评（非原文事实）";
      insightBox.appendChild(insightTitle);

      const insightText = document.createElement("p");
      insightText.className = "insight-text";
      insightText.textContent = article.ai_insight;
      insightBox.appendChild(insightText);

      card.appendChild(insightBox);
    }

    // Footer: tags + source link
    const footer = document.createElement("div");
    footer.className = "card-footer";

    const tagList = document.createElement("div");
    tagList.className = "tag-list";
    const tags = Array.isArray(article.tags) ? article.tags : [];
    for (const tag of tags) {
      const t = document.createElement("span");
      t.className = "tag";
      t.textContent = `#${tag}`;
      tagList.appendChild(t);
    }

    const sourceMeta = document.createElement("div");
    sourceMeta.className = "source-meta";

    const srcSpan = document.createElement("span");
    srcSpan.textContent = `${article.source_name || "未知信源"} · ${formatLocalTime(article.published_at)}`;
    sourceMeta.appendChild(srcSpan);

    const extLink = document.createElement("a");
    extLink.className = "source-link";
    extLink.href = safeHref(article.source_url);
    extLink.target = "_blank";
    extLink.rel = "noopener noreferrer";
    extLink.textContent = "阅读原文 ↗";
    sourceMeta.appendChild(extLink);

    footer.appendChild(tagList);
    footer.appendChild(sourceMeta);
    card.appendChild(footer);

    return card;
  }

  function renderArticles() {
    els.articleList.textContent = "";
    const all = state.edition ? state.edition.articles || [] : [];
    const filtered = all.filter(
      (a) => matchesCategory(a, state.selectedCategory) && matchesSearch(a, state.searchQuery)
    );

    const catText =
      state.selectedCategory === "all"
        ? "全部分类"
        : `${CATEGORY_NAMES[state.selectedCategory] || state.selectedCategory}（含关联分类）`;
    const searchText = state.searchQuery ? ` · 关键词“${state.searchQuery}”` : "";
    els.resultMeta.textContent = `当前显示 ${filtered.length} / ${all.length} 条 · ${catText}${searchText}`;

    if (filtered.length === 0) {
      const empty = document.createElement("div");
      empty.className = "empty-state";
      empty.textContent = "当前筛选条件下没有匹配的资讯，可尝试切换分类或清空搜索词。";
      els.articleList.appendChild(empty);
      return;
    }

    const frag = document.createDocumentFragment();
    for (const article of filtered) {
      frag.appendChild(buildArticleCard(article));
    }
    els.articleList.appendChild(frag);
  }

  function renderEdition(edition) {
    state.edition = edition;
    els.editionDateBadge.textContent = `${edition.date} 日报`;
    els.editionTimeMeta.textContent = `生成时间：${formatLocalTime(edition.generated_at)} · 共 ${
      (edition.articles || []).length
    } 条`;
    els.headlinePreview.textContent = edition.headline_preview || "";
    els.dailyOverview.textContent = edition.daily_overview || "";

    const stats = edition.stats || {};
    const usage = stats.usage || {};
    const rate =
      stats.sources_attempted > 0
        ? `${stats.sources_succeeded}/${stats.sources_attempted}`
        : "-";
    const cost =
      typeof stats.estimated_cost_usd === "number"
        ? ` · 估算成本 $${stats.estimated_cost_usd.toFixed(5)}`
        : "";
    els.runStatsLine.textContent = `模型：${stats.llm_model || "-"} · 信源：${rate} · Token：${
      usage.total_tokens || 0
    }${cost}`;

    renderCategoryBar();
    renderArticles();
  }

  async function loadMonthArchive(monthStr) {
    if (state.monthCache.has(monthStr)) {
      return state.monthCache.get(monthStr);
    }
    const data = await fetchJson(`archive/${monthStr}.json`);
    state.monthCache.set(monthStr, data);
    return data;
  }

  async function populateDatesForMonth(monthStr, preferredDate) {
    const monthArchive = await loadMonthArchive(monthStr);
    const editions = monthArchive.editions || [];
    els.dateSelect.textContent = "";

    for (const item of editions) {
      const opt = document.createElement("option");
      opt.value = item.date;
      opt.dataset.path = item.edition_path;
      opt.textContent = `${item.date} (${item.article_count}条)`;
      els.dateSelect.appendChild(opt);
    }

    const target =
      editions.find((e) => e.date === preferredDate) || editions[0] || null;
    if (target) {
      els.dateSelect.value = target.date;
    }
    return target;
  }

  async function loadEditionByPath(editionPath, dateStr) {
    clearError();
    try {
      const edition = await fetchJson(editionPath);
      renderEdition(edition);
      if (dateStr) {
        const url = new URL(window.location.href);
        url.searchParams.set("date", dateStr);
        window.history.replaceState({}, "", url.toString());
      }
    } catch (err) {
      showError(err instanceof Error ? err.message : String(err));
    }
  }

  function bindEvents() {
    els.searchInput.addEventListener("input", () => {
      state.searchQuery = els.searchInput.value.trim();
      els.clearSearchBtn.classList.toggle("hidden", !state.searchQuery);
      renderArticles();
    });

    els.clearSearchBtn.addEventListener("click", () => {
      els.searchInput.value = "";
      state.searchQuery = "";
      els.clearSearchBtn.classList.add("hidden");
      renderArticles();
    });

    els.monthSelect.addEventListener("change", async () => {
      try {
        const picked = await populateDatesForMonth(els.monthSelect.value, null);
        if (picked) {
          await loadEditionByPath(picked.edition_path, picked.date);
        }
      } catch (err) {
        showError(err instanceof Error ? err.message : String(err));
      }
    });

    els.dateSelect.addEventListener("change", async () => {
      const selectedOpt = els.dateSelect.selectedOptions[0];
      if (!selectedOpt) return;
      await loadEditionByPath(selectedOpt.dataset.path, selectedOpt.value);
    });
  }

  async function bootstrap() {
    initTheme();
    bindEvents();

    try {
      const manifest = await fetchJson("manifest.json");
      const monthsIndex = await fetchJson(manifest.months_index_path || "archive/months.json");
      state.months = monthsIndex.months || [manifest.latest_archive_month];

      els.monthSelect.textContent = "";
      for (const m of state.months) {
        const opt = document.createElement("option");
        opt.value = m;
        opt.textContent = m;
        els.monthSelect.appendChild(opt);
      }

      const urlDate = new URLSearchParams(window.location.search).get("date");
      const targetMonth =
        urlDate && state.months.includes(urlDate.slice(0, 7))
          ? urlDate.slice(0, 7)
          : manifest.latest_archive_month;

      els.monthSelect.value = targetMonth;
      const targetItem = await populateDatesForMonth(
        targetMonth,
        urlDate || manifest.latest_date
      );

      if (targetItem) {
        await loadEditionByPath(targetItem.edition_path, targetItem.date);
      } else {
        await loadEditionByPath(manifest.latest_path || "latest.json", manifest.latest_date);
      }
    } catch (err) {
      showError(`初始化日报失败：${err instanceof Error ? err.message : String(err)}`);
    }
  }

  bootstrap();
})();
