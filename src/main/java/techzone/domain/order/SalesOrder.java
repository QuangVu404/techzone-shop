package techzone.domain.order;

import java.math.BigDecimal;
import java.time.Instant;
import techzone.domain.customer.Customer;
import java.util.Vector;
import techzone.domain.order.Payment;
import techzone.domain.order.Shipment;
import techzone.domain.order.OrderItem;
import java.util.Collection;
import java.util.List;
import java.util.Objects;

/**
 * One customer per order. ShippingContact is an immutable snapshot at checkout. checkoutPaymentMethod is the initial request selection and an input to the versioned fingerprint. Retry by original customer ID and key and compare with the original fingerprint version. Never rebuild an old snapshot from the current address book. A current order may record multiple payment attempts, with one usable approved outcome.
 */
public class SalesOrder {
	private java.lang.String _checkoutRequestKey;
	private long _orderId;
	private java.lang.String _orderNumber;
	private OrderStatus _orderStatus;
	private BigDecimal _totalAmount;
	private BigDecimal _taxAmount;
	private Instant _createdAt;
	private long _cartId;
	private java.lang.String _checkoutFingerprint;
	private PaymentMethod _checkoutPaymentMethod;
	public Customer _customer;
	public Vector<Payment> _payments = new Vector<Payment>();
	public Vector<Shipment> _shipments = new Vector<Shipment>();
	public Vector<OrderItem> _items = new Vector<OrderItem>();
	public ShippingContact _shippingContact;

	public SalesOrder() {
	}

	public SalesOrder(long orderId, String orderNumber, OrderStatus orderStatus, BigDecimal totalAmount,
			BigDecimal taxAmount, Instant createdAt, long cartId, String checkoutRequestKey,
			String checkoutFingerprint, PaymentMethod checkoutPaymentMethod, Customer customer,
			ShippingContact shippingContact) {
		if (orderId < 0) {
			throw new IllegalArgumentException("orderId must not be negative");
		}
		if (cartId <= 0) {
			throw new IllegalArgumentException("cartId must be positive");
		}
		_orderId = orderId;
		_orderNumber = orderNumber;
		_orderStatus = Objects.requireNonNull(orderStatus, "orderStatus");
		_totalAmount = requireNonNegative(totalAmount, "totalAmount");
		_taxAmount = requireNonNegative(taxAmount, "taxAmount");
		_createdAt = Objects.requireNonNull(createdAt, "createdAt");
		_cartId = cartId;
		_checkoutRequestKey = requireText(checkoutRequestKey, "checkoutRequestKey");
		_checkoutFingerprint = requireText(checkoutFingerprint, "checkoutFingerprint");
		_checkoutPaymentMethod = Objects.requireNonNull(checkoutPaymentMethod, "checkoutPaymentMethod");
		_customer = Objects.requireNonNull(customer, "customer");
		_shippingContact = Objects.requireNonNull(shippingContact, "shippingContact");
		_shippingContact.attachTo(this);
	}

	public BigDecimal calculateTotal() {
		return _items.stream().map(OrderItem::calculateLineTotal)
				.reduce(_taxAmount, BigDecimal::add);
	}

	public void confirm() {
		requireStatus(OrderStatus.PENDING_PAYMENT, OrderStatus.PENDING_REVIEW);
		_orderStatus = OrderStatus.CONFIRMED;
	}

	public void startFulfillment() {
		requireStatus(OrderStatus.CONFIRMED);
		_orderStatus = OrderStatus.FULFILLING;
	}

	public void complete() {
		requireStatus(OrderStatus.FULFILLING);
		_orderStatus = OrderStatus.COMPLETED;
	}

	public void cancel() {
		if (_orderStatus == OrderStatus.CANCELLED) {
			return;
		}
		requireStatus(OrderStatus.PENDING, OrderStatus.PENDING_PAYMENT, OrderStatus.PENDING_REVIEW);
		_orderStatus = OrderStatus.CANCELLED;
	}

	public void awaitPayment() {
		requireStatus(OrderStatus.PENDING);
		_orderStatus = OrderStatus.PENDING_PAYMENT;
	}

	public void markPendingReview() {
		requireStatus(OrderStatus.PENDING_PAYMENT, OrderStatus.PENDING_REVIEW);
		_orderStatus = OrderStatus.PENDING_REVIEW;
	}

	public long getOrderId() {
		return _orderId;
	}

	public String getOrderNumber() {
		return _orderNumber;
	}

	public OrderStatus getOrderStatus() {
		return _orderStatus;
	}

	public BigDecimal getTotalAmount() {
		return _totalAmount;
	}

	public BigDecimal getTaxAmount() {
		return _taxAmount;
	}

	public Instant getCreatedAt() {
		return _createdAt;
	}

	public long getCartId() {
		return _cartId;
	}

	public String getCheckoutRequestKey() {
		return _checkoutRequestKey;
	}

	public String getCheckoutFingerprint() {
		return _checkoutFingerprint;
	}

	public PaymentMethod getCheckoutPaymentMethod() {
		return _checkoutPaymentMethod;
	}

	public Customer getCustomer() {
		return _customer;
	}

	public List<OrderItem> getItems() {
		return List.copyOf(_items);
	}

	public List<Payment> getPayments() {
		return List.copyOf(_payments);
	}

	public ShippingContact getShippingContact() {
		return _shippingContact;
	}

	public void assignIdentity(long orderId, String orderNumber) {
		if (_orderId != 0 || orderId <= 0 || _orderNumber != null) {
			throw new IllegalStateException("SalesOrder identity can only be assigned once");
		}
		_orderId = orderId;
		_orderNumber = requireText(orderNumber, "orderNumber");
	}

	public void replaceItems(Collection<OrderItem> items) {
		_items.clear();
		for (OrderItem item : items) {
			OrderItem nonNull = Objects.requireNonNull(item, "item");
			nonNull.attachTo(this);
			_items.add(nonNull);
		}
	}

	public void replacePayments(Collection<Payment> payments) {
		_payments.clear();
		for (Payment payment : payments) {
			Payment nonNull = Objects.requireNonNull(payment, "payment");
			nonNull.attachTo(this);
			_payments.add(nonNull);
		}
	}

	public void addPayment(Payment payment) {
		Payment nonNull = Objects.requireNonNull(payment, "payment");
		nonNull.attachTo(this);
		_payments.add(nonNull);
	}

	private void requireStatus(OrderStatus... expected) {
		for (OrderStatus status : expected) {
			if (_orderStatus == status) {
				return;
			}
		}
		throw new IllegalStateException("Order status " + _orderStatus + " does not allow this transition");
	}

	private static BigDecimal requireNonNegative(BigDecimal value, String name) {
		BigDecimal nonNull = Objects.requireNonNull(value, name);
		if (nonNull.signum() < 0) {
			throw new IllegalArgumentException(name + " must not be negative");
		}
		return nonNull;
	}

	private static String requireText(String value, String name) {
		String normalized = Objects.requireNonNull(value, name).trim();
		if (normalized.isEmpty()) {
			throw new IllegalArgumentException(name + " must not be blank");
		}
		return normalized;
	}
}
