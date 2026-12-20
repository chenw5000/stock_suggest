package com.stocksugg.web;

import com.fasterxml.jackson.core.type.TypeReference;
import com.stocksugg.db.Database;
import com.stocksugg.db.WatchlistRepository;
import com.stocksugg.db.WatchlistRepository.Category;
import com.stocksugg.db.WatchlistRepository.WatchlistItem;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** JSON helpers for {@code /api/watchlist} and {@code /api/categories}. */
public final class WatchlistApi {

    private WatchlistApi() {}

    public static String stateJson(String categoryFilter) throws Exception {
        try (Database db = new Database()) {
            WatchlistRepository repo = new WatchlistRepository(db);
            List<Category> categories = repo.findAllCategories();
            List<WatchlistItem> items = repo.findAllItems(categoryFilter);
            int totalCount = repo.countAll();
            int enabledCount = repo.findEnabledTickers().size();

            Map<String, Object> body = new LinkedHashMap<>();
            body.put("totalCount", totalCount);
            body.put("enabledCount", enabledCount);
            body.put("count", items.size());
            body.put("categories", categories.stream().map(WatchlistRepository::categoryToMap).toList());
            body.put("items", items.stream().map(WatchlistRepository::itemToMap).toList());
            return SuggestApi.mapper().writeValueAsString(body);
        }
    }

    public static String categoriesJson() throws Exception {
        try (Database db = new Database()) {
            WatchlistRepository repo = new WatchlistRepository(db);
            List<Category> categories = repo.findAllCategories();
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("count", categories.size());
            body.put("categories", categories.stream().map(WatchlistRepository::categoryToMap).toList());
            return SuggestApi.mapper().writeValueAsString(body);
        }
    }

    public static String upsertCategoryJson(String requestBody) throws Exception {
        Map<String, Object> payload = parseObject(requestBody);
        String id = asString(payload.get("id"));
        String label = asString(payload.get("label"));
        Integer sortOrder = parseOptionalInt(payload.get("sortOrder"), "sortOrder");

        try (Database db = new Database()) {
            WatchlistRepository repo = new WatchlistRepository(db);
            Category saved = repo.upsertCategory(id, label, sortOrder);
            return SuggestApi.mapper().writeValueAsString(Map.of(
                    "category", WatchlistRepository.categoryToMap(saved)));
        }
    }

    public static String deleteCategoryJson(String rawId) throws Exception {
        if (rawId == null || rawId.isBlank()) {
            throw new IllegalArgumentException("Category id is required.");
        }
        String normalized = WatchlistRepository.normalizeCategoryId(rawId);
        try (Database db = new Database()) {
            WatchlistRepository repo = new WatchlistRepository(db);
            boolean deleted = repo.deleteCategory(normalized);
            if (!deleted) {
                throw new IllegalArgumentException("No category with id '" + normalized + "'.");
            }
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("deleted", true);
            body.put("id", normalized);
            return SuggestApi.mapper().writeValueAsString(body);
        }
    }

    public static String upsertItemJson(String requestBody) throws Exception {
        Map<String, Object> payload = parseObject(requestBody);
        String ticker = asString(payload.get("ticker"));
        Boolean enabled = payload.containsKey("enabled") ? parseBoolean(payload.get("enabled")) : null;
        boolean updateSortOrder = payload.containsKey("sortOrder");
        Integer sortOrder = updateSortOrder ? parseOptionalInt(payload.get("sortOrder"), "sortOrder") : null;
        boolean updateNotes = payload.containsKey("notes");
        String notes = updateNotes ? asString(payload.get("notes")) : null;

        List<String> categories = null;
        if (payload.containsKey("categories") && payload.get("categories") != null) {
            categories = parseStringList(payload.get("categories"), "categories");
        }

        try (Database db = new Database()) {
            WatchlistRepository repo = new WatchlistRepository(db);
            WatchlistItem saved = repo.upsertItem(
                    ticker, enabled, sortOrder, updateSortOrder, notes, updateNotes, categories);
            return SuggestApi.mapper().writeValueAsString(Map.of(
                    "item", WatchlistRepository.itemToMap(saved)));
        }
    }

    public static String bulkAssignJson(String requestBody) throws Exception {
        Map<String, Object> payload = parseObject(requestBody);
        String categoryId = asString(payload.get("categoryId"));
        String mode = asString(payload.get("mode"));
        if (mode == null || mode.isBlank()) {
            mode = "add";
        }
        boolean addMissing = Boolean.TRUE.equals(parseBoolean(payload.get("addMissingTickers")));

        Object rawTickers = payload.get("tickers");
        List<String> tickers;
        if (rawTickers instanceof String s) {
            tickers = List.of(s.split("[,\\s]+"));
        } else {
            tickers = parseStringList(rawTickers, "tickers");
        }

        try (Database db = new Database()) {
            WatchlistRepository repo = new WatchlistRepository(db);
            int changed = repo.bulkAssignCategory(categoryId, tickers, addMissing, mode);
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("categoryId", WatchlistRepository.normalizeCategoryId(categoryId));
            body.put("mode", mode.trim().toLowerCase());
            body.put("changed", changed);
            return SuggestApi.mapper().writeValueAsString(body);
        }
    }

    public static String importAdminJson() throws Exception {
        try (Database db = new Database()) {
            WatchlistRepository repo = new WatchlistRepository(db);
            int imported = repo.importMissingFromAdminTickers();
            return SuggestApi.mapper().writeValueAsString(Map.of("imported", imported));
        }
    }

    public static String deleteItemJson(String rawTicker) throws Exception {
        String ticker = WatchlistRepository.requireValidTicker(rawTicker);
        try (Database db = new Database()) {
            WatchlistRepository repo = new WatchlistRepository(db);
            boolean deleted = repo.deleteItem(ticker);
            if (!deleted) {
                throw new IllegalArgumentException("No watchlist ticker '" + ticker + "'.");
            }
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("deleted", true);
            body.put("ticker", ticker);
            return SuggestApi.mapper().writeValueAsString(body);
        }
    }

    private static Map<String, Object> parseObject(String requestBody) throws Exception {
        return SuggestApi.mapper().readValue(
                requestBody == null || requestBody.isBlank() ? "{}" : requestBody,
                new TypeReference<>() {});
    }

    private static String asString(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private static Boolean parseBoolean(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Boolean b) {
            return b;
        }
        String s = String.valueOf(value).trim();
        if (s.isEmpty()) {
            return null;
        }
        return Boolean.parseBoolean(s);
    }

    private static Integer parseOptionalInt(Object value, String field) {
        if (value == null) {
            return null;
        }
        if (value instanceof Number n) {
            return n.intValue();
        }
        String s = String.valueOf(value).trim();
        if (s.isEmpty()) {
            return null;
        }
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(field + " must be an integer.");
        }
    }

    private static List<String> parseStringList(Object value, String field) {
        if (value == null) {
            return List.of();
        }
        if (!(value instanceof List<?> list)) {
            throw new IllegalArgumentException(field + " must be an array of strings.");
        }
        List<String> out = new ArrayList<>(list.size());
        for (Object item : list) {
            if (item != null) {
                out.add(String.valueOf(item));
            }
        }
        return out;
    }
}
