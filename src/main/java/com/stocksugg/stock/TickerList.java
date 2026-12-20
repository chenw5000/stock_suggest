package com.stocksugg.stock;

import com.stocksugg.db.AdminRepository;
import com.stocksugg.db.Database;
import com.stocksugg.db.WatchlistRepository;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Resolves the watched ticker list. Reads enabled tickers from the {@code watchlist} table when
 * populated, and otherwise falls back to {@code admin.TICKERS} (comma-separated, max
 * {@link #MAX_TICKERS}).
 */
public final class TickerList {

    public static final String ADMIN_KEY = "TICKERS";
    public static final int MAX_TICKERS = 100;
    public static final String TICKER_PATTERN = "[A-Z][A-Z0-9.\\-]{0,9}";

    private TickerList() {}

    public static List<String> loadFromAdmin() {
        try (Database db = new Database()) {
            return load(db);
        } catch (IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("Failed to load watchlist tickers: "
                    + e.getMessage(), e);
        }
    }

    /** Loads enabled tickers from {@code watchlist} if any exist, else {@code admin.TICKERS}. */
    public static List<String> load(Database db) throws SQLException {
        WatchlistRepository watchlist = new WatchlistRepository(db);
        if (watchlist.countAll() > 0) {
            return watchlist.findEnabledTickers();
        }
        AdminRepository repository = new AdminRepository(db);
        Optional<Map<String, Object>> row = repository.findByKey(ADMIN_KEY);
        if (row.isEmpty()) {
            throw new IllegalStateException(
                    "Missing admin property '" + ADMIN_KEY
                            + "'. Add tickers via watchlist.html or set " + ADMIN_KEY
                            + " via admin.html (max " + MAX_TICKERS + ").");
        }
        Object value = row.get().get("value");
        return parse(value == null ? "" : String.valueOf(value));
    }

    public static List<String> parse(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException(
                    "Admin property '" + ADMIN_KEY + "' is empty. Provide tickers separated by ','.");
        }

        Set<String> unique = new LinkedHashSet<>();
        for (String part : raw.split(",")) {
            String ticker = part.trim().toUpperCase(Locale.ROOT);
            if (ticker.isEmpty()) {
                continue;
            }
            if (!ticker.matches(TICKER_PATTERN)) {
                throw new IllegalArgumentException(
                        "Invalid ticker '" + ticker + "' in admin property '" + ADMIN_KEY + "'.");
            }
            unique.add(ticker);
            if (unique.size() > MAX_TICKERS) {
                throw new IllegalArgumentException(
                        "Admin property '" + ADMIN_KEY + "' has more than " + MAX_TICKERS
                                + " tickers.");
            }
        }
        if (unique.isEmpty()) {
            throw new IllegalArgumentException(
                    "Admin property '" + ADMIN_KEY + "' has no valid tickers.");
        }
        return new ArrayList<>(unique);
    }
}
