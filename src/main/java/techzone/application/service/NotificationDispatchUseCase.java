package techzone.application.service;

import java.time.Instant;
import org.slf4j.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import techzone.infrastructure.*;

@Service
public class NotificationDispatchUseCase {
    private static final Logger LOG=LoggerFactory.getLogger(NotificationDispatchUseCase.class);
    private final NotificationRepository notifications;
    private final OrderRepository orders;
    private final NotificationGateway gateway;
    private final int limit;
    private final long retrySeconds;

    public NotificationDispatchUseCase(NotificationRepository notifications, OrderRepository orders, NotificationGateway gateway,
            @Value("${techzone.notification.batch-size:50}") int limit,
            @Value("${techzone.notification.retry-seconds:60}") long retrySeconds) {
        if(limit<1 || limit>1000 || retrySeconds<1) throw new IllegalArgumentException("Invalid notification batch/retry policy");
        this.notifications=notifications;this.orders=orders;this.gateway=gateway;this.limit=limit;this.retrySeconds=retrySeconds;
    }

    public void dispatchDue() {
        for (long id:notifications.findDue(limit,Instant.now())) {
            try (var lock=orders.tryAcquireReconciliationLock(id)) {
                if(lock==null) continue;
                var message=notifications.findDue(id,Instant.now());
                if(message==null) continue;
                if (!techzone.domain.customer.Customer.isValidConfirmationEmail(message.recipientEmail())) {
                    notifications.permanentlyFailed(id);
                    continue;
                }
                try {
                    gateway.sendConfirmation(message.deliveryKey(),id,message.orderNumber(),message.recipientEmail());
                    notifications.delivered(id,Instant.now());
                } catch (PermanentNotificationException failure) {
                    notifications.permanentlyFailed(id,failure.code());
                } catch (Exception failure) {
                    notifications.failed(id,Instant.now().plusSeconds(retrySeconds),failure);
                }
            } catch (Exception failure) { LOG.warn("Confirmation dispatch failed for order {} ({})",id,failure.getClass().getSimpleName()); }
        }
    }
}
