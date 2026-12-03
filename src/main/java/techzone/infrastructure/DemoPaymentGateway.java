package techzone.infrastructure;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.Clock;
import org.springframework.jdbc.core.JdbcTemplate;
import techzone.domain.order.*;

/** Local simulator. The committed attempt is its durable clock and identity; no money moves. */
public final class DemoPaymentGateway implements PaymentGateway {
    private final JdbcTemplate jdbc;
    private final Clock clock;
    public DemoPaymentGateway(JdbcTemplate jdbc) { this(jdbc,Clock.systemUTC()); }
    DemoPaymentGateway(JdbcTemplate jdbc,Clock clock) { this.jdbc=jdbc;this.clock=clock; }
    @Override public String prepareProviderKey(String key) { return "demo-v1:"+key; }
    private record Attempt(BigDecimal amount, Instant created) { }
    private Attempt attempt(long id,String key,PaymentMethod method) {
        if(key==null || !key.startsWith("demo-v1:")) throw new IllegalArgumentException("Not a demo attempt");
        return jdbc.queryForObject("select p.amount,o.created_at from payment p join sales_order o using(order_id) "
            +"where o.order_id=? and p.provider_key=? and p.payment_method=?",
            (rs,n)->new Attempt(rs.getBigDecimal("amount"),UtcJdbc.getTimestamp(rs,"created_at").toInstant()),id,key,method.name());
    }
    @Override public GatewayPaymentResult initiatePayment(long id,BigDecimal amount,String key,PaymentMethod method) {
        if(attempt(id,key,method).amount.compareTo(amount)!=0) throw new IllegalArgumentException("Amount mismatch");
        return pending(method);
    }
    private GatewayPaymentResult pending(PaymentMethod method) {
        return new GatewayPaymentResult(0,GatewayPaymentState.PENDING,method,null,null,clock.instant(),null,null,
            "Đang chờ xác nhận thanh toán. Trạng thái đơn hàng sẽ tự cập nhật.");
    }
    @Override public GatewayPaymentResult lookupPayment(long id,String key,PaymentMethod method) {
        Attempt a=attempt(id,key,method);
        if(clock.instant().isBefore(a.created.plusSeconds(3))) return pending(method);
        return new GatewayPaymentResult(0,method==PaymentMethod.CARD?GatewayPaymentState.CAPTURED:GatewayPaymentState.CONFIRMED,
            method,"demo-payment-"+id,a.amount,clock.instant(),method==PaymentMethod.BANK_TRANSFER?"DEMO-TRANSFER-"+id:null,
            method==PaymentMethod.E_WALLET?"DEMO_WALLET":null,null);
    }
    @Override public Continuation lookupContinuation(long id,String key,PaymentMethod method) {
        Attempt a=attempt(id,key,method);
        Instant expires=a.created.plusSeconds(900);
        return clock.instant().isBefore(expires)?new Continuation(pending(method).getNextAction(),expires):null;
    }
    @Override public void cancel(String ref) { throw new PaymentGatewayUnavailableException("Demo SD04 does not call cancellation"); }
    @Override public GatewayPaymentResult capture(String ref,String key) { throw new PaymentGatewayUnavailableException("Demo uses immediate capture in SD09"); }
}
