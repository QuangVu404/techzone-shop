package techzone.infrastructure;

import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.*;

@Configuration
public class NotificationGatewayConfiguration {
    @Bean
    @Profile("!test")
    @ConditionalOnProperty(name="techzone.notification.provider",havingValue="none",matchIfMissing=true)
    @ConditionalOnMissingBean(NotificationGateway.class)
    NotificationGateway unconfiguredNotificationGateway() {
        return new NotificationGateway() {
            @Override public boolean isConfigured() { return false; }
            @Override public void sendConfirmation(String key,long id,String number,String email) { throw new IllegalStateException("No production notification provider is configured"); }
        };
    }

}
