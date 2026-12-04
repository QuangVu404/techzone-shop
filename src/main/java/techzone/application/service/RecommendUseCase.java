package techzone.application.service;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import techzone.domain.cart.ShoppingCart;
import techzone.domain.catalog.CompatibilityRule;
import techzone.domain.catalog.ProductVariant;
import techzone.domain.discovery.RecommendationList;
import techzone.infrastructure.CartRepository;
import techzone.infrastructure.CatalogRepository;
import techzone.infrastructure.DiscoveryRepository;
import techzone.infrastructure.InventoryRepository;
import techzone.infrastructure.RankingAdapter;
import techzone.infrastructure.CollaborativeRecommender;
import techzone.domain.customer.Customer;
import org.springframework.beans.factory.annotation.Autowired;

@Service
public class RecommendUseCase {
	private static final Logger LOGGER = LoggerFactory.getLogger(RecommendUseCase.class);
	private static final int MAX_LIMIT = 50;
	private static final String RULE_STRATEGY = "RULES";
	private static final String RANKING_STRATEGY = "RANKING";
	private static final String FALLBACK_STRATEGY = "RULES_FALLBACK";

	private final RankingAdapter _rankingAdapter;
	private final CatalogRepository _catalogRepository;
	private final DiscoveryRepository _discoveryRepository;
	private final InventoryRepository _inventoryRepository;
	private final CartRepository _cartRepository;
	private final CollaborativeRecommender collaborative;

	public RecommendUseCase(List<RankingAdapter> rankingAdapters, CatalogRepository catalogRepository,
			DiscoveryRepository discoveryRepository, InventoryRepository inventoryRepository,
			CartRepository cartRepository) {
		this(rankingAdapters,catalogRepository,discoveryRepository,inventoryRepository,cartRepository,null);
	}
	@Autowired
	public RecommendUseCase(List<RankingAdapter> rankingAdapters,CatalogRepository catalogRepository,
			DiscoveryRepository discoveryRepository,InventoryRepository inventoryRepository,CartRepository cartRepository,
			CollaborativeRecommender collaborative) {
		Objects.requireNonNull(rankingAdapters, "rankingAdapters");
		if (rankingAdapters.size() > 1) {
			throw new IllegalStateException("Configure at most one RankingAdapter");
		}
		_rankingAdapter = rankingAdapters.isEmpty() ? null : rankingAdapters.getFirst();
		_catalogRepository = catalogRepository;
		_discoveryRepository = discoveryRepository;
		_inventoryRepository = inventoryRepository;
		_cartRepository = cartRepository;
		this.collaborative=collaborative;
	}

	public RecommendationList execute(long aPrimaryVariantId, long aCartId, int aLimit) {
		requirePositive(aCartId, "cartId");
		ShoppingCart cart = _cartRepository.findById(aCartId);
		if (cart == null) {
			throw new RecommendationNotFoundException("Cart was not found: " + aCartId);
		}
		if (cart.findItem(aPrimaryVariantId) == null) {
			throw new RecommendationNotFoundException(
					"Primary variant is not in the verified cart: " + aPrimaryVariantId);
		}
		return recommend(aPrimaryVariantId, cart, cart.getCustomer(), aLimit);
	}

	/**
	 * Use the public catalogue and the selected primary variant. Apply the same compatibility and availability checks as the verified cart path.
	 */
	public RecommendationList execute(long aPrimaryVariantId, int aLimit) {
		return recommend(aPrimaryVariantId, null, null, aLimit);
	}
	public RecommendationList executePersonalized(long primaryVariantId,long customerId,int limit) {
		return recommend(primaryVariantId,null,_discoveryRepository.requireActiveCustomer(customerId),limit);
	}

	private RecommendationList recommend(long primaryVariantId, ShoppingCart cart, Customer viewer, int limit) {
		requirePositive(primaryVariantId, "primaryVariantId");
		requireLimit(limit);
		ProductVariant primary = requireActivePrimary(primaryVariantId);
		List<CompatibilityRule> eligible = eligibleRules(primaryVariantId, cart);
		List<Long> preferredIds = eligible.stream()
				.map(rule -> rule.getAccessoryVariant().getVariantId()).toList();
		String strategy = RULE_STRATEGY;
		String modelVersion = null;

		if (_rankingAdapter != null && !eligible.isEmpty()) {
			try {
				modelVersion = _rankingAdapter.modelVersion();
				preferredIds = rankedIds(eligible, rankingQuery(primary, cart),viewer!=null && collaborative!=null && collaborative.available()?Math.min(1000,eligible.size()):limit);
				strategy = RANKING_STRATEGY;
			} catch (RuntimeException exception) {
				LOGGER.warn("Recommendation ranking failed validation; using stable rule order", exception);
				strategy = FALLBACK_STRATEGY;
				modelVersion = null;
			}
		}
		List<Long> baseIds=preferredIds;
		String baseStrategy=strategy,baseVersion=modelVersion;
		CollaborativeRecommender.Result personalized=CollaborativeRecommender.Result.empty();
		if(viewer!=null && collaborative!=null && !eligible.isEmpty()) {
			try {
				personalized=collaborative.score(viewer.getCustomerId(),eligible.stream().map(r->r.getAccessoryVariant().getVariantId()).toList());
				if(!personalized.scores().isEmpty()) {
					preferredIds=CollaborativeRecommender.fuse(baseIds,personalized.scores(),RANKING_STRATEGY.equals(baseStrategy));
					strategy=RANKING_STRATEGY.equals(baseStrategy)?"HYBRID":"COLLABORATIVE";
					modelVersion=(baseVersion==null?"":baseVersion+"+")+personalized.version();
				}
			} catch(RuntimeException unavailable) {
				LOGGER.warn("Collaborative ranking unavailable ({}); retaining eligible baseline",unavailable.getClass().getSimpleName());
				personalized=CollaborativeRecommender.Result.empty();preferredIds=baseIds;strategy=baseStrategy;modelVersion=baseVersion;
			}
		}

		ProductVariant currentPrimary = requireActivePrimary(primaryVariantId);
		ShoppingCart currentCart = cart == null ? null : _cartRepository.findById(cart.getCartId());
		if (cart != null && (currentCart == null || currentCart.findItem(primaryVariantId) == null
				|| currentCart.getCustomer().getCustomerId() != cart.getCustomer().getCustomerId())) {
			throw new RecommendationNotFoundException("Primary variant is no longer in the verified cart");
		}
		List<CompatibilityRule> currentEligible = eligibleRules(primaryVariantId, currentCart);
		if(!personalized.scores().isEmpty() && !consentStillValid(viewer.getCustomerId(),personalized)) {
			personalized=CollaborativeRecommender.Result.empty();preferredIds=baseIds;strategy=baseStrategy;modelVersion=baseVersion;
		}
		List<CompatibilityRule> finalRules = orderCurrentRules(preferredIds, currentEligible, limit);
		if(!personalized.scores().isEmpty()) {
			var scores=personalized.scores();
			if(currentEligible.stream().noneMatch(r->scores.containsKey(r.getAccessoryVariant().getVariantId()))) {
				personalized=CollaborativeRecommender.Result.empty();strategy=baseStrategy;modelVersion=baseVersion;
				finalRules=orderCurrentRules(baseIds,currentEligible,limit);
			}
		}
		RecommendationList recommendations = new RecommendationList(UUID.randomUUID(), strategy,
				modelVersion, Instant.now(), viewer, currentPrimary, finalRules);
		if(!personalized.scores().isEmpty())recommendations.markPersonalized("SYNTHETIC_TEST".equals(personalized.preference().purpose())?"DEMO_SYNTHETIC":"LIVE");
		_discoveryRepository.saveRecommendationList(recommendations);
		return recommendations;
	}

	private boolean consentStillValid(long customerId,CollaborativeRecommender.Result result) {
		try {return collaborative.stillConsented(customerId,result);} catch(RuntimeException unavailable){return false;}
	}

	private List<CompatibilityRule> eligibleRules(long primaryVariantId, ShoppingCart cart) {
		Map<Long, CompatibilityRule> byAccessory = new LinkedHashMap<>();
		for (CompatibilityRule rule : _catalogRepository.findApprovedRules(primaryVariantId)) {
			long accessoryId = rule.getAccessoryVariant().getVariantId();
			if (rule.hasVerifiedTechnicalEvidence()
					&& _inventoryRepository.findSellableQuantity(accessoryId) > 0
					&& (cart == null || !_catalogRepository.hasRejectedCompatibilityPair(
							java.util.stream.Stream.concat(cart.getItems().stream()
									.map(item -> item.getVariant().getVariantId()), java.util.stream.Stream.of(accessoryId))
									.distinct().toList()))) {
				byAccessory.putIfAbsent(accessoryId, rule);
			}
		}
		return List.copyOf(byAccessory.values());
	}

	private List<Long> rankedIds(List<CompatibilityRule> eligible, String query, int limit) {
		List<ProductVariant> candidates = eligible.stream()
				.map(CompatibilityRule::getAccessoryVariant).toList();
		List<ProductVariant> ranked = Objects.requireNonNull(
				_rankingAdapter.rank(candidates, query, Math.min(limit, candidates.size())), "ranked");
		if (ranked.isEmpty()) {
			throw new IllegalStateException("Ranking returned no ordering for an eligible set");
		}
		Map<Long, Boolean> eligibleIds = new LinkedHashMap<>();
		candidates.forEach(candidate -> eligibleIds.put(candidate.getVariantId(), Boolean.TRUE));
		LinkedHashMap<Long, Boolean> ordered = new LinkedHashMap<>();
		for (ProductVariant rankedCandidate : ranked) {
			if (rankedCandidate == null || !eligibleIds.containsKey(rankedCandidate.getVariantId())) {
				throw new IllegalStateException("Ranking returned a variant outside the eligible set");
			}
			if (ordered.putIfAbsent(rankedCandidate.getVariantId(), Boolean.TRUE) != null) {
				throw new IllegalStateException("Ranking returned a duplicate variant");
			}
		}
		eligibleIds.keySet().forEach(id -> ordered.putIfAbsent(id, Boolean.TRUE));
		return ordered.keySet().stream().limit(limit).toList();
	}

	private static List<CompatibilityRule> orderCurrentRules(List<Long> preferredIds,
			List<CompatibilityRule> currentEligible, int limit) {
		Map<Long, CompatibilityRule> currentById = new LinkedHashMap<>();
		currentEligible.forEach(rule -> currentById.putIfAbsent(
				rule.getAccessoryVariant().getVariantId(), rule));
		LinkedHashMap<Long, CompatibilityRule> ordered = new LinkedHashMap<>();
		for (Long preferredId : preferredIds) {
			CompatibilityRule rule = currentById.get(preferredId);
			if (rule != null) {
				ordered.putIfAbsent(preferredId, rule);
			}
		}
		currentById.forEach(ordered::putIfAbsent);
		return ordered.values().stream().limit(limit).toList();
	}

	private ProductVariant requireActivePrimary(long primaryVariantId) {
		ProductVariant primary = _catalogRepository.findVariantById(primaryVariantId);
		if (primary == null) {
			throw new RecommendationNotFoundException(
					"Primary variant is missing or its product is inactive: " + primaryVariantId);
		}
		return primary;
	}

	private static String rankingQuery(ProductVariant primary, ShoppingCart cart) {
		StringBuilder query = new StringBuilder("Phụ kiện cho ").append(primary.getProduct().getProductName());
		primary.getTechnicalSpecs().stream().filter(spec -> spec.hasIntentionalVerification())
				.forEach(spec -> query.append(' ').append(spec.getSpecKey()).append(": ").append(spec.getSpecValue()));
		if (cart != null) {
			cart.getItems().stream().limit(8).map(item -> item.getVariant().getProduct().getProductName())
					.forEach(sku -> query.append(' ').append(sku));
		}
		return query.substring(0, Math.min(query.length(), 4000));
	}

	private static void requireLimit(int limit) {
		if (limit <= 0 || limit > MAX_LIMIT) {
			throw new IllegalArgumentException("limit must be between 1 and " + MAX_LIMIT);
		}
	}

	private static void requirePositive(long value, String name) {
		if (value <= 0) {
			throw new IllegalArgumentException(name + " must be positive");
		}
	}
}
