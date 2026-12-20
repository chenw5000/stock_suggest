package com.stocksugg.db;

import com.stocksugg.db.WatchlistRepository.Category;
import com.stocksugg.db.WatchlistRepository.WatchlistItem;
import com.stocksugg.stock.TickerList;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WatchlistRepositoryTest {

    @Test
    void supportsManyToManyCategoriesAndFiltering() throws Exception {
        try (Database db = new Database("jdbc:h2:mem:wl_m2m;DB_CLOSE_DELAY=-1")) {
            WatchlistRepository repo = new WatchlistRepository(db);

            Category basic = repo.upsertCategory(null, "Basic", 1);
            Category mega = repo.upsertCategory(null, "Mega Cap", 2);
            Category tech = repo.upsertCategory("tech", "Technology", 3);
            assertEquals("BASIC", basic.id());
            assertEquals("MEGA_CAP", mega.id());
            assertEquals("TECH", tech.id());

            WatchlistItem aapl = repo.upsertItem(
                    "aapl", true, 1, true, "Core holding", true,
                    List.of("BASIC", "MEGA_CAP", "TECH"));
            assertEquals("AAPL", aapl.ticker());
            assertEquals("Core holding", aapl.notes());
            assertEquals(List.of("BASIC", "MEGA_CAP", "TECH"), aapl.categories());

            repo.upsertItem("SOXX", true, 2, true, null, true, List.of("TECH"));
            repo.upsertItem("IAU", true, 3, true, "Gold", true, List.of());

            // Updating notes/enabled with null categories keeps existing links.
            WatchlistItem updatedAapl = repo.upsertItem("AAPL", false, null, false, "Paused", true, null);
            assertFalse(updatedAapl.enabled());
            assertEquals("Paused", updatedAapl.notes());
            assertEquals(List.of("BASIC", "MEGA_CAP", "TECH"), updatedAapl.categories());

            // Enabled tickers exclude disabled AAPL.
            assertEquals(List.of("SOXX", "IAU"), repo.findEnabledTickers());
            assertEquals(List.of("SOXX"), repo.findEnabledTickersByCategory("TECH"));
            assertEquals(List.of("SOXX", "IAU"), TickerList.load(db));

            // Filtering by category still returns full category list for each matching ticker.
            List<WatchlistItem> techItems = repo.findAllItems("TECH");
            assertEquals(2, techItems.size());
            assertEquals(List.of("BASIC", "MEGA_CAP", "TECH"), techItems.getFirst().categories());

            // Unassigned filter.
            List<WatchlistItem> unassigned = repo.findAllItems(WatchlistRepository.UNASSIGNED_FILTER);
            assertEquals(1, unassigned.size());
            assertEquals("IAU", unassigned.getFirst().ticker());

            // Category counts reflect linked tickers.
            assertEquals(1, repo.findCategoryById("BASIC").orElseThrow().tickerCount());
            assertEquals(2, repo.findCategoryById("TECH").orElseThrow().tickerCount());

            // Rename category.
            Category renamed = repo.upsertCategory("MEGA_CAP", "Mega-Cap Leaders", 2);
            assertEquals("Mega-Cap Leaders", renamed.label());

            // Deleting a category removes links via cascade without removing tickers.
            assertTrue(repo.deleteCategory("BASIC"));
            assertEquals(List.of("MEGA_CAP", "TECH"), repo.findItem("AAPL").orElseThrow().categories());

            // Deleting a ticker removes links via cascade without removing categories.
            assertTrue(repo.deleteItem("AAPL"));
            assertTrue(repo.findItem("AAPL").isEmpty());
            assertEquals(0, repo.findCategoryById("MEGA_CAP").orElseThrow().tickerCount());
        }
    }

    @Test
    void validatesInputsAndSupportsBulkAssignAndAdminImport() throws Exception {
        try (Database db = new Database("jdbc:h2:mem:wl_bulk;DB_CLOSE_DELAY=-1")) {
            WatchlistRepository repo = new WatchlistRepository(db);
            AdminRepository admin = new AdminRepository(db);

            // Empty watchlist falls back to admin.TICKERS.
            admin.upsert("TICKERS", "AAPL,MSFT");
            assertEquals(List.of("AAPL", "MSFT"), TickerList.load(db));

            assertEquals(2, repo.importMissingFromAdminTickers());
            assertEquals(0, repo.importMissingFromAdminTickers());

            admin.upsert("TICKERS", "AAPL,MSFT,NVDA");
            assertEquals(1, repo.importMissingFromAdminTickers());
            assertEquals(List.of("AAPL", "MSFT", "NVDA"), repo.findEnabledTickers());

            repo.upsertCategory("SEMI", "Semiconductors", 1);

            // Rejects missing ticker unless addMissingTickers is true.
            assertThrows(IllegalArgumentException.class, () ->
                    repo.bulkAssignCategory("SEMI", List.of("NVDA", "AVGO"), false, "add"));

            assertEquals(2, repo.bulkAssignCategory("SEMI", List.of("NVDA", "AVGO"), true, "add"));
            // Idempotent re-assign returns 0 changes.
            assertEquals(0, repo.bulkAssignCategory("SEMI", List.of("NVDA"), false, "add"));
            assertEquals(List.of("NVDA", "AVGO"), repo.findEnabledTickersByCategory("SEMI"));

            assertEquals(1, repo.bulkAssignCategory("SEMI", List.of("AVGO", "UNKNOWN"), false, "remove"));
            assertEquals(List.of("NVDA"), repo.findEnabledTickersByCategory("SEMI"));

            // Validation checks.
            assertThrows(IllegalArgumentException.class, () ->
                    repo.upsertItem("bad ticker!", true, null, false, null, false, null));
            assertThrows(IllegalArgumentException.class, () ->
                    repo.upsertItem("AAPL", true, null, false, null, false, List.of("NO_SUCH_CAT")));
            assertThrows(IllegalArgumentException.class, () ->
                    repo.upsertCategory("BAD!", "Bad", null));
            assertThrows(IllegalArgumentException.class, () ->
                    repo.upsertCategory("X", "   ", null));

            // Notes trimmed to null when blank.
            WatchlistItem blankNotes = repo.upsertItem("AAPL", true, null, false, "   ", true, null);
            assertNull(blankNotes.notes());
        }
    }
}
