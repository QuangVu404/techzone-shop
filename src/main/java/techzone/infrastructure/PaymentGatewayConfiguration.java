package techzone.infrastructure;

import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import techzone.domain.order.GatewayPaymentResult;
import techzone.domain.order.PaymentMethod;

/** Keeps the application startable while making the missing real provider explicit at first use. */
@Configuration
@Profile("!test")
@ConditionalOnProperty(name="techzone.payment.provider",havingValue="none",matchIfMissing=true)
public class PaymentGatewayConfiguration {
	@Bean
	@ConditionalOnMissingBean(PaymentGateway.class)
	PaymentGateway unconfiguredPaymentGateway() {
		return new PaymentGateway() {
			@Override public boolean isConfigured() { return false; }
			@Override public void validateNewPayment(PaymentMethod method, java.math.BigDecimal amount) { throw unavailable(); }
			@Override
			public void cancel(String providerReference) {
				throw unavailable();
			}

			@Override
			public GatewayPaymentResult capture(String providerReference, String providerKey) {
				throw unavailable();
			}

			@Override
			public GatewayPaymentResult initiatePayment(long orderId, java.math.BigDecimal amount,
					String providerKey, PaymentMethod paymentMethod) {
				throw unavailable();
			}

			@Override
			public GatewayPaymentResult lookupPayment(long orderId, String providerKey,
					PaymentMethod paymentMethod) {
				throw unavailable();
			}

			private PaymentGatewayUnavailableException unavailable() {
				return new PaymentGatewayUnavailableException(
						"No real payment gateway is configured; the pending checkout remains recoverable by SD09");
			}
		};
	}
}
