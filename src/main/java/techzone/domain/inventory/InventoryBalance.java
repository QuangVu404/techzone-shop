package techzone.domain.inventory;

import java.time.Instant;
import techzone.domain.catalog.ProductVariant;
import java.util.Objects;

public class InventoryBalance {
	private long _id;
	private int _availableQty;
	private int _reservedQty;
	private int _allocatedQty;
	private int _reorderThreshold;
	private java.lang.String _warehouseCode;
	private Instant _updatedAt;
	public ProductVariant _variant;

	public InventoryBalance() {
	}

	public InventoryBalance(long id, int availableQty, int reservedQty, int allocatedQty,
			int reorderThreshold, String warehouseCode, Instant updatedAt, ProductVariant variant) {
		if (id <= 0) {
			throw new IllegalArgumentException("inventoryBalanceId must be positive");
		}
		_id = id;
		_availableQty = nonNegative(availableQty, "availableQty");
		_reservedQty = nonNegative(reservedQty, "reservedQty");
		_allocatedQty = nonNegative(allocatedQty, "allocatedQty");
		_reorderThreshold = nonNegative(reorderThreshold, "reorderThreshold");
		_warehouseCode = requireText(warehouseCode, "warehouseCode");
		_updatedAt = Objects.requireNonNull(updatedAt, "updatedAt");
		_variant = Objects.requireNonNull(variant, "variant");
	}

	public void receive(int aQty, Instant aAt) {
		requirePositive(aQty);
		_availableQty = Math.addExact(_availableQty, aQty);
		_updatedAt = Objects.requireNonNull(aAt, "at");
	}

	public void reserve(int aQty, Instant aAt) {
		requirePositive(aQty);
		if (_availableQty < aQty) {
			throw new IllegalStateException("insufficient available inventory");
		}
		_availableQty -= aQty;
		_reservedQty = Math.addExact(_reservedQty, aQty);
		_updatedAt = Objects.requireNonNull(aAt, "at");
	}

	public void releaseReservation(int aQty, Instant aAt) {
		requirePositive(aQty);
		if (_reservedQty < aQty) {
			throw new IllegalStateException("insufficient reserved inventory");
		}
		_reservedQty -= aQty;
		_availableQty = Math.addExact(_availableQty, aQty);
		_updatedAt = Objects.requireNonNull(aAt, "at");
	}

	public void allocateReserved(int aQty, Instant aAt) {
		requirePositive(aQty);
		if (_reservedQty < aQty) {
			throw new IllegalStateException("insufficient reserved inventory");
		}
		_reservedQty -= aQty;
		_allocatedQty = Math.addExact(_allocatedQty, aQty);
		_updatedAt = Objects.requireNonNull(aAt, "at");
	}

	public void releaseAllocated(int aQty, Instant aAt) {
		requirePositive(aQty);
		if (_allocatedQty < aQty) {
			throw new IllegalStateException("insufficient allocated inventory");
		}
		_allocatedQty -= aQty;
		_availableQty = Math.addExact(_availableQty, aQty);
		_updatedAt = Objects.requireNonNull(aAt, "at");
	}

	public void dispatchAllocated(int aQty, Instant aAt) {
		requirePositive(aQty);
		if (_allocatedQty < aQty) {
			throw new IllegalStateException("insufficient allocated inventory");
		}
		_allocatedQty -= aQty;
		_updatedAt = Objects.requireNonNull(aAt, "at");
	}

	public long getId() {
		return _id;
	}

	public int getAvailableQty() {
		return _availableQty;
	}

	public int getReservedQty() {
		return _reservedQty;
	}

	public int getAllocatedQty() {
		return _allocatedQty;
	}

	public int getReorderThreshold() {
		return _reorderThreshold;
	}

	public String getWarehouseCode() {
		return _warehouseCode;
	}

	public Instant getUpdatedAt() {
		return _updatedAt;
	}

	public ProductVariant getVariant() {
		return _variant;
	}

	private static int nonNegative(int value, String name) {
		if (value < 0) {
			throw new IllegalArgumentException(name + " must not be negative");
		}
		return value;
	}

	private static void requirePositive(int value) {
		if (value <= 0) {
			throw new IllegalArgumentException("quantity must be positive");
		}
	}

	private static String requireText(String value, String name) {
		String normalized = Objects.requireNonNull(value, name).trim();
		if (normalized.isEmpty()) {
			throw new IllegalArgumentException(name + " must not be blank");
		}
		return normalized;
	}
}
