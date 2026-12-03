package techzone.application.service;

import techzone.infrastructure.DeliveryGateway;
import techzone.infrastructure.OrderRepository;
import java.util.List;
import techzone.domain.order.Shipment;
import java.time.Instant;

public class ShipmentUseCase {
	private DeliveryGateway _deliveryGateway;
	private OrderRepository _orderRepository;

	public java.util.List<Shipment> trackOrder(long aOrderId) {
		throw new UnsupportedOperationException();
	}

	public Shipment synchronizeStatus(long aShipmentId, java.lang.String aEventId, Instant aObservedAt) {
		throw new UnsupportedOperationException();
	}
}