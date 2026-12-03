package techzone.presentation.controller;

import techzone.application.service.AllocateSerialUseCase;
import techzone.domain.order.UnitAllocation;
import java.time.Instant;

public class FulfillmentController {
	private AllocateSerialUseCase _useCase;

	public UnitAllocation allocate(long aOrderItemId, java.lang.String aSerialImei, java.lang.String aOperator, Instant aAt) {
		throw new UnsupportedOperationException();
	}
}