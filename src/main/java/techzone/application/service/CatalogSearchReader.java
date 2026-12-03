package techzone.application.service;

import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import techzone.domain.catalog.ProductVariant;
import techzone.domain.discovery.SearchRequest;
import techzone.infrastructure.CatalogRepository;

/** Short database snapshots. No embedding HTTP call runs inside these transactions. */
@Service
public class CatalogSearchReader {
    private final CatalogRepository catalog;
    public CatalogSearchReader(CatalogRepository catalog) {this.catalog=catalog;}
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public CatalogSearchResult keywordPage(SearchRequest request) {
        long total=catalog.countVariants(request);
        return new CatalogSearchResult(catalog.findVariants(request),total);
    }
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public List<ProductVariant> eligibleCandidates(List<Long> ids,SearchRequest request) {
        return catalog.findEligibleCandidates(ids,request);
    }
}
