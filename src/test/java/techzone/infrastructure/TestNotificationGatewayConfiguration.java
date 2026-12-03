package techzone.infrastructure;

import java.nio.file.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.*;

@Configuration
@Profile("test")
public class TestNotificationGatewayConfiguration {
    /** Durable local test inbox; never sends email. A stable file name enforces idempotency across restarts. */
    @Bean
    @Profile("test")
    @ConditionalOnMissingBean(NotificationGateway.class)
    NotificationGateway testNotificationGateway(
            @Value("${techzone.notification.test-inbox:out/notification-test-inbox}") String inbox,
            @Value("${techzone.notification.test-fail:false}") boolean fail) {
        return (key,id,number,email) -> {
            if (fail) throw new IllegalStateException("Configured notification test failure");
            if (!key.equals("order-confirmed:"+id)) throw new IllegalArgumentException("Invalid confirmation key");
            try {
                Path root=Path.of(inbox).toAbsolutePath().normalize();
                Files.createDirectories(root);
                try { Files.writeString(root.resolve("order-"+id+".txt"),key+"\n"+number+"\n"+email,
                        StandardCharsets.UTF_8,StandardOpenOption.CREATE_NEW); }
                catch (FileAlreadyExistsException duplicate) { /* Provider already accepted this key. */ }
            } catch (IOException failure) { throw new IllegalStateException("Test notification inbox unavailable",failure); }
        };
    }
}
