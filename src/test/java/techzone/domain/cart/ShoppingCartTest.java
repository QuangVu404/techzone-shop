package techzone.domain.cart;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import techzone.domain.catalog.Computer;
import techzone.domain.catalog.Product;
import techzone.domain.catalog.ProductVariant;
import techzone.domain.customer.Customer;

class ShoppingCartTest {
	private static final Instant NOW = Instant.parse("2026-01-10T01:00:00Z");

	@Test
	void keepsOneLinePerSkuAndCalculatesSubtotal() {
		ShoppingCart cart = cart(CartStatus.OPEN);
		ProductVariant variant = variant();

		cart.addItem(variant, 1, NOW);
		cart.addItem(variant, 2, NOW.plusSeconds(1));

		assertThat(cart.getItems()).hasSize(1);
		assertThat(cart.getItems().getFirst().getQuantity()).isEqualTo(3);
		assertThat(cart.calculateSubtotal()).isEqualByComparingTo("300");
	}

	@Test
	void checkoutPendingCartStaysReadableButRejectsMutation() {
		ShoppingCart cart = cart(CartStatus.CHECKOUT_PENDING);

		assertThat(cart.calculateSubtotal()).isEqualByComparingTo(BigDecimal.ZERO);
		assertThatThrownBy(() -> cart.addItem(variant(), 1, NOW))
				.isInstanceOf(IllegalStateException.class)
				.hasMessageContaining("locked");
	}

	private static ShoppingCart cart(CartStatus status) {
		Customer customer = new Customer(1, "cart@example.test", null, NOW, NOW);
		return new ShoppingCart(2, null, status, NOW, NOW, customer);
	}

	private static ProductVariant variant() {
		Product product = new Computer(3, "Atlas", "TechZone", "Computer", null, null, true);
		return new ProductVariant(4, "SKU-4", "Variant", BigDecimal.valueOf(100), null, 12, product);
	}
}
