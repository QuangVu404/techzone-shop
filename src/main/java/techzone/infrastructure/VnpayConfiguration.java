package techzone.infrastructure;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.*;
@Configuration
@Profile("!test")
@ConditionalOnProperty(name="techzone.payment.provider",havingValue="vnpay")
public class VnpayConfiguration {
    @Bean PaymentGateway vnpayGateway(TechZoneDatabase db,ObjectMapper mapper,
        @Value("${techzone.payment.vnpay.merchant:}")String merchant,@Value("${techzone.payment.vnpay.secret:}")String secret,
        @Value("${techzone.payment.vnpay.pay-url:https://pay.vnpay.vn/vpcpay.html}")String pay,
        @Value("${techzone.payment.vnpay.query-url:https://merchant.vnpay.vn/merchant_webapi/api/transaction}")String query,
        @Value("${techzone.payment.vnpay.return-url:}")String back,@Value("${techzone.payment.vnpay.ip:127.0.0.1}")String ip,
        @Value("${techzone.payment.vnpay.wallet-code:}")String wallet) {
        return new VnpayPaymentGateway(db,mapper,merchant,secret,pay,query,back,ip,wallet);
    }
}
