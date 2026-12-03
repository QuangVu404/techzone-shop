package techzone.domain.order;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * Start in PENDING. A confirmed transfer must match the expected reference and amount with a verified provider result. An unmatched or insufficient transfer stays pending. Escalate ambiguous or late settlement for reconciliation.
 */
public class BankTransferPayment extends Payment {
	private java.lang.String _transferReference;
	private BigDecimal _receivedAmount;
	private Instant _matchedAt;

	public BankTransferPayment() {
	}

	public BankTransferPayment(long paymentId, String providerReference, BigDecimal amount,
			PaymentStatus paymentStatus, String providerKey, String transferReference,
			BigDecimal receivedAmount, Instant matchedAt, SalesOrder order) {
		super(paymentId, providerReference, PaymentMethod.BANK_TRANSFER, amount, paymentStatus, providerKey, order);
		_transferReference = transferReference;
		_receivedAmount = receivedAmount;
		_matchedAt = matchedAt;
	}

	/**
	 * Match a verified transfer reference to this attempt and accept only after the expected amount is matched. Replayed notifications do not apply the amount twice.
	 */
	public boolean matchTransfer(java.lang.String aReference, BigDecimal aReceivedAmount, Instant aAt) {
		return matchTransfer(aReference, aReference, aReceivedAmount, aAt);
	}

	public boolean matchTransfer(java.lang.String aProviderReference, java.lang.String aTransferReference,
			BigDecimal aReceivedAmount, Instant aAt) {
		java.util.Objects.requireNonNull(aProviderReference, "providerReference");
		java.util.Objects.requireNonNull(aTransferReference, "transferReference");
		java.util.Objects.requireNonNull(aReceivedAmount, "receivedAmount");
		java.util.Objects.requireNonNull(aAt, "at");
		if (aReceivedAmount.compareTo(getAmount()) < 0) {
			return false;
		}
		_transferReference = aTransferReference.trim();
		if (_transferReference.isEmpty()) {
			throw new IllegalArgumentException("transferReference must not be blank");
		}
		_receivedAmount = aReceivedAmount;
		_matchedAt = aAt;
		recordApprovedReference(aProviderReference, PaymentStatus.CONFIRMED);
		return true;
	}

	public boolean canConfirmOrder() {
		return getPaymentStatus() == PaymentStatus.CONFIRMED && _matchedAt != null
				&& _transferReference != null && _receivedAmount != null
				&& _receivedAmount.compareTo(getAmount()) >= 0;
	}

	public String getTransferReference() {
		return _transferReference;
	}

	public BigDecimal getReceivedAmount() {
		return _receivedAmount;
	}

	public Instant getMatchedAt() {
		return _matchedAt;
	}
}
