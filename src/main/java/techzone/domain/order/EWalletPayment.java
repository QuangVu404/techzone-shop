package techzone.domain.order;

import java.time.Instant;

/**
 * Wait for a verified success callback or lookup from the configured wallet provider. Match the provider reference, attempt, amount and order before applying confirmation.
 */
public class EWalletPayment extends Payment {
	private java.lang.String _walletProvider;
	private Instant _confirmedAt;

	public EWalletPayment() {
	}

	public EWalletPayment(long paymentId, String providerReference, java.math.BigDecimal amount,
			PaymentStatus paymentStatus, String providerKey, String walletProvider,
			Instant confirmedAt, SalesOrder order) {
		super(paymentId, providerReference, PaymentMethod.E_WALLET, amount, paymentStatus, providerKey, order);
		_walletProvider = walletProvider;
		_confirmedAt = confirmedAt;
	}

	public void recordConfirmation(java.lang.String aReference, Instant aAt) {
		recordConfirmation(aReference, _walletProvider, aAt);
	}

	public void recordConfirmation(java.lang.String aReference, java.lang.String aWalletProvider, Instant aAt) {
		String provider = java.util.Objects.requireNonNull(aWalletProvider, "walletProvider").trim();
		if (provider.isEmpty()) {
			throw new IllegalArgumentException("walletProvider must not be blank");
		}
		recordApprovedReference(aReference, PaymentStatus.CONFIRMED);
		_walletProvider = provider;
		_confirmedAt = java.util.Objects.requireNonNull(aAt, "at");
	}

	public boolean canConfirmOrder() {
		return getPaymentStatus() == PaymentStatus.CONFIRMED && _confirmedAt != null;
	}

	public String getWalletProvider() {
		return _walletProvider;
	}

	public Instant getConfirmedAt() {
		return _confirmedAt;
	}
}
