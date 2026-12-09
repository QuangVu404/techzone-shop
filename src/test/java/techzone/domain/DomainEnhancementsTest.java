package techzone.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import techzone.domain.cart.CartStatus;
import techzone.domain.cart.ShoppingCart;
import techzone.domain.catalog.Computer;
import techzone.domain.catalog.MobileAccessory;
import techzone.domain.catalog.Peripheral;
import techzone.domain.catalog.Product;
import techzone.domain.catalog.ProductVariant;
import techzone.domain.catalog.Smartphone;
import techzone.domain.customer.Address;
import techzone.domain.customer.Customer;
import techzone.domain.customer.FullName;
import techzone.domain.customer.Staff;
import techzone.domain.order.CodPayment;
import techzone.domain.order.OrderStatus;
import techzone.domain.order.PaymentMethod;
import techzone.domain.order.PaymentStatus;
import techzone.domain.order.SalesOrder;
import techzone.domain.order.ShippingContact;

class DomainEnhancementsTest {
	private static final Instant NOW = Instant.parse("2026-01-10T01:00:00Z");

	@Test
	void shoppingCartHelpersReportEmptyTotalQuantityAndVariantPresence() {
		Customer customer = new Customer(1L, "buyer@example.com", null, NOW, NOW);
		ShoppingCart cart = new ShoppingCart(10L, "s-1", CartStatus.OPEN, NOW, NOW, customer);
		Product product = new Computer(1L, "Laptop", "Tech", "Computer", null, null, true);
		ProductVariant v1 = new ProductVariant(101L, "SKU-1", "Base", new BigDecimal("100"), null, 12, product);
		ProductVariant v2 = new ProductVariant(102L, "SKU-2", "Pro", new BigDecimal("200"), null, 12, product);

		assertThat(cart.isEmpty()).isTrue();
		assertThat(cart.getTotalQuantity()).isZero();
		assertThat(cart.containsVariant(101L)).isFalse();

		cart.addItem(v1, 2, NOW);
		cart.addItem(v2, 3, NOW);

		assertThat(cart.isEmpty()).isFalse();
		assertThat(cart.getTotalQuantity()).isEqualTo(5);
		assertThat(cart.containsVariant(101L)).isTrue();
		assertThat(cart.containsVariant(999L)).isFalse();
	}

	@Test
	void customerAddressBookSupportsAddUpdateDefaultAndRemove() {
		Customer customer = new Customer(1L, "buyer@example.com", "0900000001", NOW, NOW);

		long firstId = customer.addAddress(new Address(0L, "Home", "123 Le Loi", "Ben Nghe",
				"District 1", "Ho Chi Minh", "700000", "VN", true, null));
		long secondId = customer.addAddress(new Address(0L, "Office", "456 Nguyen Hue", "Ben Nghe",
				"District 1", "Ho Chi Minh", "700000", "VN", false, null));

		assertThat(customer.getAddresses()).hasSize(2);
		assertThat(customer.getDefaultAddress()).isNotNull();
		assertThat(customer.getDefaultAddress().getAddressId()).isEqualTo(firstId);

		customer.setDefaultAddress(secondId);
		assertThat(customer.getDefaultAddress().getAddressId()).isEqualTo(secondId);

		customer.updateAddress(secondId, new Address(0L, "HQ", "789 Dong Khoi", "Ben Nghe",
				"District 1", "Ho Chi Minh", "700000", "VN", false, null));
		assertThat(customer.getDefaultAddress().getAddressId()).isEqualTo(secondId);
		assertThat(customer.getDefaultAddress().getLabel()).isEqualTo("HQ");
		assertThat(customer.getDefaultAddress().getAddressLine()).isEqualTo("789 Dong Khoi");

		customer.removeAddress(firstId);
		assertThat(customer.getAddresses()).hasSize(1);
		assertThatThrownBy(() -> customer.removeAddress(999L))
				.isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void staffExposesEmployeeCodeAndId() {
		Staff staff = new Staff(7L, "staff@techzone.local", "0900000002", NOW, NOW, "EMP-007");
		assertThat(staff.getStaffId()).isEqualTo(7L);
		assertThat(staff.getEmployeeCode()).isEqualTo("EMP-007");
		assertThatThrownBy(() -> new Staff(8L, "s@techzone.local", null, NOW, NOW, "  "))
				.isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void productSubclassesFormatPolymorphicSubtypeSummaries() {
		Product computer = new Computer(1L, "MacBook", "Apple", "Computer", null, null, true,
				"Laptop", "Ultrabook", true);
		Product smartphone = new Smartphone(2L, "iPhone", "Apple", "Smartphone", null, null, true,
				"iOS", "Bar", List.of("Face ID"), "IP68");
		Product peripheral = new Peripheral(3L, "Mouse", "Logitech", "Peripheral", null, null, true,
				"Mouse", List.of("USB-C", "Bluetooth"));
		Product accessory = new MobileAccessory(4L, "Case", "Spigen", "MobileAccessory", null, null, true,
				"Case", List.of("TPU", "Polycarbonate"));

		assertThat(computer.getSubtypeSummary()).isEqualTo("Laptop / Ultrabook / Workstation");
		assertThat(smartphone.getSubtypeSummary()).isEqualTo("iOS / Bar / IP68");
		assertThat(peripheral.getSubtypeSummary()).isEqualTo("Mouse / USB-C, Bluetooth");
		assertThat(accessory.getSubtypeSummary()).isEqualTo("Case / TPU, Polycarbonate");
	}

	@Test
	void codPaymentTracksCollectionAndConfirmability() {
		Customer customer = new Customer(1L, "buyer@example.com", null, NOW, NOW);
		ShippingContact shipping = new ShippingContact(1L, "0900000001", "123 Le Loi",
				null, null, null, null, "VN", null,
				new FullName(1L, "Buyer", null, null, null));
		SalesOrder order = new SalesOrder(100L, "ORD-100", OrderStatus.PENDING_PAYMENT,
				new BigDecimal("500"), BigDecimal.ZERO, NOW, 10L, "req-1", "fp-1", PaymentMethod.COD,
				customer, shipping);

		CodPayment payment = new CodPayment(50L, null, new BigDecimal("500"),
				PaymentStatus.PENDING, "cod-key-1", null, order);
		assertThat(payment.getPaymentMethod()).isEqualTo(PaymentMethod.COD);
		assertThat(payment.canConfirmOrder()).isFalse();

		payment.recordCollection("cod-ref-50", NOW.plusSeconds(60));
		assertThat(payment.getPaymentStatus()).isEqualTo(PaymentStatus.CONFIRMED);
		assertThat(payment.getCollectedAt()).isEqualTo(NOW.plusSeconds(60));
		assertThat(payment.canConfirmOrder()).isTrue();
	}
}
