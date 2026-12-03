package techzone.domain.cart;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import techzone.domain.catalog.ProductVariant;

public class CartItem {
	private long _id;
	private int _quantity;
	private BigDecimal _unitPriceSnapshot;
	private Instant _addedAt;
	public ShoppingCart _cart;
	public ProductVariant _variant;

	public CartItem() {
	}

	public CartItem(long id, int quantity, BigDecimal unitPriceSnapshot, Instant addedAt,
			ShoppingCart cart, ProductVariant variant) {
		if (id < 0) {
			throw new IllegalArgumentException("cartItemId must not be negative");
		}
		_id = id;
		_unitPriceSnapshot = Objects.requireNonNull(unitPriceSnapshot, "unitPriceSnapshot");
		if (_unitPriceSnapshot.signum() < 0) {
			throw new IllegalArgumentException("unitPriceSnapshot must not be negative");
		}
		_addedAt = Objects.requireNonNull(addedAt, "addedAt");
		_cart = Objects.requireNonNull(cart, "cart");
		_variant = Objects.requireNonNull(variant, "variant");
		changeQuantity(quantity);
	}

	public void changeQuantity(int aQuantity) {
		if (aQuantity <= 0) {
			throw new IllegalArgumentException("quantity must be positive");
		}
		_quantity = aQuantity;
	}

	public BigDecimal calculateSubtotal() {
		return _unitPriceSnapshot.multiply(BigDecimal.valueOf(_quantity));
	}

	public long getId() {
		return _id;
	}

	public int getQuantity() {
		return _quantity;
	}

	public BigDecimal getUnitPriceSnapshot() {
		return _unitPriceSnapshot;
	}

	public Instant getAddedAt() {
		return _addedAt;
	}

	public ShoppingCart getCart() {
		return _cart;
	}

	public ProductVariant getVariant() {
		return _variant;
	}

	public void attachTo(ShoppingCart cart) {
		_cart = Objects.requireNonNull(cart, "cart");
	}
}
