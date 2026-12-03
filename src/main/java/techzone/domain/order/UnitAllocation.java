package techzone.domain.order;

import java.time.Instant;
import techzone.domain.inventory.InventoryUnit;

/**
 * The warehouse packing step continues with allocation state ALLOCATED. markShipped advances the existing allocation to SHIPPED.
 */
public class UnitAllocation {
	private long _allocationId;
	private long _variantId;
	private AllocationStatus _allocationStatus;
	private java.lang.String _allocatedBy;
	private Instant _scannedAt;
	public OrderItem _orderItem;
	public ShipmentItem _shipmentItem;
	public InventoryUnit _inventoryUnit;

	public void assign(InventoryUnit aUnit, java.lang.String aOperator, Instant aAt) {
		throw new UnsupportedOperationException();
	}

	public void release() {
		throw new UnsupportedOperationException();
	}

	public void markShipped(ShipmentItem aItem) {
		throw new UnsupportedOperationException();
	}
}