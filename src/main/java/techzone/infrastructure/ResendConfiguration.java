package techzone.infrastructure;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.*;
@Configuration
@Profile("!test")
@ConditionalOnProperty(name="techzone.notification.provider",havingValue="resend")
public class ResendConfiguration {
    @Bean NotificationGateway resendGateway(TechZoneDatabase db,ObjectMapper mapper,
        @Value("${techzone.notification.resend.api-key:}")String key,@Value("${techzone.notification.resend.from:}")String from) {
        return new ResendNotificationGateway(db,mapper,key,from);
    }
}
