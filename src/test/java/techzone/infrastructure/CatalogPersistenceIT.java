package techzone.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.Timestamp;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import techzone.domain.catalog.Product;
import techzone.domain.catalog.ProductVariant;
import techzone.domain.discovery.SearchRequest;
import com.techzone.bootstrap.TechZoneApplication;

@SpringBootTest(classes = TechZoneApplication.class, webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class CatalogPersistenceIT {
    @Test void keywordRejectsUnrepresentableBothPriceBoundsInsteadOfReturningWrongRows() throws Exception {
        for(String key:java.util.List.of("minPrice","maxPrice")) for(String value:java.util.List.of("1e131073","1e-16384","0.001","1e17"))
            mockMvc.perform(get("/api/products").param("query","Atlas").param(key,value)).andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/products").param("minPrice","99999999999999999.99")).andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty());
        mockMvc.perform(get("/api/products").param("maxPrice","0")).andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty());
    }

    @Test
    void blankFactsAreUnknownInComparisonAndSourceMetadataCannotBecomeTechnicalEvidence() throws Exception {
        jdbc.update("update technical_spec set spec_value='' where variant_id=3001 and spec_key='CPU'");
        assertThat(catalogRepository.findTechnicalSpecs(3001)).filteredOn(spec -> spec.getSpecKey().equals("CPU"))
                .allSatisfy(spec -> assertThat(spec.hasIntentionalVerification()).isFalse());
        mockMvc.perform(get("/api/products/compare").param("variantId","3001","3002"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.specificationRows[?(@.key == 'CPU')].key").value(org.hamcrest.Matchers.contains("CPU")))
                .andExpect(jsonPath("$.specificationRows[?(@.key == 'CPU')].values[0].known").value(org.hamcrest.Matchers.contains(false)))
                .andExpect(jsonPath("$.specificationRows[?(@.key == 'CPU')].values[0].value").value(org.hamcrest.Matchers.contains("Chưa rõ")));
    }

    @Autowired
    private CatalogRepository catalogRepository;

    @Autowired
    private DiscoveryRepository discoveryRepository;

    @Autowired
    private TechZoneDatabase database;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private MockMvc mockMvc;

    @Test
    void comparesTwoSkusOfOneProductAndDeduplicatesInSelectionOrder() throws Exception {
        mockMvc.perform(get("/api/products/compare")
                        .param("variantId", "3001", "3002", "3001"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.variants.length()").value(2))
                .andExpect(jsonPath("$.variants[0].variantId").value(3001))
                .andExpect(jsonPath("$.variants[1].variantId").value(3002))
                .andExpect(jsonPath("$.variants[0].product.productId").value(2001))
                .andExpect(jsonPath("$.variants[1].product.productId").value(2001))
                .andExpect(jsonPath("$.specificationRows[?(@.key == 'CPU')].key").value(org.hamcrest.Matchers.contains("CPU")))
                .andExpect(jsonPath("$.specificationRows[?(@.key == 'CPU')].values[0].value").value(org.hamcrest.Matchers.contains("Intel Core Ultra 5")))
                .andExpect(jsonPath("$.specificationRows[?(@.key == 'CPU')].values[1].value").value(org.hamcrest.Matchers.contains("Intel Core Ultra 7")))
                .andExpect(jsonPath("$.specificationRows[?(@.key == 'RAM')].key").value(org.hamcrest.Matchers.contains("RAM")))
                .andExpect(jsonPath("$.specificationRows[?(@.key == 'RAM')].unit").value(org.hamcrest.Matchers.contains("GB")))
                .andExpect(jsonPath("$.specificationRows[?(@.key == 'RAM')].values[0].value").value(org.hamcrest.Matchers.contains("16")))
                .andExpect(jsonPath("$.specificationRows[?(@.key == 'RAM')].values[1].value").value(org.hamcrest.Matchers.contains("32")));
    }

    @Test
    void alignsMissingTechnicalAttributeAsUnknown() throws Exception {
        mockMvc.perform(get("/api/products/compare")
                        .param("variantId", "3001", "3003"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.specificationRows[?(@.key == 'CPU')].key").value(org.hamcrest.Matchers.contains("CPU")))
                .andExpect(jsonPath("$.specificationRows[?(@.key == 'CPU')].values[0].known").value(org.hamcrest.Matchers.contains(true)))
                .andExpect(jsonPath("$.specificationRows[?(@.key == 'CPU')].values[1].known").value(org.hamcrest.Matchers.contains(false)))
                .andExpect(jsonPath("$.specificationRows[?(@.key == 'CPU')].values[1].value").value(org.hamcrest.Matchers.contains("Chưa rõ")));
    }

    @Test
    void comparesOutOfStockSkuWhenItsParentProductIsActive() throws Exception {
        Integer available = jdbc.queryForObject(
                "select available_qty from inventory_balance where variant_id = 3005", Integer.class);
        assertThat(available).isZero();

        mockMvc.perform(get("/api/products/compare")
                        .param("variantId", "3004", "3005"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.variants[0].variantId").value(3004))
                .andExpect(jsonPath("$.variants[1].variantId").value(3005));
    }

    @Test
    void rejectsComparisonWithFewerThanTwoDistinctIds() throws Exception {
        mockMvc.perform(get("/api/products/compare")
                        .param("variantId", "3001", "3001"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("At least two distinct variantId values are required"));
    }

    @Test
    void reportsMissingOrInactiveComparisonSku() throws Exception {
        mockMvc.perform(get("/api/products/compare")
                        .param("variantId", "3001", "999999"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("999999")));

        jdbc.update("update product set is_active = false where product_id = 2002");

        mockMvc.perform(get("/api/products/compare")
                        .param("variantId", "3001", "3003"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("3003")));
    }

    @Test
    void appliesHardCapacityFilterBeforeReturningThePage() {
        SearchRequest request = SearchRequest.forCatalog("TechZone", Map.of("spec.RAM.min", "16"),
                "relevance", 0, 20);

        List<ProductVariant> variants = catalogRepository.findVariants(request);

        assertThat(variants).extracting(ProductVariant::getVariantId).containsExactly(3001L, 3002L);
        assertThat(catalogRepository.countVariants(request)).isEqualTo(2);
        assertThat(variants).allSatisfy(variant -> assertThat(variant.getTechnicalSpecs()).isNotEmpty());
    }

    @Test
    void exactSkuRanksFirstButCannotBypassHardSpecifications() {
        jdbc.update("""
                insert into product_variant(variant_id, sku, variant_name, price, warranty_months, product_id)
                values (3900, 'DECOY-SKU', 'Mentions TZ-ATLAS-16-512', 24990000, 12, 2001)
                """);

        SearchRequest exact = SearchRequest.forCatalog("TZ-ATLAS-16-512", Map.of(),
                "relevance", 0, 20);
        SearchRequest incompatible = SearchRequest.forCatalog("TZ-ATLAS-16-512",
                Map.of("spec.RAM.min", "32"), "relevance", 0, 20);

        assertThat(catalogRepository.findVariants(exact))
                .extracting(ProductVariant::getVariantId).containsExactly(3001L, 3900L);
        assertThat(catalogRepository.findVariants(incompatible)).isEmpty();
        assertThat(catalogRepository.countVariants(incompatible)).isZero();
    }

    @Test
    void usesVariantIdAsStableTieBreakerAcrossPages() {
        jdbc.update("""
                insert into product_variant(variant_id, sku, variant_name, price, warranty_months, product_id) values
                    (3901, 'PAGING-TIE-A', 'Tie A', 1234567, 12, 2001),
                    (3902, 'PAGING-TIE-B', 'Tie B', 1234567, 12, 2001)
                """);
        SearchRequest firstPage = SearchRequest.forCatalog("PAGING-TIE", Map.of(), "price_asc", 0, 1);
        SearchRequest secondPage = SearchRequest.forCatalog("PAGING-TIE", Map.of(), "price_asc", 1, 1);

        assertThat(catalogRepository.findVariants(firstPage))
                .extracting(ProductVariant::getVariantId).containsExactly(3901L);
        assertThat(catalogRepository.findVariants(secondPage))
                .extracting(ProductVariant::getVariantId).containsExactly(3902L);
        assertThat(catalogRepository.countVariants(firstPage)).isEqualTo(2);
        assertThat(catalogRepository.countVariants(secondPage)).isEqualTo(2);
    }

    @Test
    void emptyPageIsValidAndHasAnExactZeroTotal() {
        SearchRequest request = SearchRequest.forCatalog("SKU-DOES-NOT-EXIST", Map.of(),
                "relevance", 0, 20);

        assertThat(catalogRepository.findVariants(request)).isEmpty();
        assertThat(catalogRepository.countVariants(request)).isZero();
    }

    @Test
    void convertsOneTerabyteToOneThousandGigabytesAndKeepsComparisonOrder() {
        String storage = SearchRequest.normalizeCapacityGb("1 TB").stripTrailingZeros().toPlainString();
        SearchRequest request = SearchRequest.forCatalog("", Map.of("spec.STORAGE.min", storage),
                "relevance", 0, 20);

        assertThat(catalogRepository.findVariants(request))
                .extracting(ProductVariant::getVariantId).containsExactly(3002L);
        assertThat(catalogRepository.findVariantsByIds(List.of(3002L, 3001L)))
                .extracting(ProductVariant::getVariantId).containsExactly(3002L, 3001L);
    }

    @Test
    void reloadsProductAggregateAndExcludesInactiveProduct() {
        Product product = catalogRepository.findProductDetails(2001L);

        assertThat(product).isNotNull();
        assertThat(product.getVariants()).extracting(ProductVariant::getVariantId)
                .containsExactly(3001L, 3002L);
        assertThat(catalogRepository.findProductDetails(2006L)).isNull();
    }

    @Test
    void detailRechecksCurrentVisibilityAfterAProductAppearedInSearch() {
        SearchRequest request = SearchRequest.forCatalog("TZ-ATLAS-16-512", Map.of(),
                "relevance", 0, 20);
        assertThat(catalogRepository.findVariants(request))
                .extracting(ProductVariant::getVariantId).contains(3001L);

        jdbc.update("update product set is_active = false where product_id = 2001");

        assertThat(catalogRepository.findProductDetails(2001L)).isNull();
        assertThat(catalogRepository.findVariants(request)).isEmpty();
    }

    @Test
    void writesSearchRequestWithUtcTimestampAndAllocatesIndependentId() {
        SearchRequest request = SearchRequest.forCatalog("Atlas", Map.of("category", "Computer"),
                "relevance", 0, 10);

        discoveryRepository.saveSearchRequest(request);

        Timestamp stored = jdbc.queryForObject("select requested_at from search_request where request_id = ?",
                Timestamp.class, request.getRequestId().toString());
        assertThat(stored).isNotNull();
        assertThat(stored.toInstant().truncatedTo(ChronoUnit.MILLIS))
                .isEqualTo(request.getRequestedAt().truncatedTo(ChronoUnit.MILLIS));
        assertThat(database.nextId()).isGreaterThan(100000L);
    }
}
