package techzone.domain.order;

import java.time.Instant;

/**
 * Card authorization and capture are tracked separately. Automatic capture may directly report CAPTURED. In a deferred-capture integration, authorize before capture, check the hold is valid, and confirm the order on AUTHORIZED only when that gateway policy is active.
 */
public class CardPayment extends Payment {
	private Instant _authorizedAt;
	private Instant _capturedAt;

	public CardPayment() {
	}

	public CardPayment(long paymentId, String providerReference, java.math.BigDecimal amount,
			PaymentStatus paymentStatus, String providerKey, Instant authorizedAt, Instant capturedAt,
			SalesOrder order) {
		super(paymentId, providerReference, PaymentMethod.CARD, amount, paymentStatus, providerKey, order);
		_authorizedAt = authorizedAt;
		_capturedAt = capturedAt;
	}

	public void recordAuthorization(java.lang.String aReference, Instant aAt) {
		recordApprovedReference(aReference, PaymentStatus.AUTHORIZED);
		_authorizedAt = java.util.Objects.requireNonNull(aAt, "at");
	}

	public void recordCapture(java.lang.String aReference, Instant aAt) {
		recordApprovedReference(aReference, PaymentStatus.CAPTURED);
		_capturedAt = java.util.Objects.requireNonNull(aAt, "at");
	}

	/**
	 * True only for a valid authorization with an uncaptured balance.
	 */
	public boolean canCapture() {
		return getPaymentStatus() == PaymentStatus.AUTHORIZED && _authorizedAt != null && _capturedAt == null;
	}

	public boolean canConfirmOrder() {
		return getPaymentStatus() == PaymentStatus.CAPTURED && _capturedAt != null;
	}

	public Instant getAuthorizedAt() {
		return _authorizedAt;
	}

	public Instant getCapturedAt() {
		return _capturedAt;
	}
}
