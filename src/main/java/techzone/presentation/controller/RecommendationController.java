package techzone.presentation.controller;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import techzone.application.service.CartNotFoundException;
import techzone.application.service.CartUseCase;
import techzone.application.service.CatalogDisplayReader;
import techzone.application.service.RecommendUseCase;
import techzone.application.service.RecommendationAccessDeniedException;
import techzone.application.service.RecommendationNotFoundException;
import techzone.domain.cart.ShoppingCart;
import techzone.domain.catalog.CompatibilityRule;
import techzone.domain.catalog.ProductVariant;
import techzone.domain.customer.Customer;
import techzone.domain.discovery.RecommendationList;
import techzone.infrastructure.CustomerRepository;

@RestController
@RequestMapping(path = "/api/products/variants", produces = MediaType.APPLICATION_JSON_VALUE)
public class RecommendationController {
	private final RecommendUseCase _useCase;
	private final CartUseCase _cartUseCase;
	private final CustomerRepository _customerRepository;
	private final CatalogDisplayReader display;

	public RecommendationController(RecommendUseCase useCase, CartUseCase cartUseCase,
			CustomerRepository customerRepository, CatalogDisplayReader display) {
		_useCase = useCase;
		_cartUseCase = cartUseCase;
		_customerRepository = customerRepository;
		this.display = display;
	}

	public RecommendationList recommend(long aPrimaryVariantId, long aCartId, int aLimit) {
		return _useCase.execute(aPrimaryVariantId, aCartId, aLimit);
	}

	/**
	 * Use the public catalogue and the selected primary variant. Apply the same compatibility and availability checks as the verified cart path.
	 */
	public RecommendationList recommend(long aPrimaryVariantId, int aLimit) {
		return _useCase.execute(aPrimaryVariantId, aLimit);
	}

	@GetMapping("/{primaryVariantId}/recommendations")
	public RecommendationView getRecommendations(@PathVariable long primaryVariantId,
			@RequestParam(defaultValue = "6") int limit,
			@RequestParam(required = false) String context,
			Authentication authentication) {
		String normalizedContext = context == null || context.isBlank()
				? "public" : context.trim().toLowerCase(Locale.ROOT);
		RecommendationList recommendations = switch (normalizedContext) {
			case "public" -> recommend(primaryVariantId, limit);
			case "personalized" -> _useCase.executePersonalized(primaryVariantId,authenticatedCustomer(authentication).getCustomerId(),limit);
			case "cart" -> {
				Customer customer = authenticatedCustomer(authentication);
				ShoppingCart cart;
				try {
					cart = _cartUseCase.getExistingCurrentCart(customer.getCustomerId());
				} catch (CartNotFoundException exception) {
					throw new RecommendationNotFoundException("Authenticated customer does not have a current cart");
				}
				yield recommend(primaryVariantId, cart.getCartId(), limit);
			}
			default -> throw new IllegalArgumentException("context must be public, personalized or cart");
		};
		return RecommendationView.from(recommendations, display.readImages(recommendations.getCandidateVariantIds()));
	}

	private Customer authenticatedCustomer(Authentication authentication) {
		if (authentication == null || !authentication.isAuthenticated()) {
			throw new RecommendationAccessDeniedException("An authenticated subject is required for cart context");
		}
		Customer customer = _customerRepository.findByAuthSubject(authentication.getName());
		if (customer == null) {
			throw new RecommendationAccessDeniedException(
					"Authenticated subject is not an ACTIVE customer");
		}
		return customer;
	}

	public record RecommendationView(UUID requestId, long primaryVariantId, String strategy,
			String modelVersion, Instant generatedAt, boolean personalized,String personalizationSource,List<AccessoryView> items) {
		private static RecommendationView from(RecommendationList recommendations,
				List<techzone.infrastructure.CatalogDisplayRepository.Image> images) {
			var byVariant = new java.util.HashMap<Long, techzone.infrastructure.CatalogDisplayRepository.Image>();
			images.forEach(image -> byVariant.putIfAbsent(image.variantId(), image));
			return new RecommendationView(recommendations.getRequestId(),
					recommendations.getPrimaryVariant().getVariantId(), recommendations.getStrategy(),
					recommendations.getModelVersion(), recommendations.getGeneratedAt(),
					recommendations.isPersonalized(),recommendations.getPersonalizationSource(),
					recommendations.getRules().stream().map(rule -> AccessoryView.from(rule,
							byVariant.get(rule.getAccessoryVariant().getVariantId()))).toList());
		}
	}

	public record AccessoryView(long variantId, long productId, String sku, String productName, String variantName,
			BigDecimal price, BigDecimal salePrice, BigDecimal effectivePrice,
			long ruleId, String ruleType, String reason, Instant verifiedAt,
			techzone.infrastructure.CatalogDisplayRepository.Image image) {
		private static AccessoryView from(CompatibilityRule rule, techzone.infrastructure.CatalogDisplayRepository.Image image) {
			ProductVariant accessory = rule.getAccessoryVariant();
			return new AccessoryView(accessory.getVariantId(), accessory.getProduct().getProductId(), accessory.getSku(),
					accessory.getProduct().getProductName(), accessory.getVariantName(), accessory.getPrice(),
					accessory.getSalePrice(), accessory.effectivePrice(), rule.getRuleId(),
					rule.getRuleType(), rule.getRationale(), rule.getVerifiedAt(), image);
		}
	}
}
