package techzone.domain.cart;

import java.time.Instant;
import techzone.domain.customer.Customer;
import java.util.Vector;
import techzone.domain.cart.CartItem;
import techzone.domain.catalog.ProductVariant;
import java.math.BigDecimal;
import java.util.Collection;
import java.util.List;
import java.util.Objects;

/**
 * One reusable cart per customer. A durable checkout locks edits by moving OPEN to CHECKOUT_PENDING. Approval clears purchased lines and reopens the cart. Decline reopens it with all lines preserved. Unknown payment keeps the lock. An abandoned cart is reopened on the next authenticated cart edit.
 */
public class ShoppingCart {
	private long _cartId;
	private java.lang.String _sessionKey;
	private CartStatus _cartStatus;
	private Instant _createdAt;
	private Instant _updatedAt;
	public Customer _customer;
	public Vector<CartItem> _items = new Vector<CartItem>();

	public ShoppingCart() {
	}

	public ShoppingCart(long cartId, String sessionKey, CartStatus cartStatus, Instant createdAt,
			Instant updatedAt, Customer customer) {
		if (cartId <= 0) {
			throw new IllegalArgumentException("cartId must be positive");
		}
		_cartId = cartId;
		_sessionKey = sessionKey;
		_cartStatus = Objects.requireNonNull(cartStatus, "cartStatus");
		_createdAt = Objects.requireNonNull(createdAt, "createdAt");
		_updatedAt = Objects.requireNonNull(updatedAt, "updatedAt");
		_customer = Objects.requireNonNull(customer, "customer");
	}

	public void addItem(ProductVariant aVariant, int aQuantity, Instant aAt) {
		Objects.requireNonNull(aVariant, "variant");
		prepareForEdit(aAt);
		if (aQuantity <= 0) {
			throw new IllegalArgumentException("quantity must be positive");
		}
		CartItem existing = findItem(aVariant.getVariantId());
		if (existing == null) {
			_items.add(new CartItem(0, aQuantity, aVariant.effectivePrice(), aAt, this, aVariant));
		} else {
			try {
				existing.changeQuantity(Math.addExact(existing.getQuantity(), aQuantity));
			} catch (ArithmeticException exception) {
				throw new IllegalArgumentException("quantity is too large", exception);
			}
		}
		_updatedAt = aAt;
	}

	public void changeQuantity(long aVariantId, int aQuantity, Instant aAt) {
		prepareForEdit(aAt);
		CartItem item = requireItem(aVariantId);
		item.changeQuantity(aQuantity);
		_updatedAt = aAt;
	}

	public void removeItem(long aVariantId, Instant aAt) {
		prepareForEdit(aAt);
		CartItem item = requireItem(aVariantId);
		_items.remove(item);
		_updatedAt = aAt;
	}

	public BigDecimal calculateSubtotal() {
		return _items.stream().map(CartItem::calculateSubtotal)
				.reduce(BigDecimal.ZERO, BigDecimal::add);
	}

	public boolean isEmpty() {
		return _items.isEmpty();
	}

	public int getTotalQuantity() {
		return _items.stream().mapToInt(CartItem::getQuantity).sum();
	}

	public boolean containsVariant(long variantId) {
		return findItem(variantId) != null;
	}

	public void finishCheckout(Instant aAt) {
		_items.clear();
		_cartStatus = CartStatus.OPEN;
		_updatedAt = Objects.requireNonNull(aAt, "at");
	}

	public void abandon(Instant aAt) {
		if (_cartStatus == CartStatus.CHECKOUT_PENDING) {
			throw new IllegalStateException("checkout-pending cart cannot be abandoned");
		}
		_cartStatus = CartStatus.ABANDONED;
		_updatedAt = Objects.requireNonNull(aAt, "at");
	}

	public void beginCheckout(Instant aAt) {
		if (_cartStatus != CartStatus.OPEN) {
			throw new IllegalStateException("only an open cart can begin checkout");
		}
		if (_items.isEmpty()) {
			throw new IllegalStateException("empty cart cannot begin checkout");
		}
		_cartStatus = CartStatus.CHECKOUT_PENDING;
		_updatedAt = Objects.requireNonNull(aAt, "at");
	}

	public void reopenAfterFailedCheckout(Instant aAt) {
		if (_cartStatus != CartStatus.CHECKOUT_PENDING) {
			throw new IllegalStateException("cart is not checkout-pending");
		}
		_cartStatus = CartStatus.OPEN;
		_updatedAt = Objects.requireNonNull(aAt, "at");
	}

	public long getCartId() {
		return _cartId;
	}

	public String getSessionKey() {
		return _sessionKey;
	}

	public CartStatus getCartStatus() {
		return _cartStatus;
	}

	public Instant getCreatedAt() {
		return _createdAt;
	}

	public Instant getUpdatedAt() {
		return _updatedAt;
	}

	public Customer getCustomer() {
		return _customer;
	}

	public List<CartItem> getItems() {
		return List.copyOf(_items);
	}

	public CartItem findItem(long variantId) {
		return _items.stream().filter(item -> item.getVariant().getVariantId() == variantId)
				.findFirst().orElse(null);
	}

	public void replaceItems(Collection<CartItem> items) {
		_items.clear();
		for (CartItem item : items) {
			CartItem nonNullItem = Objects.requireNonNull(item, "item");
			nonNullItem.attachTo(this);
			_items.add(nonNullItem);
		}
	}

	private CartItem requireItem(long variantId) {
		CartItem item = findItem(variantId);
		if (item == null) {
			throw new IllegalArgumentException("variant is not in the cart: " + variantId);
		}
		return item;
	}

	private void prepareForEdit(Instant at) {
		Objects.requireNonNull(at, "at");
		if (_cartStatus == CartStatus.CHECKOUT_PENDING) {
			throw new IllegalStateException("cart is locked by checkout");
		}
		if (_cartStatus == CartStatus.ABANDONED) {
			_cartStatus = CartStatus.OPEN;
		}
	}
}
