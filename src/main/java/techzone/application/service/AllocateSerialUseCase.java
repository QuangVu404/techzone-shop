package techzone.application.service;

import techzone.infrastructure.InventoryRepository;
import techzone.infrastructure.OrderRepository;
import techzone.domain.order.UnitAllocation;
import java.time.Instant;

public class AllocateSerialUseCase {
	private InventoryRepository _inventoryRepository;
	private OrderRepository _orderRepository;

	public UnitAllocation allocate(long aOrderItemId, java.lang.String aSerialImei, java.lang.String aOperator, Instant aAt) {
		throw new UnsupportedOperationException();
	}
}