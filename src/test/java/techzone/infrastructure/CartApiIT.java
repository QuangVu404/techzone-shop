package techzone.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.techzone.bootstrap.TechZoneApplication;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import techzone.application.service.CartAccessDeniedException;
import techzone.application.service.CartUseCase;
import techzone.domain.cart.ShoppingCart;

@SpringBootTest(classes = TechZoneApplication.class, webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class CartApiIT {
	private static final String SUBJECT_HEADER = "X-TechZone-Test-Subject";
	private static final String ACTIVE_SUBJECT = "demo-customer-active";

	@Autowired
	private MockMvc mockMvc;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private CartUseCase cartUseCase;

	@Autowired
	private CustomerRepository customerRepository;

	@Test
	void rejectsAnonymousAndNonActiveAccountButMapsActiveSubject() throws Exception {
		mockMvc.perform(get("/api/cart"))
				.andExpect(status().isUnauthorized());

		mockMvc.perform(get("/api/cart").header(SUBJECT_HEADER, "demo-customer-suspended"))
				.andExpect(status().isForbidden())
				.andExpect(jsonPath("$.detail").value("Authenticated subject is not an ACTIVE customer"));

		assertThat(customerRepository.findByAuthSubject(ACTIVE_SUBJECT).getCustomerId()).isEqualTo(1001L);
		assertThat(customerRepository.findByAuthSubject("demo-customer-suspended")).isNull();
	}

	@Test
	void returnsTheSamePersistedCartAfterLoginAgain() throws Exception {
		mockMvc.perform(get("/api/cart").header(SUBJECT_HEADER, ACTIVE_SUBJECT))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.cartId").value(1301))
				.andExpect(jsonPath("$.status").value("OPEN"))
				.andExpect(jsonPath("$.items[0].variantId").value(3001))
				.andExpect(jsonPath("$.subtotal").value(23990000.00));

		mockMvc.perform(get("/api/cart").header(SUBJECT_HEADER, ACTIVE_SUBJECT))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.cartId").value(1301));
	}

	@Test
	void keepsOneLineForRepeatedSkuAndPersistsUpdatedSubtotal() throws Exception {
		mockMvc.perform(post("/api/cart/items")
					.header(SUBJECT_HEADER, ACTIVE_SUBJECT)
					.contentType(MediaType.APPLICATION_JSON)
					.content("{\"variantId\":3004,\"quantity\":2}"))
				.andExpect(status().isOk());

		mockMvc.perform(post("/api/cart/items")
					.header(SUBJECT_HEADER, ACTIVE_SUBJECT)
					.contentType(MediaType.APPLICATION_JSON)
					.content("{\"variantId\":3004,\"quantity\":1}"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.items[?(@.variantId == 3004)].quantity").value(3));

		Integer lines = jdbc.queryForObject(
				"select count(*) from cart_item where cart_id = 1301 and variant_id = 3004", Integer.class);
		assertThat(lines).isEqualTo(1);

		mockMvc.perform(patch("/api/cart/items/3004")
					.header(SUBJECT_HEADER, ACTIVE_SUBJECT)
					.contentType(MediaType.APPLICATION_JSON)
					.content("{\"quantity\":4}"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.items[?(@.variantId == 3004)].quantity").value(4));

		mockMvc.perform(delete("/api/cart/items/3004").header(SUBJECT_HEADER, ACTIVE_SUBJECT))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.items[?(@.variantId == 3004)]").isEmpty());
	}

	@Test
	void rejectsInvalidQuantityInactiveSkuAndInsufficientStock() throws Exception {
		mockMvc.perform(post("/api/cart/items")
					.header(SUBJECT_HEADER, ACTIVE_SUBJECT)
					.contentType(MediaType.APPLICATION_JSON)
					.content("{\"variantId\":3004,\"quantity\":0}"))
				.andExpect(status().isBadRequest());

		mockMvc.perform(post("/api/cart/items")
					.header(SUBJECT_HEADER, ACTIVE_SUBJECT)
					.contentType(MediaType.APPLICATION_JSON)
					.content("{\"variantId\":3007,\"quantity\":1}"))
				.andExpect(status().isNotFound());

		mockMvc.perform(post("/api/cart/items")
					.header(SUBJECT_HEADER, ACTIVE_SUBJECT)
					.contentType(MediaType.APPLICATION_JSON)
					.content("{\"variantId\":3005,\"quantity\":1}"))
				.andExpect(status().isConflict())
				.andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("sellable quantity 0")));

		mockMvc.perform(post("/api/cart/items")
					.header(SUBJECT_HEADER, ACTIVE_SUBJECT)
					.contentType(MediaType.APPLICATION_JSON)
					.content("{\"variantId\":3004,\"quantity\":1}"))
				.andExpect(status().isOk());

		mockMvc.perform(patch("/api/cart/items/3004")
					.header(SUBJECT_HEADER, ACTIVE_SUBJECT)
					.contentType(MediaType.APPLICATION_JSON)
					.content("{\"quantity\":6}"))
				.andExpect(status().isConflict())
				.andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("sellable quantity 5")));
	}

	@Test
	void keepsCheckoutPendingCartReadableAndRejectsPatchOrDelete() throws Exception {
		jdbc.update("update shopping_cart set cart_status = 'CHECKOUT_PENDING' where cart_id = 1301");

		mockMvc.perform(get("/api/cart").header(SUBJECT_HEADER, ACTIVE_SUBJECT))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.status").value("CHECKOUT_PENDING"));

		mockMvc.perform(patch("/api/cart/items/3001")
					.header(SUBJECT_HEADER, ACTIVE_SUBJECT)
					.contentType(MediaType.APPLICATION_JSON)
					.content("{\"quantity\":2}"))
				.andExpect(status().isConflict());

		mockMvc.perform(delete("/api/cart/items/3001").header(SUBJECT_HEADER, ACTIVE_SUBJECT))
				.andExpect(status().isConflict());

		Integer quantity = jdbc.queryForObject(
				"select quantity from cart_item where cart_id = 1301 and variant_id = 3001", Integer.class);
		assertThat(quantity).isEqualTo(1);
	}

	@Test
	void checksOwnershipInsideTheUseCase() {
		assertThatThrownBy(() -> cartUseCase.getCart(1001L, 1302L))
				.isInstanceOf(CartAccessDeniedException.class);
		assertThatThrownBy(() -> cartUseCase.addItem(1001L, 1302L, 3004L, 1))
				.isInstanceOf(CartAccessDeniedException.class);
	}

	@Test
	@Transactional(propagation = Propagation.NOT_SUPPORTED)
	void concurrentFirstUseConvergesToOneCart() throws Exception {
		long customerId = 19001L;
		String subject = "concurrent-cart-customer";
		cleanupCustomer(customerId);
		Instant now = Instant.parse("2026-01-10T01:00:00Z");
		jdbc.update("insert into app_user(user_id, email, created_at, updated_at) values (?, ?, ?, ?)",
				customerId, "concurrent@example.test", Timestamp.from(now), Timestamp.from(now));
		jdbc.update("insert into customer(customer_id) values (?)", customerId);
		jdbc.update("insert into user_account(user_id, auth_subject, account_status) values (?, ?, 'ACTIVE')",
				customerId, subject);

		ExecutorService executor = Executors.newFixedThreadPool(2);
		CountDownLatch start = new CountDownLatch(1);
		try {
			List<Future<Long>> futures = List.of(
					executor.submit(() -> { start.await(); return cartUseCase.getCurrentCart(customerId).getCartId(); }),
					executor.submit(() -> { start.await(); return cartUseCase.getCurrentCart(customerId).getCartId(); }));
			start.countDown();
			long first = futures.get(0).get(10, TimeUnit.SECONDS);
			long second = futures.get(1).get(10, TimeUnit.SECONDS);

			assertThat(first).isEqualTo(second);
			assertThat(jdbc.queryForObject("select count(*) from shopping_cart where customer_id = ?",
					Integer.class, customerId)).isEqualTo(1);
		} finally {
			executor.shutdownNow();
			cleanupCustomer(customerId);
		}
	}

	private void cleanupCustomer(long customerId) {
		jdbc.update("delete from cart_item where cart_id in (select cart_id from shopping_cart where customer_id = ?)",
				customerId);
		jdbc.update("delete from shopping_cart where customer_id = ?", customerId);
		jdbc.update("delete from user_account_role where user_id = ?", customerId);
		jdbc.update("delete from user_account where user_id = ?", customerId);
		jdbc.update("delete from customer where customer_id = ?", customerId);
		jdbc.update("delete from app_user where user_id = ?", customerId);
	}
}
