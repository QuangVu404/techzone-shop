package techzone.presentation.controller;

import techzone.application.service.ShipmentUseCase;
import java.util.List;
import techzone.domain.order.Shipment;
import java.time.Instant;

public class ShipmentController {
	private ShipmentUseCase _useCase;

	public java.util.List<Shipment> trackOrder(long aOrderId) {
		throw new UnsupportedOperationException();
	}

	public Shipment synchronizeStatus(long aShipmentId, java.lang.String aEventId, Instant aObservedAt) {
		throw new UnsupportedOperationException();
	}
}