package techzone.domain.inventory;

import java.time.Instant;
import techzone.domain.catalog.ProductVariant;

public class InventoryUnit {
	private long _unitId;
	private java.lang.String _serialImei;
	private java.lang.String _batchNumber;
	private java.lang.String _warehouseLocation;
	private UnitStatus _unitStatus;
	private Instant _receivedAt;
	private java.lang.String _warehouseCode;
	public ProductVariant _variant;

	public void markAllocated() {
		throw new UnsupportedOperationException();
	}

	public void release() {
		throw new UnsupportedOperationException();
	}

	public void markShipped() {
		throw new UnsupportedOperationException();
	}
}