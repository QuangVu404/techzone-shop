package techzone.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.techzone.bootstrap.TechZoneApplication;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@SpringBootTest(classes = TechZoneApplication.class, webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
@ActiveProfiles("test")
class RecommendationApiIT {
	private static final String SUBJECT_HEADER = "X-TechZone-Test-Subject";
	private static final Instant VERIFIED_AT = Instant.parse("2026-01-10T01:00:00Z");
	private final List<TestCustomer> customers = new ArrayList<>();

	@Autowired
	private MockMvc mockMvc;

	@Autowired
	private ObjectMapper objectMapper;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private TechZoneDatabase database;

	@AfterEach
	void cleanUp() {
		jdbc.update("delete from recommendation_list where recommendation_list_id > 100000");
		jdbc.update("delete from cart_item where cart_id = 1301 and variant_id = 3004");
		jdbc.update("update inventory_balance set available_qty = 5, reserved_qty = 0, allocated_qty = 0 "
				+ "where inventory_balance_id = 6004");
		jdbc.update("update inventory_balance set available_qty = 0, reserved_qty = 0, allocated_qty = 0 "
				+ "where inventory_balance_id = 6005");
		jdbc.update("update technical_spec set verified_at = ? where variant_id = 3004",
				Timestamp.from(VERIFIED_AT));
		jdbc.update("update product set is_active = true where product_id = 2003");
		for (TestCustomer customer : customers.reversed()) {
			jdbc.update("delete from cart_item where cart_id = ?", customer.cartId());
			jdbc.update("delete from shopping_cart where cart_id = ?", customer.cartId());
			jdbc.update("delete from user_account_role where user_id = ?", customer.customerId());
			jdbc.update("delete from user_account where user_id = ?", customer.customerId());
			jdbc.update("delete from customer where customer_id = ?", customer.customerId());
			jdbc.update("delete from app_user where user_id = ?", customer.customerId());
		}
	}

	@Test
	void publicAndCartContextsReturnStableEligibleRulesAndUseUc03ForSelection() throws Exception {
		MvcResult publicResult = mockMvc.perform(get("/api/products/variants/3001/recommendations")
				.param("limit", "10"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.primaryVariantId").value(3001))
				.andExpect(jsonPath("$.strategy").value("RULES"))
				.andExpect(jsonPath("$.items.length()").value(1))
				.andExpect(jsonPath("$.items[0].variantId").value(3004))
				.andExpect(jsonPath("$.items[0].productId").value(2003))
				.andExpect(jsonPath("$.items[0].ruleType").value("USB_C_DOCK"))
				.andExpect(jsonPath("$.items[0].reason")
						.value("Atlas 14 exposes USB-C DisplayPort and Power Delivery."))
				.andReturn();
		JsonNode publicJson = objectMapper.readTree(publicResult.getResponse().getContentAsString());
		assertThat(jdbc.queryForMap("select candidate_variant_ids, strategy, customer_id "
				+ "from recommendation_list where request_id = ?", publicJson.get("requestId").asText()))
				.containsEntry("candidate_variant_ids", "[3004]")
				.containsEntry("strategy", "RULES")
				.containsEntry("customer_id", null);

		MvcResult cartResult = mockMvc.perform(get("/api/products/variants/3001/recommendations")
				.param("context", "cart").param("limit", "10")
				.header(SUBJECT_HEADER, "demo-customer-active"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.items[0].variantId").value(3004))
				.andReturn();
		JsonNode cartJson = objectMapper.readTree(cartResult.getResponse().getContentAsString());
		assertThat(jdbc.queryForObject("select customer_id from recommendation_list where request_id = ?",
				Long.class, cartJson.get("requestId").asText())).isEqualTo(1001L);

		mockMvc.perform(post("/api/cart/items")
				.header(SUBJECT_HEADER, "demo-customer-active")
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"variantId\":3004,\"quantity\":1}"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.items[?(@.variantId == 3004)].quantity").value(1));
		assertThat(jdbc.queryForObject("select count(*) from cart_item where cart_id = 1301 and variant_id = 3004",
				Integer.class)).isEqualTo(1);
	}

	@Test
	void cartContextRequiresAnActiveOwnerAndThePrimarySkuInThatOwnersCart() throws Exception {
		mockMvc.perform(get("/api/products/variants/3001/recommendations").param("context", "cart"))
				.andExpect(status().isForbidden());
		mockMvc.perform(get("/api/products/variants/3001/recommendations").param("context", "cart")
				.header(SUBJECT_HEADER, "demo-customer-suspended"))
				.andExpect(status().isForbidden());

		TestCustomer otherOwner = customerWithEmptyCart();
		mockMvc.perform(get("/api/products/variants/3001/recommendations").param("context", "cart")
				.header(SUBJECT_HEADER, otherOwner.subject()))
				.andExpect(status().isNotFound())
				.andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("verified cart")));
	}

	@Test
	void rejectsMissingPrimaryInvalidLimitAndUnknownContext() throws Exception {
		mockMvc.perform(get("/api/products/variants/999999/recommendations"))
				.andExpect(status().isNotFound());
		mockMvc.perform(get("/api/products/variants/3007/recommendations"))
				.andExpect(status().isNotFound());
		mockMvc.perform(get("/api/products/variants/3001/recommendations").param("limit", "0"))
				.andExpect(status().isBadRequest());
		mockMvc.perform(get("/api/products/variants/3001/recommendations").param("context", "other"))
				.andExpect(status().isBadRequest());
	}

	@Test
	void excludesUnapprovedAndOutOfStockPairsAndReturnsAnEmptyList() throws Exception {
		jdbc.update("update inventory_balance set available_qty = 0 where inventory_balance_id = 6004");

		MvcResult result = mockMvc.perform(get("/api/products/variants/3001/recommendations").param("limit", "10"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.items").isEmpty())
				.andReturn();
		JsonNode response = objectMapper.readTree(result.getResponse().getContentAsString());
		assertThat(jdbc.queryForObject("select candidate_variant_ids from recommendation_list where request_id = ?",
				String.class, response.get("requestId").asText())).isEqualTo("[]");
	}

	@Test
	void excludesApprovedPairWhenTechnicalEvidenceIsMissingOrParentBecomesInactive() throws Exception {
		jdbc.update("update technical_spec set verified_at = null where variant_id = 3004");
		mockMvc.perform(get("/api/products/variants/3001/recommendations"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.items").isEmpty());

		jdbc.update("update technical_spec set verified_at = ? where variant_id = 3004",
				Timestamp.from(VERIFIED_AT));
		jdbc.update("update product set is_active = false where product_id = 2003");
		mockMvc.perform(get("/api/products/variants/3001/recommendations"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.items").isEmpty());
	}

	@Test
	@org.springframework.transaction.annotation.Transactional
	void unrelatedVerifiedPrimaryFactsCannotReplaceTheRequiredDockFacts() throws Exception {
		jdbc.update("update technical_spec set verified_at=null where variant_id=3001 and spec_key='PORTS'");
		mockMvc.perform(get("/api/products/variants/3001/recommendations"))
				.andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty());
	}

	@Test
	void approvedPairIsExcludedWhenAnotherCartItemExplicitlyRejectsTheAccessory() throws Exception {
		TestCustomer owner = customerWithEmptyCart();
		for (long id : List.of(3001L, 3003L)) {
			jdbc.update("insert into cart_item values (?,1,10,now(),?,?)", database.nextId(), owner.cartId(), id);
		}
		long rule = database.nextId();
		jdbc.update("insert into compatibility_rule values (?,false,'USB_C_DOCK','Conflicts with second item',now(),3003,3004)", rule);
		try {
			mockMvc.perform(get("/api/products/variants/3001/recommendations"))
					.andExpect(status().isOk()).andExpect(jsonPath("$.items[0].variantId").value(3004));
			mockMvc.perform(get("/api/products/variants/3001/recommendations").param("context", "cart")
					.header(SUBJECT_HEADER, owner.subject()))
					.andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty());
		} finally { jdbc.update("delete from compatibility_rule where rule_id=?", rule); }
	}

	@Test
	@org.springframework.transaction.annotation.Transactional
	void rejectedPairWinsOverAnApprovedRuleInThePublicApi() throws Exception {
		jdbc.update("insert into compatibility_rule values (?,false,'USB_C_DOCK','Review rejected',now(),3001,3004)", database.nextId());
		mockMvc.perform(get("/api/products/variants/3001/recommendations"))
				.andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty());
	}

	private TestCustomer customerWithEmptyCart() {
		long customerId = database.nextId();
		long cartId = database.nextId();
		String subject = "recommendation-owner-" + UUID.randomUUID();
		Timestamp at = Timestamp.from(Instant.parse("2026-02-01T00:00:00Z"));
		jdbc.update("insert into app_user(user_id, email, created_at, updated_at) values (?, ?, ?, ?)",
				customerId, customerId + "@recommendation.test", at, at);
		jdbc.update("insert into customer(customer_id) values (?)", customerId);
		jdbc.update("insert into user_account(user_id, auth_subject, account_status) values (?, ?, 'ACTIVE')",
				customerId, subject);
		jdbc.update("insert into user_account_role(user_id, role_code) values (?, 'CUSTOMER')", customerId);
		jdbc.update("insert into shopping_cart(cart_id, customer_id, cart_status, session_key, created_at, updated_at) "
				+ "values (?, ?, 'OPEN', ?, ?, ?)", cartId, customerId, subject, at, at);
		TestCustomer customer = new TestCustomer(customerId, cartId, subject);
		customers.add(customer);
		return customer;
	}

	private record TestCustomer(long customerId, long cartId, String subject) {
	}
}
