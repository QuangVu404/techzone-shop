package techzone.domain.order;

/**
 * Initial checkout selection and immutable payment-attempt discriminator. Map old labels to these values before enforcing the enum.
 */
public enum PaymentMethod {
	CARD, 
	BANK_TRANSFER, 
	E_WALLET,
	COD;
}