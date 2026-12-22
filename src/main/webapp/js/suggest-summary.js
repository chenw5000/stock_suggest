(function () {
  const CARDS_PER_ROW = 6;
  const TREND_DAYS = 30;
  const UNASSIGNED = "__UNASSIGNED__";
  const ACTION_SCORE = { BUY: 1, HOLD: 0, SELL: -1, AVOID_HIGH: 2, AVOID_LOW: -2, AVOID: -2 };
  const ACTION_LABEL = {
    AVOID_HIGH: "AVOID (overextended, take profit)",
    AVOID_LOW: "AVOID (weak)"
  };
  const CARD_ACTIONS = new Set(["BUY", "HOLD", "SELL", "AVOID", "AVOID_HIGH", "AVOID_LOW"]);
  const TREND_MAX = 2;
  const TREND_MIN = -2;
  const TREND_HEIGHT = 30;

  const params = new URLSearchParams(window.location.search);
  const dateInput = document.getElementById("date");
  const categorySelect = document.getElementById("category");
  const pageTitle = document.getElementById("page-title");
  const DEFAULT_PARAM_ID = "1";
  const meta = document.getElementById("meta");
  const daySummaryEl = document.getElementById("day-summary");
  const errorEl = document.getElementById("error");
  const emptyEl = document.getElementById("empty");
  const table = document.getElementById("summary-table");
  const tbody = document.getElementById("summary-body");
  const detailLink = document.getElementById("detail-link");

  let allRows = [];
  let loadedDate = null;
  let categories = [];
  let categoriesByTicker = new Map();
  let selectedCategory = (params.get("category") || "").trim();

  /** Local yyyy-MM-dd; before 14:00 use yesterday (suggestions usually not ready yet). */
  function defaultSuggestDate(now = new Date()) {
    const d = new Date(now.getFullYear(), now.getMonth(), now.getDate());
    if (now.getHours() < 14) {
      d.setDate(d.getDate() - 1);
    }
    const y = d.getFullYear();
    const m = String(d.getMonth() + 1).padStart(2, "0");
    const day = String(d.getDate()).padStart(2, "0");
    return y + "-" + m + "-" + day;
  }

  const date = params.get("date") || defaultSuggestDate();
  if (dateInput) {
    dateInput.value = date;
  }
  function updateDetailLink(isoDate) {
    if (!detailLink) {
      return;
    }
    const url = new URL("suggest.html", window.location.href);
    url.searchParams.set("date", isoDate);
    if (selectedCategory) {
      url.searchParams.set("category", selectedCategory);
    }
    detailLink.href = url.pathname + url.search;
  }

  document.title = "StockSugg — summary " + date;
  updateDetailLink(date);

  /** Resolve prev/next trading day from DB (skips weekends/holidays with no stock rows). */
  function shiftDate(isoDate, deltaDays) {
    const url = new URL("api/suggest/adjacent", window.location.href);
    url.searchParams.set("date", isoDate);
    url.searchParams.set("dir", deltaDays > 0 ? "1" : "-1");
    return fetch(url.toString(), { headers: { Accept: "application/json" } }).then(
      async (response) => {
        const text = await response.text();
        let data = null;
        try {
          data = text ? JSON.parse(text) : null;
        } catch (_) {
          /* non-JSON error body */
        }
        if (!response.ok) {
          const msg = (data && data.error) || text || ("HTTP " + response.status);
          throw new Error(msg);
        }
        if (!data || !data.date) {
          throw new Error(
            deltaDays > 0
              ? "No later trading day found in the database."
              : "No earlier trading day found in the database."
          );
        }
        return data.date;
      }
    );
  }

  function goToDate(isoDate) {
    const url = new URL("suggest-summary.html", window.location.href);
    url.searchParams.set("date", isoDate);
    if (selectedCategory) {
      url.searchParams.set("category", selectedCategory);
    }
    window.location.href = url.pathname + url.search;
  }

  function navigateAdjacent(deltaDays, button) {
    const from = dateInput.value || date;
    button.disabled = true;
    shiftDate(from, deltaDays)
      .then(goToDate)
      .catch((err) => {
        button.disabled = false;
        errorEl.hidden = false;
        errorEl.textContent = err.message;
      });
  }

  document.getElementById("prev-day").addEventListener("click", (event) => {
    navigateAdjacent(-1, event.currentTarget);
  });
  document.getElementById("next-day").addEventListener("click", (event) => {
    navigateAdjacent(1, event.currentTarget);
  });

  function apiUrl(d) {
    const url = new URL("api/suggestSummary/" + encodeURIComponent(d), window.location.href);
    url.searchParams.set("param", DEFAULT_PARAM_ID);
    return url.toString();
  }

  function escapeHtml(value) {
    return String(value)
      .replaceAll("&", "&amp;")
      .replaceAll("<", "&lt;")
      .replaceAll(">", "&gt;")
      .replaceAll('"', "&quot;");
  }

  function formatNum(value) {
    if (value == null || Number.isNaN(value)) {
      return "—";
    }
    return Number(value).toLocaleString("en-US", {
      minimumFractionDigits: 2,
      maximumFractionDigits: 2
    });
  }

  function formatChange(change, changePct) {
    if (change == null || Number.isNaN(change)) {
      return '<div class="summary-row summary-change flat">—</div>';
    }
    const direction = change > 0 ? "up" : change < 0 ? "down" : "flat";
    const sign = change > 0 ? "+" : "";
    const pct =
      changePct == null || Number.isNaN(changePct)
        ? ""
        : " (" + sign + formatNum(changePct) + "%)";
    return (
      '<div class="summary-row summary-change ' + direction + '">' +
      sign + formatNum(change) + pct +
      "</div>"
    );
  }

  function actionBadge(action, change = "") {
    if (!action) {
      return '<span class="summary-no-action">—</span>';
    }
    const key = String(action).toUpperCase();
    if (key === "AVOID_HIGH" || key === "AVOID_LOW") {
      return (
        '<span class="action ' + key + '" title="' + ACTION_LABEL[key] + '">' +
        "AVOID<small>" + key.slice("AVOID_".length) + "</small>" + change + "</span>"
      );
    }
    const safe = escapeHtml(key);
    return '<span class="action ' + safe + '">' + safe + change + "</span>";
  }

  /**
   * Compares the action on isoDate with the previous trading day, ranked
   * AVOID_HIGH > BUY > HOLD > SELL > AVOID_LOW. Null when either day is missing or unranked.
   */
  function actionDirection(recentActions, isoDate) {
    const entries = recentActions || [];
    const i = entries.findIndex((entry) => entry.date === isoDate);
    if (i <= 0) {
      return null;
    }
    const prevKey = trendKey(entries[i - 1]);
    const today = ACTION_SCORE[trendKey(entries[i])];
    const prev = ACTION_SCORE[prevKey];
    if (today === undefined || prev === undefined) {
      return null;
    }
    return {
      direction: today > prev ? "up" : today < prev ? "down" : "same",
      prevKey: prevKey,
      prevDate: entries[i - 1].date
    };
  }

  /** ▲ / ▼ / – badge for an {@link actionDirection} result; empty when there is none. */
  function actionChange(change) {
    if (!change) {
      return "";
    }
    const sign = change.direction === "up" ? "▲" : change.direction === "down" ? "▼" : "–";
    const title = "Previous (" + change.prevDate + "): " + change.prevKey;
    return (
      '<span class="action-change ' + change.direction + '" title="' + escapeHtml(title) + '">' +
      sign + "</span>"
    );
  }

  /** The row's action on isoDate, with AVOID split into AVOID_HIGH / AVOID_LOW when known. */
  function dayActionKey(row, isoDate) {
    const today = (row.recentActions || []).find((entry) => entry.date === isoDate);
    return trendKey(today || { suggestedAction: row.suggestedAction });
  }

  /** Card tinted with the same color as its action badge (unknown actions keep the panel color). */
  function cardClass(action) {
    const key = action ? String(action).toUpperCase() : "";
    return CARD_ACTIONS.has(key) ? "summary-card card-" + key : "summary-card";
  }

  /** AVOID split by the API's avoidSide into AVOID_HIGH / AVOID_LOW; other actions unchanged. */
  function trendKey(entry) {
    const action = entry.suggestedAction ? String(entry.suggestedAction).toUpperCase() : "";
    if (action === "AVOID" && (entry.avoidSide === "HIGH" || entry.avoidSide === "LOW")) {
      return "AVOID_" + entry.avoidSide;
    }
    return action;
  }

  /**
   * Tiny bar chart of the last TREND_DAYS suggestions (oldest left, newest right),
   * scored AVOID_HIGH=2, BUY=1, HOLD=0, SELL=-1, AVOID_LOW=-2 around a zero baseline.
   */
  function trendChart(recentActions) {
    const entries = (recentActions || []).slice(-TREND_DAYS);
    const offset = TREND_DAYS - entries.length;
    const unit = TREND_HEIGHT / (TREND_MAX - TREND_MIN);
    const baseline = TREND_MAX * unit;
    let bars = "";
    entries.forEach((entry, i) => {
      const key = trendKey(entry);
      const score = ACTION_SCORE[key];
      if (score === undefined) {
        return;
      }
      const height = score === 0 ? 1.5 : Math.abs(score) * unit;
      const y = score > 0 ? baseline - height : score === 0 ? baseline - height / 2 : baseline;
      bars +=
        '<rect class="trend-bar ' + key + '" x="' + (offset + i + 0.15) + '" y="' + y +
        '" width="0.7" height="' + height + '">' +
        "<title>" + escapeHtml(entry.date || "") + ": " + (ACTION_LABEL[key] || key) +
        "</title></rect>";
    });
    return (
      '<div class="summary-trend">' +
      '<svg viewBox="0 0 ' + TREND_DAYS + " " + TREND_HEIGHT + '" preserveAspectRatio="none" ' +
      'role="img" aria-label="Last ' + TREND_DAYS + ' suggestions">' +
      '<line class="trend-baseline" x1="0" y1="' + baseline + '" x2="' + TREND_DAYS +
      '" y2="' + baseline + '"></line>' +
      bars +
      "</svg></div>"
    );
  }

  function renderCard(row) {
    const ticker = row.ticker || "";
    return (
      '<td class="summary-cell">' +
      '<div class="' + cardClass(row.actionKey) + '">' +
      '<div class="summary-info">' +
      '<div class="summary-row summary-ticker">' +
      '<a class="ticker-link" href="history.html?ticker=' +
      encodeURIComponent(ticker) + '">' + escapeHtml(ticker) + "</a>" +
      "</div>" +
      '<div class="summary-row summary-close">' + formatNum(row.close) + "</div>" +
      formatChange(row.change, row.changePct) +
      "</div>" +
      '<div class="summary-suggest">' +
      actionBadge(row.actionKey, row.actionChange) +
      trendChart(row.recentActions) +
      "</div>" +
      "</div>" +
      "</td>"
    );
  }

  function renderRows(rows) {
    tbody.innerHTML = "";
    if (!rows || rows.length === 0) {
      table.hidden = true;
      emptyEl.hidden = false;
      return;
    }
    emptyEl.hidden = true;
    table.hidden = false;

    let html = "";
    for (let i = 0; i < rows.length; i += CARDS_PER_ROW) {
      const chunk = rows.slice(i, i + CARDS_PER_ROW);
      html += "<tr>" + chunk.map(renderCard).join("");
      for (let pad = chunk.length; pad < CARDS_PER_ROW; pad++) {
        html += '<td class="summary-cell"></td>';
      }
      html += "</tr>";
    }
    tbody.innerHTML = html;
  }

  /**
   * Summary lines for the day: counts per action (AVOID split by that day's avoidSide, with
   * unclassified AVOID counted as AVOID_LOW to match the trend chart, and the AVOID tickers
   * listed), then the tickers whose action moved up or down versus the previous trading day.
   */
  function daySummary(rows) {
    const counts = { AVOID_HIGH: 0, BUY: 0, HOLD: 0, SELL: 0, AVOID_LOW: 0 };
    const listed = { AVOID_HIGH: [], AVOID_LOW: [] };
    const improved = [];
    const declined = [];
    let other = 0;
    rows.forEach((row) => {
      let key = row.actionKey;
      if (key === "AVOID") {
        key = "AVOID_LOW";
      }
      if (key in counts) {
        counts[key]++;
        if (key in listed) {
          listed[key].push(row.ticker);
        }
      } else {
        other++;
      }
      const direction = row.actionDirection ? row.actionDirection.direction : null;
      if (direction === "up") {
        improved.push(row.ticker);
      } else if (direction === "down") {
        declined.push(row.ticker);
      }
    });
    const parts = ["Total: " + rows.length + " stocks"];
    Object.keys(counts).forEach((key) => {
      const tickers = listed[key];
      parts.push(key + ": " + counts[key]
        + (tickers && tickers.length ? " (" + tickers.join(", ") + ")" : ""));
    });
    if (other > 0) {
      parts.push("Other: " + other);
    }
    return [
      parts.join(", "),
      "Improved: " + (improved.length ? improved.join(", ") : "none"),
      "Declined: " + (declined.length ? declined.join(", ") : "none")
    ];
  }

  function renderDaySummary(lines) {
    daySummaryEl.replaceChildren(...lines.map((line) => {
      const div = document.createElement("div");
      div.textContent = line;
      return div;
    }));
  }

  function showError(message) {
    errorEl.hidden = false;
    errorEl.textContent = message;
    table.hidden = true;
    emptyEl.hidden = true;
    daySummaryEl.hidden = true;
    meta.textContent = "Date: " + date;
  }

  function rowMatchesCategory(row, catId) {
    if (!catId) {
      return true;
    }
    const ticker = (row.ticker || "").toUpperCase();
    const assigned = categoriesByTicker.get(ticker);
    if (catId === UNASSIGNED) {
      return !assigned || assigned.size === 0;
    }
    return !!assigned && assigned.has(catId);
  }

  function categoryLabel(catId) {
    if (catId === UNASSIGNED) {
      return "Unassigned";
    }
    const found = categories.find((c) => c.id === catId);
    return found ? found.label : catId;
  }

  function updatePageTitle() {
    const heading = selectedCategory
      ? "Suggestion Summary (" + categoryLabel(selectedCategory) + ")"
      : "Suggestion Summary";
    if (pageTitle) {
      pageTitle.textContent = heading;
    }
    document.title = "StockSugg — " + heading;
  }

  function populateCategorySelect() {
    if (!categorySelect) {
      return;
    }
    const counts = new Map();
    let unassignedCount = 0;
    for (const row of allRows) {
      const assigned = categoriesByTicker.get((row.ticker || "").toUpperCase());
      if (!assigned || assigned.size === 0) {
        unassignedCount++;
      } else {
        for (const id of assigned) {
          counts.set(id, (counts.get(id) || 0) + 1);
        }
      }
    }

    const options = [
      '<option value="">All categories (' + allRows.length + ")</option>",
      '<option value="' + UNASSIGNED + '">Unassigned (' + unassignedCount + ")</option>"
    ];
    for (const c of categories) {
      const n = counts.get(c.id) || 0;
      options.push(
        '<option value="' + escapeHtml(c.id) + '">' +
        escapeHtml(c.label) + " (" + n + ")</option>"
      );
    }
    categorySelect.innerHTML = options.join("");

    if (selectedCategory && selectedCategory !== UNASSIGNED) {
      const match = categories.find(
        (c) => c.id.toUpperCase() === selectedCategory.toUpperCase()
      );
      selectedCategory = match ? match.id : "";
    }
    if ([...categorySelect.options].some((o) => o.value === selectedCategory)) {
      categorySelect.value = selectedCategory;
    } else {
      selectedCategory = "";
      categorySelect.value = "";
    }
  }

  function applyFilter() {
    const filtered = allRows.filter((row) => rowMatchesCategory(row, selectedCategory));
    const displayDate = loadedDate || date;
    if (selectedCategory) {
      const label = categoryLabel(selectedCategory);
      meta.textContent =
        "Date: " + displayDate + " · " + filtered.length + " of " + allRows.length +
        " ticker(s) · " + label;
      emptyEl.textContent = 'No stock rows found for this date in "' + label + '".';
    } else {
      meta.textContent = "Date: " + displayDate + " · " + allRows.length + " ticker(s)";
      emptyEl.textContent = "No stock rows found for this date.";
    }
    updateDetailLink(displayDate);
    updatePageTitle();
    renderDaySummary(daySummary(filtered));
    daySummaryEl.hidden = filtered.length === 0;
    renderRows(filtered);
  }

  if (categorySelect) {
    categorySelect.addEventListener("change", () => {
      selectedCategory = categorySelect.value;
      const url = new URL(window.location.href);
      url.searchParams.set("date", dateInput ? dateInput.value || date : date);
      if (selectedCategory) {
        url.searchParams.set("category", selectedCategory);
      } else {
        url.searchParams.delete("category");
      }
      window.history.replaceState(null, "", url.pathname + url.search);
      applyFilter();
    });
  }

  function fetchJson(url) {
    return fetch(url, { headers: { Accept: "application/json" } }).then(async (response) => {
      const text = await response.text();
      let data = null;
      try {
        data = text ? JSON.parse(text) : null;
      } catch (_) {
        /* non-JSON error body */
      }
      if (!response.ok) {
        const msg = (data && data.error) || text || ("HTTP " + response.status);
        throw new Error(msg);
      }
      return data;
    });
  }

  meta.textContent = "Date: " + date + " · loading…";

  const watchlistUrl = new URL("api/watchlist", window.location.href).toString();
  Promise.all([
    fetchJson(apiUrl(date)),
    fetchJson(watchlistUrl).catch(() => null)
  ])
    .then(([data, watchlist]) => {
      errorEl.hidden = true;
      loadedDate = data.date;
      allRows = data.rows || [];
      allRows.forEach((row) => {
        row.actionKey = dayActionKey(row, data.date);
        row.actionDirection = actionDirection(row.recentActions, data.date);
        row.actionChange = actionChange(row.actionDirection);
      });
      if (watchlist) {
        categories = watchlist.categories || [];
        categoriesByTicker = new Map();
        for (const item of watchlist.items || []) {
          categoriesByTicker.set(
            (item.ticker || "").toUpperCase(),
            new Set(item.categories || [])
          );
        }
      }
      populateCategorySelect();
      applyFilter();
    })
    .catch((err) => {
      showError("Failed to load suggestions: " + err.message);
    });
})();
