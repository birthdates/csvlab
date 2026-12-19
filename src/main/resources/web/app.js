(() => {
  const state = {
    datasets: [],
    activeId: null,
    activeData: null,
    sortCol: null,
    sortAsc: true,
    lastSql: "SELECT * LIMIT 25",
    exportFormat: "csv",
    exportContent: "",
    exportExt: "csv",
  };

  const $ = (sel) => document.querySelector(sel);
  const $$ = (sel) => Array.from(document.querySelectorAll(sel));

  function showError(msg) {
    const el = $("#error-banner");
    el.textContent = msg;
    el.classList.remove("hidden");
  }
  function clearError() {
    $("#error-banner").classList.add("hidden");
  }

  async function api(url, opts = {}) {
    const res = await fetch(url, {
      headers: { "Content-Type": "application/json" },
      ...opts,
    });
    const data = await res.json();
    if (!res.ok) throw new Error(data.error || `HTTP ${res.status}`);
    return data;
  }

  function escapeHtml(s) {
    return String(s).replace(/&/g, "&amp;").replace(/</g, "&lt;").replace(/>/g, "&gt;").replace(/"/g, "&quot;");
  }

  async function loadDatasets(selectId) {
    const data = await api("/api/datasets");
    state.datasets = data.datasets;
    renderSidebar();
    const target = selectId || state.activeId || (state.datasets[0] && state.datasets[0].id);
    if (target) await selectDataset(target);
  }

  function renderSidebar() {
    const list = $("#dataset-list");
    list.innerHTML = state.datasets
      .map(
        (d) => `
      <div class="ds-item ${d.id === state.activeId ? "active" : ""}" data-id="${escapeHtml(d.id)}">
        <span class="ds-title">${escapeHtml(d.name)}</span>
        <span class="ds-count">${d.rows}</span>
      </div>`
      )
      .join("");
    list.querySelectorAll(".ds-item").forEach((el) => {
      el.addEventListener("click", () => selectDataset(el.dataset.id));
    });
  }

  async function loadHistory() {
    const data = await api("/api/history");
    const list = $("#history-list");
    list.innerHTML = (data.history || [])
      .slice(0, 12)
      .map(
        (h) =>
          `<div class="hist-item" title="${escapeHtml(h.sql)}" data-sql="${escapeHtml(h.sql)}" data-ds="${escapeHtml(h.datasetId)}">${escapeHtml(h.sql)}</div>`
      )
      .join("");
    list.querySelectorAll(".hist-item").forEach((el) => {
      el.addEventListener("click", async () => {
        if (el.dataset.ds && el.dataset.ds !== state.activeId) {
          await selectDataset(el.dataset.ds);
        }
        $("#sql-input").value = el.dataset.sql;
        switchTab("sql");
        runQuery();
      });
    });
  }

  async function selectDataset(id) {
    clearError();
    state.activeId = id;
    state.sortCol = null;
    renderSidebar();
    const ds = await api(`/api/datasets/${encodeURIComponent(id)}?page=1&pageSize=200`);
    state.activeData = ds;
    $("#active-name").textContent = ds.name;
    $("#active-meta").textContent = `${ds.rowCount} rows × ${ds.colCount} cols`;
    const warn = $("#warning-banner");
    if (ds.warnings && ds.warnings.length > 0) {
      warn.textContent = ds.warnings.slice(0, 3).join(" | ");
      warn.classList.remove("hidden");
    } else {
      warn.classList.add("hidden");
    }
    if (ds.headers.length >= 3) {
      const grpCol = ds.headers[2];
      $("#preset-agg").dataset.sql = `SELECT ${grpCol}, COUNT(*) AS total GROUP BY ${grpCol} ORDER BY total DESC`;
    }
    renderDataTable();
    renderProfile();
  }

  function renderDataTable() {
    const ds = state.activeData;
    if (!ds) return;
    const filter = ($("#quick-filter").value || "").toLowerCase();
    let rows = ds.rows.slice();
    if (filter) {
      rows = rows.filter((r) => r.some((c) => c.toLowerCase().includes(filter)));
    }
    if (state.sortCol !== null) {
      const ci = state.sortCol;
      const asc = state.sortAsc;
      rows.sort((a, b) => {
        const va = a[ci] || "";
        const vb = b[ci] || "";
        const na = parseFloat(va);
        const nb = parseFloat(vb);
        const cmp = !isNaN(na) && !isNaN(nb) ? na - nb : va.localeCompare(vb);
        return asc ? cmp : -cmp;
      });
    }
    $("#grid-status").textContent = `Showing ${rows.length} of ${ds.rowCount} rows`;
    const thead = $("#data-table thead");
    thead.innerHTML =
      "<tr>" +
      ds.headers
        .map(
          (h, i) =>
            `<th data-col="${i}">${escapeHtml(h)}<span class="type-badge">${escapeHtml(ds.types[i] || "str")}</span></th>`
        )
        .join("") +
      "</tr>";
    thead.querySelectorAll("th").forEach((th) => {
      th.addEventListener("click", () => {
        const ci = parseInt(th.dataset.col, 10);
        if (state.sortCol === ci) state.sortAsc = !state.sortAsc;
        else {
          state.sortCol = ci;
          state.sortAsc = true;
        }
        renderDataTable();
      });
    });
    const tbody = $("#data-table tbody");
    tbody.innerHTML = rows
      .map((r) => "<tr>" + r.map((c) => `<td title="${escapeHtml(c)}">${escapeHtml(c)}</td>`).join("") + "</tr>")
      .join("");
  }

  function renderProfile() {
    const ds = state.activeData;
    if (!ds) return;
    const grid = $("#profile-grid");
    grid.innerHTML = ds.stats
      .map((s) => {
        const maxCnt = Math.max(1, ...(s.histogram || []).map((b) => b.count));
        const histHtml = (s.histogram || [])
          .map(
            (b) => `
          <div class="hist-row">
            <span class="hist-label" title="${escapeHtml(b.label)}">${escapeHtml(b.label)}</span>
            <div class="hist-bar-bg"><div class="hist-bar" style="width:${Math.round((b.count / maxCnt) * 100)}%"></div></div>
            <span class="hist-cnt">${b.count}</span>
          </div>`
          )
          .join("");
        return `
        <div class="stat-card">
          <div class="stat-head">
            <span class="stat-name">${escapeHtml(s.name)}</span>
            <span class="type-badge">${escapeHtml(s.type)}</span>
          </div>
          <div class="stat-metrics">
            <div class="metric"><div class="metric-label">Unique</div><div class="metric-val">${s.unique}</div></div>
            <div class="metric"><div class="metric-label">Nulls</div><div class="metric-val">${s.nulls}</div></div>
            <div class="metric"><div class="metric-label">${s.mean !== null ? "Mean" : "Min"}</div><div class="metric-val">${s.mean !== null ? s.mean.toFixed(1) : escapeHtml(s.min || "-")}</div></div>
          </div>
          <div class="histogram">${histHtml}</div>
        </div>`;
      })
      .join("");
  }

  async function runQuery() {
    clearError();
    if (!state.activeId) return;
    const sql = $("#sql-input").value.trim();
    state.lastSql = sql;
    try {
      const res = await api("/api/query", {
        method: "POST",
        body: JSON.stringify({ datasetId: state.activeId, sql }),
      });
      $("#sql-meta").textContent = `${res.returnedRows} rows · ${res.elapsedMs.toFixed(2)} ms`;
      $("#sql-table thead").innerHTML = "<tr>" + res.headers.map((h) => `<th>${escapeHtml(h)}</th>`).join("") + "</tr>";
      $("#sql-table tbody").innerHTML = res.rows
        .map((r) => "<tr>" + r.map((c) => `<td>${escapeHtml(c)}</td>`).join("") + "</tr>")
        .join("");
      loadHistory();
    } catch (err) {
      showError(err.message);
    }
  }

  async function refreshExport() {
    if (!state.activeId) return;
    try {
      const res = await api("/api/export", {
        method: "POST",
        body: JSON.stringify({ datasetId: state.activeId, sql: state.lastSql || "SELECT *", format: state.exportFormat }),
      });
      state.exportContent = res.content;
      state.exportExt = res.ext;
      $("#export-preview").value = res.content;
    } catch (err) {
      showError(err.message);
    }
  }

  function switchTab(tab) {
    $$(".tab").forEach((b) => b.classList.toggle("active", b.dataset.tab === tab));
    $$(".tab-panel").forEach((p) => p.classList.toggle("active", p.id === `tab-${tab}`));
  }

  function init() {
    const savedTheme = localStorage.getItem("csvlab-theme") || "dark";
    document.documentElement.dataset.theme = savedTheme;

    $$(".tab").forEach((btn) => btn.addEventListener("click", () => switchTab(btn.dataset.tab)));
    $("#quick-filter").addEventListener("input", renderDataTable);
    $("#btn-run-sql").addEventListener("click", runQuery);
    $$(".preset-btn").forEach((btn) =>
      btn.addEventListener("click", () => {
        if (btn.dataset.sql) {
          $("#sql-input").value = btn.dataset.sql;
          runQuery();
        }
      })
    );

    $("#btn-theme").addEventListener("click", () => {
      const next = document.documentElement.dataset.theme === "dark" ? "light" : "dark";
      document.documentElement.dataset.theme = next;
      localStorage.setItem("csvlab-theme", next);
    });

    $("#btn-help").addEventListener("click", () => $("#modal-help").classList.remove("hidden"));
    $("#btn-import").addEventListener("click", () => $("#modal-import").classList.remove("hidden"));
    $("#btn-export").addEventListener("click", () => {
      $("#modal-export").classList.remove("hidden");
      refreshExport();
    });

    $$("[data-close]").forEach((btn) =>
      btn.addEventListener("click", () => $(`#${btn.dataset.close}`).classList.add("hidden"))
    );

    $("#import-file").addEventListener("change", (e) => {
      const file = e.target.files[0];
      if (!file) return;
      if (!$("#import-name").value) $("#import-name").value = file.name.replace(/\.[^.]+$/, "");
      const reader = new FileReader();
      reader.onload = () => ($("#import-csv").value = reader.result);
      reader.readAsText(file);
    });

    $("#btn-do-import").addEventListener("click", async () => {
      clearError();
      try {
        const res = await api("/api/datasets", {
          method: "POST",
          body: JSON.stringify({
            name: $("#import-name").value.trim() || "Imported Dataset",
            separator: $("#import-sep").value,
            hasHeader: $("#import-header").checked,
            csv: $("#import-csv").value,
          }),
        });
        $("#modal-import").classList.add("hidden");
        $("#import-csv").value = "";
        $("#import-name").value = "";
        await loadDatasets(res.id);
      } catch (err) {
        showError(err.message);
      }
    });

    $$(".fmt-btn").forEach((btn) =>
      btn.addEventListener("click", () => {
        $$(".fmt-btn").forEach((b) => b.classList.remove("active"));
        btn.classList.add("active");
        state.exportFormat = btn.dataset.fmt;
        refreshExport();
      })
    );

    $("#btn-copy-export").addEventListener("click", () => {
      navigator.clipboard.writeText(state.exportContent);
    });

    $("#btn-download-export").addEventListener("click", () => {
      const blob = new Blob([state.exportContent], { type: "text/plain" });
      const a = document.createElement("a");
      a.href = URL.createObjectURL(blob);
      a.download = `${state.activeId || "export"}.${state.exportExt}`;
      a.click();
    });

    document.addEventListener("keydown", (e) => {
      if (e.key === "Escape") {
        $$(".modal").forEach((m) => m.classList.add("hidden"));
        return;
      }
      if ((e.metaKey || e.ctrlKey) && e.key === "k") {
        e.preventDefault();
        switchTab("sql");
        $("#sql-input").focus();
        return;
      }
      if ((e.metaKey || e.ctrlKey) && e.key === "Enter") {
        if ($("#tab-sql").classList.contains("active")) runQuery();
        return;
      }
      const tag = (document.activeElement && document.activeElement.tagName) || "";
      if (tag === "INPUT" || tag === "TEXTAREA" || tag === "SELECT") return;
      if (e.key === "?") $("#modal-help").classList.toggle("hidden");
      if (e.key === "1") switchTab("data");
      if (e.key === "2") switchTab("profile");
      if (e.key === "3") switchTab("sql");
    });

    loadDatasets().then(loadHistory).catch((err) => showError(err.message));
  }

  init();
})();
