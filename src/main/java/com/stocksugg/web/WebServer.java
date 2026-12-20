package com.stocksugg.web;

import com.stocksugg.App;
import com.stocksugg.stock.BatchScheduler;
import io.javalin.Javalin;
import io.javalin.http.HttpStatus;
import io.javalin.http.staticfiles.Location;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Map;

/**
 * Embedded HTTP server for local {@code --embedded} mode. Serves the same static pages + JSON API
 * as the Tomcat WAR.
 */
public final class WebServer {

    public static final int DEFAULT_PORT = 7070;

    private WebServer() {}

    public static Javalin start() {
        return start(DEFAULT_PORT);
    }

    public static Javalin start(int port) {
        Javalin app = Javalin.create(config -> {
            config.startup.showJavalinBanner = false;
            config.staticFiles.add(staticFiles -> {
                staticFiles.hostedPath = "/";
                staticFiles.directory = "src/main/webapp";
                staticFiles.location = Location.EXTERNAL;
            });

            config.routes.get("/health", ctx -> ctx.json(Map.of(
                    "status", "ok",
                    "service", "StockSugg",
                    "port", port)));

            config.routes.get("/api/tuning-params", ctx -> {
                try {
                    ctx.contentType("application/json")
                            .result(SuggestApi.tuningParamsJson());
                } catch (Exception e) {
                    ctx.status(HttpStatus.INTERNAL_SERVER_ERROR).json(Map.of(
                            "error", "Failed to load tuning params: " + e.getMessage()));
                }
            });

            config.routes.get("/api/suggest/adjacent", ctx -> {
                String rawDate = ctx.queryParam("date");
                if (rawDate == null || rawDate.isBlank()) {
                    ctx.status(HttpStatus.BAD_REQUEST).json(Map.of(
                            "error", "Missing date. Use /api/suggest/adjacent?date=yyyy-MM-dd&dir=-1."));
                    return;
                }
                final LocalDate date;
                try {
                    date = LocalDate.parse(rawDate.trim());
                } catch (DateTimeParseException ex) {
                    ctx.status(HttpStatus.BAD_REQUEST)
                            .json(Map.of("error", "Invalid date '" + rawDate + "'. Use yyyy-MM-dd."));
                    return;
                }
                String rawDir = ctx.queryParam("dir");
                if (rawDir == null || rawDir.isBlank()) {
                    ctx.status(HttpStatus.BAD_REQUEST).json(Map.of(
                            "error", "Missing dir. Use dir=-1 (previous) or dir=1 (next)."));
                    return;
                }
                final int direction;
                try {
                    direction = Integer.parseInt(rawDir.trim());
                } catch (NumberFormatException e) {
                    ctx.status(HttpStatus.BAD_REQUEST)
                            .json(Map.of("error", "Invalid dir '" + rawDir + "'. Use -1 or 1."));
                    return;
                }
                if (direction == 0) {
                    ctx.status(HttpStatus.BAD_REQUEST).json(Map.of(
                            "error", "dir must be negative (previous) or positive (next)."));
                    return;
                }
                try {
                    ctx.contentType("application/json")
                            .result(SuggestApi.adjacentDateJson(date, direction));
                } catch (IllegalArgumentException e) {
                    ctx.status(HttpStatus.BAD_REQUEST).json(Map.of("error", e.getMessage()));
                } catch (Exception e) {
                    ctx.status(HttpStatus.INTERNAL_SERVER_ERROR).json(Map.of(
                            "error", "Failed to resolve adjacent date: " + e.getMessage()));
                }
            });

            config.routes.get("/api/suggest/{date}", ctx -> {
                String rawDate = ctx.pathParam("date");
                final LocalDate date;
                try {
                    date = LocalDate.parse(rawDate);
                } catch (DateTimeParseException ex) {
                    ctx.status(HttpStatus.BAD_REQUEST)
                            .json(Map.of("error", "Invalid date '" + rawDate + "'. Use yyyy-MM-dd."));
                    return;
                }
                long paramId = parsePositiveLong(ctx.queryParam("param"), 1L);
                try {
                    ctx.contentType("application/json")
                            .result(SuggestApi.suggestionsJson(date, paramId));
                } catch (Exception e) {
                    ctx.status(HttpStatus.INTERNAL_SERVER_ERROR)
                            .json(Map.of("error", "Failed to load suggestions: " + e.getMessage()));
                }
            });

            config.routes.get("/api/suggestSummary/{date}", ctx -> {
                String rawDate = ctx.pathParam("date");
                final LocalDate date;
                try {
                    date = LocalDate.parse(rawDate);
                } catch (DateTimeParseException ex) {
                    ctx.status(HttpStatus.BAD_REQUEST)
                            .json(Map.of("error", "Invalid date '" + rawDate + "'. Use yyyy-MM-dd."));
                    return;
                }
                long paramId = parsePositiveLong(ctx.queryParam("param"), 1L);
                try {
                    ctx.contentType("application/json")
                            .result(SuggestApi.suggestSummaryJson(date, paramId));
                } catch (Exception e) {
                    ctx.status(HttpStatus.INTERNAL_SERVER_ERROR)
                            .json(Map.of("error", "Failed to load suggestion summary: " + e.getMessage()));
                }
            });

            config.routes.get("/api/history/{ticker}", ctx -> {
                String ticker = ctx.pathParam("ticker");
                int page = parsePositiveInt(ctx.queryParam("page"), 1);
                int pageSize = parsePositiveInt(ctx.queryParam("pageSize"), HistoryApi.DEFAULT_PAGE_SIZE);
                long paramId = parsePositiveLong(ctx.queryParam("param"), 1L);
                try {
                    ctx.contentType("application/json")
                            .result(HistoryApi.historyJson(ticker, page, pageSize, paramId));
                } catch (IllegalArgumentException e) {
                    ctx.status(HttpStatus.BAD_REQUEST).json(Map.of("error", e.getMessage()));
                } catch (Exception e) {
                    ctx.status(HttpStatus.INTERNAL_SERVER_ERROR)
                            .json(Map.of("error", "Failed to load history: " + e.getMessage()));
                }
            });

            config.routes.get("/api/chart/{ticker}", ctx -> {
                String ticker = ctx.pathParam("ticker");
                int months = parsePositiveInt(ctx.queryParam("months"), ChartApi.DEFAULT_MONTHS);
                try {
                    ctx.contentType("application/json")
                            .result(ChartApi.closesJson(ticker, months));
                } catch (IllegalArgumentException e) {
                    ctx.status(HttpStatus.BAD_REQUEST).json(Map.of("error", e.getMessage()));
                } catch (Exception e) {
                    ctx.status(HttpStatus.INTERNAL_SERVER_ERROR)
                            .json(Map.of("error", "Failed to load chart data: " + e.getMessage()));
                }
            });

            config.routes.get("/api/admin", ctx -> {
                try {
                    ctx.contentType("application/json").result(AdminApi.listJson());
                } catch (Exception e) {
                    ctx.status(HttpStatus.INTERNAL_SERVER_ERROR)
                            .json(Map.of("error", "Failed to load admin properties: " + e.getMessage()));
                }
            });

            config.routes.put("/api/admin", ctx -> {
                try {
                    ctx.contentType("application/json").result(AdminApi.upsertJson(ctx.body()));
                } catch (IllegalArgumentException e) {
                    ctx.status(HttpStatus.BAD_REQUEST).json(Map.of("error", e.getMessage()));
                } catch (Exception e) {
                    ctx.status(HttpStatus.INTERNAL_SERVER_ERROR)
                            .json(Map.of("error", "Failed to save admin property: " + e.getMessage()));
                }
            });

            config.routes.post("/api/admin", ctx -> {
                try {
                    ctx.contentType("application/json").result(AdminApi.upsertJson(ctx.body()));
                } catch (IllegalArgumentException e) {
                    ctx.status(HttpStatus.BAD_REQUEST).json(Map.of("error", e.getMessage()));
                } catch (Exception e) {
                    ctx.status(HttpStatus.INTERNAL_SERVER_ERROR)
                            .json(Map.of("error", "Failed to save admin property: " + e.getMessage()));
                }
            });

            config.routes.delete("/api/admin/{key}", ctx -> {
                try {
                    ctx.contentType("application/json").result(AdminApi.deleteJson(ctx.pathParam("key")));
                } catch (IllegalArgumentException e) {
                    ctx.status(HttpStatus.BAD_REQUEST).json(Map.of("error", e.getMessage()));
                } catch (Exception e) {
                    ctx.status(HttpStatus.INTERNAL_SERVER_ERROR)
                            .json(Map.of("error", "Failed to delete admin property: " + e.getMessage()));
                }
            });

            config.routes.get("/api/watchlist", ctx -> {
                try {
                    ctx.contentType("application/json")
                            .result(WatchlistApi.stateJson(ctx.queryParam("category")));
                } catch (IllegalArgumentException e) {
                    ctx.status(HttpStatus.BAD_REQUEST).json(Map.of("error", e.getMessage()));
                } catch (Exception e) {
                    ctx.status(HttpStatus.INTERNAL_SERVER_ERROR)
                            .json(Map.of("error", "Failed to load watchlist: " + e.getMessage()));
                }
            });

            config.routes.put("/api/watchlist", ctx -> {
                try {
                    ctx.contentType("application/json").result(WatchlistApi.upsertItemJson(ctx.body()));
                } catch (IllegalArgumentException e) {
                    ctx.status(HttpStatus.BAD_REQUEST).json(Map.of("error", e.getMessage()));
                } catch (Exception e) {
                    ctx.status(HttpStatus.INTERNAL_SERVER_ERROR)
                            .json(Map.of("error", "Failed to save watchlist item: " + e.getMessage()));
                }
            });

            config.routes.post("/api/watchlist", ctx -> {
                try {
                    ctx.contentType("application/json").result(WatchlistApi.upsertItemJson(ctx.body()));
                } catch (IllegalArgumentException e) {
                    ctx.status(HttpStatus.BAD_REQUEST).json(Map.of("error", e.getMessage()));
                } catch (Exception e) {
                    ctx.status(HttpStatus.INTERNAL_SERVER_ERROR)
                            .json(Map.of("error", "Failed to save watchlist item: " + e.getMessage()));
                }
            });

            config.routes.post("/api/watchlist/bulk", ctx -> {
                try {
                    ctx.contentType("application/json").result(WatchlistApi.bulkAssignJson(ctx.body()));
                } catch (IllegalArgumentException e) {
                    ctx.status(HttpStatus.BAD_REQUEST).json(Map.of("error", e.getMessage()));
                } catch (Exception e) {
                    ctx.status(HttpStatus.INTERNAL_SERVER_ERROR)
                            .json(Map.of("error", "Failed to bulk-update watchlist: " + e.getMessage()));
                }
            });

            config.routes.post("/api/watchlist/import-admin", ctx -> {
                try {
                    ctx.contentType("application/json").result(WatchlistApi.importAdminJson());
                } catch (Exception e) {
                    ctx.status(HttpStatus.INTERNAL_SERVER_ERROR)
                            .json(Map.of("error", "Failed to import tickers from admin: " + e.getMessage()));
                }
            });

            config.routes.delete("/api/watchlist/{ticker}", ctx -> {
                try {
                    ctx.contentType("application/json")
                            .result(WatchlistApi.deleteItemJson(ctx.pathParam("ticker")));
                } catch (IllegalArgumentException e) {
                    ctx.status(HttpStatus.BAD_REQUEST).json(Map.of("error", e.getMessage()));
                } catch (Exception e) {
                    ctx.status(HttpStatus.INTERNAL_SERVER_ERROR)
                            .json(Map.of("error", "Failed to delete watchlist ticker: " + e.getMessage()));
                }
            });

            config.routes.get("/api/categories", ctx -> {
                try {
                    ctx.contentType("application/json").result(WatchlistApi.categoriesJson());
                } catch (Exception e) {
                    ctx.status(HttpStatus.INTERNAL_SERVER_ERROR)
                            .json(Map.of("error", "Failed to load categories: " + e.getMessage()));
                }
            });

            config.routes.put("/api/categories", ctx -> {
                try {
                    ctx.contentType("application/json")
                            .result(WatchlistApi.upsertCategoryJson(ctx.body()));
                } catch (IllegalArgumentException e) {
                    ctx.status(HttpStatus.BAD_REQUEST).json(Map.of("error", e.getMessage()));
                } catch (Exception e) {
                    ctx.status(HttpStatus.INTERNAL_SERVER_ERROR)
                            .json(Map.of("error", "Failed to save category: " + e.getMessage()));
                }
            });

            config.routes.post("/api/categories", ctx -> {
                try {
                    ctx.contentType("application/json")
                            .result(WatchlistApi.upsertCategoryJson(ctx.body()));
                } catch (IllegalArgumentException e) {
                    ctx.status(HttpStatus.BAD_REQUEST).json(Map.of("error", e.getMessage()));
                } catch (Exception e) {
                    ctx.status(HttpStatus.INTERNAL_SERVER_ERROR)
                            .json(Map.of("error", "Failed to save category: " + e.getMessage()));
                }
            });

            config.routes.delete("/api/categories/{id}", ctx -> {
                try {
                    ctx.contentType("application/json")
                            .result(WatchlistApi.deleteCategoryJson(ctx.pathParam("id")));
                } catch (IllegalArgumentException e) {
                    ctx.status(HttpStatus.BAD_REQUEST).json(Map.of("error", e.getMessage()));
                } catch (Exception e) {
                    ctx.status(HttpStatus.INTERNAL_SERVER_ERROR)
                            .json(Map.of("error", "Failed to delete category: " + e.getMessage()));
                }
            });

            config.routes.post("/api/batch", ctx -> {
                try {
                    boolean started = App.startBatchJobAsync();
                    ctx.status(started ? HttpStatus.ACCEPTED : HttpStatus.CONFLICT)
                            .json(Map.of(
                                    "started", started,
                                    "running", App.isBatchRunning(),
                                    "message", started
                                            ? "Batch job started (Yahoo refresh + Gemini suggestions)."
                                            : "Batch job is already running."));
                } catch (Exception e) {
                    ctx.status(HttpStatus.INTERNAL_SERVER_ERROR)
                            .json(Map.of("error", "Failed to start batch job: " + e.getMessage()));
                }
            });

            config.routes.get("/api/batch", ctx -> {
                try {
                    ctx.contentType("application/json").result(BatchApi.statusJson());
                } catch (Exception e) {
                    ctx.status(HttpStatus.INTERNAL_SERVER_ERROR)
                            .json(Map.of("error", "Failed to read batch status: " + e.getMessage()));
                }
            });

            config.routes.get("/api/backtest", ctx -> {
                try {
                    ctx.contentType("application/json").result(BacktestApi.tickersJson());
                } catch (Exception e) {
                    ctx.status(HttpStatus.INTERNAL_SERVER_ERROR)
                            .json(Map.of("error", "Failed to load tickers: " + e.getMessage()));
                }
            });

            config.routes.get("/api/backtest/best-strategy", ctx -> {
                try {
                    ctx.contentType("application/json").result(BacktestApi.bestStrategyJson(
                            ctx.queryParam("ticker"),
                            ctx.queryParam("from"),
                            ctx.queryParam("to"),
                            ctx.queryParam("param")));
                } catch (IllegalArgumentException e) {
                    ctx.status(HttpStatus.BAD_REQUEST).json(Map.of("error", e.getMessage()));
                } catch (Exception e) {
                    ctx.status(HttpStatus.INTERNAL_SERVER_ERROR)
                            .json(Map.of("error", "Failed to load best strategy: " + e.getMessage()));
                }
            });

            config.routes.get("/api/backtest/best-strategy-recent", ctx -> {
                try {
                    ctx.contentType("application/json").result(BacktestApi.recentBestStrategyJson(
                            ctx.queryParam("ticker"),
                            ctx.queryParam("param")));
                } catch (IllegalArgumentException e) {
                    ctx.status(HttpStatus.BAD_REQUEST).json(Map.of("error", e.getMessage()));
                } catch (Exception e) {
                    ctx.status(HttpStatus.INTERNAL_SERVER_ERROR)
                            .json(Map.of(
                                    "error",
                                    "Failed to resolve recent best strategy: " + e.getMessage()));
                }
            });

            config.routes.post("/api/backtest", ctx -> {
                try {
                    ctx.contentType("application/json").result(BacktestApi.runJson(ctx.body()));
                } catch (IllegalArgumentException e) {
                    ctx.status(HttpStatus.BAD_REQUEST).json(Map.of("error", e.getMessage()));
                } catch (Exception e) {
                    ctx.status(HttpStatus.INTERNAL_SERVER_ERROR)
                            .json(Map.of("error", "Backtest failed: " + e.getMessage()));
                }
            });

            config.routes.post("/api/backtest/optimize", ctx -> {
                try {
                    ctx.contentType("application/json").result(BacktestApi.optimizeJson(ctx.body()));
                } catch (IllegalArgumentException e) {
                    ctx.status(HttpStatus.BAD_REQUEST).json(Map.of("error", e.getMessage()));
                } catch (Exception e) {
                    ctx.status(HttpStatus.INTERNAL_SERVER_ERROR)
                            .json(Map.of("error", "Optimize failed: " + e.getMessage()));
                }
            });

            config.routes.get("/api/performance", ctx -> {
                try {
                    ctx.contentType("application/json").result(PerformanceApi.weekJson(
                            ctx.queryParam("week"), ctx.queryParam("param")));
                } catch (IllegalArgumentException e) {
                    ctx.status(HttpStatus.BAD_REQUEST).json(Map.of("error", e.getMessage()));
                } catch (Exception e) {
                    ctx.status(HttpStatus.INTERNAL_SERVER_ERROR).json(Map.of(
                            "error", "Failed to load weekly performance: " + e.getMessage()));
                }
            });

            config.routes.get("/api/performance/weeks", ctx -> {
                try {
                    ctx.contentType("application/json")
                            .result(PerformanceApi.weeksJson(ctx.queryParam("param")));
                } catch (IllegalArgumentException e) {
                    ctx.status(HttpStatus.BAD_REQUEST).json(Map.of("error", e.getMessage()));
                } catch (Exception e) {
                    ctx.status(HttpStatus.INTERNAL_SERVER_ERROR).json(Map.of(
                            "error", "Failed to load weekly performance: " + e.getMessage()));
                }
            });

            config.routes.get("/api/performance/status", ctx -> {
                try {
                    ctx.contentType("application/json").result(PerformanceApi.statusJson());
                } catch (Exception e) {
                    ctx.status(HttpStatus.INTERNAL_SERVER_ERROR).json(Map.of(
                            "error", "Failed to read weekly performance status: " + e.getMessage()));
                }
            });

            config.routes.post("/api/performance/run", ctx -> {
                try {
                    PerformanceApi.Response response = PerformanceApi.runJson(ctx.body());
                    ctx.status(response.status()).contentType("application/json").result(response.json());
                } catch (IllegalArgumentException e) {
                    ctx.status(HttpStatus.BAD_REQUEST).json(Map.of("error", e.getMessage()));
                } catch (Exception e) {
                    ctx.status(HttpStatus.INTERNAL_SERVER_ERROR).json(Map.of(
                            "error", "Failed to start weekly performance: " + e.getMessage()));
                }
            });

            config.routes.post("/api/performance/backfill", ctx -> {
                try {
                    PerformanceApi.Response response = PerformanceApi.backfillJson(ctx.body());
                    ctx.status(response.status()).contentType("application/json").result(response.json());
                } catch (IllegalArgumentException e) {
                    ctx.status(HttpStatus.BAD_REQUEST).json(Map.of("error", e.getMessage()));
                } catch (Exception e) {
                    ctx.status(HttpStatus.INTERNAL_SERVER_ERROR).json(Map.of(
                            "error", "Failed to start weekly performance backfill: " + e.getMessage()));
                }
            });

            config.routes.get("/api/walkforward", ctx -> {
                try {
                    ctx.contentType("application/json").result(WalkForwardApi.runJson(
                            ctx.queryParam("id"), ctx.queryParam("param")));
                } catch (IllegalArgumentException e) {
                    ctx.status(HttpStatus.BAD_REQUEST).json(Map.of("error", e.getMessage()));
                } catch (Exception e) {
                    ctx.status(HttpStatus.INTERNAL_SERVER_ERROR).json(Map.of(
                            "error", "Failed to load walk-forward results: " + e.getMessage()));
                }
            });

            config.routes.get("/api/walkforward/runs", ctx -> {
                try {
                    ctx.contentType("application/json")
                            .result(WalkForwardApi.runsJson(ctx.queryParam("param")));
                } catch (IllegalArgumentException e) {
                    ctx.status(HttpStatus.BAD_REQUEST).json(Map.of("error", e.getMessage()));
                } catch (Exception e) {
                    ctx.status(HttpStatus.INTERNAL_SERVER_ERROR).json(Map.of(
                            "error", "Failed to load walk-forward runs: " + e.getMessage()));
                }
            });

            config.routes.get("/api/walkforward/status", ctx -> {
                try {
                    ctx.contentType("application/json").result(WalkForwardApi.statusJson());
                } catch (Exception e) {
                    ctx.status(HttpStatus.INTERNAL_SERVER_ERROR).json(Map.of(
                            "error", "Failed to read walk-forward status: " + e.getMessage()));
                }
            });

            config.routes.post("/api/walkforward/run", ctx -> {
                try {
                    WalkForwardApi.Response response = WalkForwardApi.startJson(ctx.body());
                    ctx.status(response.status()).contentType("application/json").result(response.json());
                } catch (IllegalArgumentException e) {
                    ctx.status(HttpStatus.BAD_REQUEST).json(Map.of("error", e.getMessage()));
                } catch (Exception e) {
                    ctx.status(HttpStatus.INTERNAL_SERVER_ERROR).json(Map.of(
                            "error", "Failed to start walk-forward: " + e.getMessage()));
                }
            });

            config.routes.get("/suggest/{date}", ctx -> {
                String rawDate = ctx.pathParam("date");
                try {
                    LocalDate.parse(rawDate);
                } catch (DateTimeParseException ex) {
                    ctx.status(HttpStatus.BAD_REQUEST)
                            .json(Map.of("error", "Invalid date '" + rawDate + "'. Use yyyy-MM-dd."));
                    return;
                }
                ctx.redirect("/suggest.html?date=" + rawDate);
            });
        }).start(port);

        BatchScheduler.start();
        System.out.println("Javalin listening at http://localhost:" + port + "/");
        System.out.println("Suggestions UI: http://localhost:" + port + "/suggest.html?date=yyyy-MM-dd");
        System.out.println("Suggestions API: http://localhost:" + port + "/api/suggest/yyyy-MM-dd");
        System.out.println("History UI: http://localhost:" + port + "/history.html?ticker=AAPL");
        System.out.println("History API: http://localhost:" + port + "/api/history/AAPL?page=1");
        System.out.println("Admin UI: http://localhost:" + port + "/admin.html");
        System.out.println("Admin API: http://localhost:" + port + "/api/admin");
        System.out.println("Health check: http://localhost:" + port + "/health");
        return app;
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
}
