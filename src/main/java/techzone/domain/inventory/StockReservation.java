package techzone.domain.inventory;

import techzone.domain.cart.ReservationStatus;
import java.time.Instant;
import techzone.domain.order.OrderItem;
import java.util.Objects;

/**
 * One durable hold per order item and inventory balance pair. Invariant 0 <= consumedQuantity <= quantity, and quantity > 0. Lock the reservation and InventoryBalance when consuming or releasing within a write transaction. If allocation fails, roll back both updates and the serial assignment.\n\nThe orderItem and inventoryBalance associations each own their foreign key. Access identifiers through the managed references.\nA single 15-minute UTC deadline applies to all holds of a checkout. Confirmed orders keep their holds until consumed or explicitly cancelled.
 */
public class StockReservation {
	private long _stockReservationId;
	private int _quantity;
	private int _consumedQuantity;
	private ReservationStatus _reservationStatus;
	/**
	 * Shared UTC checkout deadline for this hold. Confirmed orders keep their holds for fulfillment.
	 */
	private Instant _expiresAt;
	public OrderItem _orderItem;
	public InventoryBalance _inventoryBalance;

	public StockReservation() {
	}

	public StockReservation(long stockReservationId, int quantity, int consumedQuantity,
			ReservationStatus reservationStatus, Instant expiresAt, OrderItem orderItem,
			InventoryBalance inventoryBalance) {
		if (stockReservationId <= 0) {
			throw new IllegalArgumentException("stockReservationId must be positive");
		}
		if (quantity <= 0 || consumedQuantity < 0 || consumedQuantity > quantity) {
			throw new IllegalArgumentException("reservation quantities are invalid");
		}
		_stockReservationId = stockReservationId;
		_quantity = quantity;
		_consumedQuantity = consumedQuantity;
		_reservationStatus = Objects.requireNonNull(reservationStatus, "reservationStatus");
		_expiresAt = Objects.requireNonNull(expiresAt, "expiresAt");
		_orderItem = Objects.requireNonNull(orderItem, "orderItem");
		_inventoryBalance = Objects.requireNonNull(inventoryBalance, "inventoryBalance");
	}

	/**
	 * HELD returns quantity minus consumedQuantity. CONSUMED and RELEASED return zero.
	 */
	public int remainingQuantity() {
		return _reservationStatus == ReservationStatus.HELD ? _quantity - _consumedQuantity : 0;
	}

	/**
	 * Require HELD and 0 < quantity <= remainingQuantity. Increment consumedQuantity and transition to CONSUMED when fully consumed.
	 */
	public void consume(int aQuantity) {
		if (_reservationStatus != ReservationStatus.HELD || aQuantity <= 0
				|| aQuantity > remainingQuantity()) {
			throw new IllegalStateException("quantity cannot be consumed from this hold");
		}
		_consumedQuantity += aQuantity;
		if (_consumedQuantity == _quantity) {
			_reservationStatus = ReservationStatus.CONSUMED;
		}
	}

	/**
	 * Return the unconsumed quantity and transition HELD to RELEASED. Preserve consumedQuantity. Repeated release returns zero.
	 */
	public int releaseRemaining() {
		if (_reservationStatus != ReservationStatus.HELD) {
			return 0;
		}
		int released = _quantity - _consumedQuantity;
		_reservationStatus = ReservationStatus.RELEASED;
		return released;
	}

	/**
	 * True at or after expiresAt. Only the pending checkout workflow can expire a hold.
	 */
	public boolean isExpired(Instant aAt) {
		return !Objects.requireNonNull(aAt, "at").isBefore(_expiresAt);
	}

	public long getStockReservationId() {
		return _stockReservationId;
	}

	public int getQuantity() {
		return _quantity;
	}

	public int getConsumedQuantity() {
		return _consumedQuantity;
	}

	public ReservationStatus getReservationStatus() {
		return _reservationStatus;
	}

	public Instant getExpiresAt() {
		return _expiresAt;
	}

	public OrderItem getOrderItem() {
		return _orderItem;
	}

	public InventoryBalance getInventoryBalance() {
		return _inventoryBalance;
	}
}
