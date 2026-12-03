package techzone.application.service;

import java.util.List;
import techzone.domain.catalog.ProductVariant;

/**
 * A catalogue page plus an exact total when the same eligible relation was counted.
 * Future capped or semantic candidate modes may return a null exactTotal rather than
 * publishing a catalogue-wide number they did not establish.
 */
public record CatalogSearchResult(List<ProductVariant> items, Long exactTotal) {
    public CatalogSearchResult {
        items = List.copyOf(items);
    }
}
