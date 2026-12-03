package techzone.domain.order;

import java.math.BigDecimal;
import java.util.Vector;
import techzone.domain.order.UnitAllocation;
import techzone.domain.catalog.ProductVariant;
import java.util.Objects;

public class OrderItem {
	private long _orderItemId;
	private int _quantity;
	private BigDecimal _unitPrice;
	private BigDecimal _discountAmount;
	private BigDecimal _lineTotal;
	public SalesOrder _order;
	public Vector<UnitAllocation> _allocations = new Vector<UnitAllocation>();
	public ProductVariant _variant;

	public OrderItem() {
	}

	public OrderItem(long orderItemId, int quantity, BigDecimal unitPrice, BigDecimal discountAmount,
			SalesOrder order, ProductVariant variant) {
		if (orderItemId < 0) {
			throw new IllegalArgumentException("orderItemId must not be negative");
		}
		if (quantity <= 0) {
			throw new IllegalArgumentException("quantity must be positive");
		}
		_orderItemId = orderItemId;
		_quantity = quantity;
		_unitPrice = requireNonNegative(unitPrice, "unitPrice");
		_discountAmount = requireNonNegative(discountAmount, "discountAmount");
		_lineTotal = calculateLineTotal();
		_order = Objects.requireNonNull(order, "order");
		_variant = Objects.requireNonNull(variant, "variant");
	}

	public BigDecimal calculateLineTotal() {
		BigDecimal gross = _unitPrice.multiply(BigDecimal.valueOf(_quantity));
		BigDecimal total = gross.subtract(_discountAmount);
		if (total.signum() < 0) {
			throw new IllegalStateException("discountAmount cannot exceed the gross line amount");
		}
		return total;
	}

	public long getOrderItemId() {
		return _orderItemId;
	}

	public int getQuantity() {
		return _quantity;
	}

	public BigDecimal getUnitPrice() {
		return _unitPrice;
	}

	public BigDecimal getDiscountAmount() {
		return _discountAmount;
	}

	public BigDecimal getLineTotal() {
		return _lineTotal;
	}

	public SalesOrder getOrder() {
		return _order;
	}

	public ProductVariant getVariant() {
		return _variant;
	}

	public void assignId(long orderItemId) {
		if (_orderItemId != 0 || orderItemId <= 0) {
			throw new IllegalStateException("OrderItem identity can only be assigned once");
		}
		_orderItemId = orderItemId;
	}

	public void attachTo(SalesOrder order) {
		_order = Objects.requireNonNull(order, "order");
	}

	private static BigDecimal requireNonNegative(BigDecimal value, String name) {
		BigDecimal nonNull = Objects.requireNonNull(value, name);
		if (nonNull.signum() < 0) {
			throw new IllegalArgumentException(name + " must not be negative");
		}
		return nonNull;
	}
}
