package techzone.application.service;

import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import techzone.domain.catalog.Product;
import techzone.infrastructure.CatalogDisplayRepository;

/** A coherent public detail read; availability is informational, checkout still locks/revalidates. */
@Service
public class CatalogDisplayReader {
    private final SearchUseCase search;
    private final CatalogDisplayRepository display;
    public CatalogDisplayReader(SearchUseCase search, CatalogDisplayRepository display) {
        this.search=search; this.display=display;
    }
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Details read(long productId) {
        Product product=search.viewProduct(productId);
        var ids=product.getVariants().stream().map(v -> v.getVariantId()).toList();
        return new Details(product,display.availability(ids),display.images(ids),display.sources(ids));
    }
    /** Only current eligible IDs from a catalog use case may request public image metadata. */
    @Transactional(readOnly=true)
    public List<CatalogDisplayRepository.Image> readImages(List<Long> eligibleVariantIds) {
        return display.images(eligibleVariantIds);
    }
    public record Details(Product product,List<CatalogDisplayRepository.Availability> availability,
            List<CatalogDisplayRepository.Image> images,List<CatalogDisplayRepository.Source> sources) {}
}
