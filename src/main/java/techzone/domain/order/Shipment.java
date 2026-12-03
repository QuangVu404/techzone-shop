package techzone.domain.order;

import java.time.Instant;
import java.util.Vector;

public class Shipment {
	private long _shipmentId;
	private java.lang.String _trackingCode;
	private java.lang.String _carrierName;
	private ShipmentStatus _shipmentStatus;
	private Instant _shippedAt;
	private Instant _deliveredAt;
	public SalesOrder _order;
	public Vector<ShipmentItem> _items = new Vector<ShipmentItem>();

	public void addItem(OrderItem aOrderItem, int aQuantity) {
		throw new UnsupportedOperationException();
	}

	public void markShipped(java.lang.String aCarrier, java.lang.String aTrackingCode, Instant aAt) {
		throw new UnsupportedOperationException();
	}

	public void markDelivered(Instant aAt) {
		throw new UnsupportedOperationException();
	}

	public void cancel() {
		throw new UnsupportedOperationException();
	}
}