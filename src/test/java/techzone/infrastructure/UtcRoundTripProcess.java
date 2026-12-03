package techzone.infrastructure;

import com.techzone.bootstrap.TechZoneApplication;
import java.time.Instant;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Separate process fixture: tests JDBC adapters, without changing global timezone in a shared JVM. */
public final class UtcRoundTripProcess {
    public static void main(String[] args) {
        try(var context=new SpringApplicationBuilder(TechZoneApplication.class).profiles("catalog-cli")
                .web(WebApplicationType.NONE).run("--spring.datasource.url="+args[0],"--logging.level.root=ERROR","--spring.main.banner-mode=off")) {
            var jdbc=context.getBean(JdbcTemplate.class);long customer=Long.parseLong(args[2]);
            Instant instant=Instant.parse("2026-04-01T01:02:03.123456Z");
            if(args[1].equals("write"))new TransactionTemplate(context.getBean(PlatformTransactionManager.class)).execute(tx->{
                context.getBean(CartRepository.class).findOrCreateByCustomerId(customer,instant);return null;
            });
            var cart=context.getBean(CartRepository.class).findByCustomerId(customer);
            if(cart==null || !cart.getCreatedAt().equals(instant))throw new AssertionError("JDBC UTC read failed");
            String stored=jdbc.queryForObject("select created_at::text from shopping_cart where customer_id=?",String.class,customer);
            if(!stored.equals("2026-04-01 01:02:03.123456"))throw new AssertionError("JDBC UTC write failed: "+stored);
            System.out.println("UTC_ROUND_TRIP_OK "+java.util.TimeZone.getDefault().getID());
        }
    }
}
