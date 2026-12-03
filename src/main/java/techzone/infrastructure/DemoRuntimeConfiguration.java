package techzone.infrastructure;

import java.nio.file.Path;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.*;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.jdbc.core.JdbcTemplate;

/** Explicitly isolated academic demo. Does not adopt or convert a production database. */
@Configuration
@Profile("demo & !test")
public class DemoRuntimeConfiguration {
    public DemoRuntimeConfiguration(Environment env,JdbcTemplate jdbc) {
        String marker=jdbc.queryForObject("select environment from catalog_environment where singleton",String.class);
        if(env.acceptsProfiles(Profiles.of("prod","production")) ||
            !("DEMO".equals(marker) || ("TEST".equals(marker) && env.acceptsProfiles(Profiles.of("catalog-cli")))))
            throw new IllegalStateException("Demo runtime requires a dedicated DEMO database");
    }
    @Bean PaymentGateway demoPaymentGateway(JdbcTemplate jdbc) { return new DemoPaymentGateway(jdbc); }
    @Bean NotificationGateway demoNotificationGateway(@Value("${techzone.demo.inbox:/data/notification-inbox}") String inbox) {
        return new DemoNotificationGateway(Path.of(inbox));
    }
}
