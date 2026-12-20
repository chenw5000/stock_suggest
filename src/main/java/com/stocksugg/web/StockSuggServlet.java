package com.stocksugg.web;

import com.stocksugg.App;

import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * JSON API and legacy URL redirects for Tomcat. Static HTML lives under {@code webapp/}.
 */
@WebServlet(name = "StockSuggServlet", urlPatterns = {
        "/health",
        "/api/suggest/*",
        "/api/suggestSummary/*",
        "/api/history/*",
        "/api/chart/*",
        "/api/admin",
        "/api/admin/*",
        "/api/watchlist",
        "/api/watchlist/*",
        "/api/categories",
        "/api/categories/*",
        "/api/batch",
        "/api/backtest",
        "/api/backtest/*",
        "/api/performance",
        "/api/performance/*",
        "/api/walkforward",
        "/api/walkforward/*",
        "/api/tuning-params",
        "/suggest/*"
})
public final class StockSuggServlet extends HttpServlet {

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String path = req.getServletPath();

        if ("/health".equals(path)) {
            writeJson(resp, HttpServletResponse.SC_OK, Map.of(
                    "status", "ok",
                    "service", "StockSugg",
                    "container", "tomcat"));
            return;
        }

        if ("/api/tuning-params".equals(path)) {
            writeTuningParamsApi(resp);
            return;
        }

        if ("/api/suggest".equals(path)) {
            if (isAdjacentSuggestPath(req.getPathInfo())) {
                writeAdjacentSuggestApi(req, resp);
            } else {
                writeSuggestApi(req, resp, false);
            }
            return;
        }

        if ("/api/suggestSummary".equals(path)) {
            writeSuggestApi(req, resp, true);
            return;
        }

        if ("/api/history".equals(path)) {
            writeHistoryApi(req, resp);
            return;
        }

        if ("/api/chart".equals(path)) {
            writeChartApi(req, resp);
            return;
        }

        if ("/api/admin".equals(path)) {
            writeAdminList(resp);
            return;
        }

        if ("/api/watchlist".equals(path)) {
            writeWatchlistState(req, resp);
            return;
        }

        if ("/api/categories".equals(path)) {
            writeCategoryList(resp);
            return;
        }

        if ("/api/batch".equals(path)) {
            writeBatchStatus(resp);
            return;
        }

        if ("/api/backtest".equals(path)) {
            String segment = extractPathSegment(req.getPathInfo());
            if (segment == null) {
                writeBacktestTickers(resp);
                return;
            }
            if ("best-strategy".equalsIgnoreCase(segment)) {
                writeBacktestBestStrategy(req, resp);
                return;
            }
            if ("best-strategy-recent".equalsIgnoreCase(segment)) {
                writeBacktestRecentBestStrategy(req, resp);
                return;
            }
            writeJson(resp, HttpServletResponse.SC_NOT_FOUND, Map.of(
                    "error",
                    "Unknown backtest path. Use /api/backtest, /api/backtest/best-strategy, "
                            + "or /api/backtest/best-strategy-recent."));
            return;
        }

        if ("/api/performance".equals(path)) {
            writePerformanceGet(req, resp);
            return;
        }

        if ("/api/walkforward".equals(path)) {
            writeWalkForwardGet(req, resp);
            return;
        }

        if ("/suggest".equals(path)) {
            redirectToSuggestPage(req, resp);
        }
    }

    private static void writePerformanceGet(HttpServletRequest req, HttpServletResponse resp)
            throws IOException {
        String segment = extractPathSegment(req.getPathInfo());
        try {
            String json;
            if (segment == null) {
                json = PerformanceApi.weekJson(req.getParameter("week"), req.getParameter("param"));
            } else if ("weeks".equalsIgnoreCase(segment)) {
                json = PerformanceApi.weeksJson(req.getParameter("param"));
            } else if ("status".equalsIgnoreCase(segment)) {
                json = PerformanceApi.statusJson();
            } else {
                writeJson(resp, HttpServletResponse.SC_NOT_FOUND, Map.of(
                        "error", "Unknown performance path. Use /api/performance, "
                                + "/api/performance/weeks or /api/performance/status."));
                return;
            }
            resp.setStatus(HttpServletResponse.SC_OK);
            resp.setContentType("application/json; charset=UTF-8");
            resp.getWriter().write(json);
        } catch (IllegalArgumentException e) {
            writeJson(resp, HttpServletResponse.SC_BAD_REQUEST, Map.of("error", e.getMessage()));
        } catch (Exception e) {
            writeJson(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, Map.of(
                    "error", "Failed to load weekly performance: " + e.getMessage()));
        }
    }

    private static void writePerformancePost(HttpServletRequest req, HttpServletResponse resp)
            throws IOException {
        String segment = extractPathSegment(req.getPathInfo());
        String body = req.getReader().lines().collect(Collectors.joining("\n"));
        try {
            PerformanceApi.Response response;
            if ("run".equalsIgnoreCase(segment)) {
                response = PerformanceApi.runJson(body);
            } else if ("backfill".equalsIgnoreCase(segment)) {
                response = PerformanceApi.backfillJson(body);
            } else {
                writeJson(resp, HttpServletResponse.SC_NOT_FOUND, Map.of(
                        "error", "Unknown performance path. Use POST /api/performance/run "
                                + "or /api/performance/backfill."));
                return;
            }
            resp.setStatus(response.status());
            resp.setContentType("application/json; charset=UTF-8");
            resp.getWriter().write(response.json());
        } catch (IllegalArgumentException e) {
            writeJson(resp, HttpServletResponse.SC_BAD_REQUEST, Map.of("error", e.getMessage()));
        } catch (Exception e) {
            writeJson(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, Map.of(
                    "error", "Failed to start weekly performance: " + e.getMessage()));
        }
    }

    private static void writeWalkForwardGet(HttpServletRequest req, HttpServletResponse resp)
            throws IOException {
        String segment = extractPathSegment(req.getPathInfo());
        try {
            String json;
            if (segment == null) {
                json = WalkForwardApi.runJson(req.getParameter("id"), req.getParameter("param"));
            } else if ("runs".equalsIgnoreCase(segment)) {
                json = WalkForwardApi.runsJson(req.getParameter("param"));
            } else if ("status".equalsIgnoreCase(segment)) {
                json = WalkForwardApi.statusJson();
            } else {
                writeJson(resp, HttpServletResponse.SC_NOT_FOUND, Map.of(
                        "error", "Unknown walk-forward path. Use /api/walkforward, "
                                + "/api/walkforward/runs or /api/walkforward/status."));
                return;
            }
            resp.setStatus(HttpServletResponse.SC_OK);
            resp.setContentType("application/json; charset=UTF-8");
            resp.getWriter().write(json);
        } catch (IllegalArgumentException e) {
            writeJson(resp, HttpServletResponse.SC_BAD_REQUEST, Map.of("error", e.getMessage()));
        } catch (Exception e) {
            writeJson(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, Map.of(
                    "error", "Failed to load walk-forward results: " + e.getMessage()));
        }
    }

    private static void writeWalkForwardPost(HttpServletRequest req, HttpServletResponse resp)
            throws IOException {
        String segment = extractPathSegment(req.getPathInfo());
        if (!"run".equalsIgnoreCase(segment)) {
            writeJson(resp, HttpServletResponse.SC_NOT_FOUND, Map.of(
                    "error", "Unknown walk-forward path. Use POST /api/walkforward/run."));
            return;
        }
        String body = req.getReader().lines().collect(Collectors.joining("\n"));
        try {
            WalkForwardApi.Response response = WalkForwardApi.startJson(body);
            resp.setStatus(response.status());
            resp.setContentType("application/json; charset=UTF-8");
            resp.getWriter().write(response.json());
        } catch (IllegalArgumentException e) {
            writeJson(resp, HttpServletResponse.SC_BAD_REQUEST, Map.of("error", e.getMessage()));
        } catch (Exception e) {
            writeJson(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, Map.of(
                    "error", "Failed to start walk-forward: " + e.getMessage()));
        }
    }

    @Override
    protected void doPut(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String path = req.getServletPath();
        if ("/api/admin".equals(path)) {
            writeAdminUpsert(req, resp);
            return;
        }
        if ("/api/watchlist".equals(path)) {
            writeWatchlistUpsert(req, resp);
            return;
        }
        if ("/api/categories".equals(path)) {
            writeCategoryUpsert(req, resp);
            return;
        }
        resp.setStatus(HttpServletResponse.SC_METHOD_NOT_ALLOWED);
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String path = req.getServletPath();
        if ("/api/batch".equals(path)) {
            writeBatchStart(resp);
            return;
        }
        if ("/api/backtest".equals(path)) {
            String segment = extractPathSegment(req.getPathInfo());
            if (segment == null) {
                writeBacktestRun(req, resp);
                return;
            }
            if ("optimize".equalsIgnoreCase(segment)) {
                writeBacktestOptimize(req, resp);
                return;
            }
            writeJson(resp, HttpServletResponse.SC_NOT_FOUND, Map.of(
                    "error", "Unknown backtest path. Use POST /api/backtest or /api/backtest/optimize."));
            return;
        }
        if ("/api/performance".equals(path)) {
            writePerformancePost(req, resp);
            return;
        }
        if ("/api/walkforward".equals(path)) {
            writeWalkForwardPost(req, resp);
            return;
        }
        if ("/api/admin".equals(path)) {
            writeAdminUpsert(req, resp);
            return;
        }
        if ("/api/watchlist".equals(path)) {
            String segment = extractPathSegment(req.getPathInfo());
            if (segment == null) {
                writeWatchlistUpsert(req, resp);
                return;
            }
            if ("bulk".equalsIgnoreCase(segment)) {
                writeWatchlistBulk(req, resp);
                return;
            }
            if ("import-admin".equalsIgnoreCase(segment)) {
                writeWatchlistImportAdmin(resp);
                return;
            }
            writeJson(resp, HttpServletResponse.SC_NOT_FOUND, Map.of(
                    "error", "Unknown watchlist path. Use POST /api/watchlist, /api/watchlist/bulk, or /api/watchlist/import-admin."));
            return;
        }
        if ("/api/categories".equals(path)) {
            writeCategoryUpsert(req, resp);
            return;
        }
        resp.setStatus(HttpServletResponse.SC_METHOD_NOT_ALLOWED);
    }

    @Override
    protected void doDelete(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String path = req.getServletPath();
        if ("/api/admin".equals(path)) {
            writeAdminDelete(req, resp);
            return;
        }
        if ("/api/watchlist".equals(path)) {
            writeWatchlistDelete(req, resp);
            return;
        }
        if ("/api/categories".equals(path)) {
            writeCategoryDelete(req, resp);
            return;
        }
        resp.setStatus(HttpServletResponse.SC_METHOD_NOT_ALLOWED);
    }

    private static void writeAdminList(HttpServletResponse resp) throws IOException {
        try {
            resp.setStatus(HttpServletResponse.SC_OK);
            resp.setContentType("application/json; charset=UTF-8");
            resp.getWriter().write(AdminApi.listJson());
        } catch (Exception e) {
            writeJson(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, Map.of(
                    "error", "Failed to load admin properties: " + e.getMessage()));
        }
    }

    private static void writeAdminUpsert(HttpServletRequest req, HttpServletResponse resp)
            throws IOException {
        String body = req.getReader().lines().collect(Collectors.joining("\n"));
        try {
            resp.setStatus(HttpServletResponse.SC_OK);
            resp.setContentType("application/json; charset=UTF-8");
            resp.getWriter().write(AdminApi.upsertJson(body));
        } catch (IllegalArgumentException e) {
            writeJson(resp, HttpServletResponse.SC_BAD_REQUEST, Map.of("error", e.getMessage()));
        } catch (Exception e) {
            writeJson(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, Map.of(
                    "error", "Failed to save admin property: " + e.getMessage()));
        }
    }

    private static void writeAdminDelete(HttpServletRequest req, HttpServletResponse resp)
            throws IOException {
        String key = extractPathSegment(req.getPathInfo());
        if (key == null) {
            writeJson(resp, HttpServletResponse.SC_BAD_REQUEST, Map.of(
                    "error", "Missing key. Use DELETE /api/admin/{key}."));
            return;
        }
        try {
            String decoded = URLDecoder.decode(key, StandardCharsets.UTF_8);
            resp.setStatus(HttpServletResponse.SC_OK);
            resp.setContentType("application/json; charset=UTF-8");
            resp.getWriter().write(AdminApi.deleteJson(decoded));
        } catch (IllegalArgumentException e) {
            writeJson(resp, HttpServletResponse.SC_BAD_REQUEST, Map.of("error", e.getMessage()));
        } catch (Exception e) {
            writeJson(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, Map.of(
                    "error", "Failed to delete admin property: " + e.getMessage()));
        }
    }

    private static void writeWatchlistState(HttpServletRequest req, HttpServletResponse resp)
            throws IOException {
        try {
            resp.setStatus(HttpServletResponse.SC_OK);
            resp.setContentType("application/json; charset=UTF-8");
            resp.getWriter().write(WatchlistApi.stateJson(req.getParameter("category")));
        } catch (IllegalArgumentException e) {
            writeJson(resp, HttpServletResponse.SC_BAD_REQUEST, Map.of("error", e.getMessage()));
        } catch (Exception e) {
            writeJson(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, Map.of(
                    "error", "Failed to load watchlist: " + e.getMessage()));
        }
    }

    private static void writeWatchlistUpsert(HttpServletRequest req, HttpServletResponse resp)
            throws IOException {
        String body = req.getReader().lines().collect(Collectors.joining("\n"));
        try {
            resp.setStatus(HttpServletResponse.SC_OK);
            resp.setContentType("application/json; charset=UTF-8");
            resp.getWriter().write(WatchlistApi.upsertItemJson(body));
        } catch (IllegalArgumentException e) {
            writeJson(resp, HttpServletResponse.SC_BAD_REQUEST, Map.of("error", e.getMessage()));
        } catch (Exception e) {
            writeJson(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, Map.of(
                    "error", "Failed to save watchlist item: " + e.getMessage()));
        }
    }

    private static void writeWatchlistBulk(HttpServletRequest req, HttpServletResponse resp)
            throws IOException {
        String body = req.getReader().lines().collect(Collectors.joining("\n"));
        try {
            resp.setStatus(HttpServletResponse.SC_OK);
            resp.setContentType("application/json; charset=UTF-8");
            resp.getWriter().write(WatchlistApi.bulkAssignJson(body));
        } catch (IllegalArgumentException e) {
            writeJson(resp, HttpServletResponse.SC_BAD_REQUEST, Map.of("error", e.getMessage()));
        } catch (Exception e) {
            writeJson(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, Map.of(
                    "error", "Failed to bulk-update watchlist: " + e.getMessage()));
        }
    }

    private static void writeWatchlistImportAdmin(HttpServletResponse resp) throws IOException {
        try {
            resp.setStatus(HttpServletResponse.SC_OK);
            resp.setContentType("application/json; charset=UTF-8");
            resp.getWriter().write(WatchlistApi.importAdminJson());
        } catch (Exception e) {
            writeJson(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, Map.of(
                    "error", "Failed to import tickers from admin: " + e.getMessage()));
        }
    }

    private static void writeWatchlistDelete(HttpServletRequest req, HttpServletResponse resp)
            throws IOException {
        String ticker = extractPathSegment(req.getPathInfo());
        if (ticker == null) {
            writeJson(resp, HttpServletResponse.SC_BAD_REQUEST, Map.of(
                    "error", "Missing ticker. Use DELETE /api/watchlist/{ticker}."));
            return;
        }
        try {
            String decoded = URLDecoder.decode(ticker, StandardCharsets.UTF_8);
            resp.setStatus(HttpServletResponse.SC_OK);
            resp.setContentType("application/json; charset=UTF-8");
            resp.getWriter().write(WatchlistApi.deleteItemJson(decoded));
        } catch (IllegalArgumentException e) {
            writeJson(resp, HttpServletResponse.SC_BAD_REQUEST, Map.of("error", e.getMessage()));
        } catch (Exception e) {
            writeJson(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, Map.of(
                    "error", "Failed to delete watchlist ticker: " + e.getMessage()));
        }
    }

    private static void writeCategoryList(HttpServletResponse resp) throws IOException {
        try {
            resp.setStatus(HttpServletResponse.SC_OK);
            resp.setContentType("application/json; charset=UTF-8");
            resp.getWriter().write(WatchlistApi.categoriesJson());
        } catch (Exception e) {
            writeJson(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, Map.of(
                    "error", "Failed to load categories: " + e.getMessage()));
        }
    }

    private static void writeCategoryUpsert(HttpServletRequest req, HttpServletResponse resp)
            throws IOException {
        String body = req.getReader().lines().collect(Collectors.joining("\n"));
        try {
            resp.setStatus(HttpServletResponse.SC_OK);
            resp.setContentType("application/json; charset=UTF-8");
            resp.getWriter().write(WatchlistApi.upsertCategoryJson(body));
        } catch (IllegalArgumentException e) {
            writeJson(resp, HttpServletResponse.SC_BAD_REQUEST, Map.of("error", e.getMessage()));
        } catch (Exception e) {
            writeJson(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, Map.of(
                    "error", "Failed to save category: " + e.getMessage()));
        }
    }

    private static void writeCategoryDelete(HttpServletRequest req, HttpServletResponse resp)
            throws IOException {
        String id = extractPathSegment(req.getPathInfo());
        if (id == null) {
            writeJson(resp, HttpServletResponse.SC_BAD_REQUEST, Map.of(
                    "error", "Missing id. Use DELETE /api/categories/{id}."));
            return;
        }
        try {
            String decoded = URLDecoder.decode(id, StandardCharsets.UTF_8);
            resp.setStatus(HttpServletResponse.SC_OK);
            resp.setContentType("application/json; charset=UTF-8");
            resp.getWriter().write(WatchlistApi.deleteCategoryJson(decoded));
        } catch (IllegalArgumentException e) {
            writeJson(resp, HttpServletResponse.SC_BAD_REQUEST, Map.of("error", e.getMessage()));
        } catch (Exception e) {
            writeJson(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, Map.of(
                    "error", "Failed to delete category: " + e.getMessage()));
        }
    }

    private static void writeBatchStart(HttpServletResponse resp) throws IOException {
        try {
            boolean started = App.startBatchJobAsync();
            Map<String, Object> body = Map.of(
                    "started", started,
                    "running", App.isBatchRunning(),
                    "message", started
                            ? "Batch job started (Yahoo refresh + Gemini suggestions)."
                            : "Batch job is already running.");
            writeJson(resp,
                    started ? HttpServletResponse.SC_ACCEPTED : HttpServletResponse.SC_CONFLICT,
                    body);
        } catch (Exception e) {
            writeJson(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, Map.of(
                    "error", "Failed to start batch job: " + e.getMessage()));
        }
    }

    private static void writeBatchStatus(HttpServletResponse resp) throws IOException {
        try {
            resp.setStatus(HttpServletResponse.SC_OK);
            resp.setContentType("application/json; charset=UTF-8");
            resp.getWriter().write(BatchApi.statusJson());
        } catch (Exception e) {
            writeJson(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, Map.of(
                    "error", "Failed to read batch status: " + e.getMessage()));
        }
    }

    private static void writeBacktestTickers(HttpServletResponse resp) throws IOException {
        try {
            resp.setStatus(HttpServletResponse.SC_OK);
            resp.setContentType("application/json; charset=UTF-8");
            resp.getWriter().write(BacktestApi.tickersJson());
        } catch (Exception e) {
            writeJson(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, Map.of(
                    "error", "Failed to load tickers: " + e.getMessage()));
        }
    }

    private static void writeBacktestBestStrategy(HttpServletRequest req, HttpServletResponse resp)
            throws IOException {
        try {
            resp.setStatus(HttpServletResponse.SC_OK);
            resp.setContentType("application/json; charset=UTF-8");
            resp.getWriter().write(BacktestApi.bestStrategyJson(
                    req.getParameter("ticker"),
                    req.getParameter("from"),
                    req.getParameter("to"),
                    req.getParameter("param")));
        } catch (IllegalArgumentException e) {
            writeJson(resp, HttpServletResponse.SC_BAD_REQUEST, Map.of("error", e.getMessage()));
        } catch (Exception e) {
            writeJson(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, Map.of(
                    "error", "Failed to load best strategy: " + e.getMessage()));
        }
    }

    private static void writeBacktestRecentBestStrategy(
            HttpServletRequest req, HttpServletResponse resp) throws IOException {
        try {
            resp.setStatus(HttpServletResponse.SC_OK);
            resp.setContentType("application/json; charset=UTF-8");
            resp.getWriter().write(BacktestApi.recentBestStrategyJson(
                    req.getParameter("ticker"),
                    req.getParameter("param")));
        } catch (IllegalArgumentException e) {
            writeJson(resp, HttpServletResponse.SC_BAD_REQUEST, Map.of("error", e.getMessage()));
        } catch (Exception e) {
            writeJson(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, Map.of(
                    "error", "Failed to resolve recent best strategy: " + e.getMessage()));
        }
    }

    private static void writeBacktestRun(HttpServletRequest req, HttpServletResponse resp)
            throws IOException {
        String body = req.getReader().lines().collect(Collectors.joining("\n"));
        try {
            resp.setStatus(HttpServletResponse.SC_OK);
            resp.setContentType("application/json; charset=UTF-8");
            resp.getWriter().write(BacktestApi.runJson(body));
        } catch (IllegalArgumentException e) {
            writeJson(resp, HttpServletResponse.SC_BAD_REQUEST, Map.of("error", e.getMessage()));
        } catch (Exception e) {
            writeJson(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, Map.of(
                    "error", "Backtest failed: " + e.getMessage()));
        }
    }

    private static void writeBacktestOptimize(HttpServletRequest req, HttpServletResponse resp)
            throws IOException {
        String body = req.getReader().lines().collect(Collectors.joining("\n"));
        try {
            resp.setStatus(HttpServletResponse.SC_OK);
            resp.setContentType("application/json; charset=UTF-8");
            resp.getWriter().write(BacktestApi.optimizeJson(body));
        } catch (IllegalArgumentException e) {
            writeJson(resp, HttpServletResponse.SC_BAD_REQUEST, Map.of("error", e.getMessage()));
        } catch (Exception e) {
            writeJson(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, Map.of(
                    "error", "Optimize failed: " + e.getMessage()));
        }
    }

    private static boolean isAdjacentSuggestPath(String pathInfo) {
        String segment = extractPathSegment(pathInfo);
        return "adjacent".equalsIgnoreCase(segment);
    }

    private static void writeTuningParamsApi(HttpServletResponse resp) throws IOException {
        try {
            resp.setStatus(HttpServletResponse.SC_OK);
            resp.setContentType("application/json; charset=UTF-8");
            resp.getWriter().write(SuggestApi.tuningParamsJson());
        } catch (Exception e) {
            writeJson(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, Map.of(
                    "error", "Failed to load tuning params: " + e.getMessage()));
        }
    }

    private static void writeAdjacentSuggestApi(HttpServletRequest req, HttpServletResponse resp)
            throws IOException {
        String rawDate = req.getParameter("date");
        if (rawDate == null || rawDate.isBlank()) {
            writeJson(resp, HttpServletResponse.SC_BAD_REQUEST, Map.of(
                    "error", "Missing date. Use /api/suggest/adjacent?date=yyyy-MM-dd&dir=-1."));
            return;
        }

        final LocalDate date;
        try {
            date = LocalDate.parse(rawDate.trim());
        } catch (DateTimeParseException ex) {
            writeJson(resp, HttpServletResponse.SC_BAD_REQUEST, Map.of(
                    "error", "Invalid date '" + rawDate + "'. Use yyyy-MM-dd."));
            return;
        }

        String rawDir = req.getParameter("dir");
        if (rawDir == null || rawDir.isBlank()) {
            writeJson(resp, HttpServletResponse.SC_BAD_REQUEST, Map.of(
                    "error", "Missing dir. Use dir=-1 (previous) or dir=1 (next)."));
            return;
        }
        final int direction;
        try {
            direction = Integer.parseInt(rawDir.trim());
        } catch (NumberFormatException e) {
            writeJson(resp, HttpServletResponse.SC_BAD_REQUEST, Map.of(
                    "error", "Invalid dir '" + rawDir + "'. Use -1 or 1."));
            return;
        }
        if (direction == 0) {
            writeJson(resp, HttpServletResponse.SC_BAD_REQUEST, Map.of(
                    "error", "dir must be negative (previous) or positive (next)."));
            return;
        }

        try {
            resp.setStatus(HttpServletResponse.SC_OK);
            resp.setContentType("application/json; charset=UTF-8");
            resp.getWriter().write(SuggestApi.adjacentDateJson(date, direction));
        } catch (IllegalArgumentException e) {
            writeJson(resp, HttpServletResponse.SC_BAD_REQUEST, Map.of("error", e.getMessage()));
        } catch (Exception e) {
            writeJson(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, Map.of(
                    "error", "Failed to resolve adjacent date: " + e.getMessage()));
        }
    }

    private static void writeSuggestApi(
            HttpServletRequest req, HttpServletResponse resp, boolean summary) throws IOException {
        String rawDate = extractPathSegment(req.getPathInfo());
        if (rawDate == null) {
            String base = summary ? "/api/suggestSummary/" : "/api/suggest/";
            writeJson(resp, HttpServletResponse.SC_BAD_REQUEST, Map.of(
                    "error", "Missing date. Use " + base + "yyyy-MM-dd?param=1."));
            return;
        }

        final LocalDate date;
        try {
            date = LocalDate.parse(rawDate);
        } catch (DateTimeParseException ex) {
            writeJson(resp, HttpServletResponse.SC_BAD_REQUEST, Map.of(
                    "error", "Invalid date '" + rawDate + "'. Use yyyy-MM-dd."));
            return;
        }

        long paramId = parsePositiveLong(req.getParameter("param"), 1L);

        try {
            resp.setStatus(HttpServletResponse.SC_OK);
            resp.setContentType("application/json; charset=UTF-8");
            resp.getWriter().write(summary
                    ? SuggestApi.suggestSummaryJson(date, paramId)
                    : SuggestApi.suggestionsJson(date, paramId));
        } catch (Exception e) {
            writeJson(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, Map.of(
                    "error", "Failed to load suggestions: " + e.getMessage()));
        }
    }

    private static void writeHistoryApi(HttpServletRequest req, HttpServletResponse resp)
            throws IOException {
        String ticker = extractPathSegment(req.getPathInfo());
        if (ticker == null) {
            writeJson(resp, HttpServletResponse.SC_BAD_REQUEST, Map.of(
                    "error", "Missing ticker. Use /api/history/{TICKER}?page=1"));
            return;
        }

        int page = parsePositiveInt(req.getParameter("page"), 1);
        int pageSize = parsePositiveInt(req.getParameter("pageSize"), HistoryApi.DEFAULT_PAGE_SIZE);
        long paramId = parsePositiveLong(req.getParameter("param"), 1L);

        try {
            resp.setStatus(HttpServletResponse.SC_OK);
            resp.setContentType("application/json; charset=UTF-8");
            resp.getWriter().write(HistoryApi.historyJson(ticker, page, pageSize, paramId));
        } catch (IllegalArgumentException e) {
            writeJson(resp, HttpServletResponse.SC_BAD_REQUEST, Map.of("error", e.getMessage()));
        } catch (Exception e) {
            writeJson(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, Map.of(
                    "error", "Failed to load history: " + e.getMessage()));
        }
    }

    private static void writeChartApi(HttpServletRequest req, HttpServletResponse resp)
            throws IOException {
        String ticker = extractPathSegment(req.getPathInfo());
        if (ticker == null) {
            writeJson(resp, HttpServletResponse.SC_BAD_REQUEST, Map.of(
                    "error", "Missing ticker. Use /api/chart/{TICKER}?months=6"));
            return;
        }

        int months = parsePositiveInt(req.getParameter("months"), ChartApi.DEFAULT_MONTHS);

        try {
            resp.setStatus(HttpServletResponse.SC_OK);
            resp.setContentType("application/json; charset=UTF-8");
            resp.getWriter().write(ChartApi.closesJson(ticker, months));
        } catch (IllegalArgumentException e) {
            writeJson(resp, HttpServletResponse.SC_BAD_REQUEST, Map.of("error", e.getMessage()));
        } catch (Exception e) {
            writeJson(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, Map.of(
                    "error", "Failed to load chart data: " + e.getMessage()));
        }
    }

    private static void redirectToSuggestPage(HttpServletRequest req, HttpServletResponse resp)
            throws IOException {
        String rawDate = extractPathSegment(req.getPathInfo());
        if (rawDate == null) {
            resp.sendRedirect(req.getContextPath() + "/suggest.html");
            return;
        }
        try {
            LocalDate.parse(rawDate);
        } catch (DateTimeParseException ex) {
            writeJson(resp, HttpServletResponse.SC_BAD_REQUEST, Map.of(
                    "error", "Invalid date '" + rawDate + "'. Use yyyy-MM-dd."));
            return;
        }
        resp.sendRedirect(req.getContextPath() + "/suggest.html?date=" + rawDate);
    }

    private static String extractPathSegment(String pathInfo) {
        if (pathInfo == null || pathInfo.isBlank() || "/".equals(pathInfo)) {
            return null;
        }
        String value = pathInfo.startsWith("/") ? pathInfo.substring(1) : pathInfo;
        int slash = value.indexOf('/');
        return slash < 0 ? value : value.substring(0, slash);
    }

    private static int parsePositiveInt(String raw, int defaultValue) {
        if (raw == null || raw.isBlank()) {
            return defaultValue;
        }
        try {
            int value = Integer.parseInt(raw.trim());
            return value < 1 ? defaultValue : value;
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    private static long parsePositiveLong(String raw, long defaultValue) {
        if (raw == null || raw.isBlank()) {
            return defaultValue;
        }
        try {
            long value = Long.parseLong(raw.trim());
            return value < 1 ? defaultValue : value;
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    private static void writeJson(HttpServletResponse resp, int status, Object body) throws IOException {
        resp.setStatus(status);
        resp.setContentType("application/json; charset=UTF-8");
        resp.setCharacterEncoding(StandardCharsets.UTF_8.name());
        resp.getWriter().write(SuggestApi.mapper().writeValueAsString(body));
    }
}
