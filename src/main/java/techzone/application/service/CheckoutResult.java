package techzone.application.service;

import techzone.domain.order.SalesOrder;

/**
 * Application response containing the order and an optional trusted provider continuation, such as verified transfer instructions or wallet continuation data. A replay returns the existing order and any continuation that is still available for that attempt.
 */
public class CheckoutResult {
	private SalesOrder _order;
	private java.lang.String _nextAction;

	public CheckoutResult(SalesOrder order, String nextAction) {
		_order = java.util.Objects.requireNonNull(order, "order");
		_nextAction = nextAction;
	}

	public SalesOrder getOrder() {
		return _order;
	}

	public String getNextAction() {
		return _nextAction;
	}

	public String getContinuationStatus() {
		if (_nextAction != null) return "AVAILABLE";
		return switch (_order.getOrderStatus()) {
			case PENDING_PAYMENT, PENDING_REVIEW -> "RECONCILING";
			default -> "NOT_APPLICABLE";
		};
	}
}
