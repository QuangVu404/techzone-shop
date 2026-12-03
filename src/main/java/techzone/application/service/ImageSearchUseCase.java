package techzone.application.service;

import java.io.InputStream;
import java.util.*;
import java.math.BigDecimal;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import techzone.domain.catalog.ProductVariant;
import techzone.domain.discovery.SearchRequest;
import techzone.infrastructure.*;

/** SD11: visual candidates, then current eligibility/filters, product grouping, stable rank and page. */
@Service
public class ImageSearchUseCase {
    private final QueryImageStore images;
    private final ImageVectorIndex index;
    private final CatalogSearchReader catalog;
    private final boolean enabled;
    private final int candidateLimit;
    public ImageSearchUseCase(QueryImageStore images,ImageVectorIndex index,CatalogSearchReader catalog,
            @Value("${techzone.image.enabled:false}") boolean enabled,
            @Value("${techzone.image.candidate-limit:100}") int candidateLimit) {
        this.images=images;this.index=index;this.catalog=catalog;this.enabled=enabled;this.candidateLimit=candidateLimit;
        if(candidateLimit<1 || candidateLimit>1000)throw new IllegalArgumentException("Invalid image candidate limit");
    }
    public Result execute(InputStream image,SearchRequest request) {
        if(!enabled)throw new ImageEncoder.Failure(ImageEncoder.Code.IMAGE_SEARCH_UNAVAILABLE);
        try(var staged=images.stage(image)) {
            var candidates=index.nearest(staged.path(),candidateLimit);
            var ids=candidates.products().stream().flatMap(m->m.variantIds().stream()).distinct().toList();
            var current=catalog.eligibleCandidates(ids,request);
            List<Item> items=new ArrayList<>();
            for(var match:candidates.products()) {
                var variants=current.stream().filter(v->v.getProduct().getProductId()==match.productId() && match.variantIds().contains(v.getVariantId()))
                        .sorted(Comparator.comparingLong(ProductVariant::getVariantId)).toList();
                if(!variants.isEmpty())items.add(new Item(match.productId(),match.similarity(),match.imageUrl(),match.imageSha256(),match.imageCredit(),variants));
            }
            Comparator<Item> comparator=switch(request.getSortBy()) {
                case "price_asc" -> Comparator.comparing(i->i.variants().stream().map(ProductVariant::effectivePrice).min(BigDecimal::compareTo).orElseThrow());
                case "price_desc" -> Comparator.<Item,BigDecimal>comparing(i->i.variants().stream().map(ProductVariant::effectivePrice).max(BigDecimal::compareTo).orElseThrow()).reversed();
                case "name_asc" -> Comparator.comparing(i->i.variants().getFirst().getProduct().getProductName().toLowerCase(Locale.ROOT));
                default -> Comparator.comparingDouble(Item::similarity).reversed();
            };
            items.sort(comparator.thenComparingLong(Item::productId));
            long offset=(long)request.getPage()*request.getPageSize();
            List<Item> page=offset>=items.size()?List.of():List.copyOf(items.subList((int)offset,(int)Math.min(offset+request.getPageSize(),items.size())));
            return new Result(candidates.indexVersion(),page);
        }
    }
    public record Item(long productId,double similarity,String matchedImageUrl,String imageSha256,Map<String,String> imageCredit,List<ProductVariant> variants) { }
    public record Result(String indexVersion,List<Item> items) { }
}
