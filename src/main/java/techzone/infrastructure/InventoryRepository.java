package techzone.infrastructure;

import techzone.domain.inventory.InventoryUnit;
import java.util.List;
import techzone.domain.order.OrderItem;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class InventoryRepository {
	private final TechZoneDatabase _techZoneDatabase;
	private final JdbcTemplate jdbc;

	public InventoryRepository(TechZoneDatabase techZoneDatabase) {
		_techZoneDatabase = techZoneDatabase;
		jdbc = new JdbcTemplate(techZoneDatabase.dataSource());
	}

	public InventoryUnit findUnitBySerialImei(java.lang.String aSerialImei) {
		throw new UnsupportedOperationException();
	}

	public int findSellableQuantity(long aVariantId) {
		Integer quantity = jdbc.queryForObject("""
				select coalesce(sum(available_qty), 0)::integer
				from inventory_balance where variant_id = ?
				""", Integer.class, aVariantId);
		return quantity == null ? 0 : quantity;
	}

	/**
	 * Reserve every item in the enclosing checkout transaction. Use one shared expiry for all holds and match each reservation to the order item SKU.
	 */
	public boolean reserveAtomically(long aOrderId, List<OrderItem> aItems, Instant aExpiresAt) {
		if (aOrderId <= 0) {
			throw new IllegalArgumentException("orderId must be positive");
		}
		Objects.requireNonNull(aExpiresAt, "expiresAt");
		if (aItems == null || aItems.isEmpty()) {
			throw new IllegalArgumentException("items must not be empty");
		}
		List<OrderItem> items = aItems.stream()
				.sorted(Comparator.comparingLong(item -> item.getVariant().getVariantId()))
				.toList();
		Set<Long> variants = new HashSet<>();
		Map<Long, List<BalanceRow>> balancesByVariant = new LinkedHashMap<>();
		for (OrderItem item : items) {
			if (item.getOrder() == null || item.getOrder().getOrderId() != aOrderId || item.getOrderItemId() <= 0) {
				throw new IllegalArgumentException("Every reserved item must be persisted under the requested order");
			}
			long variantId = item.getVariant().getVariantId();
			if (!variants.add(variantId)) {
				throw new IllegalArgumentException("An order may contain only one line per variant");
			}
			List<BalanceRow> balances = jdbc.query("""
					select inventory_balance_id, variant_id, available_qty
					from inventory_balance
					where variant_id = ?
					order by inventory_balance_id
					for update
					""", (resultSet, rowNumber) -> new BalanceRow(
						resultSet.getLong("inventory_balance_id"), resultSet.getLong("variant_id"),
						resultSet.getInt("available_qty")), variantId);
			balancesByVariant.put(variantId, balances);
		}

		List<ReservationPlan> plans = new ArrayList<>();
		for (OrderItem item : items) {
			int remaining = item.getQuantity();
			for (BalanceRow balance : balancesByVariant.get(item.getVariant().getVariantId())) {
				int quantity = Math.min(remaining, balance.availableQuantity());
				if (quantity > 0) {
					plans.add(new ReservationPlan(item, balance.balanceId(), quantity));
					remaining -= quantity;
				}
				if (remaining == 0) {
					break;
				}
			}
			if (remaining > 0) {
				return false;
			}
		}

		java.time.LocalDateTime updatedAt = UtcJdbc.timestamp(Instant.now());
		java.time.LocalDateTime expiresAt = UtcJdbc.timestamp(aExpiresAt);
		for (ReservationPlan plan : plans) {
			int updated = jdbc.update("""
					update inventory_balance
					set available_qty = available_qty - ?, reserved_qty = reserved_qty + ?, updated_at = ?
					where inventory_balance_id = ? and available_qty >= ?
					""", plan.quantity(), plan.quantity(), updatedAt, plan.balanceId(), plan.quantity());
			if (updated != 1) {
				throw new IllegalStateException("Locked inventory balance changed during reservation");
			}
			jdbc.update("""
					insert into stock_reservation(stock_reservation_id, order_item_id, inventory_balance_id,
					    quantity, consumed_quantity, reservation_status, expires_at)
					values (?, ?, ?, ?, 0, 'HELD', ?)
					""", _techZoneDatabase.nextId(), plan.item().getOrderItemId(), plan.balanceId(),
					plan.quantity(), expiresAt);
		}
		return true;
	}

	/**
	 * Lock every hold and referenced balance for an order and evaluate the checkout deadline under
	 * those locks. The caller must already hold the order and cart locks.
	 */
	public CheckoutReservationState lockCheckoutReservations(long aOrderId, Instant aAt) {
		if (aOrderId <= 0) {
			throw new IllegalArgumentException("orderId must be positive");
		}
		Objects.requireNonNull(aAt, "at");
		List<ItemRequirement> items = jdbc.query("""
				select order_item_id, quantity from order_item
				where order_id = ? order by order_item_id
				""", (resultSet, rowNumber) -> new ItemRequirement(
					resultSet.getLong("order_item_id"), resultSet.getInt("quantity")), aOrderId);
		List<ReservationRow> reservations = lockReservationRows(aOrderId);
		lockBalances(reservations);
		Instant lockedAt = Instant.now();
		if (lockedAt.isAfter(aAt)) aAt = lockedAt;

		Map<Long, Integer> heldByItem = new LinkedHashMap<>();
		Instant sharedExpiry = null;
		boolean sameExpiry = !reservations.isEmpty();
		boolean hasRemainingHeld = false;
		for (ReservationRow reservation : reservations) {
			if (sharedExpiry == null) {
				sharedExpiry = reservation.expiresAt();
			} else if (!sharedExpiry.equals(reservation.expiresAt())) {
				sameExpiry = false;
			}
			if ("HELD".equals(reservation.status())) {
				int remaining = reservation.quantity() - reservation.consumedQuantity();
				if (remaining > 0) {
					hasRemainingHeld = true;
					heldByItem.merge(reservation.orderItemId(), remaining, Integer::sum);
				}
			}
		}
		boolean allRequiredHeld = !items.isEmpty() && sameExpiry;
		for (ItemRequirement item : items) {
			if (heldByItem.getOrDefault(item.orderItemId(), 0) != item.quantity()) {
				allRequiredHeld = false;
				break;
			}
		}
		boolean expired = sharedExpiry == null || !aAt.isBefore(sharedExpiry);
		return new CheckoutReservationState(!reservations.isEmpty(), hasRemainingHeld,
				allRequiredHeld, sharedExpiry, expired);
	}

	/**
	 * For each reservation lock the row and InventoryBalance, call releaseRemaining(), and release only the returned quantity from InventoryBalance in the same transaction.
	 */
	public void releaseReservation(long aOrderId) {
		if (aOrderId <= 0) {
			throw new IllegalArgumentException("orderId must be positive");
		}
		List<ReservationRow> reservations = lockReservationRows(aOrderId);
		lockBalances(reservations);
		java.time.LocalDateTime updatedAt = UtcJdbc.timestamp(Instant.now());
		for (ReservationRow reservation : reservations) {
			if (!"HELD".equals(reservation.status())) {
				continue;
			}
			int released = reservation.quantity() - reservation.consumedQuantity();
			if (released > 0) {
				int balanceUpdated = jdbc.update("""
						update inventory_balance
						set available_qty = available_qty + ?, reserved_qty = reserved_qty - ?, updated_at = ?
						where inventory_balance_id = ? and reserved_qty >= ?
						""", released, released, updatedAt, reservation.balanceId(), released);
				if (balanceUpdated != 1) {
					throw new IllegalStateException("Reserved inventory is inconsistent for balance "
							+ reservation.balanceId());
				}
			}
			int reservationUpdated = jdbc.update("""
					update stock_reservation set reservation_status = 'RELEASED'
					where stock_reservation_id = ? and reservation_status = 'HELD'
					""", reservation.reservationId());
			if (reservationUpdated != 1) {
				throw new IllegalStateException("Reservation changed while it was locked: "
						+ reservation.reservationId());
			}
		}
	}

	public void saveUnit(InventoryUnit aUnit) {
		throw new UnsupportedOperationException();
	}

	/**
	 * In the allocation transaction, lock the hold and balance, call StockReservation.consume(quantity) and InventoryBalance.allocateReserved(quantity, at), and commit ledger, balance and serial allocation together.
	 */
	public void consumeReserved(long aOrderItemId, java.lang.String aWarehouseCode, int aQuantity) {
		throw new UnsupportedOperationException();
	}

	private List<ReservationRow> lockReservationRows(long orderId) {
		return jdbc.query("""
				select r.stock_reservation_id, r.order_item_id, r.inventory_balance_id,
				       r.quantity, r.consumed_quantity, r.reservation_status, r.expires_at
				from stock_reservation r
				join order_item oi on oi.order_item_id = r.order_item_id
				where oi.order_id = ?
				order by r.stock_reservation_id
				for update of r
				""", (resultSet, rowNumber) -> new ReservationRow(
				resultSet.getLong("stock_reservation_id"), resultSet.getLong("order_item_id"),
				resultSet.getLong("inventory_balance_id"), resultSet.getInt("quantity"),
				resultSet.getInt("consumed_quantity"), resultSet.getString("reservation_status"),
				UtcJdbc.getTimestamp(resultSet, "expires_at").toInstant()), orderId);
	}

	private void lockBalances(List<ReservationRow> reservations) {
		Set<Long> balanceIds = new TreeSet<>();
		for (ReservationRow reservation : reservations) {
			balanceIds.add(reservation.balanceId());
		}
		for (Long balanceId : balanceIds) {
			List<Long> locked = jdbc.queryForList("""
					select inventory_balance_id from inventory_balance
					where inventory_balance_id = ? for update
					""", Long.class, balanceId);
			if (locked.size() != 1) {
				throw new IllegalStateException("Inventory balance disappeared: " + balanceId);
			}
		}
	}

	private record BalanceRow(long balanceId, long variantId, int availableQuantity) {
	}

	private record ReservationPlan(OrderItem item, long balanceId, int quantity) {
	}

	private record ItemRequirement(long orderItemId, int quantity) {
	}

	private record ReservationRow(long reservationId, long orderItemId, long balanceId, int quantity,
			int consumedQuantity, String status, Instant expiresAt) {
	}

	public record CheckoutReservationState(boolean hasReservations, boolean hasRemainingHeld,
			boolean allRequiredHeld, Instant expiresAt, boolean expired) {
	}
}
