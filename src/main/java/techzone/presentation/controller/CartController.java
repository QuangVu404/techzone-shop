package techzone.presentation.controller;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import techzone.application.service.CartAccessDeniedException;
import techzone.application.service.CartUseCase;
import techzone.domain.cart.CartItem;
import techzone.domain.cart.ShoppingCart;
import techzone.domain.customer.Customer;
import techzone.infrastructure.CustomerRepository;

@RestController
@RequestMapping(path = "/api/cart", produces = MediaType.APPLICATION_JSON_VALUE)
public class CartController {
	private final CartUseCase _useCase;
	private final CustomerRepository _customerRepository;

	public CartController(CartUseCase useCase, CustomerRepository customerRepository) {
		_useCase = useCase;
		_customerRepository = customerRepository;
	}

	public ShoppingCart getCart(long aCustomerId, long aCartId) {
		return _useCase.getCart(aCustomerId, aCartId);
	}

	public ShoppingCart addItem(long aCustomerId, long aCartId, long aVariantId, int aQuantity) {
		return _useCase.addItem(aCustomerId, aCartId, aVariantId, aQuantity);
	}

	public ShoppingCart changeQuantity(long aCustomerId, long aCartId, long aVariantId, int aQuantity) {
		return _useCase.changeQuantity(aCustomerId, aCartId, aVariantId, aQuantity);
	}

	public ShoppingCart removeItem(long aCustomerId, long aCartId, long aVariantId) {
		return _useCase.removeItem(aCustomerId, aCartId, aVariantId);
	}

	@GetMapping
	public CartView getCurrentCart(Authentication authentication) {
		Customer customer = authenticatedCustomer(authentication);
		ShoppingCart cart = _useCase.getCurrentCart(customer.getCustomerId());
		return CartView.from(getCart(customer.getCustomerId(), cart.getCartId()));
	}

	@PostMapping(path = "/items", consumes = MediaType.APPLICATION_JSON_VALUE)
	public CartView addCurrentItem(Authentication authentication, @RequestBody AddItemRequest request) {
		Customer customer = authenticatedCustomer(authentication);
		ShoppingCart cart = _useCase.getCurrentCart(customer.getCustomerId());
		return CartView.from(addItem(customer.getCustomerId(), cart.getCartId(), request.variantId(), request.quantity()));
	}

	@PatchMapping(path = "/items/{variantId}", consumes = MediaType.APPLICATION_JSON_VALUE)
	public CartView changeCurrentQuantity(Authentication authentication, @PathVariable long variantId,
			@RequestBody ChangeQuantityRequest request) {
		Customer customer = authenticatedCustomer(authentication);
		ShoppingCart cart = _useCase.getExistingCurrentCart(customer.getCustomerId());
		return CartView.from(changeQuantity(customer.getCustomerId(), cart.getCartId(), variantId, request.quantity()));
	}

	@DeleteMapping("/items/{variantId}")
	public CartView removeCurrentItem(Authentication authentication, @PathVariable long variantId) {
		Customer customer = authenticatedCustomer(authentication);
		ShoppingCart cart = _useCase.getExistingCurrentCart(customer.getCustomerId());
		return CartView.from(removeItem(customer.getCustomerId(), cart.getCartId(), variantId));
	}

	private Customer authenticatedCustomer(Authentication authentication) {
		if (authentication == null || !authentication.isAuthenticated()) {
			throw new CartAccessDeniedException("An authenticated subject is required");
		}
		Customer customer = _customerRepository.findByAuthSubject(authentication.getName());
		if (customer == null) {
			throw new CartAccessDeniedException("Authenticated subject is not an ACTIVE customer");
		}
		return customer;
	}

	public record AddItemRequest(long variantId, int quantity) {
	}

	public record ChangeQuantityRequest(int quantity) {
	}

	public record CartView(long cartId, String status, Instant createdAt, Instant updatedAt,
			List<CartItemView> items, BigDecimal subtotal) {
		private static CartView from(ShoppingCart cart) {
			return new CartView(cart.getCartId(), cart.getCartStatus().name(), cart.getCreatedAt(),
					cart.getUpdatedAt(), cart.getItems().stream().map(CartItemView::from).toList(),
					cart.calculateSubtotal());
		}
	}

	public record CartItemView(long variantId, String sku, String productName, String variantName,
			int quantity, BigDecimal unitPrice, BigDecimal lineSubtotal) {
		private static CartItemView from(CartItem item) {
			return new CartItemView(item.getVariant().getVariantId(), item.getVariant().getSku(),
					item.getVariant().getProduct().getProductName(), item.getVariant().getVariantName(),
					item.getQuantity(), item.getUnitPriceSnapshot(), item.calculateSubtotal());
		}
	}
}
