package techzone.infrastructure;

import techzone.domain.order.GatewayPaymentResult;
import java.math.BigDecimal;
import techzone.domain.order.PaymentMethod;

/**
 * Normalizes provider-specific responses. initiatePayment may authorize or charge a card, issue bank transfer instructions, or start wallet confirmation. capture is used for a card with a deferred capture contract. Retry with the same providerKey only after definitive NOT_FOUND.
 */
public interface PaymentGateway {
	/** Pure local configuration/policy checks. No network/DB I/O inside checkout transaction. */
	default boolean isConfigured() { return true; }
	default void validateNewPayment(PaymentMethod method, BigDecimal amount) { }
	default String prepareProviderKey(String baseKey) { return baseKey; }
	default java.util.List<PaymentMethod> supportedPaymentMethods() { return java.util.List.of(PaymentMethod.values()); }
	/** Read-only provider lookup for this saved attempt; MUST NOT initiate/retry/charge or renew an expired action. */
	default Continuation lookupContinuation(long orderId, String providerKey, PaymentMethod method) {
		return null; // Unsupported/unavailable continuation keeps SD09 reconciliation available.
	}

	/** Provider-attested expiry; an action without an expiry is never reusable. Nested implementation DTO. */
	record Continuation(String nextAction, java.time.Instant expiresAt) { }
	/**
	 * Local provider policy; implementations must not perform network I/O here. The safe default
	 * requires capture before a card payment can confirm an order.
	 */
	default boolean confirmsOrderOnCardAuthorization() {
		return false;
	}

	public void cancel(java.lang.String aProviderReference);

	/**
	 * Use a stable capture operation key when retrying deferred card capture.
	 */
	public GatewayPaymentResult capture(java.lang.String aProviderReference, java.lang.String aProviderKey);

	public GatewayPaymentResult initiatePayment(long aOrderId, BigDecimal aAmount, java.lang.String aProviderKey, PaymentMethod aPaymentMethod);

	/**
	 * Look up the attempt from its saved provider key and method. Return the requested method for UNKNOWN and definitive NOT_FOUND even when the provider returns no transaction data.
	 */
	public GatewayPaymentResult lookupPayment(long aOrderId, java.lang.String aProviderKey, PaymentMethod aPaymentMethod);
}
