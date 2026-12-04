package techzone.application.service;

import techzone.infrastructure.CartRepository;
import techzone.infrastructure.CatalogRepository;
import techzone.infrastructure.InventoryRepository;
import java.time.Instant;
import java.util.Objects;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import techzone.domain.cart.CartItem;
import techzone.domain.cart.CartStatus;
import techzone.domain.cart.ShoppingCart;
import techzone.domain.catalog.ProductVariant;

@Service
public class CartUseCase {
	private final CartRepository _cartRepository;
	private final CatalogRepository _catalogRepository;
	private final InventoryRepository _inventoryRepository;
	private final InteractionUseCase interactions;

	public CartUseCase(CartRepository cartRepository, CatalogRepository catalogRepository,
			InventoryRepository inventoryRepository) {
		this(cartRepository,catalogRepository,inventoryRepository,null);
	}
	@org.springframework.beans.factory.annotation.Autowired
	public CartUseCase(CartRepository cartRepository,CatalogRepository catalogRepository,
			InventoryRepository inventoryRepository,InteractionUseCase interactions) {
		_cartRepository = cartRepository;
		_catalogRepository = catalogRepository;
		_inventoryRepository = inventoryRepository;
		this.interactions=interactions;
	}

	@Transactional
	public ShoppingCart getCurrentCart(long customerId) {
		requirePositive(customerId, "customerId");
		return _cartRepository.findOrCreateByCustomerId(customerId, Instant.now());
	}

	@Transactional(readOnly = true)
	public ShoppingCart getExistingCurrentCart(long customerId) {
		requirePositive(customerId, "customerId");
		ShoppingCart cart = _cartRepository.findByCustomerId(customerId);
		if (cart == null) {
			throw new CartNotFoundException("Customer does not have a cart: " + customerId);
		}
		return cart;
	}

	@Transactional(readOnly = true)
	public ShoppingCart getCart(long aCustomerId, long aCartId) {
		return requireOwned(_cartRepository.findById(aCartId), aCustomerId, aCartId);
	}

	@Transactional
	public ShoppingCart addItem(long aCustomerId, long aCartId, long aVariantId, int aQuantity) {
		requirePositive(aQuantity, "quantity");
		ShoppingCart cart = lockOwnedEditable(aCustomerId, aCartId);
		ProductVariant variant = requireActiveVariant(aVariantId);
		CartItem existing = cart.findItem(aVariantId);
		int resultingQuantity;
		try {
			resultingQuantity = Math.addExact(existing == null ? 0 : existing.getQuantity(), aQuantity);
		} catch (ArithmeticException exception) {
			throw new IllegalArgumentException("quantity is too large", exception);
		}
		requireStock(aVariantId, resultingQuantity);
		cart.addItem(variant, aQuantity, Instant.now());
		ShoppingCart saved=saveAndReload(cart);
		if(interactions!=null)interactions.afterCartCommit(aCustomerId,aVariantId);
		return saved;
	}

	@Transactional
	public ShoppingCart changeQuantity(long aCustomerId, long aCartId, long aVariantId, int aQuantity) {
		requirePositive(aQuantity, "quantity");
		ShoppingCart cart = lockOwnedEditable(aCustomerId, aCartId);
		if (cart.findItem(aVariantId) == null) {
			throw new CartNotFoundException("Variant is not in the cart: " + aVariantId);
		}
		requireActiveVariant(aVariantId);
		requireStock(aVariantId, aQuantity);
		cart.changeQuantity(aVariantId, aQuantity, Instant.now());
		return saveAndReload(cart);
	}

	@Transactional
	public ShoppingCart removeItem(long aCustomerId, long aCartId, long aVariantId) {
		ShoppingCart cart = lockOwnedEditable(aCustomerId, aCartId);
		if (cart.findItem(aVariantId) == null) {
			throw new CartNotFoundException("Variant is not in the cart: " + aVariantId);
		}
		cart.removeItem(aVariantId, Instant.now());
		return saveAndReload(cart);
	}

	private ShoppingCart lockOwnedEditable(long customerId, long cartId) {
		ShoppingCart cart = requireOwned(_cartRepository.findByIdForUpdate(cartId), customerId, cartId);
		if (cart.getCartStatus() == CartStatus.CHECKOUT_PENDING) {
			throw new CartConflictException("Cart is locked by checkout: " + cartId);
		}
		return cart;
	}

	private ShoppingCart requireOwned(ShoppingCart cart, long customerId, long cartId) {
		requirePositive(customerId, "customerId");
		requirePositive(cartId, "cartId");
		if (cart == null) {
			throw new CartNotFoundException("Cart not found: " + cartId);
		}
		if (cart.getCustomer().getCustomerId() != customerId) {
			throw new CartAccessDeniedException("Cart does not belong to the authenticated customer");
		}
		return cart;
	}

	private ProductVariant requireActiveVariant(long variantId) {
		requirePositive(variantId, "variantId");
		ProductVariant variant = _catalogRepository.findVariantById(variantId);
		if (variant == null) {
			throw new CartNotFoundException("Variant is missing or inactive: " + variantId);
		}
		return variant;
	}

	private void requireStock(long variantId, int requestedQuantity) {
		int sellable = _inventoryRepository.findSellableQuantity(variantId);
		if (sellable < requestedQuantity) {
			throw new CartConflictException("Requested quantity " + requestedQuantity
					+ " exceeds current sellable quantity " + sellable + " for variant " + variantId);
		}
	}

	private ShoppingCart saveAndReload(ShoppingCart cart) {
		_cartRepository.save(cart);
		ShoppingCart persisted = _cartRepository.findById(cart.getCartId());
		return Objects.requireNonNull(persisted, "persisted cart");
	}

	private static void requirePositive(long value, String name) {
		if (value <= 0) {
			throw new IllegalArgumentException(name + " must be positive");
		}
	}
}
