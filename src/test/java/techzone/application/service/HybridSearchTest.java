package techzone.application.service;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.math.BigDecimal;
import java.util.*;
import org.junit.jupiter.api.Test;
import techzone.domain.catalog.*;
import techzone.domain.discovery.SearchRequest;
import techzone.infrastructure.*;

class HybridSearchTest {
    final CatalogRepository catalog=mock(CatalogRepository.class);
    final CatalogSearchReader reader=mock(CatalogSearchReader.class);
    final VectorIndex vector=mock(VectorIndex.class);
    final DiscoveryRepository discovery=mock(DiscoveryRepository.class);
    SearchUseCase useCase() {return new SearchUseCase(catalog,discovery,false,reader,vector,true,10,"HYBRID");}
    ProductVariant variant(long id,String sku) {return new ProductVariant(id,sku,sku,BigDecimal.TEN,null,12,new Computer(1,"model","brand","Computer",null,null,true));}

    @Test void exactSkuPrecedesFusionAndDuplicatesDoNotBoostScore() {
        var q=SearchRequest.forCatalog("EXACT",Map.of(),"relevance",0,10);
        when(vector.nearest("EXACT",10)).thenReturn(List.of(2L,2L,3L,1L));
        when(catalog.findKeywordCandidateIds(q,10)).thenReturn(List.of(1L,3L));
        when(reader.eligibleCandidates(List.of(1L,3L,2L),q)).thenReturn(List.of(variant(2,"OTHER"),variant(1,"EXACT"),variant(3,"THIRD")));
        var result=useCase().executePage(q);
        assertThat(result.exactTotal()).isNull();
        assertThat(result.items()).extracting(ProductVariant::getVariantId).containsExactly(1L,3L,2L);
        verifyNoInteractions(discovery);
    }
    @Test void fusionIsStableAndPagesOnlyTheRevalidatedSet() {
        var q=SearchRequest.forCatalog("máy tính",Map.of("category","Computer"),"relevance",1,1);
        when(vector.nearest("máy tính",10)).thenReturn(List.of(2L,3L,999L));
        when(catalog.findKeywordCandidateIds(q,10)).thenReturn(List.of(1L));
        when(reader.eligibleCandidates(List.of(1L,2L,3L,999L),q)).thenReturn(List.of(variant(3,"C"),variant(2,"B"),variant(1,"A")));
        assertThat(useCase().executePage(q).items()).extracting(ProductVariant::getVariantId).containsExactly(2L);
        assertThat(useCase().executePage(q).items()).extracting(ProductVariant::getVariantId).containsExactly(2L);
    }
    @Test void errorsAndMissingCandidatesUseTheUnmodifiedKeywordRequest() {
        var q=SearchRequest.forCatalog("laptop",Map.of("maxPrice","100"),"relevance",2,7);
        var fallback=new CatalogSearchResult(List.of(),12L);when(reader.keywordPage(q)).thenReturn(fallback);
        when(vector.nearest("laptop",10)).thenThrow(new IllegalStateException("stale"));
        assertThat(useCase().executePage(q)).isSameAs(fallback);
        doReturn(Arrays.asList(1L,null)).when(vector).nearest("laptop",10);
        assertThat(useCase().executePage(q)).isSameAs(fallback);
        verify(reader,never()).eligibleCandidates(anyList(),any());
    }
    @Test void priceSortBlankQueryAndDisabledFeatureNeverInvokeEncoder() {
        for(var q:List.of(SearchRequest.forCatalog("laptop",Map.of(),"price_asc",0,20),SearchRequest.forCatalog("",Map.of(),"relevance",0,20))) {
            when(reader.keywordPage(q)).thenReturn(new CatalogSearchResult(List.of(),0L));
            assertThat(useCase().executePage(q).exactTotal()).isZero();
        }
        var q=SearchRequest.forCatalog("laptop",Map.of(),"relevance",0,20);
        when(reader.keywordPage(q)).thenReturn(new CatalogSearchResult(List.of(),0L));
        new SearchUseCase(catalog,discovery,false,reader,vector,false,10,"HYBRID").executePage(q);
        verifyNoInteractions(vector);
    }
    @Test void queryNormalizationPreservesVietnameseAndCanonicalSkuCharacters() {
        assertThat(SearchRequest.forCatalog("  ＴＺ\u00a0\t máy\n tính  ",Map.of(),"relevance",0,20).getQueryText()).isEqualTo("TZ máy tính");
    }
}
