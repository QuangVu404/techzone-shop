package techzone.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;
import techzone.domain.catalog.Computer;
import techzone.domain.catalog.Product;
import techzone.domain.catalog.ProductVariant;
import techzone.infrastructure.CatalogRepository;
import techzone.infrastructure.DiscoveryRepository;
import techzone.domain.discovery.SearchRequest;
import java.util.Map;

class SearchUseCaseTest {

    @Test
    void logsSearchOnlyWhenProjectPolicyAllowsIt() {
        CatalogRepository catalog = mock(CatalogRepository.class);
        DiscoveryRepository discovery = mock(DiscoveryRepository.class);
        SearchRequest request = SearchRequest.forCatalog("Atlas", Map.of(), "relevance", 0, 20);
        when(catalog.findVariants(request)).thenReturn(List.of());

        new SearchUseCase(catalog, discovery, false).execute(request);
        verify(discovery, never()).saveSearchRequest(request);

        new SearchUseCase(catalog, discovery, true).execute(request);
        verify(discovery).saveSearchRequest(request);
    }

    @Test
    void deduplicatesAndRestoresRequestedComparisonOrder() {
        CatalogRepository catalog = mock(CatalogRepository.class);
        DiscoveryRepository discovery = mock(DiscoveryRepository.class);
        SearchUseCase useCase = new SearchUseCase(catalog, discovery, false);
        Product product = new Computer(1, "Atlas", "TechZone", "Computer", null, null, true);
        ProductVariant first = variant(10, "FIRST", product);
        ProductVariant second = variant(20, "SECOND", product);
        when(catalog.findVariantsByIds(List.of(20L, 10L))).thenReturn(List.of(first, second));

        List<ProductVariant> result = useCase.compareVariants(List.of(20L, 20L, 10L));

        assertThat(result).extracting(ProductVariant::getVariantId).containsExactly(20L, 10L);
        verify(catalog).findVariantsByIds(List.of(20L, 10L));
    }

    @Test
    void rejectsComparisonAfterDeduplicationLeavesOneId() {
        SearchUseCase useCase = new SearchUseCase(mock(CatalogRepository.class),
                mock(DiscoveryRepository.class), false);

        assertThatThrownBy(() -> useCase.compareVariants(List.of(10L, 10L)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("At least two distinct variantId values are required");
    }

    @Test
    void reportsAnUnavailableVariantInsteadOfSilentlyDroppingIt() {
        CatalogRepository catalog = mock(CatalogRepository.class);
        SearchUseCase useCase = new SearchUseCase(catalog, mock(DiscoveryRepository.class), false);
        Product product = new Computer(1, "Atlas", "TechZone", "Computer", null, null, true);
        when(catalog.findVariantsByIds(List.of(10L, 99L))).thenReturn(List.of(variant(10, "FIRST", product)));

        assertThatThrownBy(() -> useCase.compareVariants(List.of(10L, 99L)))
                .isInstanceOf(CatalogNotFoundException.class)
                .hasMessageContaining("99");
    }

    private static ProductVariant variant(long id, String sku, Product product) {
        return new ProductVariant(id, sku, sku, BigDecimal.TEN, null, 12, product);
    }
}
