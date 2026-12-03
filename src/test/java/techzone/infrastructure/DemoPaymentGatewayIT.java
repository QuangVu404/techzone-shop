package techzone.infrastructure;

import static org.assertj.core.api.Assertions.*;
import com.techzone.bootstrap.TechZoneApplication;
import java.math.BigDecimal;
import java.time.*;
import java.util.TimeZone;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;
import techzone.domain.order.*;

@SpringBootTest(classes=TechZoneApplication.class)
@ActiveProfiles("test")
@Transactional
class DemoPaymentGatewayIT {
    @Autowired JdbcTemplate jdbc;
    @Autowired TechZoneDatabase db;
    @Test void savedAttemptRemainsStableAfterAdapterRestartInBothJvmZones() {
        Instant created=Instant.parse("2026-11-30T00:00:00Z");TimeZone previous=TimeZone.getDefault();
        try {
            for(var method:PaymentMethod.values()) {
                long id=db.nextId(),pid=db.nextId();String key="demo-v1:it-"+id;
                jdbc.update("insert into sales_order(order_id,order_number,customer_id,cart_id,order_status,total_amount,tax_amount,created_at,checkout_request_key,checkout_fingerprint,checkout_payment_method) "
                    +"values(?,?,1001,1301,'PENDING_PAYMENT',100000,0,?,?,?,?)",id,"DEMO-IT-"+id,UtcJdbc.timestamp(created),"demo-it-"+id,"v1:demo-it",method.name());
                jdbc.update("insert into payment(payment_id,order_id,payment_method,amount,payment_status,provider_key) values(?,?,?,100000,'PENDING',?)",pid,id,method.name(),key);
                for(String zone:new String[]{"UTC","Asia/Ho_Chi_Minh"}) {
                    TimeZone.setDefault(TimeZone.getTimeZone(zone));
                    var early=new DemoPaymentGateway(jdbc,Clock.fixed(created.plusSeconds(1),ZoneOffset.UTC));
                    assertThat(early.initiatePayment(id,new BigDecimal("100000"),key,method).getState()).isEqualTo(GatewayPaymentState.PENDING);
                    assertThat(early.lookupContinuation(id,key,method).expiresAt()).isEqualTo(created.plusSeconds(900));
                    var afterRestart=new DemoPaymentGateway(jdbc,Clock.fixed(created.plusSeconds(4),ZoneOffset.UTC));
                    var settled=afterRestart.lookupPayment(id,key,method);
                    assertThat(settled.getState()).isEqualTo(method==PaymentMethod.CARD?GatewayPaymentState.CAPTURED:GatewayPaymentState.CONFIRMED);
                    assertThat(settled.getConfirmedAmount()).isEqualByComparingTo("100000");
                    assertThat(jdbc.queryForObject("select count(*) from payment where order_id=?",Integer.class,id)).isEqualTo(1);
                    assertThat(jdbc.queryForObject("select payment_status from payment where payment_id=?",String.class,pid)).isEqualTo("PENDING");
                    // Only the application may apply the evidence, not the adapter itself.
                }
            }
        } finally { TimeZone.setDefault(previous); }
    }
}
