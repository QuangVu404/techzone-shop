package techzone.infrastructure;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DataRetrievalFailureException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import techzone.domain.catalog.Product;
import techzone.domain.catalog.ProductVariant;
import techzone.domain.customer.Customer;
import techzone.domain.customer.FullName;
import techzone.domain.order.BankTransferPayment;
import techzone.domain.order.CardPayment;
import techzone.domain.order.CodPayment;
import techzone.domain.order.EWalletPayment;
import techzone.domain.order.GatewayPaymentResult;
import techzone.domain.order.OrderItem;
import techzone.domain.order.OrderStatus;
import techzone.domain.order.Payment;
import techzone.domain.order.PaymentMethod;
import techzone.domain.order.PaymentStatus;
import techzone.domain.order.SalesOrder;
import techzone.domain.order.Shipment;
import techzone.domain.order.ShippingContact;
import techzone.domain.order.UnitAllocation;

@Repository
public class OrderRepository {
	private static final long RECONCILIATION_LOCK_NAMESPACE = 0x545A_0900_0000_0000L;
	private static final String ORDER_SELECT = """
			select o.order_id, o.order_number, o.order_status, o.total_amount, o.tax_amount,
			       o.created_at, o.cart_id, o.checkout_request_key, o.checkout_fingerprint,
			       o.checkout_payment_method, o.customer_id,
			       u.email, u.phone_number, u.created_at as user_created_at,
			       u.updated_at as user_updated_at
			from sales_order o
			join customer c on c.customer_id = o.customer_id
			join app_user u on u.user_id = c.customer_id
			""";

	private static final String ITEM_SELECT = """
			select oi.order_item_id, oi.quantity, oi.unit_price, oi.discount_amount, oi.line_total,
			       v.variant_id, v.sku, v.variant_name, v.price, v.sale_price, v.warranty_months,
			       p.product_id, p.product_name, p.brand_name, p.category, p.description, p.image_url, p.is_active,
			       """ + ProductJdbcMapper.columns("computer", "smartphone", "peripheral", "accessory") + """
			       case when computer.product_id is not null then 'COMPUTER'
			            when smartphone.product_id is not null then 'SMARTPHONE'
			            when peripheral.product_id is not null then 'PERIPHERAL'
			            when accessory.product_id is not null then 'MOBILE_ACCESSORY' end as product_type
			from order_item oi
			join product_variant v on v.variant_id = oi.variant_id
			join product p on p.product_id = v.product_id
			left join computer on computer.product_id = p.product_id
			left join smartphone on smartphone.product_id = p.product_id
			left join peripheral on peripheral.product_id = p.product_id
			left join mobile_accessory accessory on accessory.product_id = p.product_id
			where oi.order_id = ?
			order by oi.order_item_id
			""";

	private final TechZoneDatabase _techZoneDatabase;
	private final JdbcTemplate jdbc;
	private final org.springframework.transaction.support.TransactionTemplate readSnapshot;

	public OrderRepository(TechZoneDatabase techZoneDatabase) {
		_techZoneDatabase = techZoneDatabase;
		jdbc = new JdbcTemplate(techZoneDatabase.dataSource());
		readSnapshot = new org.springframework.transaction.support.TransactionTemplate(
				new org.springframework.jdbc.datasource.DataSourceTransactionManager(techZoneDatabase.dataSource()));
		readSnapshot.setReadOnly(true);
		readSnapshot.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_REPEATABLE_READ);
		readSnapshot.setPropagationBehavior(org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRED);
	}

	public SalesOrder findById(long aOrderId) {
		return findOne(ORDER_SELECT + " where o.order_id = ?", aOrderId);
	}

	/** Lock the order and all of its payment attempts before applying a provider observation. */
	public SalesOrder findByIdForUpdate(long aOrderId) {
		return findOne(true, ORDER_SELECT + " where o.order_id = ? for update of o", aOrderId);
	}

	/** Persist a new order aggregate, including immutable lines and shipping snapshot. */
	public void save(SalesOrder aOrder) {
		if (aOrder.getOrderId() == 0) {
			long orderId = _techZoneDatabase.nextId();
			aOrder.assignIdentity(orderId, "TZ-%012d".formatted(orderId));
		}
		if (aOrder.getItems().isEmpty()) {
			throw new IllegalArgumentException("An order must have at least one item");
		}
		if (aOrder.calculateTotal().compareTo(aOrder.getTotalAmount()) != 0) {
			throw new IllegalArgumentException("Order total does not equal its item and tax total");
		}
		ShippingContact contact = aOrder.getShippingContact();
		if (contact.getShippingContactId() == 0) {
			contact.assignId(_techZoneDatabase.nextId());
		}
		FullName recipient = contact.getRecipientName();
		if (recipient.getFullNameId() == 0) {
			recipient.assignId(_techZoneDatabase.nextId());
		}
		for (OrderItem item : aOrder.getItems()) {
			if (item.getOrderItemId() == 0) {
				item.assignId(_techZoneDatabase.nextId());
			}
		}

		jdbc.update("""
				insert into sales_order(order_id, order_number, customer_id, cart_id, order_status,
				    total_amount, tax_amount, created_at, checkout_request_key, checkout_fingerprint,
				    checkout_payment_method)
				values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
				""", aOrder.getOrderId(), aOrder.getOrderNumber(), aOrder.getCustomer().getCustomerId(),
				aOrder.getCartId(), aOrder.getOrderStatus().name(), aOrder.getTotalAmount(),
				aOrder.getTaxAmount(), UtcJdbc.timestamp(aOrder.getCreatedAt()), aOrder.getCheckoutRequestKey(),
				aOrder.getCheckoutFingerprint(), aOrder.getCheckoutPaymentMethod().name());
		for (OrderItem item : aOrder.getItems()) {
			jdbc.update("""
					insert into order_item(order_item_id, order_id, variant_id, quantity, unit_price,
					    discount_amount, line_total)
					values (?, ?, ?, ?, ?, ?, ?)
					""", item.getOrderItemId(), aOrder.getOrderId(), item.getVariant().getVariantId(),
					item.getQuantity(), item.getUnitPrice(), item.getDiscountAmount(), item.getLineTotal());
		}
		jdbc.update("""
				insert into shipping_contact(shipping_contact_id, order_id, recipient_phone, address_line,
				    ward, district, province_or_city, postal_code, country_code, delivery_instructions)
				values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
				""", contact.getShippingContactId(), aOrder.getOrderId(), contact.getPhoneNumber(),
				contact.getAddressLine(), contact.getWard(), contact.getDistrict(), contact.getProvinceOrCity(),
				contact.getPostalCode(), contact.getCountryCode(), contact.getDeliveryInstructions());
		jdbc.update("""
				insert into full_name(full_name_id, shipping_contact_id, user_id, display_name,
				    family_name, middle_name, given_name)
				values (?, ?, null, ?, ?, ?, ?)
				""", recipient.getFullNameId(), contact.getShippingContactId(), recipient.getDisplayName(),
				recipient.getFamilyName(), recipient.getMiddleName(), recipient.getGivenName());
	}

	public void savePayment(Payment aPayment) {
		if (aPayment.getPaymentId() == 0) {
			aPayment.assignId(_techZoneDatabase.nextId());
		}
		Instant authorizedAt = aPayment instanceof CardPayment card ? card.getAuthorizedAt() : null;
		Instant capturedAt = aPayment instanceof CardPayment card ? card.getCapturedAt() : null;
		String transferReference = aPayment instanceof BankTransferPayment transfer ? transfer.getTransferReference() : null;
		java.math.BigDecimal receivedAmount = aPayment instanceof BankTransferPayment transfer ? transfer.getReceivedAmount() : null;
		Instant matchedAt = aPayment instanceof BankTransferPayment transfer ? transfer.getMatchedAt() : null;
		String walletProvider = aPayment instanceof EWalletPayment wallet ? wallet.getWalletProvider() : null;
		Instant confirmedAt = aPayment instanceof EWalletPayment wallet ? wallet.getConfirmedAt()
				: (aPayment instanceof CodPayment cod ? cod.getCollectedAt() : null);
		jdbc.update("""
				insert into payment(payment_id, order_id, payment_method, amount, payment_status,
				    provider_reference, provider_key, authorized_at, captured_at, transfer_reference,
				    received_amount, matched_at, wallet_provider, confirmed_at)
				values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
				""", aPayment.getPaymentId(), aPayment.getOrder().getOrderId(), aPayment.getPaymentMethod().name(),
				aPayment.getAmount(), aPayment.getPaymentStatus().name(), aPayment.getProviderReference(),
				aPayment.getProviderKey(), timestamp(authorizedAt), timestamp(capturedAt), transferReference,
				receivedAmount, timestamp(matchedAt), walletProvider, timestamp(confirmedAt));
	}

	/** Persist the guarded aggregate outcome. The enclosing application transaction owns the locks. */
	public void savePaymentOutcome(SalesOrder aOrder, Payment aPayment) {
		int orderUpdated = jdbc.update("update sales_order set order_status = ? where order_id = ?",
				aOrder.getOrderStatus().name(), aOrder.getOrderId());
		if (orderUpdated != 1) {
			throw new DataRetrievalFailureException("Order disappeared while applying payment result: "
					+ aOrder.getOrderId());
		}

		Instant authorizedAt = aPayment instanceof CardPayment card ? card.getAuthorizedAt() : null;
		Instant capturedAt = aPayment instanceof CardPayment card ? card.getCapturedAt() : null;
		String transferReference = aPayment instanceof BankTransferPayment transfer ? transfer.getTransferReference() : null;
		java.math.BigDecimal receivedAmount = aPayment instanceof BankTransferPayment transfer ? transfer.getReceivedAmount() : null;
		Instant matchedAt = aPayment instanceof BankTransferPayment transfer ? transfer.getMatchedAt() : null;
		String walletProvider = aPayment instanceof EWalletPayment wallet ? wallet.getWalletProvider() : null;
		Instant confirmedAt = aPayment instanceof EWalletPayment wallet ? wallet.getConfirmedAt()
				: (aPayment instanceof CodPayment cod ? cod.getCollectedAt() : null);
		int paymentUpdated = jdbc.update("""
				update payment
				set payment_status = ?, provider_reference = ?, authorized_at = ?, captured_at = ?,
				    transfer_reference = ?, received_amount = ?, matched_at = ?, wallet_provider = ?, confirmed_at = ?
				where payment_id = ? and order_id = ? and provider_key = ? and payment_method = ?
				""", aPayment.getPaymentStatus().name(), aPayment.getProviderReference(), timestamp(authorizedAt),
				timestamp(capturedAt), transferReference, receivedAmount, timestamp(matchedAt), walletProvider,
				timestamp(confirmedAt), aPayment.getPaymentId(), aOrder.getOrderId(), aPayment.getProviderKey(),
				aPayment.getPaymentMethod().name());
		if (paymentUpdated != 1) {
			throw new DataRetrievalFailureException("Payment attempt disappeared while applying provider result: "
					+ aPayment.getPaymentId());
		}
		if (aOrder.getOrderStatus() == OrderStatus.CONFIRMED) {
			// Same transaction as confirmation: invisible to the dispatcher until commit and absent after rollback.
			jdbc.update("""
					insert into confirmation_notification(order_id,delivery_key,recipient_email,order_number,
					 notification_status,created_at,next_attempt_at)
					select o.order_id,'order-confirmed:'||o.order_id,u.email,o.order_number,'PENDING',?,?
					from sales_order o join app_user u on u.user_id=o.customer_id
					where o.order_id=? and o.order_status='CONFIRMED' on conflict(order_id) do nothing
					""", UtcJdbc.timestamp(Instant.now()), UtcJdbc.timestamp(Instant.now()), aOrder.getOrderId());
		}
	}

	public OrderItem findOrderItem(long aOrderItemId) {
		throw new UnsupportedOperationException();
	}

	public void saveAllocation(UnitAllocation aAllocation) {
		throw new UnsupportedOperationException();
	}

	public Shipment findShipment(long aShipmentId) {
		throw new UnsupportedOperationException();
	}

	public List<Shipment> findShipments(long aOrderId) {
		throw new UnsupportedOperationException();
	}

	public void saveShipment(Shipment aShipment) {
		throw new UnsupportedOperationException();
	}

	public SalesOrder findByCustomerAndRequestKey(long aCustomerId, String aRequestKey) {
		return findOne(ORDER_SELECT + " where o.customer_id = ? and o.checkout_request_key = ?",
				aCustomerId, aRequestKey);
	}

	public SalesOrder findPendingCheckout(long aOrderId) {
		return findOne(ORDER_SELECT + " where o.order_id = ? and o.order_status in ('PENDING_PAYMENT', 'PENDING_REVIEW')",
				aOrderId);
	}

	public boolean hasPendingHeldCheckout(long cartId) {
		Boolean result = jdbc.queryForObject("""
				select exists(
				    select 1 from sales_order o
				    join order_item oi on oi.order_id = o.order_id
				    join stock_reservation r on r.order_item_id = oi.order_item_id
				    where o.cart_id = ? and o.order_status in ('PENDING_PAYMENT', 'PENDING_REVIEW')
				      and r.reservation_status = 'HELD' and r.quantity > r.consumed_quantity
				)
				""", Boolean.class, cartId);
		return Boolean.TRUE.equals(result);
	}

	/**
	 * Call while holding the shopping_cart row lock. Exactly one returned ID owns CHECKOUT_PENDING;
	 * zero or multiple IDs make automatic cart mutation unsafe.
	 */
	public List<Long> findPendingHeldCheckoutOrderIds(long cartId) {
		return jdbc.queryForList("""
				select distinct o.order_id
				from sales_order o
				join order_item oi on oi.order_id = o.order_id
				join stock_reservation r on r.order_item_id = oi.order_item_id
				where o.cart_id = ? and o.order_status in ('PENDING_PAYMENT', 'PENDING_REVIEW')
				  and r.reservation_status = 'HELD' and r.quantity > r.consumed_quantity
				order by o.order_id
				""", Long.class, cartId);
	}

	public SalesOrder findNextPendingCheckout(long aAfterOrderId) {
		Long id = findNextPendingCheckoutId(aAfterOrderId);
		return id == null ? null : findById(id);
	}

	/** Scan IDs without hydrating possibly malformed historical aggregates; isolate failures per order. */
	public Long findNextPendingCheckoutId(long aAfterOrderId) {
		List<Long> ids = jdbc.queryForList("""
				select order_id from sales_order
				where order_id > ? and order_status in ('PENDING_PAYMENT', 'PENDING_REVIEW')
				order by order_id limit 1
				""", Long.class, aAfterOrderId);
		return ids.isEmpty() ? null : ids.getFirst();
	}

	/**
	 * Hold a PostgreSQL session advisory lock across lookup and an optional retry. This coordinates
	 * workers without keeping a database write transaction open during provider I/O.
	 */
	public ReconciliationLock tryAcquireReconciliationLock(long orderId) {
		if (orderId <= 0) {
			throw new IllegalArgumentException("orderId must be positive");
		}
		long lockKey = RECONCILIATION_LOCK_NAMESPACE ^ orderId;
		Connection connection = _techZoneDatabase.openConnection();
		try (PreparedStatement statement = connection.prepareStatement("select pg_try_advisory_lock(?)")) {
			statement.setLong(1, lockKey);
			try (ResultSet resultSet = statement.executeQuery()) {
				if (!resultSet.next() || !resultSet.getBoolean(1)) {
					connection.close();
					return null;
				}
			}
			return new ReconciliationLock(connection, lockKey);
		} catch (SQLException exception) {
			try {
				connection.close();
			} catch (SQLException closeFailure) {
				exception.addSuppressed(closeFailure);
			}
			throw new DataAccessResourceFailureException(
					"Could not acquire reconciliation lock for order " + orderId, exception);
		}
	}

	public void appendGatewayResult(long aPaymentId, GatewayPaymentResult aResult) {
		if (aPaymentId <= 0) {
			throw new IllegalArgumentException("paymentId must be positive");
		}
		java.util.Objects.requireNonNull(aResult, "result");
		jdbc.update("""
				insert into gateway_payment_result(result_id, payment_id, gateway_state, payment_method,
				    provider_reference, confirmed_amount, observed_at, transfer_reference, wallet_provider)
				values (?, ?, ?, ?, ?, ?, ?, ?, ?)
				""", _techZoneDatabase.nextId(), aPaymentId, aResult.getState().name(),
				aResult.getMethod().name(), aResult.getProviderReference(), aResult.getConfirmedAmount(),
				timestamp(aResult.getObservedAt()), aResult.getTransferReference(), aResult.getWalletProvider());
	}

	private SalesOrder findOne(String sql, Object... arguments) {
		// All nonlocking aggregate loads use one short snapshot; writer loads retain their existing locks/transaction.
		return readSnapshot.execute(status -> findOne(false, sql, arguments));
	}

	private SalesOrder findOne(boolean lockPayments, String sql, Object... arguments) {
		List<OrderRow> rows = jdbc.query(sql, this::mapOrderRow, arguments);
		if (rows.isEmpty()) {
			return null;
		}
		OrderRow row = rows.getFirst();
		ShippingContact contact = loadShippingContact(row.orderId());
		if (contact == null) {
			throw new DataIntegrityViolationException("Order " + row.orderId() + " has no shipping snapshot");
		}
		SalesOrder order = new SalesOrder(row.orderId(), row.orderNumber(), row.status(), row.totalAmount(),
				row.taxAmount(), row.createdAt(), row.cartId(), row.requestKey(), row.fingerprint(), row.method(),
				row.customer(), contact);
		order.replaceItems(jdbc.query(ITEM_SELECT, (resultSet, rowNumber) -> mapItem(resultSet, order), row.orderId()));
		String paymentSql = "select * from payment where order_id = ? order by payment_id"
				+ (lockPayments ? " for update" : "");
		order.replacePayments(jdbc.query(paymentSql,
				(resultSet, rowNumber) -> mapPayment(resultSet, order), row.orderId()));
		return order;
	}

	private OrderRow mapOrderRow(ResultSet resultSet, int rowNumber) throws SQLException {
		Customer customer = new Customer(resultSet.getLong("customer_id"), resultSet.getString("email"),
				resultSet.getString("phone_number"), instant(resultSet, "user_created_at"),
				instant(resultSet, "user_updated_at"));
		return new OrderRow(resultSet.getLong("order_id"), resultSet.getString("order_number"),
				OrderStatus.valueOf(resultSet.getString("order_status")), resultSet.getBigDecimal("total_amount"),
				resultSet.getBigDecimal("tax_amount"), instant(resultSet, "created_at"), resultSet.getLong("cart_id"),
				resultSet.getString("checkout_request_key"), resultSet.getString("checkout_fingerprint"),
				PaymentMethod.valueOf(resultSet.getString("checkout_payment_method")), customer);
	}

	private ShippingContact loadShippingContact(long orderId) {
		List<ShippingContact> contacts = jdbc.query("""
				select sc.shipping_contact_id, sc.recipient_phone, sc.address_line, sc.ward, sc.district,
				       sc.province_or_city, sc.postal_code, sc.country_code, sc.delivery_instructions,
				       fn.full_name_id, fn.display_name, fn.family_name, fn.middle_name, fn.given_name
				from shipping_contact sc join full_name fn on fn.shipping_contact_id = sc.shipping_contact_id
				where sc.order_id = ?
				""", (resultSet, rowNumber) -> {
			FullName name = new FullName(resultSet.getLong("full_name_id"), resultSet.getString("display_name"),
					resultSet.getString("family_name"), resultSet.getString("middle_name"),
					resultSet.getString("given_name"));
			return new ShippingContact(resultSet.getLong("shipping_contact_id"), resultSet.getString("recipient_phone"),
					resultSet.getString("address_line"), resultSet.getString("ward"), resultSet.getString("district"),
					resultSet.getString("province_or_city"), resultSet.getString("postal_code"),
					resultSet.getString("country_code"), resultSet.getString("delivery_instructions"), name);
		}, orderId);
		return contacts.isEmpty() ? null : contacts.getFirst();
	}

	private OrderItem mapItem(ResultSet resultSet, SalesOrder order) throws SQLException {
		Product product = mapProduct(resultSet);
		ProductVariant variant = new ProductVariant(resultSet.getLong("variant_id"), resultSet.getString("sku"),
				resultSet.getString("variant_name"), resultSet.getBigDecimal("price"),
				resultSet.getBigDecimal("sale_price"), resultSet.getInt("warranty_months"), product);
		OrderItem item = new OrderItem(resultSet.getLong("order_item_id"), resultSet.getInt("quantity"),
				resultSet.getBigDecimal("unit_price"), resultSet.getBigDecimal("discount_amount"), order, variant);
		if (item.getLineTotal().compareTo(resultSet.getBigDecimal("line_total")) != 0) {
			throw new DataIntegrityViolationException("Stored line total is inconsistent for item " + item.getOrderItemId());
		}
		return item;
	}

	private Product mapProduct(ResultSet resultSet) throws SQLException {
		return ProductJdbcMapper.map(resultSet);
	}
	private Payment mapPayment(ResultSet resultSet, SalesOrder order) throws SQLException {
		long id = resultSet.getLong("payment_id");
		String reference = resultSet.getString("provider_reference");
		java.math.BigDecimal amount = resultSet.getBigDecimal("amount");
		PaymentStatus status = PaymentStatus.valueOf(resultSet.getString("payment_status"));
		String key = resultSet.getString("provider_key");
		return switch (PaymentMethod.valueOf(resultSet.getString("payment_method"))) {
			case CARD -> new CardPayment(id, reference, amount, status, key,
					instant(resultSet, "authorized_at"), instant(resultSet, "captured_at"), order);
			case BANK_TRANSFER -> new BankTransferPayment(id, reference, amount, status, key,
					resultSet.getString("transfer_reference"), resultSet.getBigDecimal("received_amount"),
					instant(resultSet, "matched_at"), order);
			case E_WALLET -> new EWalletPayment(id, reference, amount, status, key,
					resultSet.getString("wallet_provider"), instant(resultSet, "confirmed_at"), order);
			case COD -> new CodPayment(id, reference, amount, status, key,
					instant(resultSet, "confirmed_at"), order);
		};
	}

	private static java.time.LocalDateTime timestamp(Instant value) {
		return value == null ? null : UtcJdbc.timestamp(value);
	}

	private static Instant instant(ResultSet resultSet, String column) throws SQLException {
		Timestamp value = UtcJdbc.getTimestamp(resultSet, column);
		return value == null ? null : value.toInstant();
	}

	private record OrderRow(long orderId, String orderNumber, OrderStatus status,
			java.math.BigDecimal totalAmount, java.math.BigDecimal taxAmount, Instant createdAt, long cartId,
			String requestKey, String fingerprint, PaymentMethod method, Customer customer) {
	}

	public static final class ReconciliationLock implements AutoCloseable {
		private Connection connection;
		private final long lockKey;

		private ReconciliationLock(Connection connection, long lockKey) {
			this.connection = connection;
			this.lockKey = lockKey;
		}

		@Override
		public synchronized void close() {
			if (connection == null) {
				return;
			}
			Connection heldConnection = connection;
			connection = null;
			SQLException failure = null;
			try (PreparedStatement statement = heldConnection.prepareStatement("select pg_advisory_unlock(?)")) {
				statement.setLong(1, lockKey);
				statement.executeQuery().close();
			} catch (SQLException exception) {
				failure = exception;
			} finally {
				try {
					heldConnection.close();
				} catch (SQLException closeFailure) {
					if (failure == null) {
						failure = closeFailure;
					} else {
						failure.addSuppressed(closeFailure);
					}
				}
			}
			if (failure != null) {
				throw new DataAccessResourceFailureException("Could not release reconciliation lock", failure);
			}
		}
	}
}
