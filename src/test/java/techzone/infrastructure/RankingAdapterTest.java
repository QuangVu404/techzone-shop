package techzone.infrastructure;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.util.List;
import org.junit.jupiter.api.Test;
import techzone.domain.catalog.ProductVariant;

class RankingAdapterTest {
    ProductVariant variant(long id) {
        var v=mock(ProductVariant.class);when(v.getVariantId()).thenReturn(id);return v;
    }
    @Test void callsCandidateRestrictedIndexAndReportsPinnedModel() {
        var index=mock(VectorIndex.class);var first=variant(1);var second=variant(2);
        when(index.nearestWithin("context",List.of(1L,2L),2)).thenReturn(List.of(2L,1L));
        var ranking=new RankingAdapter(index);
        assertThat(ranking.rank(List.of(first,second),"context",2)).containsExactly(second,first);
        verify(index,never()).nearest(anyString(),anyInt());
        assertThat(ranking.modelVersion()).contains(TextEmbeddingClient.MODEL,TextEmbeddingClient.REVISION);
    }
    @Test void rejectsOutsideDuplicateAndEmptyIndexOutputInsteadOfClaimingAiSuccess() {
        var index=mock(VectorIndex.class);var ranking=new RankingAdapter(index);var candidates=List.of(variant(1),variant(2));
        for(var response:List.of(List.of(999L),List.of(1L,1L),List.<Long>of())) {
            when(index.nearestWithin("context",List.of(1L,2L),2)).thenReturn(response);
            assertThatThrownBy(()->ranking.rank(candidates,"context",2)).isInstanceOf(IllegalStateException.class);
        }
    }
}
