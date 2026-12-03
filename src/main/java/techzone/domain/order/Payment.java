package techzone.domain.order;

import java.math.BigDecimal;
import java.util.Vector;
import techzone.domain.order.GatewayPaymentResult;
import java.util.Objects;

/**
 * Base payment attempt. Multiple attempts are allowed per order. A retry of the same operation reuses providerKey. An intentional new attempt is permitted only after the earlier attempt is definitively terminal, with a new key. Late duplicate outcomes are applied idempotently. Persist subclasses in a single payment table, using paymentMethod as discriminator.\n\nPayment owns the authoritative payment state. GatewayPaymentResult records the successive provider observations for this attempt. Validate method, reference and amount before changing the payment state.
 */
public abstract class Payment {
	private long _paymentId;
	private java.lang.String _providerReference;
	private PaymentMethod _paymentMethod;
	private BigDecimal _amount;
	private PaymentStatus _paymentStatus;
	/**
	 * Stable for this attempt. The first attempt may use the original order-derived key. Unique per provider operation and reused for retries of that operation.
	 */
	private java.lang.String _providerKey;
	public SalesOrder _order;
	public Vector<GatewayPaymentResult> _gatewayResults = new Vector<GatewayPaymentResult>();

	protected Payment() {
	}

	protected Payment(long paymentId, String providerReference, PaymentMethod paymentMethod,
			BigDecimal amount, PaymentStatus paymentStatus, String providerKey, SalesOrder order) {
		if (paymentId < 0) {
			throw new IllegalArgumentException("paymentId must not be negative");
		}
		_paymentId = paymentId;
		_providerReference = providerReference;
		_paymentMethod = Objects.requireNonNull(paymentMethod, "paymentMethod");
		_amount = Objects.requireNonNull(amount, "amount");
		if (_amount.signum() < 0) {
			throw new IllegalArgumentException("amount must not be negative");
		}
		_paymentStatus = Objects.requireNonNull(paymentStatus, "paymentStatus");
		_providerKey = requireText(providerKey, "providerKey");
		_order = Objects.requireNonNull(order, "order");
	}

	public void recordFailure() {
		if (_paymentStatus == PaymentStatus.FAILED) {
			return;
		}
		requirePendingOutcome();
		_paymentStatus = PaymentStatus.FAILED;
	}

	public void cancel() {
		if (_paymentStatus == PaymentStatus.CANCELLED) {
			return;
		}
		requirePendingOutcome();
		_paymentStatus = PaymentStatus.CANCELLED;
	}

	public void markOutcomeUnknown() {
		requirePendingOutcome();
		_paymentStatus = PaymentStatus.UNKNOWN;
	}

	public long getPaymentId() {
		return _paymentId;
	}

	public String getProviderReference() {
		return _providerReference;
	}

	public PaymentMethod getPaymentMethod() {
		return _paymentMethod;
	}

	public BigDecimal getAmount() {
		return _amount;
	}

	public PaymentStatus getPaymentStatus() {
		return _paymentStatus;
	}

	public String getProviderKey() {
		return _providerKey;
	}

	public SalesOrder getOrder() {
		return _order;
	}

	public void assignId(long paymentId) {
		if (_paymentId != 0 || paymentId <= 0) {
			throw new IllegalStateException("Payment identity can only be assigned once");
		}
		_paymentId = paymentId;
	}

	public void attachTo(SalesOrder order) {
		_order = Objects.requireNonNull(order, "order");
	}

	protected void recordApprovedReference(String reference, PaymentStatus status) {
		_providerReference = requireText(reference, "providerReference");
		_paymentStatus = Objects.requireNonNull(status, "status");
	}

	protected void confirm() {
		_paymentStatus = PaymentStatus.CONFIRMED;
	}

	private void requirePendingOutcome() {
		if (_paymentStatus != PaymentStatus.PENDING && _paymentStatus != PaymentStatus.UNKNOWN) {
			throw new IllegalStateException("Payment status " + _paymentStatus + " is already terminal");
		}
	}

	private static String requireText(String value, String name) {
		String normalized = Objects.requireNonNull(value, name).trim();
		if (normalized.isEmpty()) {
			throw new IllegalArgumentException(name + " must not be blank");
		}
		return normalized;
	}

	/**
	 * True only for an approved outcome that satisfies this payment method.
	 */
	public abstract boolean canConfirmOrder();
}
