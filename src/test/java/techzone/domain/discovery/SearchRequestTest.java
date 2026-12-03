package techzone.domain.discovery;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.math.BigDecimal;
import java.util.Map;
import org.junit.jupiter.api.Test;

class SearchRequestTest {
	@Test void rejectsUnrepresentablePricesBeforeJdbcOrEncoderAndNeverClamps() {
		for (String field : new String[]{"minPrice","maxPrice"}) {
			for(String invalid : new String[]{"1e131073","1e-16384","0e999999999","1e17","0.001","-1","9".repeat(65)})
				assertThatIllegalArgumentException().isThrownBy(() -> SearchRequest.forCatalog("SKU",Map.of(field,invalid),"relevance",0,5));
			assertThat(SearchRequest.numericFilter("99999999999999999.99",field)).isEqualByComparingTo("99999999999999999.99");
			assertThat(SearchRequest.numericFilter("1e2",field)).isEqualByComparingTo("100");
		}
	}
	@Test void boundsCapacityAndOtherTechnicalMinimumWithoutRounding() {
		assertThatIllegalArgumentException().isThrownBy(() -> SearchRequest.normalizeCapacityGb("1000001TB"));
		assertThatIllegalArgumentException().isThrownBy(() -> SearchRequest.normalizeCapacityGb("0.0001 GB"));
		assertThatIllegalArgumentException().isThrownBy(() -> SearchRequest.forCatalog("",Map.of("spec.RAM.min","1e131073"),"relevance",0,5));
		assertThat(SearchRequest.normalizeCapacityGb("0.001 TB")).isEqualByComparingTo("1");
	}

    @Test
    void normalizesDecimalCapacityAndCalculatesOffset() {
        SearchRequest request = SearchRequest.forCatalog("  laptop   work  ",
                Map.of("spec.STORAGE.min", SearchRequest.normalizeCapacityGb("1 TB").toPlainString()),
                "price_asc", 2, 25);

        assertThat(request.getQueryText()).isEqualTo("laptop work");
        assertThat(request.filterValues()).containsEntry("spec.STORAGE.min", "1000");
        assertThat(request.offset()).isEqualTo(50);
        assertThat(SearchRequest.normalizeCapacityGb("16 gb")).isEqualByComparingTo(BigDecimal.valueOf(16));
    }

    @Test
    void rejectsInvalidPagingCapacityAndSort() {
        assertThatIllegalArgumentException().isThrownBy(() ->
                SearchRequest.forCatalog("", Map.of(), "relevance", -1, 20));
        assertThatIllegalArgumentException().isThrownBy(() ->
                SearchRequest.forCatalog("", Map.of(), "unknown", 0, 20));
        assertThatIllegalArgumentException().isThrownBy(() ->
                SearchRequest.forCatalog("", Map.of(), "relevance", 0, 101));
        assertThatIllegalArgumentException().isThrownBy(() -> SearchRequest.normalizeCapacityGb("one TB"));
    }
}
