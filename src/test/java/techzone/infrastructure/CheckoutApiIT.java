package techzone.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.techzone.bootstrap.TechZoneApplication;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import techzone.application.service.CheckoutConflictException;
import techzone.application.service.CheckoutResult;
import techzone.application.service.CheckoutUseCase;
import techzone.domain.customer.FullName;
import techzone.domain.order.GatewayPaymentResult;
import techzone.domain.order.GatewayPaymentState;
import techzone.domain.order.PaymentMethod;
import techzone.domain.order.ShippingContact;

@SpringBootTest(classes = TechZoneApplication.class, webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(CheckoutApiIT.FakeGatewayConfiguration.class)
class CheckoutApiIT {
	@Test void unicodeBlankRequiredFieldsAndNonAsciiCountryCreateNoCheckoutData() throws Exception {
		Fixture owner=fixture(Map.of(3003L,1));
		for(String blank:List.of("\u00a0","\u0085\u202f","\ufeff")) for(String field:List.of("displayName","phoneNumber","addressLine")) {
			var request=objectMapper.readTree(body("Buyer","Address",PaymentMethod.CARD,owner.total()));
			((com.fasterxml.jackson.databind.node.ObjectNode)request.get(field.equals("displayName")?"recipientName":"shippingContact")).put(field,blank);
			mockMvc.perform(post("/api/checkout").header(SUBJECT_HEADER,owner.subject()).header("Idempotency-Key",UUID.randomUUID().toString())
				.contentType(MediaType.APPLICATION_JSON).content(request.toString())).andExpect(status().isBadRequest());
		}
		for(String country:List.of("12","éN","ıN","ß")) {
			var request=objectMapper.readTree(body("Buyer","Address",PaymentMethod.CARD,owner.total()));
			((com.fasterxml.jackson.databind.node.ObjectNode)request.get("shippingContact")).put("countryCode",country);
			mockMvc.perform(post("/api/checkout").header(SUBJECT_HEADER,owner.subject()).header("Idempotency-Key",UUID.randomUUID().toString())
				.contentType(MediaType.APPLICATION_JSON).content(request.toString())).andExpect(status().isBadRequest());
		}
		assertNoCheckoutRows(owner);
	}

	@Test void missingOrMalformedProfileEmailRejectsBeforeOrderPaymentOrStockHold() throws Exception {
		Fixture owner=fixture(Map.of(3003L,1));
		for(String email:java.util.Arrays.asList(null,"","\u00a0","bad@","x@-invalid.test")) {
			jdbc.update("update app_user set email=? where user_id=?",email,owner.customerId());
			performCheckout(owner,UUID.randomUUID().toString(),"Buyer",PaymentMethod.CARD,owner.total())
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("confirmation email")));
			assertNoCheckoutRows(owner);
		}
	}

	private void assertNoCheckoutRows(Fixture owner) {
		assertThat(jdbc.queryForObject("select count(*) from sales_order where customer_id=?",Integer.class,owner.customerId())).isZero();
		assertThat(jdbc.queryForObject("select count(*) from payment p join sales_order o using(order_id) where o.customer_id=?",Integer.class,owner.customerId())).isZero();
		assertThat(jdbc.queryForObject("select count(*) from stock_reservation r join order_item i using(order_item_id) join sales_order o using(order_id) where o.customer_id=?",Integer.class,owner.customerId())).isZero();
		assertThat(jdbc.queryForObject("select cart_status from shopping_cart where cart_id=?",String.class,owner.cartId())).isEqualTo("OPEN");
		assertThat(gateway.initiations()).isZero();
	}

	@Test void replayAndOrderLookupRecoverOnlyLiveContinuationWithoutNewAttemptOrCharge() throws Exception {
		Fixture owner=fixture(Map.of(3003L,1));String key=UUID.randomUUID().toString();
		var first=performCheckout(owner,key,"Buyer",PaymentMethod.CARD,owner.total()).andExpect(status().isAccepted())
			.andExpect(jsonPath("$.continuationStatus").value("AVAILABLE")).andReturn();
		long id=objectMapper.readTree(first.getResponse().getContentAsString()).get("orderId").asLong();
		// Profile changes must not invalidate an already committed matching replay.
		jdbc.update("update app_user set email=null where user_id=?",owner.customerId());
		performCheckout(owner,key,"Buyer",PaymentMethod.CARD,owner.total()).andExpect(status().isAccepted()).andExpect(jsonPath("$.nextAction").isNotEmpty());
		mockMvc.perform(get("/api/orders/{id}",id).header(SUBJECT_HEADER,owner.subject())).andExpect(status().isOk()).andExpect(jsonPath("$.nextAction").isNotEmpty());
		gateway.continuationExpiry=Instant.now().minusSeconds(1);
		performCheckout(owner,key,"Buyer",PaymentMethod.CARD,owner.total()).andExpect(status().isAccepted())
			.andExpect(jsonPath("$.nextAction").isEmpty()).andExpect(jsonPath("$.continuationStatus").value("RECONCILING"));
		gateway.continuationUnavailable=true;
		mockMvc.perform(get("/api/orders/{id}",id).header(SUBJECT_HEADER,owner.subject())).andExpect(status().isOk()).andExpect(jsonPath("$.continuationStatus").value("RECONCILING"));
		assertThat(gateway.initiations()).isEqualTo(1);
		assertThat(jdbc.queryForObject("select count(*) from payment where order_id=?",Integer.class,id)).isEqualTo(1);
	}
	private static final String SUBJECT_HEADER = "X-TechZone-Test-Subject";
	private final List<Fixture> fixtures = new ArrayList<>();
	private final Map<Long, BalanceState> changedBalances = new LinkedHashMap<>();

	@Autowired
	private MockMvc mockMvc;

	@Autowired
	private ObjectMapper objectMapper;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private TechZoneDatabase database;

	@Autowired
	private CheckoutUseCase checkoutUseCase;

	@Autowired
	private RecordingPaymentGateway gateway;

	@AfterEach
	void cleanUp() {
		for (Fixture fixture : fixtures.reversed()) {
			cleanupCustomer(fixture.customerId());
		}
		changedBalances.forEach((balanceId, state) -> jdbc.update("""
				update inventory_balance
				set available_qty = ?, reserved_qty = ?, allocated_qty = ?, updated_at = ?
				where inventory_balance_id = ?
				""", state.available(), state.reserved(), state.allocated(), Timestamp.from(state.updatedAt()), balanceId));
		gateway.reset();
	}

	@Test
	void commitsCompletePendingOrderBeforeGatewayAndKeepsShippingSnapshotOwnerScoped() throws Exception {
		Fixture owner = fixture(Map.of(3001L, 1, 3004L, 1));
		Fixture otherCustomer = fixture(Map.of(3006L, 1));
		BigDecimal expected = new BigDecimal("26480000.00");

		MvcResult response = mockMvc.perform(post("/api/checkout")
				.header(SUBJECT_HEADER, owner.subject())
				.header("Idempotency-Key", "checkout-create-1")
				.contentType(MediaType.APPLICATION_JSON)
				.content(body("Alice Snapshot", "01 Nguyen Hue", PaymentMethod.CARD, expected)))
				.andExpect(status().isAccepted())
				.andExpect(jsonPath("$.status").value("PENDING_PAYMENT"))
				.andExpect(jsonPath("$.payment.status").value("PENDING"))
				.andExpect(jsonPath("$.shippingContact.recipientName.displayName").value("Alice Snapshot"))
				.andExpect(jsonPath("$.items.length()").value(2))
				.andExpect(jsonPath("$.nextAction").isNotEmpty())
				.andReturn();
		long orderId = objectMapper.readTree(response.getResponse().getContentAsString()).get("orderId").asLong();

		assertThat(gateway.initiations()).isEqualTo(1);
		assertThat(jdbc.queryForObject("select cart_status from shopping_cart where cart_id = ?",
				String.class, owner.cartId())).isEqualTo("CHECKOUT_PENDING");
		assertThat(jdbc.queryForObject("select count(*) from order_item where order_id = ?",
				Integer.class, orderId)).isEqualTo(2);
		assertThat(jdbc.queryForObject("select count(distinct expires_at) from stock_reservation r "
				+ "join order_item oi on oi.order_item_id = r.order_item_id where oi.order_id = ?",
				Integer.class, orderId)).isEqualTo(1);
		Instant created = jdbc.queryForObject("select created_at from sales_order where order_id = ?",
				Timestamp.class, orderId).toInstant();
		Instant expiry = jdbc.queryForObject("select min(expires_at) from stock_reservation r "
				+ "join order_item oi on oi.order_item_id = r.order_item_id where oi.order_id = ?",
				Timestamp.class, orderId).toInstant();
		assertThat(expiry).isEqualTo(created.plus(15, ChronoUnit.MINUTES));
		assertThat(jdbc.queryForObject("select provider_key from payment where order_id = ?",
				String.class, orderId)).isEqualTo("techzone-order-%d-attempt-1".formatted(orderId));

		jdbc.update("update full_name set display_name = 'Changed Profile' where user_id = ?", owner.customerId());
		jdbc.update("update customer_address set address_line = 'Changed Address' where customer_id = ?",
				owner.customerId());
		mockMvc.perform(get("/api/orders/{orderId}", orderId).header(SUBJECT_HEADER, owner.subject()))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.shippingContact.recipientName.displayName").value("Alice Snapshot"))
				.andExpect(jsonPath("$.shippingContact.addressLine").value("01 Nguyen Hue"));
		mockMvc.perform(get("/api/orders/{orderId}", orderId).header(SUBJECT_HEADER, otherCustomer.subject()))
				.andExpect(status().isNotFound());
	}

	@Test
	void matchingReplayWorksAfterCartChangesAndDifferentFingerprintConflicts() throws Exception {
		Fixture fixture = fixture(Map.of(3001L, 1));
		BigDecimal expected = new BigDecimal("23990000.00");
		String key = "checkout-replay-1";
		MvcResult first = performCheckout(fixture, key, "Replay Recipient", "10 Original", expected)
				.andExpect(status().isAccepted()).andReturn();
		long firstOrderId = objectMapper.readTree(first.getResponse().getContentAsString()).get("orderId").asLong();

		jdbc.update("delete from cart_item where cart_id = ?", fixture.cartId());
		jdbc.update("update shopping_cart set cart_status = 'OPEN' where cart_id = ?", fixture.cartId());
		performCheckout(fixture, key, "Replay Recipient", "10 Original", expected)
				.andExpect(status().isAccepted())
				.andExpect(jsonPath("$.orderId").value(firstOrderId));
		assertThat(gateway.initiations()).isEqualTo(1);

		performCheckout(fixture, key, "Replay Recipient", "11 Different", expected)
				.andExpect(status().isConflict())
				.andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("different checkout data")));
		assertThat(jdbc.queryForObject("select count(*) from sales_order where customer_id = ?",
				Integer.class, fixture.customerId())).isEqualTo(1);
	}

	@Test
	void concurrentRequestsWithSameKeyReturnOneLogicalOrder() throws Exception {
		Fixture fixture = fixture(Map.of(3006L, 1));
		CountDownLatch start = new CountDownLatch(1);
		ExecutorService executor = Executors.newFixedThreadPool(2);
		try {
			List<Future<CheckoutResult>> futures = List.of(
					executor.submit(() -> { start.await(); return checkout(fixture, "same-key", "Concurrent"); }),
					executor.submit(() -> { start.await(); return checkout(fixture, "same-key", "Concurrent"); }));
			start.countDown();
			long first = futures.get(0).get(15, TimeUnit.SECONDS).getOrder().getOrderId();
			long second = futures.get(1).get(15, TimeUnit.SECONDS).getOrder().getOrderId();
			assertThat(first).isEqualTo(second);
			assertThat(jdbc.queryForObject("select count(*) from sales_order where customer_id = ?",
					Integer.class, fixture.customerId())).isEqualTo(1);
			assertThat(gateway.initiations()).isEqualTo(1);
		} finally {
			executor.shutdownNow();
		}
	}

	@Test
	void twoCustomersRacingForLastUnitProduceOnlyOneOrderAndOneHold() throws Exception {
		rememberAndSetBalance(6005L, 1, 0, 0);
		Fixture first = fixture(Map.of(3005L, 1));
		Fixture second = fixture(Map.of(3005L, 1));
		CountDownLatch start = new CountDownLatch(1);
		ExecutorService executor = Executors.newFixedThreadPool(2);
		try {
			List<Future<Object>> futures = List.of(
					executor.submit(() -> outcome(start, first, "last-unit-a")),
					executor.submit(() -> outcome(start, second, "last-unit-b")));
			start.countDown();
			List<Object> outcomes = List.of(futures.get(0).get(15, TimeUnit.SECONDS),
					futures.get(1).get(15, TimeUnit.SECONDS));
			assertThat(outcomes.stream().filter(CheckoutResult.class::isInstance).count()).isEqualTo(1);
			assertThat(outcomes.stream().filter(CheckoutConflictException.class::isInstance).count()).isEqualTo(1);
			assertThat(jdbc.queryForObject("select count(*) from sales_order where customer_id in (?, ?)",
					Integer.class, first.customerId(), second.customerId())).isEqualTo(1);
			assertThat(jdbc.queryForObject("select coalesce(sum(quantity - consumed_quantity), 0) "
					+ "from stock_reservation where inventory_balance_id = 6005 and reservation_status = 'HELD'",
					Integer.class)).isEqualTo(1);
		} finally {
			executor.shutdownNow();
		}
	}

	@Test
	void oneUnavailableLineRollsBackTheWholeMultiLineCheckout() {
		Fixture fixture = fixture(Map.of(3004L, 1, 3005L, 1));
		ShippingContact contact = contact("Rollback Recipient", "20 Rollback");
		assertThatThrownBy(() -> checkoutUseCase.checkout(fixture.customerId(), fixture.cartId(), contact,
				PaymentMethod.CARD, new BigDecimal("3080000.00"), "multi-line-fail"))
				.isInstanceOf(CheckoutConflictException.class);
		assertThat(jdbc.queryForObject("select count(*) from sales_order where customer_id = ?",
				Integer.class, fixture.customerId())).isZero();
		assertThat(jdbc.queryForObject("select count(*) from payment p join sales_order o on o.order_id = p.order_id "
				+ "where o.customer_id = ?", Integer.class, fixture.customerId())).isZero();
		assertThat(jdbc.queryForObject("select cart_status from shopping_cart where cart_id = ?",
				String.class, fixture.cartId())).isEqualTo("OPEN");
		assertThat(gateway.initiations()).isZero();
	}

	@Test
	void validatesCurrentPriceActiveSkuExpectedTotalAndCompatibilityBeforeCreatingOrder() {
		Fixture stalePrice = fixture(Map.of(3001L, 1), Map.of(3001L, new BigDecimal("1.00")));
		assertThatThrownBy(() -> checkoutUseCase.checkout(stalePrice.customerId(), stalePrice.cartId(),
				contact("Price", "1 Price"), PaymentMethod.CARD, new BigDecimal("1.00"), "stale-price"))
				.isInstanceOf(CheckoutConflictException.class).hasMessageContaining("Price changed");

		Fixture inactive = fixture(Map.of(3007L, 1));
		assertThatThrownBy(() -> checkoutUseCase.checkout(inactive.customerId(), inactive.cartId(),
				contact("Inactive", "2 Inactive"), PaymentMethod.CARD,
				new BigDecimal("9990000.00"), "inactive-sku"))
				.isInstanceOf(CheckoutConflictException.class).hasMessageContaining("inactive SKU");

		Fixture incompatible = fixture(Map.of(3001L, 1, 3006L, 1));
		assertThatThrownBy(() -> checkoutUseCase.checkout(incompatible.customerId(), incompatible.cartId(),
				contact("Compatibility", "3 Compatibility"), PaymentMethod.CARD,
				new BigDecimal("24380000.00"), "rejected-pair"))
				.isInstanceOf(CheckoutConflictException.class).hasMessageContaining("rejected compatibility");

		Fixture wrongTotal = fixture(Map.of(3006L, 1));
		assertThatThrownBy(() -> checkoutUseCase.checkout(wrongTotal.customerId(), wrongTotal.cartId(),
				contact("Total", "4 Total"), PaymentMethod.CARD,
				new BigDecimal("1.00"), "wrong-total"))
				.isInstanceOf(CheckoutConflictException.class).hasMessageContaining("Expected total");
		assertThat(gateway.initiations()).isZero();
	}

	@Test
	void confirmsCapturedCardClearsPurchasedLinesAndRetainsReservations() throws Exception {
		gateway.respondWith(GatewayScenario.SUCCESS);
		Fixture fixture = fixture(Map.of(3001L, 1));
		MvcResult response = performCheckout(fixture, "card-captured", "Captured Card", "40 Card",
				fixture.total(), PaymentMethod.CARD)
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.status").value("CONFIRMED"))
				.andExpect(jsonPath("$.payment.status").value("CAPTURED"))
				.andExpect(jsonPath("$.nextAction").doesNotExist())
				.andReturn();
		long orderId = orderId(response);

		assertThat(jdbc.queryForObject("select cart_status from shopping_cart where cart_id = ?",
				String.class, fixture.cartId())).isEqualTo("OPEN");
		assertThat(jdbc.queryForObject("select count(*) from cart_item where cart_id = ?",
				Integer.class, fixture.cartId())).isZero();
		assertThat(jdbc.queryForObject("select count(*) from stock_reservation r join order_item oi "
				+ "on oi.order_item_id = r.order_item_id where oi.order_id = ? and r.reservation_status = 'HELD'",
				Integer.class, orderId)).isPositive();
		assertThat(jdbc.queryForObject("select gateway_state from gateway_payment_result g join payment p "
				+ "on p.payment_id = g.payment_id where p.order_id = ? order by g.result_id desc limit 1",
				String.class, orderId)).isEqualTo("CAPTURED");
	}

	@Test
	void cardAuthorizationConfirmsOnlyWhenTheProviderPolicyAllowsIt() throws Exception {
		gateway.respondWith(GatewayScenario.AUTHORIZED);
		Fixture held = fixture(Map.of(3004L, 1));
		performCheckout(held, "card-auth-held", "Authorized Held", "41 Card", held.total(), PaymentMethod.CARD)
				.andExpect(status().isAccepted())
				.andExpect(jsonPath("$.status").value("PENDING_PAYMENT"))
				.andExpect(jsonPath("$.payment.status").value("AUTHORIZED"));

		gateway.confirmCardAuthorizations(true);
		Fixture confirmed = fixture(Map.of(3006L, 1));
		performCheckout(confirmed, "card-auth-confirm", "Authorized Confirm", "42 Card",
				confirmed.total(), PaymentMethod.CARD)
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.status").value("CONFIRMED"))
				.andExpect(jsonPath("$.payment.status").value("AUTHORIZED"));
	}

	@Test
	void confirmsMatchedBankTransferEvidence() throws Exception {
		gateway.respondWith(GatewayScenario.SUCCESS);
		Fixture fixture = fixture(Map.of(3004L, 1));
		MvcResult response = performCheckout(fixture, "bank-confirmed", "Bank Transfer", "43 Bank",
				fixture.total(), PaymentMethod.BANK_TRANSFER)
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.status").value("CONFIRMED"))
				.andExpect(jsonPath("$.payment.status").value("CONFIRMED"))
				.andReturn();
		long orderId = orderId(response);
		Map<String, Object> payment = jdbc.queryForMap("select provider_reference, transfer_reference, "
				+ "received_amount, matched_at from payment where order_id = ?", orderId);
		assertThat(payment.get("provider_reference")).isEqualTo("provider-" + orderId);
		assertThat(payment.get("transfer_reference")).isEqualTo("transfer-" + orderId);
		assertThat((BigDecimal) payment.get("received_amount")).isEqualByComparingTo(fixture.total());
		assertThat(payment.get("matched_at")).isNotNull();
	}

	@Test
	void confirmsVerifiedWalletEvidence() throws Exception {
		gateway.respondWith(GatewayScenario.SUCCESS);
		Fixture fixture = fixture(Map.of(3006L, 1));
		MvcResult response = performCheckout(fixture, "wallet-confirmed", "Wallet", "44 Wallet",
				fixture.total(), PaymentMethod.E_WALLET)
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.status").value("CONFIRMED"))
				.andExpect(jsonPath("$.payment.status").value("CONFIRMED"))
				.andReturn();
		long orderId = orderId(response);
		assertThat(jdbc.queryForMap("select provider_reference, wallet_provider, confirmed_at "
				+ "from payment where order_id = ?", orderId))
				.containsEntry("provider_reference", "provider-" + orderId)
				.containsEntry("wallet_provider", "TEST_WALLET");
	}

	@Test
	void rejectsWrongAttemptAndMethodAndReviewsWrongAmount() throws Exception {
		Fixture fixture = fixture(Map.of(3001L, 1));
		long orderId = orderId(performCheckout(fixture, "evidence-mismatch", "Mismatch", "45 Guard",
				fixture.total(), PaymentMethod.CARD).andExpect(status().isAccepted()).andReturn());
		String providerKey = providerKey(orderId);
		int initialObservations = observationCount(orderId);

		GatewayPaymentResult captured = result(GatewayPaymentState.CAPTURED, PaymentMethod.CARD,
				orderId, fixture.total());
		assertThatThrownBy(() -> checkoutUseCase.applyPaymentResult(orderId, "wrong-attempt", captured))
				.isInstanceOf(CheckoutConflictException.class).hasMessageContaining("Provider key");
		GatewayPaymentResult wrongMethod = result(GatewayPaymentState.CONFIRMED, PaymentMethod.E_WALLET,
				orderId, fixture.total());
		assertThatThrownBy(() -> checkoutUseCase.applyPaymentResult(orderId, providerKey, wrongMethod))
				.isInstanceOf(CheckoutConflictException.class).hasMessageContaining("method");
		assertThat(observationCount(orderId)).isEqualTo(initialObservations);

		GatewayPaymentResult wrongAmount = result(GatewayPaymentState.CAPTURED, PaymentMethod.CARD,
				orderId, fixture.total().add(BigDecimal.ONE));
		assertThat(checkoutUseCase.applyPaymentResult(orderId, providerKey, wrongAmount).getOrderStatus().name())
				.isEqualTo("PENDING_REVIEW");
		assertThat(jdbc.queryForObject("select payment_status from payment where order_id = ?",
				String.class, orderId)).isEqualTo("UNKNOWN");
		assertThat(observationCount(orderId)).isEqualTo(initialObservations + 1);
	}

	@Test
	void repeatedDeclineReleasesRemainingStockOnceAndPreservesCartLines() throws Exception {
		Fixture fixture = fixture(Map.of(3004L, 1));
		long orderId = orderId(performCheckout(fixture, "decline-repeat", "Decline", "46 Decline",
				fixture.total(), PaymentMethod.CARD).andExpect(status().isAccepted()).andReturn());
		String providerKey = providerKey(orderId);
		long balanceId = reservationBalanceId(orderId);
		Map<String, Object> before = balance(balanceId);
		GatewayPaymentResult decline = result(GatewayPaymentState.DECLINED, PaymentMethod.CARD,
				orderId, null);

		assertThat(checkoutUseCase.applyPaymentResult(orderId, providerKey, decline).getOrderStatus().name())
				.isEqualTo("CANCELLED");
		Map<String, Object> afterFirst = balance(balanceId);
		checkoutUseCase.applyPaymentResult(orderId, providerKey, decline);
		assertThat(balance(balanceId)).isEqualTo(afterFirst);
		assertThat((Integer) afterFirst.get("available_qty")).isEqualTo((Integer) before.get("available_qty") + 1);
		assertThat((Integer) afterFirst.get("reserved_qty")).isEqualTo((Integer) before.get("reserved_qty") - 1);
		assertThat(jdbc.queryForObject("select reservation_status from stock_reservation r join order_item oi "
				+ "on oi.order_item_id = r.order_item_id where oi.order_id = ?", String.class, orderId))
				.isEqualTo("RELEASED");
		assertThat(jdbc.queryForObject("select cart_status from shopping_cart where cart_id = ?",
				String.class, fixture.cartId())).isEqualTo("OPEN");
		assertThat(jdbc.queryForObject("select count(*) from cart_item where cart_id = ?",
				Integer.class, fixture.cartId())).isEqualTo(1);
	}

	@Test
	void timeoutMovesToReviewAndLaterVerifiedSuccessCanConfirmWhileHoldsAreLive() throws Exception {
		gateway.respondWith(GatewayScenario.UNKNOWN);
		Fixture fixture = fixture(Map.of(3006L, 1));
		long orderId = orderId(performCheckout(fixture, "timeout-review", "Timeout", "47 Timeout",
				fixture.total(), PaymentMethod.E_WALLET)
				.andExpect(status().isAccepted())
				.andExpect(jsonPath("$.status").value("PENDING_REVIEW"))
				.andExpect(jsonPath("$.payment.status").value("UNKNOWN"))
				.andReturn());
		GatewayPaymentResult confirmed = result(GatewayPaymentState.CONFIRMED, PaymentMethod.E_WALLET,
				orderId, fixture.total());
		assertThat(checkoutUseCase.applyPaymentResult(orderId, providerKey(orderId), confirmed)
				.getOrderStatus().name()).isEqualTo("CONFIRMED");
	}

	@Test
	void failedReleaseRollsBackObservationAndEveryStateChange() throws Exception {
		Fixture fixture = fixture(Map.of(3004L, 1));
		long orderId = orderId(performCheckout(fixture, "release-rollback", "Rollback", "48 Rollback",
				fixture.total(), PaymentMethod.CARD).andExpect(status().isAccepted()).andReturn());
		long balanceId = reservationBalanceId(orderId);
		int reservedBefore = jdbc.queryForObject("select reserved_qty from inventory_balance where inventory_balance_id = ?",
				Integer.class, balanceId);
		int observationsBefore = observationCount(orderId);
		jdbc.update("update inventory_balance set reserved_qty = 0 where inventory_balance_id = ?", balanceId);
		try {
			GatewayPaymentResult decline = result(GatewayPaymentState.DECLINED, PaymentMethod.CARD,
					orderId, null);
			assertThatThrownBy(() -> checkoutUseCase.applyPaymentResult(orderId, providerKey(orderId), decline))
					.isInstanceOf(IllegalStateException.class).hasMessageContaining("inconsistent");
			assertThat(jdbc.queryForObject("select order_status from sales_order where order_id = ?",
					String.class, orderId)).isEqualTo("PENDING_PAYMENT");
			assertThat(jdbc.queryForObject("select payment_status from payment where order_id = ?",
					String.class, orderId)).isEqualTo("PENDING");
			assertThat(jdbc.queryForObject("select reservation_status from stock_reservation r join order_item oi "
					+ "on oi.order_item_id = r.order_item_id where oi.order_id = ?", String.class, orderId))
					.isEqualTo("HELD");
			assertThat(observationCount(orderId)).isEqualTo(observationsBefore);
		} finally {
			jdbc.update("update inventory_balance set reserved_qty = ? where inventory_balance_id = ?",
					reservedBefore, balanceId);
		}
	}

	@Test
	void lateOldAttemptResultCannotReleaseTheCartLockOfANewerCheckout() throws Exception {
		Fixture fixture = fixture(Map.of(3004L, 1));
		long oldOrderId = orderId(performCheckout(fixture, "old-expired", "Old Checkout", "49 Old",
				fixture.total(), PaymentMethod.CARD).andExpect(status().isAccepted()).andReturn());
		jdbc.update("update stock_reservation set expires_at = ? where order_item_id in "
				+ "(select order_item_id from order_item where order_id = ?)",
				Timestamp.from(Instant.now().minusSeconds(1)), oldOrderId);
		GatewayPaymentResult timeout = result(GatewayPaymentState.UNKNOWN, PaymentMethod.CARD,
				oldOrderId, null);
		assertThat(checkoutUseCase.applyPaymentResult(oldOrderId, providerKey(oldOrderId), timeout)
				.getOrderStatus().name()).isEqualTo("PENDING_REVIEW");

		long newOrderId = orderId(performCheckout(fixture, "new-checkout", "New Checkout", "50 New",
				fixture.total(), PaymentMethod.CARD).andExpect(status().isAccepted()).andReturn());
		GatewayPaymentResult lateDecline = result(GatewayPaymentState.DECLINED, PaymentMethod.CARD,
				oldOrderId, null);
		checkoutUseCase.applyPaymentResult(oldOrderId, providerKey(oldOrderId), lateDecline);

		assertThat(jdbc.queryForObject("select order_status from sales_order where order_id = ?",
				String.class, oldOrderId)).isEqualTo("PENDING_REVIEW");
		assertThat(jdbc.queryForObject("select order_status from sales_order where order_id = ?",
				String.class, newOrderId)).isEqualTo("PENDING_PAYMENT");
		assertThat(jdbc.queryForObject("select cart_status from shopping_cart where cart_id = ?",
				String.class, fixture.cartId())).isEqualTo("CHECKOUT_PENDING");
		assertThat(jdbc.queryForObject("select count(*) from stock_reservation r join order_item oi "
				+ "on oi.order_item_id = r.order_item_id where oi.order_id = ? and r.reservation_status = 'HELD'",
				Integer.class, newOrderId)).isPositive();
	}

	@Test
	void recoversACommitMadeBeforeTheProviderReceivedTheRequestAndRetriesTheSameKey() throws Exception {
		Fixture fixture = fixture(Map.of(3004L, 1));
		gateway.failNextAt(GatewayFailurePoint.BEFORE_PROVIDER_RECEIVES);

		assertThatThrownBy(() -> checkout(fixture, "recover-before-provider", "Recover Before"))
				.isInstanceOf(SimulatedProcessStop.class);
		long orderId = jdbc.queryForObject("select order_id from sales_order where customer_id = ?",
				Long.class, fixture.customerId());
		String providerKey = providerKey(orderId);
		assertThat(checkoutUseCase.findNextPendingCheckout(orderId - 1).getOrderId()).isEqualTo(orderId);
		assertThat(jdbc.queryForObject("select count(*) from payment where order_id = ?",
				Integer.class, orderId)).isEqualTo(1);
		assertThat(jdbc.queryForObject("select cart_status from shopping_cart where cart_id = ?",
				String.class, fixture.cartId())).isEqualTo("CHECKOUT_PENDING");

		gateway.lookupRespondWith(GatewayScenario.NOT_FOUND);
		assertThat(checkoutUseCase.reconcile(orderId).getOrderStatus().name()).isEqualTo("PENDING_PAYMENT");

		assertThat(gateway.lookups()).isEqualTo(1);
		assertThat(gateway.initiations()).isEqualTo(2);
		assertThat(gateway.providerReceipts()).isEqualTo(1);
		assertThat(gateway.initiationKeys()).containsExactly(providerKey, providerKey);
		assertThat(gateway.initiationMethods()).containsExactly(PaymentMethod.CARD, PaymentMethod.CARD);
		assertThat(jdbc.queryForObject("select count(*) from payment where order_id = ?",
				Integer.class, orderId)).isEqualTo(1);
		assertThat(jdbc.queryForObject("select count(*) from gateway_payment_result g join payment p "
				+ "on p.payment_id = g.payment_id where p.order_id = ? and g.gateway_state = 'NOT_FOUND'",
				Integer.class, orderId)).isEqualTo(1);
		assertThat(jdbc.queryForObject("select count(*) from stock_reservation r join order_item oi "
				+ "on oi.order_item_id = r.order_item_id where oi.order_id = ? and r.reservation_status = 'HELD'",
				Integer.class, orderId)).isEqualTo(1);
	}

	@Test
	void recoversAfterTheProviderReceivedTheRequestByLookupWithoutRetrying() {
		Fixture fixture = fixture(Map.of(3006L, 1));
		gateway.lookupRespondWith(GatewayScenario.SUCCESS);
		gateway.failNextAt(GatewayFailurePoint.AFTER_PROVIDER_RECEIVES);

		assertThatThrownBy(() -> checkout(fixture, "recover-after-provider", "Recover After"))
				.isInstanceOf(SimulatedProcessStop.class);
		long orderId = jdbc.queryForObject("select order_id from sales_order where customer_id = ?",
				Long.class, fixture.customerId());
		assertThat(checkoutUseCase.reconcile(orderId).getOrderStatus().name()).isEqualTo("CONFIRMED");

		assertThat(gateway.lookups()).isEqualTo(1);
		assertThat(gateway.initiations()).isEqualTo(1);
		assertThat(gateway.providerReceipts()).isEqualTo(1);
		assertThat(jdbc.queryForObject("select payment_status from payment where order_id = ?",
				String.class, orderId)).isEqualTo("CAPTURED");
		assertThat(jdbc.queryForObject("select cart_status from shopping_cart where cart_id = ?",
				String.class, fixture.cartId())).isEqualTo("OPEN");
		assertThat(jdbc.queryForObject("select count(*) from cart_item where cart_id = ?",
				Integer.class, fixture.cartId())).isZero();
	}

	@Test
	void expiresAtTheExactDeadlineAndRepeatedExpiryReleasesStockOnlyOnce() throws Exception {
		Fixture fixture = fixture(Map.of(3004L, 1));
		long orderId = orderId(performCheckout(fixture, "expiry-boundary", "Expiry Boundary", "51 Expiry",
				fixture.total()).andExpect(status().isAccepted()).andReturn());
		long balanceId = reservationBalanceId(orderId);
		Map<String, Object> heldBalance = balance(balanceId);
		int observations = observationCount(orderId);
		Instant deadline = jdbc.queryForObject("select min(expires_at) from stock_reservation r "
				+ "join order_item oi on oi.order_item_id = r.order_item_id where oi.order_id = ?",
				Timestamp.class, orderId).toInstant();

		assertThat(checkoutUseCase.expireCheckout(orderId, deadline.minusNanos(1)).getOrderStatus().name())
				.isEqualTo("PENDING_PAYMENT");
		assertThat(jdbc.queryForObject("select reservation_status from stock_reservation r join order_item oi "
				+ "on oi.order_item_id = r.order_item_id where oi.order_id = ?", String.class, orderId))
				.isEqualTo("HELD");

		assertThat(checkoutUseCase.expireCheckout(orderId, deadline).getOrderStatus().name())
				.isEqualTo("PENDING_REVIEW");
		Map<String, Object> releasedBalance = balance(balanceId);
		assertThat((Integer) releasedBalance.get("available_qty"))
				.isEqualTo((Integer) heldBalance.get("available_qty") + 1);
		assertThat((Integer) releasedBalance.get("reserved_qty"))
				.isEqualTo((Integer) heldBalance.get("reserved_qty") - 1);
		assertThat(jdbc.queryForObject("select reservation_status from stock_reservation r join order_item oi "
				+ "on oi.order_item_id = r.order_item_id where oi.order_id = ?", String.class, orderId))
				.isEqualTo("RELEASED");
		assertThat(jdbc.queryForObject("select cart_status from shopping_cart where cart_id = ?",
				String.class, fixture.cartId())).isEqualTo("OPEN");
		assertThat(checkoutUseCase.findNextPendingCheckout(orderId - 1).getOrderId()).isEqualTo(orderId);

		checkoutUseCase.expireCheckout(orderId, deadline.plusNanos(1));
		checkoutUseCase.expireCheckout(orderId, deadline.plusSeconds(1));
		assertThat(balance(balanceId)).isEqualTo(releasedBalance);
		assertThat(observationCount(orderId)).isEqualTo(observations);
		assertThat(jdbc.queryForObject("select count(*) from payment where order_id = ?",
				Integer.class, orderId)).isEqualTo(1);
	}

	@Test
	void twoWorkersReconcileOneCheckoutAndRepeatedTasksDoNotCreateAnotherAttempt() throws Exception {
		Fixture fixture = fixture(Map.of(3001L, 1));
		gateway.failNextAt(GatewayFailurePoint.BEFORE_PROVIDER_RECEIVES);
		assertThatThrownBy(() -> checkout(fixture, "two-workers", "Two Workers"))
				.isInstanceOf(SimulatedProcessStop.class);
		long orderId = jdbc.queryForObject("select order_id from sales_order where customer_id = ?",
				Long.class, fixture.customerId());
		String providerKey = providerKey(orderId);
		gateway.lookupRespondWith(GatewayScenario.NOT_FOUND);
		gateway.blockLookup();
		ExecutorService executor = Executors.newFixedThreadPool(2);
		try {
			Future<?> first = executor.submit(() -> checkoutUseCase.reconcile(orderId));
			assertThat(gateway.awaitBlockedLookup(10, TimeUnit.SECONDS)).isTrue();
			Future<?> second = executor.submit(() -> checkoutUseCase.reconcile(orderId));
			second.get(10, TimeUnit.SECONDS);
			assertThat(gateway.lookups()).isEqualTo(1);
			gateway.releaseLookup();
			first.get(10, TimeUnit.SECONDS);
		} finally {
			gateway.releaseLookup();
			executor.shutdownNow();
		}

		assertThat(gateway.initiations()).isEqualTo(2);
		assertThat(gateway.providerReceipts()).isEqualTo(1);
		assertThat(gateway.initiationKeys()).containsExactly(providerKey, providerKey);
		assertThat(jdbc.queryForObject("select count(*) from payment where order_id = ?",
				Integer.class, orderId)).isEqualTo(1);

		gateway.lookupRespondWith(GatewayScenario.PENDING);
		checkoutUseCase.reconcile(orderId);
		checkoutUseCase.reconcile(orderId);
		assertThat(gateway.initiations()).isEqualTo(2);
		assertThat(jdbc.queryForObject("select order_status from sales_order where order_id = ?",
				String.class, orderId)).isEqualTo("PENDING_PAYMENT");
		assertThat(jdbc.queryForObject("select count(*) from payment where order_id = ?",
				Integer.class, orderId)).isEqualTo(1);
	}

	@Test
	void lateLookupForAnExpiredOrderPreservesTheNewCheckoutCartLock() throws Exception {
		Fixture fixture = fixture(Map.of(3004L, 1));
		long oldOrderId = orderId(performCheckout(fixture, "sd09-old", "SD09 Old", "52 Old",
				fixture.total()).andExpect(status().isAccepted()).andReturn());
		Instant deadline = jdbc.queryForObject("select min(expires_at) from stock_reservation r "
				+ "join order_item oi on oi.order_item_id = r.order_item_id where oi.order_id = ?",
				Timestamp.class, oldOrderId).toInstant();
		checkoutUseCase.expireCheckout(oldOrderId, deadline);

		long newOrderId = orderId(performCheckout(fixture, "sd09-new", "SD09 New", "53 New",
				fixture.total()).andExpect(status().isAccepted()).andReturn());
		gateway.lookupRespondWith(GatewayScenario.SUCCESS);
		assertThat(checkoutUseCase.reconcile(oldOrderId).getOrderStatus().name()).isEqualTo("PENDING_REVIEW");

		assertThat(jdbc.queryForObject("select payment_status from payment where order_id = ?",
				String.class, oldOrderId)).isEqualTo("CAPTURED");
		assertThat(jdbc.queryForObject("select order_status from sales_order where order_id = ?",
				String.class, newOrderId)).isEqualTo("PENDING_PAYMENT");
		assertThat(jdbc.queryForObject("select cart_status from shopping_cart where cart_id = ?",
				String.class, fixture.cartId())).isEqualTo("CHECKOUT_PENDING");
		assertThat(jdbc.queryForObject("select count(*) from stock_reservation r join order_item oi "
				+ "on oi.order_item_id = r.order_item_id where oi.order_id = ? and r.reservation_status = 'HELD'",
				Integer.class, newOrderId)).isEqualTo(1);
	}

	private org.springframework.test.web.servlet.ResultActions performCheckout(Fixture fixture, String key,
			String name, String address, BigDecimal expected) throws Exception {
		return performCheckout(fixture, key, name, address, expected, PaymentMethod.CARD);
	}

	private org.springframework.test.web.servlet.ResultActions performCheckout(Fixture fixture, String key,
			String name, PaymentMethod method, BigDecimal expected) throws Exception {
		return performCheckout(fixture,key,name,"Address",expected,method);
	}

	private org.springframework.test.web.servlet.ResultActions performCheckout(Fixture fixture, String key,
			String name, String address, BigDecimal expected, PaymentMethod method) throws Exception {
		return mockMvc.perform(post("/api/checkout")
				.header(SUBJECT_HEADER, fixture.subject()).header("Idempotency-Key", key)
				.contentType(MediaType.APPLICATION_JSON)
				.content(body(name, address, method, expected)));
	}

	private long orderId(MvcResult result) throws Exception {
		return objectMapper.readTree(result.getResponse().getContentAsString()).get("orderId").asLong();
	}

	private String providerKey(long orderId) {
		return jdbc.queryForObject("select provider_key from payment where order_id = ?", String.class, orderId);
	}

	private int observationCount(long orderId) {
		return jdbc.queryForObject("select count(*) from gateway_payment_result g join payment p "
				+ "on p.payment_id = g.payment_id where p.order_id = ?", Integer.class, orderId);
	}

	private long reservationBalanceId(long orderId) {
		return jdbc.queryForObject("select r.inventory_balance_id from stock_reservation r join order_item oi "
				+ "on oi.order_item_id = r.order_item_id where oi.order_id = ? order by r.stock_reservation_id limit 1",
				Long.class, orderId);
	}

	private Map<String, Object> balance(long balanceId) {
		return jdbc.queryForMap("select available_qty, reserved_qty from inventory_balance "
				+ "where inventory_balance_id = ?", balanceId);
	}

	private GatewayPaymentResult result(GatewayPaymentState state, PaymentMethod method,
			long orderId, BigDecimal amount) {
		return new GatewayPaymentResult(0, state, method, "provider-" + orderId, amount, Instant.now(),
				method == PaymentMethod.BANK_TRANSFER ? "transfer-" + orderId : null,
				method == PaymentMethod.E_WALLET ? "TEST_WALLET" : null, null);
	}

	private CheckoutResult checkout(Fixture fixture, String key, String name) {
		return checkoutUseCase.checkout(fixture.customerId(), fixture.cartId(), contact(name, "30 Concurrent"),
				PaymentMethod.CARD, fixture.total(), key);
	}

	private Object outcome(CountDownLatch start, Fixture fixture, String key) throws InterruptedException {
		start.await();
		try {
			return checkout(fixture, key, "Last Unit");
		} catch (CheckoutConflictException exception) {
			return exception;
		}
	}

	private String body(String name, String address, PaymentMethod method, BigDecimal expected) throws Exception {
		return objectMapper.writeValueAsString(Map.of(
				"shippingContact", Map.of("phoneNumber", "0901234567", "addressLine", address,
						"ward", "Ben Nghe", "district", "District 1", "provinceOrCity", "Ho Chi Minh City",
						"postalCode", "700000", "countryCode", "VN", "deliveryInstructions", "Call first"),
				"recipientName", Map.of("displayName", name, "familyName", "Test", "givenName", "Alice"),
				"paymentMethod", method.name(), "expectedTotal", expected));
	}

	private ShippingContact contact(String name, String address) {
		return new ShippingContact(0, "0901234567", address, "Ben Nghe", "District 1",
				"Ho Chi Minh City", "700000", "VN", "Call first",
				new FullName(0, name, "Test", null, "Alice"));
	}

	private Fixture fixture(Map<Long, Integer> lines) {
		return fixture(lines, Map.of());
	}

	private Fixture fixture(Map<Long, Integer> lines, Map<Long, BigDecimal> snapshotOverrides) {
		long customerId = database.nextId();
		long cartId = database.nextId();
		String subject = "checkout-test-" + UUID.randomUUID();
		Instant now = Instant.parse("2026-02-01T01:00:00Z");
		jdbc.update("insert into app_user(user_id, email, phone_number, created_at, updated_at) values (?, ?, ?, ?, ?)",
				customerId, customerId + "@checkout.test", "0900000000", Timestamp.from(now), Timestamp.from(now));
		jdbc.update("insert into customer(customer_id) values (?)", customerId);
		jdbc.update("insert into user_account(user_id, auth_subject, account_status) values (?, ?, 'ACTIVE')",
				customerId, subject);
		jdbc.update("insert into user_account_role(user_id, role_code) values (?, 'CUSTOMER')", customerId);
		jdbc.update("insert into full_name(full_name_id, user_id, display_name) values (?, ?, 'Fixture Profile')",
				database.nextId(), customerId);
		jdbc.update("""
				insert into customer_address(address_id, customer_id, label, address_line, country_code, is_default)
				values (?, ?, 'Home', 'Fixture Address', 'VN', true)
				""", database.nextId(), customerId);
		jdbc.update("""
				insert into shopping_cart(cart_id, customer_id, cart_status, session_key, created_at, updated_at)
				values (?, ?, 'OPEN', ?, ?, ?)
				""", cartId, customerId, subject, Timestamp.from(now), Timestamp.from(now));
		BigDecimal total = BigDecimal.ZERO;
		for (Map.Entry<Long, Integer> line : lines.entrySet()) {
			BigDecimal current = jdbc.queryForObject(
					"select coalesce(sale_price, price) from product_variant where variant_id = ?",
					BigDecimal.class, line.getKey());
			BigDecimal snapshot = snapshotOverrides.getOrDefault(line.getKey(), current);
			jdbc.update("""
					insert into cart_item(cart_item_id, quantity, unit_price_snapshot, added_at, cart_id, variant_id)
					values (?, ?, ?, ?, ?, ?)
					""", database.nextId(), line.getValue(), snapshot, Timestamp.from(now), cartId, line.getKey());
			total = total.add(snapshot.multiply(BigDecimal.valueOf(line.getValue())));
		}
		Fixture fixture = new Fixture(customerId, cartId, subject, total.setScale(2));
		fixtures.add(fixture);
		return fixture;
	}

	private void rememberAndSetBalance(long balanceId, int available, int reserved, int allocated) {
		Map<String, Object> row = jdbc.queryForMap("select available_qty, reserved_qty, allocated_qty, updated_at "
				+ "from inventory_balance where inventory_balance_id = ?", balanceId);
		changedBalances.put(balanceId, new BalanceState((Integer) row.get("available_qty"),
				(Integer) row.get("reserved_qty"), (Integer) row.get("allocated_qty"),
				((Timestamp) row.get("updated_at")).toInstant()));
		jdbc.update("update inventory_balance set available_qty = ?, reserved_qty = ?, allocated_qty = ? "
				+ "where inventory_balance_id = ?", available, reserved, allocated, balanceId);
	}

	private void cleanupCustomer(long customerId) {
		jdbc.update("""
				with restored as (
				    select r.inventory_balance_id, sum(r.quantity - r.consumed_quantity)::integer as quantity
				    from stock_reservation r
				    join order_item oi on oi.order_item_id = r.order_item_id
				    join sales_order o on o.order_id = oi.order_id
				    where o.customer_id = ? and r.reservation_status = 'HELD'
				    group by r.inventory_balance_id
				)
				update inventory_balance b
				set available_qty = b.available_qty + restored.quantity,
				    reserved_qty = b.reserved_qty - restored.quantity
				from restored where b.inventory_balance_id = restored.inventory_balance_id
				""", customerId);
		jdbc.update("delete from gateway_payment_result where payment_id in (select p.payment_id from payment p "
				+ "join sales_order o on o.order_id = p.order_id where o.customer_id = ?)", customerId);
		jdbc.update("delete from stock_reservation where order_item_id in (select oi.order_item_id from order_item oi "
				+ "join sales_order o on o.order_id = oi.order_id where o.customer_id = ?)", customerId);
		jdbc.update("delete from payment where order_id in (select order_id from sales_order where customer_id = ?)", customerId);
		jdbc.update("delete from full_name where shipping_contact_id in (select sc.shipping_contact_id "
				+ "from shipping_contact sc join sales_order o on o.order_id = sc.order_id where o.customer_id = ?)", customerId);
		jdbc.update("delete from shipping_contact where order_id in (select order_id from sales_order where customer_id = ?)", customerId);
		jdbc.update("delete from order_item where order_id in (select order_id from sales_order where customer_id = ?)", customerId);
		jdbc.update("delete from sales_order where customer_id = ?", customerId);
		jdbc.update("delete from cart_item where cart_id in (select cart_id from shopping_cart where customer_id = ?)", customerId);
		jdbc.update("delete from shopping_cart where customer_id = ?", customerId);
		jdbc.update("delete from customer_address where customer_id = ?", customerId);
		jdbc.update("delete from full_name where user_id = ?", customerId);
		jdbc.update("delete from user_account_role where user_id = ?", customerId);
		jdbc.update("delete from user_account where user_id = ?", customerId);
		jdbc.update("delete from customer where customer_id = ?", customerId);
		jdbc.update("delete from app_user where user_id = ?", customerId);
	}

	private record Fixture(long customerId, long cartId, String subject, BigDecimal total) {
	}

	private record BalanceState(int available, int reserved, int allocated, Instant updatedAt) {
	}

	@TestConfiguration
	static class FakeGatewayConfiguration {
		@Bean
		@Primary
		RecordingPaymentGateway recordingPaymentGateway(JdbcTemplate jdbc) {
			return new RecordingPaymentGateway(jdbc);
		}
	}

	static class RecordingPaymentGateway implements PaymentGateway {
		volatile Instant continuationExpiry=Instant.now().plusSeconds(600);
		volatile boolean continuationUnavailable;
		@Override public Continuation lookupContinuation(long id,String key,PaymentMethod method) {
			assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
			if(continuationUnavailable) throw new PaymentGatewayUnavailableException("Test continuation unavailable");
			return new Continuation("https://pay.example.test/orders/"+id,continuationExpiry);
		}
		private final JdbcTemplate jdbc;
		private final AtomicInteger initiations = new AtomicInteger();
		private final AtomicInteger providerReceipts = new AtomicInteger();
		private final AtomicInteger lookups = new AtomicInteger();
		private final List<String> initiationKeys = new CopyOnWriteArrayList<>();
		private final List<PaymentMethod> initiationMethods = new CopyOnWriteArrayList<>();
		private volatile GatewayScenario scenario = GatewayScenario.PENDING;
		private volatile GatewayScenario lookupScenario = GatewayScenario.PENDING;
		private volatile GatewayFailurePoint failurePoint = GatewayFailurePoint.NONE;
		private volatile CountDownLatch lookupEntered;
		private volatile CountDownLatch lookupRelease;
		private volatile boolean confirmCardAuthorizations;

		RecordingPaymentGateway(JdbcTemplate jdbc) {
			this.jdbc = jdbc;
		}

		@Override
		public boolean confirmsOrderOnCardAuthorization() {
			return confirmCardAuthorizations;
		}

		@Override
		public GatewayPaymentResult initiatePayment(long orderId, BigDecimal amount, String providerKey,
				PaymentMethod paymentMethod) {
			assertThat(TransactionSynchronizationManager.isActualTransactionActive())
					.as("gateway called outside the write transaction").isFalse();
			assertThat(jdbc.queryForObject("select count(*) from sales_order where order_id = ? "
					+ "and order_status in ('PENDING_PAYMENT', 'PENDING_REVIEW')",
					Integer.class, orderId)).as("order committed before gateway").isEqualTo(1);
			assertThat(jdbc.queryForObject("select count(*) from payment where order_id = ? and provider_key = ? "
					+ "and payment_status in ('PENDING', 'UNKNOWN')",
					Integer.class, orderId, providerKey)).as("attempt committed before gateway").isEqualTo(1);
			assertThat(jdbc.queryForObject("select count(*) from stock_reservation r join order_item oi on oi.order_item_id = r.order_item_id "
					+ "where oi.order_id = ? and r.reservation_status = 'HELD'", Integer.class, orderId))
					.as("holds committed before gateway").isPositive();
			initiations.incrementAndGet();
			initiationKeys.add(providerKey);
			initiationMethods.add(paymentMethod);
			GatewayFailurePoint failure = failurePoint;
			failurePoint = GatewayFailurePoint.NONE;
			if (failure == GatewayFailurePoint.BEFORE_PROVIDER_RECEIVES) {
				throw new SimulatedProcessStop("process stopped before provider received the payment");
			}
			providerReceipts.incrementAndGet();
			if (failure == GatewayFailurePoint.AFTER_PROVIDER_RECEIVES) {
				throw new SimulatedProcessStop("process stopped after provider received the payment");
			}
			return response(scenario, orderId, amount, paymentMethod);
		}

		private GatewayPaymentResult response(GatewayScenario responseScenario, long orderId,
				BigDecimal amount, PaymentMethod paymentMethod) {
			Instant at = Instant.now();
			String reference = "provider-" + orderId;
			return switch (responseScenario) {
				case PENDING -> new GatewayPaymentResult(0, GatewayPaymentState.PENDING, paymentMethod,
						null, null, at, null, null, "https://pay.example.test/orders/" + orderId);
				case UNKNOWN -> new GatewayPaymentResult(0, GatewayPaymentState.UNKNOWN, paymentMethod,
						null, null, at, null, null, null);
				case NOT_FOUND -> new GatewayPaymentResult(0, GatewayPaymentState.NOT_FOUND, paymentMethod,
						null, null, at, null, null, null);
				case AUTHORIZED -> new GatewayPaymentResult(0, GatewayPaymentState.AUTHORIZED, paymentMethod,
						reference, amount, at, null, null, null);
				case SUCCESS -> switch (paymentMethod) {
					case CARD -> new GatewayPaymentResult(0, GatewayPaymentState.CAPTURED, paymentMethod,
							reference, amount, at, null, null, null);
					case BANK_TRANSFER -> new GatewayPaymentResult(0, GatewayPaymentState.CONFIRMED,
							paymentMethod, reference, amount, at, "transfer-" + orderId, null, null);
					case E_WALLET -> new GatewayPaymentResult(0, GatewayPaymentState.CONFIRMED,
							paymentMethod, reference, amount, at, null, "TEST_WALLET", null);
					case COD -> new GatewayPaymentResult(0, GatewayPaymentState.CONFIRMED,
							paymentMethod, reference, amount, at, null, null, null);
				};
			};
		}

		@Override
		public void cancel(String providerReference) {
			throw new UnsupportedOperationException();
		}

		@Override
		public GatewayPaymentResult capture(String providerReference, String providerKey) {
			throw new UnsupportedOperationException();
		}

		@Override
		public GatewayPaymentResult lookupPayment(long orderId, String providerKey, PaymentMethod paymentMethod) {
			assertThat(TransactionSynchronizationManager.isActualTransactionActive())
					.as("lookup called outside the write transaction").isFalse();
			assertThat(jdbc.queryForObject("select count(*) from payment where order_id = ? "
					+ "and provider_key = ? and payment_method = ?", Integer.class,
					orderId, providerKey, paymentMethod.name())).isEqualTo(1);
			lookups.incrementAndGet();
			CountDownLatch entered = lookupEntered;
			if (entered != null) {
				entered.countDown();
			}
			CountDownLatch release = lookupRelease;
			if (release != null) {
				try {
					if (!release.await(10, TimeUnit.SECONDS)) {
						throw new IllegalStateException("Timed out waiting to release the fake lookup");
					}
				} catch (InterruptedException exception) {
					Thread.currentThread().interrupt();
					throw new IllegalStateException("Fake lookup was interrupted", exception);
				}
			}
			BigDecimal amount = jdbc.queryForObject("select amount from payment where order_id = ? "
					+ "and provider_key = ?", BigDecimal.class, orderId, providerKey);
			return response(lookupScenario, orderId, amount, paymentMethod);
		}

		int initiations() {
			return initiations.get();
		}

		int providerReceipts() {
			return providerReceipts.get();
		}

		int lookups() {
			return lookups.get();
		}

		List<String> initiationKeys() {
			return List.copyOf(initiationKeys);
		}

		List<PaymentMethod> initiationMethods() {
			return List.copyOf(initiationMethods);
		}

		void respondWith(GatewayScenario value) {
			scenario = value;
		}

		void lookupRespondWith(GatewayScenario value) {
			lookupScenario = value;
		}

		void failNextAt(GatewayFailurePoint value) {
			failurePoint = value;
		}

		void blockLookup() {
			lookupEntered = new CountDownLatch(1);
			lookupRelease = new CountDownLatch(1);
		}

		boolean awaitBlockedLookup(long timeout, TimeUnit unit) throws InterruptedException {
			CountDownLatch entered = lookupEntered;
			return entered != null && entered.await(timeout, unit);
		}

		void releaseLookup() {
			CountDownLatch release = lookupRelease;
			if (release != null) {
				release.countDown();
			}
			lookupEntered = null;
			lookupRelease = null;
		}

		void confirmCardAuthorizations(boolean value) {
			confirmCardAuthorizations = value;
		}

		void reset() {
			continuationExpiry=Instant.now().plusSeconds(600);continuationUnavailable=false;
			releaseLookup();
			initiations.set(0);
			providerReceipts.set(0);
			lookups.set(0);
			initiationKeys.clear();
			initiationMethods.clear();
			scenario = GatewayScenario.PENDING;
			lookupScenario = GatewayScenario.PENDING;
			failurePoint = GatewayFailurePoint.NONE;
			confirmCardAuthorizations = false;
		}
	}

	enum GatewayScenario {
		PENDING,
		UNKNOWN,
		NOT_FOUND,
		AUTHORIZED,
		SUCCESS
	}

	enum GatewayFailurePoint {
		NONE,
		BEFORE_PROVIDER_RECEIVES,
		AFTER_PROVIDER_RECEIVES
	}

	static final class SimulatedProcessStop extends RuntimeException {
		private SimulatedProcessStop(String message) {
			super(message);
		}
	}
}
