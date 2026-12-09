package techzone.infrastructure;

import java.time.Instant;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import techzone.domain.order.GatewayPaymentResult;
import techzone.domain.order.GatewayPaymentState;
import techzone.domain.order.PaymentMethod;

/** Deterministic provider boundary for the isolated test profile only. */
@Configuration
@Profile("test")
public class TestPaymentGatewayConfiguration {
	@Bean
	PaymentGateway testPaymentGateway(
			@Value("${techzone.payment.test-gateway.scenario:PENDING}") TestScenario scenario,
			@Value("${techzone.payment.test-gateway.lookup-scenario:PENDING}") TestScenario lookupScenario,
			@Value("${techzone.payment.test-gateway.confirm-card-authorization:false}")
			boolean confirmCardAuthorization, JdbcTemplate jdbc) {
		return new PaymentGateway() {
			@Override
			public Continuation lookupContinuation(long orderId, String providerKey, PaymentMethod method) {
				if (lookupScenario != TestScenario.PENDING) return null;
				var rows = jdbc.query("select o.created_at from sales_order o join payment p using(order_id) "
						+ "where o.order_id=? and p.provider_key=? and p.payment_method=? and p.payment_status in ('PENDING','AUTHORIZED')",
						(rs,n) -> UtcJdbc.getTimestamp(rs,"created_at").toInstant(), orderId,providerKey,method.name());
				return rows.isEmpty() ? null : new Continuation("test://payment/"+orderId,rows.getFirst().plusSeconds(600));
			}
			@Override
			public boolean confirmsOrderOnCardAuthorization() {
				return confirmCardAuthorization;
			}

			@Override
			public GatewayPaymentResult initiatePayment(long orderId, java.math.BigDecimal amount,
					String providerKey, PaymentMethod paymentMethod) {
				return result(scenario, orderId, amount, paymentMethod);
			}

			@Override
			public void cancel(String providerReference) {
				throw new UnsupportedOperationException("Test gateway cancellation is not part of SD03");
			}

			@Override
			public GatewayPaymentResult capture(String providerReference, String providerKey) {
				throw new UnsupportedOperationException("Test gateway capture is not part of SD03");
			}

			@Override
			public GatewayPaymentResult lookupPayment(long orderId, String providerKey,
					PaymentMethod paymentMethod) {
				java.math.BigDecimal amount = jdbc.queryForObject("select amount from payment "
						+ "where order_id = ? and provider_key = ? and payment_method = ?",
						java.math.BigDecimal.class, orderId, providerKey, paymentMethod.name());
				return result(lookupScenario, orderId, amount, paymentMethod);
			}
		};
	}

	private static GatewayPaymentResult result(TestScenario scenario, long orderId,
			java.math.BigDecimal amount, PaymentMethod paymentMethod) {
		Instant observedAt = Instant.now();
		String reference = "test-provider-" + orderId;
		return switch (scenario) {
			case PENDING -> new GatewayPaymentResult(0, GatewayPaymentState.PENDING, paymentMethod,
					null, null, observedAt, null, null, "test://payment/" + orderId);
			case DECLINED -> new GatewayPaymentResult(0, GatewayPaymentState.DECLINED, paymentMethod,
					reference, null, observedAt, null, null, null);
			case UNKNOWN -> new GatewayPaymentResult(0, GatewayPaymentState.UNKNOWN, paymentMethod,
					null, null, observedAt, null, null, null);
			case NOT_FOUND -> new GatewayPaymentResult(0, GatewayPaymentState.NOT_FOUND, paymentMethod,
					null, null, observedAt, null, null, null);
			case CARD_AUTHORIZED -> new GatewayPaymentResult(0,
					paymentMethod == PaymentMethod.CARD ? GatewayPaymentState.AUTHORIZED
							: GatewayPaymentState.PENDING,
					paymentMethod, paymentMethod == PaymentMethod.CARD ? reference : null,
					paymentMethod == PaymentMethod.CARD ? amount : null, observedAt,
					null, null, paymentMethod == PaymentMethod.CARD ? null : "test://payment/" + orderId);
			case SUCCESS -> switch (paymentMethod) {
				case CARD -> new GatewayPaymentResult(0, GatewayPaymentState.CAPTURED, paymentMethod,
						reference, amount, observedAt, null, null, null);
				case BANK_TRANSFER -> new GatewayPaymentResult(0, GatewayPaymentState.CONFIRMED,
						paymentMethod, reference, amount, observedAt, "TZ-TRANSFER-" + orderId,
						null, null);
				case E_WALLET -> new GatewayPaymentResult(0, GatewayPaymentState.CONFIRMED,
						paymentMethod, reference, amount, observedAt, null, "TEST_WALLET", null);
				case COD -> new GatewayPaymentResult(0, GatewayPaymentState.CONFIRMED,
						paymentMethod, reference, amount, observedAt, null, null, null);
			};
		};
	}

	enum TestScenario {
		PENDING,
		SUCCESS,
		CARD_AUTHORIZED,
		DECLINED,
		UNKNOWN,
		NOT_FOUND
	}
}
