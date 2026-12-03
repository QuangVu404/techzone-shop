package techzone.domain.order;

/**
 * Canonical outcome from the provider. NOT_FOUND is a definitive lookup result only. PENDING means the provider has acknowledged the attempt and settlement is in progress. UNKNOWN includes timeouts and inconclusive lookups.
 */
public enum GatewayPaymentState {
	AUTHORIZED, 
	CAPTURED, 
	CONFIRMED, 
	PENDING, 
	DECLINED, 
	UNKNOWN, 
	NOT_FOUND;
}