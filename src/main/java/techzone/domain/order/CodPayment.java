package techzone.domain.order;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;

/**
 * Cash-on-delivery payment attempt. Remains pending until cash collection is confirmed against the order delivery.
 */
public class CodPayment extends Payment {
	private Instant _collectedAt;

	public CodPayment() {
	}

	public CodPayment(long paymentId, String providerReference, BigDecimal amount,
			PaymentStatus paymentStatus, String providerKey, Instant collectedAt, SalesOrder order) {
		super(paymentId, providerReference, PaymentMethod.COD, amount, paymentStatus, providerKey, order);
		_collectedAt = collectedAt;
	}

	public void recordCollection(String aReference, Instant aAt) {
		recordApprovedReference(aReference, PaymentStatus.CONFIRMED);
		_collectedAt = Objects.requireNonNull(aAt, "at");
	}

	public boolean canConfirmOrder() {
		return getPaymentStatus() == PaymentStatus.CONFIRMED && _collectedAt != null;
	}

	public Instant getCollectedAt() {
		return _collectedAt;
	}
}
