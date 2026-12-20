(function () {
  const UNASSIGNED = "__UNASSIGNED__";

  const meta = document.getElementById("meta");
  const errorEl = document.getElementById("error");
  const statusEl = document.getElementById("status");
  const importAdminBtn = document.getElementById("import-admin-btn");

  const catForm = document.getElementById("category-form");
  const catLabelInput = document.getElementById("cat-label");
  const catIdInput = document.getElementById("cat-id");
  const catOrderInput = document.getElementById("cat-order");
  const catEmpty = document.getElementById("cat-empty");
  const catTable = document.getElementById("category-table");
  const catBody = document.getElementById("category-body");

  const tickerForm = document.getElementById("ticker-form");
  const newTickerInput = document.getElementById("new-ticker");
  const newNotesInput = document.getElementById("new-notes");

  const filterSearch = document.getElementById("filter-search");
  const filterCategory = document.getElementById("filter-category");
  const filterEnabled = document.getElementById("filter-enabled");
  const wlCount = document.getElementById("wl-count");
  const wlEmpty = document.getElementById("wl-empty");
  const wlTable = document.getElementById("watchlist-table");
  const wlBody = document.getElementById("watchlist-body");

  const bulkCategory = document.getElementById("bulk-category");
  const bulkTickers = document.getElementById("bulk-tickers");
  const bulkFillVisible = document.getElementById("bulk-fill-visible");
  const bulkAddMissing = document.getElementById("bulk-add-missing");
  const bulkAssignBtn = document.getElementById("bulk-assign-btn");
  const bulkRemoveBtn = document.getElementById("bulk-remove-btn");

  let categories = [];
  let items = [];
  let totalCount = 0;
  let enabledCount = 0;

  function apiUrl(path) {
    return new URL(path, window.location.href).toString();
  }

  function escapeHtml(value) {
    return String(value)
      .replaceAll("&", "&amp;")
      .replaceAll("<", "&lt;")
      .replaceAll(">", "&gt;")
      .replaceAll('"', "&quot;");
  }

  function showError(message) {
    errorEl.hidden = false;
    errorEl.textContent = message;
  }

  function clearError() {
    errorEl.hidden = true;
    errorEl.textContent = "";
  }

  function showStatus(message, isError) {
    statusEl.hidden = false;
    statusEl.textContent = message;
    statusEl.classList.toggle("error-text", !!isError);
  }

  function parseJsonResponse(response) {
    return response.text().then((text) => {
      let data = null;
      try {
        data = text ? JSON.parse(text) : null;
      } catch (_) {
        /* ignore */
      }
      if (!response.ok) {
        throw new Error(
          (data && data.error) || (data && data.message) || text || ("HTTP " + response.status)
        );
      }
      return data;
    });
  }

  function requestJson(path, options) {
    const opts = Object.assign({ headers: {} }, options || {});
    opts.headers = Object.assign({ Accept: "application/json" }, opts.headers);
    if (opts.body !== undefined) {
      opts.headers["Content-Type"] = "application/json";
    }
    return fetch(apiUrl(path), opts).then(parseJsonResponse);
  }

  function parseOptionalInt(raw) {
    const s = String(raw == null ? "" : raw).trim();
    if (!s) {
      return null;
    }
    const n = parseInt(s, 10);
    return Number.isNaN(n) ? null : n;
  }

  function updateHeaderMeta() {
    const tLabel = totalCount === 1 ? "ticker" : "tickers";
    const cLabel = categories.length === 1 ? "category" : "categories";
    meta.textContent =
      totalCount + " " + tLabel + " (" + enabledCount + " enabled) · " +
      categories.length + " " + cLabel;
  }

  function renderCategorySelects() {
    const prevFilter = filterCategory.value;
    const prevBulk = bulkCategory.value;

    const unassignedCount = items.filter((it) => !it.categories || it.categories.length === 0).length;
    filterCategory.innerHTML =
      '<option value="">All categories (' + items.length + ")</option>" +
      '<option value="' + UNASSIGNED + '">Unassigned (' + unassignedCount + ")</option>" +
      categories.map((c) =>
        '<option value="' + escapeHtml(c.id) + '">' +
        escapeHtml(c.label) + " (" + (c.tickerCount || 0) + ")</option>"
      ).join("");
    if ([...filterCategory.options].some((o) => o.value === prevFilter)) {
      filterCategory.value = prevFilter;
    }

    bulkCategory.innerHTML =
      '<option value="">Select category…</option>' +
      categories.map((c) =>
        '<option value="' + escapeHtml(c.id) + '">' +
        escapeHtml(c.label) + " (" + escapeHtml(c.id) + ")</option>"
      ).join("");
    if ([...bulkCategory.options].some((o) => o.value === prevBulk)) {
      bulkCategory.value = prevBulk;
    }
  }

  function renderCategories() {
    catBody.innerHTML = "";
    if (categories.length === 0) {
      catTable.hidden = true;
      catEmpty.hidden = false;
      return;
    }
    catEmpty.hidden = true;
    catTable.hidden = false;

    catBody.innerHTML = categories.map((c) => {
      const orderVal = c.sortOrder == null ? "" : String(c.sortOrder);
      return (
        '<tr data-id="' + encodeURIComponent(c.id) + '">' +
        '<td class="wl-left wl-mono">' + escapeHtml(c.id) + "</td>" +
        '<td class="wl-left">' +
        '<input type="text" class="wl-input wl-cat-label-edit" maxlength="64" value="' + escapeHtml(c.label) + '">' +
        "</td>" +
        '<td class="wl-left">' +
        '<input type="number" class="wl-input wl-num-input wl-cat-order-edit" value="' + escapeHtml(orderVal) + '">' +
        "</td>" +
        '<td class="wl-left">' +
        '<button type="button" class="wl-count-link" title="Filter watchlist by this category">' +
        (c.tickerCount || 0) +
        "</button>" +
        "</td>" +
        '<td class="wl-left admin-actions">' +
        '<button type="button" class="update-btn wl-cat-save">Save</button>' +
        '<button type="button" class="delete-btn wl-cat-delete">Delete</button>' +
        "</td>" +
        "</tr>"
      );
    }).join("");

    catBody.querySelectorAll("tr").forEach((tr) => {
      const id = decodeURIComponent(tr.getAttribute("data-id") || "");
      const labelField = tr.querySelector(".wl-cat-label-edit");
      const orderField = tr.querySelector(".wl-cat-order-edit");

      tr.querySelector(".wl-count-link").addEventListener("click", () => {
        filterCategory.value = filterCategory.value === id ? "" : id;
        renderWatchlist();
      });

      tr.querySelector(".wl-cat-save").addEventListener("click", () => {
        clearError();
        requestJson("api/categories", {
          method: "PUT",
          body: JSON.stringify({
            id: id,
            label: labelField.value,
            sortOrder: parseOptionalInt(orderField.value)
          })
        })
          .then((data) => {
            showStatus("Saved category \"" + data.category.label + "\".", false);
            return loadState();
          })
          .catch((err) => showStatus("Save category failed: " + err.message, true));
      });

      tr.querySelector(".wl-cat-delete").addEventListener("click", () => {
        if (!window.confirm("Delete category \"" + id + "\"? Tickers stay in the watchlist, only this tag is removed.")) {
          return;
        }
        clearError();
        requestJson("api/categories/" + encodeURIComponent(id), { method: "DELETE" })
          .then(() => {
            showStatus("Deleted category \"" + id + "\".", false);
            return loadState();
          })
          .catch((err) => showStatus("Delete category failed: " + err.message, true));
      });
    });
  }

  function getFilteredItems() {
    const query = (filterSearch.value || "").trim().toUpperCase();
    const cat = filterCategory.value;
    const status = filterEnabled.value;

    return items.filter((item) => {
      if (status === "enabled" && !item.enabled) {
        return false;
      }
      if (status === "disabled" && item.enabled) {
        return false;
      }
      const itemCats = item.categories || [];
      if (cat === UNASSIGNED && itemCats.length > 0) {
        return false;
      }
      if (cat && cat !== UNASSIGNED && !itemCats.includes(cat)) {
        return false;
      }
      if (query) {
        const hay = (item.ticker + " " + (item.notes || "")).toUpperCase();
        if (!hay.includes(query)) {
          return false;
        }
      }
      return true;
    });
  }

  function renderChipsHtml(item) {
    if (categories.length === 0) {
      return '<span class="wl-muted">Add a category above</span>';
    }
    const assigned = new Set(item.categories || []);
    return (
      '<div class="wl-chips">' +
      categories.map((c) => {
        const active = assigned.has(c.id);
        return (
          '<button type="button" class="wl-chip' + (active ? " active" : "") +
          '" data-cat="' + escapeHtml(c.id) +
          '" aria-pressed="' + (active ? "true" : "false") +
          '" title="' + escapeHtml(c.id) + '">' +
          escapeHtml(c.label) +
          "</button>"
        );
      }).join("") +
      "</div>"
    );
  }

  function renderWatchlist() {
    const visible = getFilteredItems();
    wlCount.textContent = "Showing " + visible.length + " of " + items.length + " ticker(s)";

    wlBody.innerHTML = "";
    if (visible.length === 0) {
      wlTable.hidden = true;
      wlEmpty.hidden = false;
      return;
    }
    wlEmpty.hidden = true;
    wlTable.hidden = false;

    wlBody.innerHTML = visible.map((item) => {
      const orderVal = item.sortOrder == null ? "" : String(item.sortOrder);
      const notesVal = item.notes == null ? "" : String(item.notes);
      const historyHref = "history.html?ticker=" + encodeURIComponent(item.ticker);
      return (
        '<tr data-ticker="' + encodeURIComponent(item.ticker) + '"' +
        (item.enabled ? "" : ' class="wl-disabled-row"') + ">" +
        '<td class="wl-left wl-ticker-cell"><a href="' + escapeHtml(historyHref) + '">' +
        escapeHtml(item.ticker) + "</a></td>" +
        '<td class="wl-center">' +
        '<input type="checkbox" class="wl-enabled-toggle" aria-label="Enable ' + escapeHtml(item.ticker) + '"' +
        (item.enabled ? " checked" : "") + ">" +
        "</td>" +
        '<td class="wl-left wl-chips-cell">' + renderChipsHtml(item) + "</td>" +
        '<td class="wl-left">' +
        '<input type="number" class="wl-input wl-num-input wl-order-edit" value="' + escapeHtml(orderVal) + '">' +
        "</td>" +
        '<td class="wl-left wl-notes-cell">' +
        '<input type="text" class="wl-input wl-notes-edit" maxlength="1000" value="' + escapeHtml(notesVal) + '">' +
        "</td>" +
        '<td class="wl-left admin-actions">' +
        '<button type="button" class="update-btn wl-item-save">Save</button>' +
        '<button type="button" class="delete-btn wl-item-delete">Delete</button>' +
        "</td>" +
        "</tr>"
      );
    }).join("");

    wlBody.querySelectorAll("tr").forEach((tr) => {
      const ticker = decodeURIComponent(tr.getAttribute("data-ticker") || "");
      const enabledBox = tr.querySelector(".wl-enabled-toggle");
      const orderField = tr.querySelector(".wl-order-edit");
      const notesField = tr.querySelector(".wl-notes-edit");

      enabledBox.addEventListener("change", () => {
        clearError();
        const nextEnabled = enabledBox.checked;
        enabledBox.disabled = true;
        requestJson("api/watchlist", {
          method: "PUT",
          body: JSON.stringify({ ticker: ticker, enabled: nextEnabled })
        })
          .then((data) => {
            applyUpdatedItem(data.item);
            showStatus(ticker + (nextEnabled ? " enabled." : " disabled."), false);
          })
          .catch((err) => {
            enabledBox.checked = !nextEnabled;
            showStatus("Update failed for " + ticker + ": " + err.message, true);
          })
          .finally(() => {
            enabledBox.disabled = false;
          });
      });

      tr.querySelectorAll(".wl-chip").forEach((chip) => {
        chip.addEventListener("click", () => {
          clearError();
          const catId = chip.getAttribute("data-cat");
          const current = items.find((it) => it.ticker === ticker);
          const nextCats = new Set((current && current.categories) || []);
          const adding = !nextCats.has(catId);
          if (adding) {
            nextCats.add(catId);
          } else {
            nextCats.delete(catId);
          }
          chip.disabled = true;
          requestJson("api/watchlist", {
            method: "PUT",
            body: JSON.stringify({ ticker: ticker, categories: Array.from(nextCats) })
          })
            .then((data) => {
              applyUpdatedItem(data.item);
              showStatus(
                ticker + (adding ? " added to " : " removed from ") + catId + ".",
                false
              );
            })
            .catch((err) => {
              showStatus("Failed to update " + ticker + ": " + err.message, true);
            })
            .finally(() => {
              chip.disabled = false;
            });
        });
      });

      tr.querySelector(".wl-item-save").addEventListener("click", () => {
        clearError();
        requestJson("api/watchlist", {
          method: "PUT",
          body: JSON.stringify({
            ticker: ticker,
            sortOrder: parseOptionalInt(orderField.value),
            notes: notesField.value
          })
        })
          .then((data) => {
            applyUpdatedItem(data.item, true);
            showStatus("Saved " + ticker + ".", false);
          })
          .catch((err) => showStatus("Save failed for " + ticker + ": " + err.message, true));
      });

      tr.querySelector(".wl-item-delete").addEventListener("click", () => {
        if (!window.confirm("Remove " + ticker + " from the watchlist? Price history and suggestions stay in the database.")) {
          return;
        }
        clearError();
        requestJson("api/watchlist/" + encodeURIComponent(ticker), { method: "DELETE" })
          .then(() => {
            showStatus("Removed " + ticker + " from watchlist.", false);
            return loadState();
          })
          .catch((err) => showStatus("Delete failed for " + ticker + ": " + err.message, true));
      });
    });
  }

  function applyUpdatedItem(updated, shouldReload) {
    if (shouldReload) {
      loadState();
      return;
    }
    const idx = items.findIndex((it) => it.ticker === updated.ticker);
    if (idx >= 0) {
      items[idx] = updated;
    } else {
      items.push(updated);
    }
    totalCount = items.length;
    enabledCount = items.filter((it) => it.enabled).length;

    const counts = new Map();
    for (const it of items) {
      for (const c of it.categories || []) {
        counts.set(c, (counts.get(c) || 0) + 1);
      }
    }
    categories = categories.map((c) => Object.assign({}, c, { tickerCount: counts.get(c.id) || 0 }));

    updateHeaderMeta();
    renderCategories();
    renderCategorySelects();
    renderWatchlist();
  }

  function loadState() {
    clearError();
    return requestJson("api/watchlist")
      .then((data) => {
        categories = data.categories || [];
        items = data.items || [];
        totalCount = data.totalCount != null ? data.totalCount : items.length;
        enabledCount = data.enabledCount != null
          ? data.enabledCount
          : items.filter((it) => it.enabled).length;
        updateHeaderMeta();
        renderCategories();
        renderCategorySelects();
        renderWatchlist();
      })
      .catch((err) => {
        meta.textContent = "Watchlist";
        showError("Failed to load watchlist: " + err.message);
      });
  }

  catForm.addEventListener("submit", (event) => {
    event.preventDefault();
    clearError();
    const label = catLabelInput.value.trim();
    if (!label) {
      showStatus("Category label is required.", true);
      return;
    }
    requestJson("api/categories", {
      method: "POST",
      body: JSON.stringify({
        id: catIdInput.value.trim() || null,
        label: label,
        sortOrder: parseOptionalInt(catOrderInput.value)
      })
    })
      .then((data) => {
        showStatus("Added category \"" + data.category.label + "\" (" + data.category.id + ").", false);
        catLabelInput.value = "";
        catIdInput.value = "";
        catOrderInput.value = "";
        return loadState();
      })
      .catch((err) => showStatus("Add category failed: " + err.message, true));
  });

  tickerForm.addEventListener("submit", (event) => {
    event.preventDefault();
    clearError();
    const ticker = newTickerInput.value.trim().toUpperCase();
    if (!ticker) {
      showStatus("Ticker is required.", true);
      return;
    }
    requestJson("api/watchlist", {
      method: "POST",
      body: JSON.stringify({
        ticker: ticker,
        enabled: true,
        notes: newNotesInput.value
      })
    })
      .then((data) => {
        showStatus("Saved " + data.item.ticker + " to watchlist.", false);
        newTickerInput.value = "";
        newNotesInput.value = "";
        return loadState();
      })
      .catch((err) => showStatus("Add ticker failed: " + err.message, true));
  });

  filterSearch.addEventListener("input", renderWatchlist);
  filterCategory.addEventListener("change", renderWatchlist);
  filterEnabled.addEventListener("change", renderWatchlist);

  bulkFillVisible.addEventListener("click", () => {
    const visible = getFilteredItems();
    bulkTickers.value = visible.map((it) => it.ticker).join(", ");
  });

  function runBulk(mode) {
    clearError();
    const categoryId = bulkCategory.value;
    if (!categoryId) {
      showStatus("Select a category for bulk " + mode + ".", true);
      return;
    }
    const raw = bulkTickers.value.trim();
    if (!raw) {
      showStatus("Enter at least one ticker.", true);
      return;
    }
    requestJson("api/watchlist/bulk", {
      method: "POST",
      body: JSON.stringify({
        categoryId: categoryId,
        tickers: raw,
        addMissingTickers: bulkAddMissing.checked,
        mode: mode
      })
    })
      .then((data) => {
        const verb = mode === "remove" ? "Removed" : "Assigned";
        showStatus(verb + " " + data.changed + " link(s) for " + data.categoryId + ".", false);
        return loadState();
      })
      .catch((err) => showStatus("Bulk " + mode + " failed: " + err.message, true));
  }

  bulkAssignBtn.addEventListener("click", () => runBulk("add"));
  bulkRemoveBtn.addEventListener("click", () => runBulk("remove"));

  importAdminBtn.addEventListener("click", () => {
    clearError();
    importAdminBtn.disabled = true;
    requestJson("api/watchlist/import-admin", { method: "POST" })
      .then((data) => {
        const n = data.imported || 0;
        showStatus(
          n === 0
            ? "All admin TICKERS are already in the watchlist."
            : "Imported " + n + " ticker(s) from admin TICKERS.",
          false
        );
        return loadState();
      })
      .catch((err) => showStatus("Import failed: " + err.message, true))
      .finally(() => {
        importAdminBtn.disabled = false;
      });
  });

  loadState();
})();
