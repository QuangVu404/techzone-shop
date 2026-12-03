package techzone.infrastructure;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.dao.DataRetrievalFailureException;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import techzone.domain.cart.CartItem;
import techzone.domain.cart.CartStatus;
import techzone.domain.cart.ShoppingCart;
import techzone.domain.catalog.Product;
import techzone.domain.catalog.ProductVariant;
import techzone.domain.customer.Customer;

@Repository
public class CartRepository {
	private static final String CART_SELECT = """
			select c.cart_id, c.session_key, c.cart_status, c.created_at, c.updated_at,
			       u.user_id, u.email, u.phone_number, u.created_at as user_created_at,
			       u.updated_at as user_updated_at
			from shopping_cart c
			join customer customer_row on customer_row.customer_id = c.customer_id
			join app_user u on u.user_id = customer_row.customer_id
			""";

	private static final String ITEM_SELECT = """
			select ci.cart_item_id, ci.quantity, ci.unit_price_snapshot, ci.added_at,
			       v.variant_id, v.sku, v.variant_name, v.price, v.sale_price, v.warranty_months,
			       p.product_id, p.product_name, p.brand_name, p.category, p.description, p.image_url, p.is_active,
			       """ + ProductJdbcMapper.columns("computer", "smartphone", "peripheral", "accessory") + """
			       case when computer.product_id is not null then 'COMPUTER'
			            when smartphone.product_id is not null then 'SMARTPHONE'
			            when peripheral.product_id is not null then 'PERIPHERAL'
			            when accessory.product_id is not null then 'MOBILE_ACCESSORY' end as product_type
			from cart_item ci
			join product_variant v on v.variant_id = ci.variant_id
			join product p on p.product_id = v.product_id
			left join computer on computer.product_id = p.product_id
			left join smartphone on smartphone.product_id = p.product_id
			left join peripheral on peripheral.product_id = p.product_id
			left join mobile_accessory accessory on accessory.product_id = p.product_id
			where ci.cart_id = :cartId
			order by ci.added_at, ci.cart_item_id
			""";

	private final TechZoneDatabase _techZoneDatabase;
	private final NamedParameterJdbcTemplate jdbc;
	private final String itemSelect;

	public CartRepository(TechZoneDatabase techZoneDatabase, CatalogApprovalPolicy approvalPolicy) {
		_techZoneDatabase = techZoneDatabase;
		jdbc = new NamedParameterJdbcTemplate(techZoneDatabase.dataSource());
		itemSelect = ITEM_SELECT.replace("p.is_active,", "(p.is_active and "
				+ approvalPolicy.eligibilitySql("v") + ") as is_active,");
	}

	public ShoppingCart findById(long aCartId) {
		return findOne(CART_SELECT + " where c.cart_id = :cartId", Map.of("cartId", aCartId), false);
	}

	/** UC03 and checkout use this same row lock before deciding whether a cart may change. */
	public ShoppingCart findByIdForUpdate(long aCartId) {
		return findOne(CART_SELECT + " where c.cart_id = :cartId for update of c",
				Map.of("cartId", aCartId), true);
	}

	public ShoppingCart findByCustomerId(long aCustomerId) {
		return findOne(CART_SELECT + " where c.customer_id = :customerId",
				Map.of("customerId", aCustomerId), false);
	}

	/**
	 * Converge concurrent first use through shopping_cart.customer_id UNIQUE.
	 */
	public ShoppingCart findOrCreateByCustomerId(long customerId, Instant at) {
		ShoppingCart existing = findByCustomerId(customerId);
		if (existing != null) {
			return existing;
		}
		long cartId = _techZoneDatabase.nextId();
		jdbc.update("""
				insert into shopping_cart(cart_id, customer_id, cart_status, session_key, created_at, updated_at)
				values (:cartId, :customerId, 'OPEN', null, :createdAt, :updatedAt)
				on conflict (customer_id) do nothing
				""", new MapSqlParameterSource()
				.addValue("cartId", cartId)
				.addValue("customerId", customerId)
				.addValue("createdAt", UtcJdbc.timestamp(at))
				.addValue("updatedAt", UtcJdbc.timestamp(at)));
		ShoppingCart cart = findByCustomerId(customerId);
		if (cart == null) {
			throw new DataRetrievalFailureException("Cart creation did not yield a cart for customer " + customerId);
		}
		return cart;
	}

	public void save(ShoppingCart aCart) {
		int updated = jdbc.update("""
				update shopping_cart
				set cart_status = :status, session_key = :sessionKey, updated_at = :updatedAt
				where cart_id = :cartId and customer_id = :customerId
				""", new MapSqlParameterSource()
				.addValue("status", aCart.getCartStatus().name())
				.addValue("sessionKey", aCart.getSessionKey())
				.addValue("updatedAt", UtcJdbc.timestamp(aCart.getUpdatedAt()))
				.addValue("cartId", aCart.getCartId())
				.addValue("customerId", aCart.getCustomer().getCustomerId()));
		if (updated != 1) {
			throw new DataRetrievalFailureException("Owned cart disappeared while saving: " + aCart.getCartId());
		}

		List<Long> retainedVariantIds = new ArrayList<>();
		for (CartItem item : aCart.getItems()) {
			long variantId = item.getVariant().getVariantId();
			retainedVariantIds.add(variantId);
			jdbc.update("""
					insert into cart_item(cart_item_id, quantity, unit_price_snapshot, added_at, cart_id, variant_id)
					values (:itemId, :quantity, :unitPrice, :addedAt, :cartId, :variantId)
					on conflict (cart_id, variant_id) do update
					set quantity = excluded.quantity, unit_price_snapshot = excluded.unit_price_snapshot
					""", new MapSqlParameterSource()
					.addValue("itemId", item.getId() > 0 ? item.getId() : _techZoneDatabase.nextId())
					.addValue("quantity", item.getQuantity())
					.addValue("unitPrice", item.getUnitPriceSnapshot())
					.addValue("addedAt", UtcJdbc.timestamp(item.getAddedAt()))
					.addValue("cartId", aCart.getCartId())
					.addValue("variantId", variantId));
		}
		if (retainedVariantIds.isEmpty()) {
			jdbc.update("delete from cart_item where cart_id = :cartId", Map.of("cartId", aCart.getCartId()));
		} else {
			jdbc.update("delete from cart_item where cart_id = :cartId and variant_id not in (:variantIds)",
					Map.of("cartId", aCart.getCartId(), "variantIds", retainedVariantIds));
		}
	}

	private ShoppingCart findOne(String sql, Map<String, ?> parameters, boolean lockItems) {
		List<ShoppingCart> carts = jdbc.query(sql, parameters, this::mapCart);
		if (carts.isEmpty()) {
			return null;
		}
		ShoppingCart cart = carts.getFirst();
		String itemSql = lockItems ? itemSelect + " for update of ci, v, p" : itemSelect;
		List<CartItem> items = jdbc.query(itemSql, Map.of("cartId", cart.getCartId()),
				(resultSet, rowNumber) -> mapItem(resultSet, cart));
		cart.replaceItems(items);
		return cart;
	}

	private ShoppingCart mapCart(ResultSet resultSet, int rowNumber) throws SQLException {
		Customer customer = new Customer(resultSet.getLong("user_id"), resultSet.getString("email"),
				resultSet.getString("phone_number"), instant(resultSet, "user_created_at"),
				instant(resultSet, "user_updated_at"));
		return new ShoppingCart(resultSet.getLong("cart_id"), resultSet.getString("session_key"),
				CartStatus.valueOf(resultSet.getString("cart_status")), instant(resultSet, "created_at"),
				instant(resultSet, "updated_at"), customer);
	}

	private CartItem mapItem(ResultSet resultSet, ShoppingCart cart) throws SQLException {
		Product product = mapProduct(resultSet);
		ProductVariant variant = new ProductVariant(resultSet.getLong("variant_id"), resultSet.getString("sku"),
				resultSet.getString("variant_name"), resultSet.getBigDecimal("price"),
				resultSet.getBigDecimal("sale_price"), resultSet.getInt("warranty_months"), product);
		return new CartItem(resultSet.getLong("cart_item_id"), resultSet.getInt("quantity"),
				resultSet.getBigDecimal("unit_price_snapshot"), instant(resultSet, "added_at"), cart, variant);
	}

	private Product mapProduct(ResultSet resultSet) throws SQLException {
		return ProductJdbcMapper.map(resultSet);
	}
	private static Instant instant(ResultSet resultSet, String column) throws SQLException {
		Timestamp timestamp = UtcJdbc.getTimestamp(resultSet, column);
		return timestamp == null ? null : timestamp.toInstant();
	}
}
