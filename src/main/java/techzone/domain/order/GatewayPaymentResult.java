package techzone.domain.order;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * Immutable normalized observation returned by the gateway. At persistence, assign resultId and associate it with the stored Payment attempt. Preserve multiple observations over time, including PENDING, UNKNOWN and definitive NOT_FOUND. References and amounts may be absent in an inconclusive result. Validate evidence and apply the payment state transition at most once. nextAction is transient.\n\nWrite the observed values on insert and append a new observation for each subsequent outcome.
 */
public class GatewayPaymentResult {
	/**
	 * Assigned by the application when materializing the immutable observation for storage.
	 */
	private long _resultId;
	private GatewayPaymentState _state;
	private PaymentMethod _method;
	private java.lang.String _providerReference;
	private BigDecimal _confirmedAmount;
	private Instant _observedAt;
	private java.lang.String _transferReference;
	private java.lang.String _walletProvider;
	/**
	 * Optional trusted continuation for the current response. Obtain it from the provider when needed for replay. Do not store expiring provider payloads in observation history.
	 */
	private java.lang.String _nextAction;
	public Payment _payment;

	public GatewayPaymentResult() {
	}

	public GatewayPaymentResult(long resultId, GatewayPaymentState state, PaymentMethod method,
			String providerReference, BigDecimal confirmedAmount, Instant observedAt,
			String transferReference, String walletProvider, String nextAction) {
		if (resultId < 0) {
			throw new IllegalArgumentException("resultId must not be negative");
		}
		_resultId = resultId;
		_state = java.util.Objects.requireNonNull(state, "state");
		_method = java.util.Objects.requireNonNull(method, "method");
		_providerReference = providerReference;
		_confirmedAmount = confirmedAmount;
		_observedAt = java.util.Objects.requireNonNull(observedAt, "observedAt");
		_transferReference = transferReference;
		_walletProvider = walletProvider;
		_nextAction = nextAction;
	}

	public long getResultId() {
		return _resultId;
	}

	public GatewayPaymentState getState() {
		return _state;
	}

	public PaymentMethod getMethod() {
		return _method;
	}

	public String getProviderReference() {
		return _providerReference;
	}

	public BigDecimal getConfirmedAmount() {
		return _confirmedAmount;
	}

	public Instant getObservedAt() {
		return _observedAt;
	}

	public String getTransferReference() {
		return _transferReference;
	}

	public String getWalletProvider() {
		return _walletProvider;
	}

	public String getNextAction() {
		return _nextAction;
	}
}
