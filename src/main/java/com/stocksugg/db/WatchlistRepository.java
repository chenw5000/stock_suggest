package com.stocksugg.db;

import com.stocksugg.stock.TickerList;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * CRUD helpers for the many-to-many {@code watchlist}, {@code category}, and
 * {@code watchlist_category} tables.
 */
public final class WatchlistRepository {

    public static final String UNASSIGNED_FILTER = "__UNASSIGNED__";
    public static final String CATEGORY_ID_PATTERN = "[A-Z0-9_]{1,32}";
    public static final int MAX_LABEL_LENGTH = 64;
    public static final int MAX_NOTES_LENGTH = 1000;

    private static final String SELECT_ALL_CATEGORIES = """
            SELECT c.id, c.label, c.sort_order, COUNT(wc.ticker) AS ticker_count
            FROM category c
            LEFT JOIN watchlist_category wc ON wc.category_id = c.id
            GROUP BY c.id, c.label, c.sort_order
            ORDER BY COALESCE(c.sort_order, 2147483647), LOWER(c.label), c.id
            """;

    private static final String SELECT_CATEGORY_BY_ID = """
            SELECT c.id, c.label, c.sort_order, COUNT(wc.ticker) AS ticker_count
            FROM category c
            LEFT JOIN watchlist_category wc ON wc.category_id = c.id
            WHERE c.id = ?
            GROUP BY c.id, c.label, c.sort_order
            """;

    private static final String SELECT_ALL_ITEMS = """
            SELECT ticker, enabled, sort_order, notes
            FROM watchlist
            ORDER BY COALESCE(sort_order, 2147483647), ticker
            """;

    private static final String SELECT_ITEM_BY_TICKER = """
            SELECT ticker, enabled, sort_order, notes
            FROM watchlist
            WHERE ticker = ?
            """;

    private static final String SELECT_ALL_LINKS = """
            SELECT wc.ticker, wc.category_id
            FROM watchlist_category wc
            JOIN category c ON c.id = wc.category_id
            ORDER BY wc.ticker, COALESCE(c.sort_order, 2147483647), LOWER(c.label), c.id
            """;

    private static final String SELECT_ENABLED_TICKERS = """
            SELECT ticker
            FROM watchlist
            WHERE enabled = TRUE
            ORDER BY COALESCE(sort_order, 2147483647), ticker
            """;

    private static final String SELECT_ENABLED_BY_CATEGORY = """
            SELECT w.ticker
            FROM watchlist w
            JOIN watchlist_category wc ON wc.ticker = w.ticker
            WHERE w.enabled = TRUE AND wc.category_id = ?
            ORDER BY COALESCE(w.sort_order, 2147483647), w.ticker
            """;

    public record Category(String id, String label, Integer sortOrder, int tickerCount) {}

    public record WatchlistItem(
            String ticker,
            boolean enabled,
            Integer sortOrder,
            String notes,
            List<String> categories) {}

    private final Connection connection;

    public WatchlistRepository(Database database) {
        this.connection = database.connection();
    }

    // ----- categories -----

    public List<Category> findAllCategories() throws SQLException {
        List<Category> out = new ArrayList<>();
        try (Statement stmt = connection.createStatement();
             ResultSet rs = stmt.executeQuery(SELECT_ALL_CATEGORIES)) {
            while (rs.next()) {
                out.add(mapCategory(rs));
            }
        }
        return out;
    }

    public Optional<Category> findCategoryById(String rawId) throws SQLException {
        if (rawId == null || rawId.isBlank()) {
            return Optional.empty();
        }
        String id = normalizeCategoryId(rawId);
        try (PreparedStatement ps = connection.prepareStatement(SELECT_CATEGORY_BY_ID)) {
            ps.setString(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(mapCategory(rs)) : Optional.empty();
            }
        }
    }

    /**
     * Creates or updates a category. When {@code rawId} is blank, an uppercase slug is derived
     * from {@code rawLabel} (e.g. {@code "Mega Cap"} -&gt; {@code "MEGA_CAP"}).
     */
    public Category upsertCategory(String rawId, String rawLabel, Integer sortOrder)
            throws SQLException {
        String label = rawLabel == null ? "" : rawLabel.trim();
        if (label.isEmpty()) {
            throw new IllegalArgumentException("Category label is required.");
        }
        if (label.length() > MAX_LABEL_LENGTH) {
            throw new IllegalArgumentException(
                    "Category label must be at most " + MAX_LABEL_LENGTH + " characters.");
        }

        String id = (rawId == null || rawId.isBlank())
                ? deriveCategoryId(label)
                : normalizeCategoryId(rawId);
        if (!id.matches(CATEGORY_ID_PATTERN)) {
            throw new IllegalArgumentException(
                    "Invalid category id '" + id
                            + "'. Use 1-32 uppercase letters, digits, or underscores.");
        }

        boolean exists = categoryExists(id);
        if (exists) {
            try (PreparedStatement ps = connection.prepareStatement(
                    "UPDATE category SET label = ?, sort_order = ? WHERE id = ?")) {
                ps.setString(1, label);
                setNullableInt(ps, 2, sortOrder);
                ps.setString(3, id);
                ps.executeUpdate();
            }
        } else {
            Integer effectiveOrder = sortOrder != null ? sortOrder : nextSortOrder("category");
            try (PreparedStatement ps = connection.prepareStatement(
                    "INSERT INTO category (id, label, sort_order) VALUES (?, ?, ?)")) {
                ps.setString(1, id);
                ps.setString(2, label);
                setNullableInt(ps, 3, effectiveOrder);
                ps.executeUpdate();
            }
        }
        return findCategoryById(id).orElseThrow();
    }

    /** Deletes a category and cascades to {@code watchlist_category}. */
    public boolean deleteCategory(String rawId) throws SQLException {
        if (rawId == null || rawId.isBlank()) {
            throw new IllegalArgumentException("Category id is required.");
        }
        String id = normalizeCategoryId(rawId);
        try (PreparedStatement ps = connection.prepareStatement(
                "DELETE FROM category WHERE id = ?")) {
            ps.setString(1, id);
            return ps.executeUpdate() > 0;
        }
    }

    // ----- watchlist -----

    public int countAll() throws SQLException {
        try (Statement stmt = connection.createStatement();
             ResultSet rs = stmt.executeQuery("SELECT COUNT(*) FROM watchlist")) {
            return rs.next() ? rs.getInt(1) : 0;
        }
    }

    public List<String> findEnabledTickers() throws SQLException {
        List<String> out = new ArrayList<>();
        try (Statement stmt = connection.createStatement();
             ResultSet rs = stmt.executeQuery(SELECT_ENABLED_TICKERS)) {
            while (rs.next()) {
                out.add(rs.getString(1));
            }
        }
        return out;
    }

    public List<String> findEnabledTickersByCategory(String rawCategoryId) throws SQLException {
        String categoryId = requireValidCategoryId(rawCategoryId);
        List<String> out = new ArrayList<>();
        try (PreparedStatement ps = connection.prepareStatement(SELECT_ENABLED_BY_CATEGORY)) {
            ps.setString(1, categoryId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(rs.getString(1));
                }
            }
        }
        return out;
    }

    /**
     * Lists watchlist rows with their full category lists. When {@code categoryFilterOrNull} is
     * provided, returns only tickers assigned to that category (or unassigned tickers when equal
     * to {@link #UNASSIGNED_FILTER} or {@code "unassigned"}).
     */
    public List<WatchlistItem> findAllItems(String categoryFilterOrNull) throws SQLException {
        Map<String, List<String>> linksByTicker = loadLinksByTicker();
        List<WatchlistItem> all = new ArrayList<>();
        try (Statement stmt = connection.createStatement();
             ResultSet rs = stmt.executeQuery(SELECT_ALL_ITEMS)) {
            while (rs.next()) {
                String ticker = rs.getString("ticker");
                all.add(new WatchlistItem(
                        ticker,
                        rs.getBoolean("enabled"),
                        getNullableInt(rs, "sort_order"),
                        rs.getString("notes"),
                        List.copyOf(linksByTicker.getOrDefault(ticker, List.of()))));
            }
        }

        if (categoryFilterOrNull == null || categoryFilterOrNull.isBlank()) {
            return all;
        }
        String trimmed = categoryFilterOrNull.trim();
        if (UNASSIGNED_FILTER.equalsIgnoreCase(trimmed) || "unassigned".equalsIgnoreCase(trimmed)) {
            return all.stream().filter(item -> item.categories().isEmpty()).toList();
        }
        String categoryId = normalizeCategoryId(trimmed);
        return all.stream().filter(item -> item.categories().contains(categoryId)).toList();
    }

    public Optional<WatchlistItem> findItem(String rawTicker) throws SQLException {
        if (rawTicker == null || rawTicker.isBlank()) {
            return Optional.empty();
        }
        String ticker = normalizeTicker(rawTicker);
        try (PreparedStatement ps = connection.prepareStatement(SELECT_ITEM_BY_TICKER)) {
            ps.setString(1, ticker);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return Optional.empty();
                }
                List<String> cats = loadCategoriesForTicker(ticker);
                return Optional.of(new WatchlistItem(
                        ticker,
                        rs.getBoolean("enabled"),
                        getNullableInt(rs, "sort_order"),
                        rs.getString("notes"),
                        cats));
            }
        }
    }

    /**
     * Inserts or updates a watchlist ticker. When {@code categoriesOrNull} is non-null, replaces
     * all category assignments for that ticker in the same transaction; when null, leaves
     * existing category assignments untouched.
     */
    public WatchlistItem upsertItem(
            String rawTicker,
            Boolean enabledOrNull,
            Integer sortOrder,
            boolean updateSortOrder,
            String notes,
            boolean updateNotes,
            List<String> categoriesOrNull) throws SQLException {
        String ticker = requireValidTicker(rawTicker);
        if (updateNotes && notes != null && notes.length() > MAX_NOTES_LENGTH) {
            throw new IllegalArgumentException(
                    "Notes must be at most " + MAX_NOTES_LENGTH + " characters.");
        }

        LinkedHashSet<String> normalizedCategories = null;
        if (categoriesOrNull != null) {
            normalizedCategories = new LinkedHashSet<>();
            for (String rawCat : categoriesOrNull) {
                if (rawCat == null || rawCat.isBlank()) {
                    continue;
                }
                normalizedCategories.add(requireValidCategoryId(rawCat));
            }
            requireAllCategoriesExist(normalizedCategories);
        }

        boolean previous = connection.getAutoCommit();
        connection.setAutoCommit(false);
        try {
            Optional<WatchlistItem> existing = findItem(ticker);
            if (existing.isPresent()) {
                WatchlistItem cur = existing.get();
                boolean enabled = enabledOrNull != null ? enabledOrNull : cur.enabled();
                Integer nextOrder = updateSortOrder ? sortOrder : cur.sortOrder();
                String nextNotes = updateNotes ? trimToNull(notes) : cur.notes();
                try (PreparedStatement ps = connection.prepareStatement(
                        "UPDATE watchlist SET enabled = ?, sort_order = ?, notes = ? WHERE ticker = ?")) {
                    ps.setBoolean(1, enabled);
                    setNullableInt(ps, 2, nextOrder);
                    setNullableString(ps, 3, nextNotes);
                    ps.setString(4, ticker);
                    ps.executeUpdate();
                }
            } else {
                boolean enabled = enabledOrNull == null || enabledOrNull;
                Integer nextOrder = (updateSortOrder && sortOrder != null)
                        ? sortOrder
                        : nextSortOrder("watchlist");
                String nextNotes = updateNotes ? trimToNull(notes) : null;
                try (PreparedStatement ps = connection.prepareStatement(
                        "INSERT INTO watchlist (ticker, enabled, sort_order, notes) VALUES (?, ?, ?, ?)")) {
                    ps.setString(1, ticker);
                    ps.setBoolean(2, enabled);
                    setNullableInt(ps, 3, nextOrder);
                    setNullableString(ps, 4, nextNotes);
                    ps.executeUpdate();
                }
            }

            if (normalizedCategories != null) {
                replaceCategoriesForTicker(ticker, normalizedCategories);
            }

            connection.commit();
        } catch (SQLException e) {
            connection.rollback();
            throw e;
        } finally {
            connection.setAutoCommit(previous);
        }
        return findItem(ticker).orElseThrow();
    }

    /**
     * Adds or removes {@code rawCategoryId} for all supplied tickers.
     *
     * @param mode              {@code "add"} or {@code "remove"}
     * @param addMissingTickers when {@code true} in {@code "add"} mode, unknown tickers are
     *                          inserted into {@code watchlist} (enabled) before linking
     * @return number of link rows added or removed
     */
    public int bulkAssignCategory(
            String rawCategoryId,
            List<String> rawTickers,
            boolean addMissingTickers,
            String mode) throws SQLException {
        String categoryId = requireValidCategoryId(rawCategoryId);
        if (!categoryExists(categoryId)) {
            throw new IllegalArgumentException("Unknown category '" + categoryId + "'.");
        }
        boolean remove = "remove".equalsIgnoreCase(mode == null ? "add" : mode.trim());
        if (!remove && !"add".equalsIgnoreCase(mode == null ? "add" : mode.trim())) {
            throw new IllegalArgumentException("mode must be 'add' or 'remove'.");
        }
        if (rawTickers == null || rawTickers.isEmpty()) {
            throw new IllegalArgumentException("At least one ticker is required.");
        }

        LinkedHashSet<String> tickers = new LinkedHashSet<>();
        for (String raw : rawTickers) {
            if (raw == null || raw.isBlank()) {
                continue;
            }
            tickers.add(requireValidTicker(raw));
        }
        if (tickers.isEmpty()) {
            throw new IllegalArgumentException("At least one valid ticker is required.");
        }

        boolean previous = connection.getAutoCommit();
        connection.setAutoCommit(false);
        try {
            int changed = 0;
            if (remove) {
                try (PreparedStatement ps = connection.prepareStatement(
                        "DELETE FROM watchlist_category WHERE ticker = ? AND category_id = ?")) {
                    for (String ticker : tickers) {
                        ps.setString(1, ticker);
                        ps.setString(2, categoryId);
                        changed += ps.executeUpdate();
                    }
                }
            } else {
                Set<String> existingTickers = loadAllTickerSet();
                int nextOrder = nextSortOrder("watchlist");
                List<String> missing = new ArrayList<>();
                for (String ticker : tickers) {
                    if (!existingTickers.contains(ticker)) {
                        missing.add(ticker);
                    }
                }
                if (!missing.isEmpty() && !addMissingTickers) {
                    throw new IllegalArgumentException(
                            "Ticker(s) not in watchlist: " + String.join(", ", missing)
                                    + ". Add them first or enable 'Add missing tickers'.");
                }
                if (!missing.isEmpty()) {
                    try (PreparedStatement ps = connection.prepareStatement(
                            "INSERT INTO watchlist (ticker, enabled, sort_order) VALUES (?, TRUE, ?)")) {
                        for (String ticker : missing) {
                            ps.setString(1, ticker);
                            ps.setInt(2, nextOrder++);
                            ps.executeUpdate();
                        }
                    }
                }
                Set<String> alreadyLinked = loadTickersInCategory(categoryId);
                try (PreparedStatement ps = connection.prepareStatement(
                        "INSERT INTO watchlist_category (ticker, category_id) VALUES (?, ?)")) {
                    for (String ticker : tickers) {
                        if (alreadyLinked.contains(ticker)) {
                            continue;
                        }
                        ps.setString(1, ticker);
                        ps.setString(2, categoryId);
                        ps.executeUpdate();
                        changed++;
                    }
                }
            }
            connection.commit();
            return changed;
        } catch (SQLException e) {
            connection.rollback();
            throw e;
        } finally {
            connection.setAutoCommit(previous);
        }
    }

    /** Deletes a ticker from {@code watchlist} and cascades to {@code watchlist_category}. */
    public boolean deleteItem(String rawTicker) throws SQLException {
        String ticker = requireValidTicker(rawTicker);
        try (PreparedStatement ps = connection.prepareStatement(
                "DELETE FROM watchlist WHERE ticker = ?")) {
            ps.setString(1, ticker);
            return ps.executeUpdate() > 0;
        }
    }

    /**
     * Imports any valid tickers currently listed in {@code admin.TICKERS} that are not yet in
     * {@code watchlist}. Existing rows and category links are left untouched.
     */
    public int importMissingFromAdminTickers() throws SQLException {
        String raw = null;
        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT \"value\" FROM admin WHERE \"key\" = ?")) {
            ps.setString(1, TickerList.ADMIN_KEY);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    raw = rs.getString(1);
                }
            }
        }
        if (raw == null || raw.isBlank()) {
            return 0;
        }

        Set<String> existing = loadAllTickerSet();
        LinkedHashSet<String> toAdd = new LinkedHashSet<>();
        for (String part : raw.split(",")) {
            String ticker = normalizeTicker(part);
            if (!ticker.isEmpty()
                    && ticker.matches(TickerList.TICKER_PATTERN)
                    && !existing.contains(ticker)) {
                toAdd.add(ticker);
            }
        }
        if (toAdd.isEmpty()) {
            return 0;
        }

        boolean previous = connection.getAutoCommit();
        connection.setAutoCommit(false);
        try {
            int nextOrder = nextSortOrder("watchlist");
            try (PreparedStatement ps = connection.prepareStatement(
                    "INSERT INTO watchlist (ticker, enabled, sort_order) VALUES (?, TRUE, ?)")) {
                for (String ticker : toAdd) {
                    ps.setString(1, ticker);
                    ps.setInt(2, nextOrder++);
                    ps.addBatch();
                }
                ps.executeBatch();
            }
            connection.commit();
            return toAdd.size();
        } catch (SQLException e) {
            connection.rollback();
            throw e;
        } finally {
            connection.setAutoCommit(previous);
        }
    }

    // ----- helpers -----

    public static String normalizeTicker(String raw) {
        return raw == null ? "" : raw.trim().toUpperCase(Locale.ROOT);
    }

    public static String requireValidTicker(String raw) {
        String ticker = normalizeTicker(raw);
        if (ticker.isEmpty() || !ticker.matches(TickerList.TICKER_PATTERN)) {
            throw new IllegalArgumentException(
                    "Invalid ticker '" + (raw == null ? "" : raw.trim())
                            + "'. Use 1-10 letters/digits (e.g. AAPL, BRK.B).");
        }
        return ticker;
    }

    public static String normalizeCategoryId(String raw) {
        if (raw == null) {
            return "";
        }
        return raw.trim()
                .toUpperCase(Locale.ROOT)
                .replaceAll("[\\s-]+", "_");
    }

    private static String deriveCategoryId(String label) {
        String slug = label.trim()
                .toUpperCase(Locale.ROOT)
                .replaceAll("[^A-Z0-9]+", "_")
                .replaceAll("^_+|_+$", "");
        if (slug.length() > 32) {
            slug = slug.substring(0, 32).replaceAll("_+$", "");
        }
        if (slug.isEmpty()) {
            throw new IllegalArgumentException(
                    "Could not derive a category id from label '" + label
                            + "'. Provide an explicit ID using letters/digits.");
        }
        return slug;
    }

    private static String requireValidCategoryId(String raw) {
        String id = normalizeCategoryId(raw);
        if (!id.matches(CATEGORY_ID_PATTERN)) {
            throw new IllegalArgumentException("Invalid category id '" + id + "'.");
        }
        return id;
    }

    private boolean categoryExists(String id) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT 1 FROM category WHERE id = ?")) {
            ps.setString(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }

    private void requireAllCategoriesExist(Set<String> ids) throws SQLException {
        if (ids.isEmpty()) {
            return;
        }
        Set<String> existing = new HashSet<>();
        try (Statement stmt = connection.createStatement();
             ResultSet rs = stmt.executeQuery("SELECT id FROM category")) {
            while (rs.next()) {
                existing.add(rs.getString(1));
            }
        }
        List<String> unknown = ids.stream().filter(id -> !existing.contains(id)).toList();
        if (!unknown.isEmpty()) {
            throw new IllegalArgumentException("Unknown category: " + String.join(", ", unknown));
        }
    }

    private void replaceCategoriesForTicker(String ticker, Set<String> categoryIds)
            throws SQLException {
        try (PreparedStatement del = connection.prepareStatement(
                "DELETE FROM watchlist_category WHERE ticker = ?")) {
            del.setString(1, ticker);
            del.executeUpdate();
        }
        if (categoryIds.isEmpty()) {
            return;
        }
        try (PreparedStatement ins = connection.prepareStatement(
                "INSERT INTO watchlist_category (ticker, category_id) VALUES (?, ?)")) {
            for (String catId : categoryIds) {
                ins.setString(1, ticker);
                ins.setString(2, catId);
                ins.addBatch();
            }
            ins.executeBatch();
        }
    }

    private Map<String, List<String>> loadLinksByTicker() throws SQLException {
        Map<String, List<String>> map = new HashMap<>();
        try (Statement stmt = connection.createStatement();
             ResultSet rs = stmt.executeQuery(SELECT_ALL_LINKS)) {
            while (rs.next()) {
                map.computeIfAbsent(rs.getString("ticker"), k -> new ArrayList<>())
                        .add(rs.getString("category_id"));
            }
        }
        return map;
    }

    private List<String> loadCategoriesForTicker(String ticker) throws SQLException {
        List<String> out = new ArrayList<>();
        try (PreparedStatement ps = connection.prepareStatement("""
                SELECT wc.category_id
                FROM watchlist_category wc
                JOIN category c ON c.id = wc.category_id
                WHERE wc.ticker = ?
                ORDER BY COALESCE(c.sort_order, 2147483647), LOWER(c.label), c.id
                """)) {
            ps.setString(1, ticker);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(rs.getString(1));
                }
            }
        }
        return List.copyOf(out);
    }

    private Set<String> loadAllTickerSet() throws SQLException {
        Set<String> out = new HashSet<>();
        try (Statement stmt = connection.createStatement();
             ResultSet rs = stmt.executeQuery("SELECT ticker FROM watchlist")) {
            while (rs.next()) {
                out.add(rs.getString(1));
            }
        }
        return out;
    }

    private Set<String> loadTickersInCategory(String categoryId) throws SQLException {
        Set<String> out = new HashSet<>();
        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT ticker FROM watchlist_category WHERE category_id = ?")) {
            ps.setString(1, categoryId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(rs.getString(1));
                }
            }
        }
        return out;
    }

    private int nextSortOrder(String table) throws SQLException {
        try (Statement stmt = connection.createStatement();
             ResultSet rs = stmt.executeQuery("SELECT COALESCE(MAX(sort_order), 0) + 1 FROM " + table)) {
            return rs.next() ? rs.getInt(1) : 1;
        }
    }

    private static Category mapCategory(ResultSet rs) throws SQLException {
        return new Category(
                rs.getString("id"),
                rs.getString("label"),
                getNullableInt(rs, "sort_order"),
                rs.getInt("ticker_count"));
    }

    private static Integer getNullableInt(ResultSet rs, String col) throws SQLException {
        int v = rs.getInt(col);
        return rs.wasNull() ? null : v;
    }

    private static void setNullableInt(PreparedStatement ps, int index, Integer value)
            throws SQLException {
        if (value == null) {
            ps.setNull(index, Types.INTEGER);
        } else {
            ps.setInt(index, value);
        }
    }

    private static void setNullableString(PreparedStatement ps, int index, String value)
            throws SQLException {
        if (value == null) {
            ps.setNull(index, Types.VARCHAR);
        } else {
            ps.setString(index, value);
        }
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    /** Convenience mapper for API JSON payloads. */
    public static Map<String, Object> categoryToMap(Category c) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", c.id());
        m.put("label", c.label());
        m.put("sortOrder", c.sortOrder());
        m.put("tickerCount", c.tickerCount());
        return m;
    }

    /** Convenience mapper for API JSON payloads. */
    public static Map<String, Object> itemToMap(WatchlistItem item) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ticker", item.ticker());
        m.put("enabled", item.enabled());
        m.put("sortOrder", item.sortOrder());
        m.put("notes", item.notes());
        m.put("categories", item.categories());
        return m;
    }
}
