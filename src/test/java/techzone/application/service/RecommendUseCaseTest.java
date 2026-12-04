package techzone.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import techzone.domain.catalog.CompatibilityRule;
import techzone.domain.catalog.Computer;
import techzone.domain.catalog.Peripheral;
import techzone.domain.catalog.ProductVariant;
import techzone.domain.catalog.TechnicalSpec;
import techzone.domain.discovery.RecommendationList;
import techzone.infrastructure.CartRepository;
import techzone.infrastructure.CatalogRepository;
import techzone.infrastructure.DiscoveryRepository;
import techzone.infrastructure.InventoryRepository;
import techzone.infrastructure.RankingAdapter;

class RecommendUseCaseTest {
	private final CatalogRepository catalog = mock(CatalogRepository.class);
	private final DiscoveryRepository discovery = mock(DiscoveryRepository.class);
	private final InventoryRepository inventory = mock(InventoryRepository.class);
	private final CartRepository carts = mock(CartRepository.class);

	@Test
	void traceableTechApiFactsWithoutTechnicalVerificationAreNotCompatibilityEvidence() {
		ProductVariant primary = primary();
		ProductVariant accessory = accessory(20, "ACC-20");
		accessory.replaceTechnicalSpecs(List.of(new TechnicalSpec(20, "CONNECTOR", "USB-C", null,
				"TECHAPI_CC_BY_SA_V1", null)));
		CompatibilityRule approvedRule = rule(100, primary, accessory);
		assertThat(approvedRule.hasVerifiedTechnicalEvidence()).isFalse();
		accessory.replaceTechnicalSpecs(List.of(new TechnicalSpec(20, "CONNECTOR", "USB-C", null,
				"TECHAPI_CC_BY_SA_V1", Instant.parse("2026-01-01T00:00:00Z"))));
		assertThat(approvedRule.hasVerifiedTechnicalEvidence()).isFalse();
		stubEligibility(primary, List.of(approvedRule));
		assertThat(useCase(mock(RankingAdapter.class)).execute(primary.getVariantId(), 10).getCandidateVariantIds()).isEmpty();
	}

	@Test
	void unexpectedAdapterVariantFallsBackToStableRuleOrder() {
		ProductVariant primary = primary();
		ProductVariant first = accessory(20, "ACC-20");
		ProductVariant second = accessory(30, "ACC-30");
		ProductVariant unexpected = accessory(99, "ACC-99");
		List<CompatibilityRule> rules = List.of(rule(100, primary, first), rule(101, primary, second));
		stubEligibility(primary, rules);
		RankingAdapter ranking = mock(RankingAdapter.class);
		when(ranking.modelVersion()).thenReturn("bad-adapter");
		when(ranking.rank(anyList(), anyString(), anyInt())).thenReturn(List.of(second, unexpected));

		RecommendationList result = useCase(ranking).execute(primary.getVariantId(), 10);

		assertThat(result.getStrategy()).isEqualTo("RULES_FALLBACK");
		assertThat(result.getCandidateVariantIds()).containsExactly(20L, 30L);
		verify(discovery).saveRecommendationList(result);
	}

	@Test
	void adapterFailureFallsBackToStableRuleOrder() {
		ProductVariant primary = primary();
		ProductVariant first = accessory(20, "ACC-20");
		ProductVariant second = accessory(30, "ACC-30");
		List<CompatibilityRule> rules = List.of(rule(100, primary, first), rule(101, primary, second));
		stubEligibility(primary, rules);
		RankingAdapter ranking = mock(RankingAdapter.class);
		when(ranking.modelVersion()).thenReturn("offline-adapter");
		when(ranking.rank(anyList(), anyString(), anyInt()))
				.thenThrow(new IllegalStateException("ranking unavailable"));

		RecommendationList result = useCase(ranking).execute(primary.getVariantId(), 10);

		assertThat(result.getStrategy()).isEqualTo("RULES_FALLBACK");
		assertThat(result.getCandidateVariantIds()).containsExactly(20L, 30L);
	}

	@Test
	void validAdapterMayOnlyReorderEligibleVariants() {
		ProductVariant primary = primary();
		ProductVariant first = accessory(20, "ACC-20");
		ProductVariant second = accessory(30, "ACC-30");
		List<CompatibilityRule> rules = List.of(rule(100, primary, first), rule(101, primary, second));
		stubEligibility(primary, rules);
		RankingAdapter ranking = mock(RankingAdapter.class);
		when(ranking.modelVersion()).thenReturn("rank-v1");
		when(ranking.rank(anyList(), anyString(), anyInt())).thenReturn(List.of(second, first));

		RecommendationList result = useCase(ranking).execute(primary.getVariantId(), 2);

		assertThat(result.getStrategy()).isEqualTo("RANKING");
		assertThat(result.getModelVersion()).isEqualTo("rank-v1");
		assertThat(result.getCandidateVariantIds()).containsExactly(30L, 20L);
	}

	@Test
	void changedRulesAndStockAreRecheckedAfterRanking() {
		ProductVariant primary = primary();
		ProductVariant accessory = accessory(20, "ACC-20");
		var approved = rule(100, primary, accessory);
		stubEligibility(primary, List.of(approved));
		RankingAdapter ranking = mock(RankingAdapter.class);
		when(ranking.rank(anyList(), anyString(), anyInt())).thenReturn(List.of(accessory));
		when(catalog.findApprovedRules(primary.getVariantId())).thenReturn(List.of(approved), List.of());
		assertThat(useCase(ranking).execute(primary.getVariantId(), 10).getCandidateVariantIds()).isEmpty();
		when(catalog.findApprovedRules(primary.getVariantId())).thenReturn(List.of(approved));
		when(inventory.findSellableQuantity(20)).thenReturn(5, 0);
		assertThat(useCase(ranking).execute(primary.getVariantId(), 10).getCandidateVariantIds()).isEmpty();
	}

	@Test
	void modelMetadataFailureAlsoFallsBackToReviewedRules() {
		ProductVariant primary = primary();
		stubEligibility(primary, List.of(rule(100, primary, accessory(20, "ACC-20"))));
		RankingAdapter ranking = mock(RankingAdapter.class);
		when(ranking.modelVersion()).thenThrow(new IllegalStateException("metadata unavailable"));
		var result = useCase(ranking).execute(primary.getVariantId(), 10);
		assertThat(result.getStrategy()).isEqualTo("RULES_FALLBACK");
		assertThat(result.getCandidateVariantIds()).containsExactly(20L);
	}

    @Test void collaborativeCannotEscapeEligibleSetAndRevocationRestoresOriginalE5Order() {
        var primary=primary();var first=accessory(20,"ACC-20");var second=accessory(30,"ACC-30");
        stubEligibility(primary,List.of(rule(100,primary,first),rule(101,primary,second)));
        var customer=new techzone.domain.customer.Customer(77,"cf@example.test",null,Instant.now(),Instant.now());
        when(discovery.requireActiveCustomer(77)).thenReturn(customer);
        var cf=mock(techzone.infrastructure.CollaborativeRecommender.class);
        when(cf.available()).thenReturn(true);
        var ranking=mock(RankingAdapter.class);when(ranking.modelVersion()).thenReturn("e5-test");
        when(ranking.rank(anyList(),anyString(),anyInt())).thenReturn(List.of(first,second));
        var preference=new DiscoveryRepository.Preferences(true,"LIVE",Instant.now(),Instant.now());
        var valid=new techzone.infrastructure.CollaborativeRecommender.Result(java.util.Map.of(30L,2.0),"cf-v1",preference);
        when(cf.score(77,List.of(20L,30L))).thenReturn(valid);
        when(cf.stillConsented(77,valid)).thenReturn(true);
        var useCase=new RecommendUseCase(List.of(ranking),catalog,discovery,inventory,carts,cf);
        var personalized=useCase.executePersonalized(10,77,1);
        assertThat(personalized.getCandidateVariantIds()).containsExactly(30L);
        assertThat(personalized.getStrategy()).isEqualTo("HYBRID");
        assertThat(personalized.getPersonalizationSource()).isEqualTo("LIVE");
        when(cf.stillConsented(77,valid)).thenReturn(false);
        var revoked=useCase.executePersonalized(10,77,1);
        assertThat(revoked.getCandidateVariantIds()).containsExactly(20L);
        assertThat(revoked.isPersonalized()).isFalse();assertThat(revoked.getStrategy()).isEqualTo("RANKING");
        when(cf.score(77,List.of(20L,30L))).thenReturn(new techzone.infrastructure.CollaborativeRecommender.Result(java.util.Map.of(99L,9.0),"bad",preference));
        assertThat(useCase.executePersonalized(10,77,2).getCandidateVariantIds()).containsExactly(20L,30L);
        when(cf.score(77,List.of(20L,30L))).thenReturn(valid);when(cf.stillConsented(77,valid)).thenReturn(true);
        when(inventory.findSellableQuantity(30)).thenReturn(5,0);
        assertThat(useCase.executePersonalized(10,77,2).getCandidateVariantIds()).containsExactly(20L);
    }

	private RecommendUseCase useCase(RankingAdapter ranking) {
		return new RecommendUseCase(List.of(ranking), catalog, discovery, inventory, carts);
	}

	private void stubEligibility(ProductVariant primary, List<CompatibilityRule> rules) {
		when(catalog.findVariantById(primary.getVariantId())).thenReturn(primary);
		when(catalog.findApprovedRules(primary.getVariantId())).thenReturn(rules);
		when(inventory.findSellableQuantity(org.mockito.ArgumentMatchers.anyLong())).thenReturn(5);
	}

	private static CompatibilityRule rule(long id, ProductVariant primary, ProductVariant accessory) {
		return new CompatibilityRule(id, true, "USB_C_PD", "Verified compatibility", Instant.parse("2026-01-01T00:00:00Z"),
				primary, accessory);
	}

	private static ProductVariant primary() {
		Computer product = new Computer(1, "Primary", "TechZone", "Computer", "Primary", null, true);
		ProductVariant variant = new ProductVariant(10, "PRIMARY-10", "Primary", new BigDecimal("100.00"),
				null, 12, product);
		variant.replaceTechnicalSpecs(List.of(spec(1, "PORTS", "USB-C Power Delivery")));
		return variant;
	}

	private static ProductVariant accessory(long id, String sku) {
		Peripheral product = new Peripheral(id + 1000, "Accessory " + id, "TechZone", "Peripheral",
				"Accessory", null, true);
		ProductVariant variant = new ProductVariant(id, sku, "Accessory", new BigDecimal("10.00"),
				null, 3, product);
		variant.replaceTechnicalSpecs(List.of(spec(id, "CONNECTOR", "USB-C"),
				new TechnicalSpec(id + 100, "POWER_DELIVERY", "100", "W", "Verified test source", Instant.parse("2026-01-01T00:00:00Z"))));
		return variant;
	}

	private static TechnicalSpec spec(long id, String key, String value) {
		return new TechnicalSpec(id, key, value, null, "Verified test source",
				Instant.parse("2026-01-01T00:00:00Z"));
	}
}
