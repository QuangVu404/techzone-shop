package techzone.application.service;

import org.slf4j.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.*;
import org.springframework.scheduling.annotation.*;

/** Internal Scheduler from SD09. Cursor bounds each sweep and prevents low-ID review orders starving later work. */
@Configuration
@EnableScheduling
@Profile("!catalog-cli")
@ConditionalOnProperty(name="techzone.jobs.enabled",havingValue="true",matchIfMissing=true)
public class CheckoutReconciliationJob {
    private static final Logger LOG=LoggerFactory.getLogger(CheckoutReconciliationJob.class);
    private final CheckoutUseCase checkout;
    private final NotificationDispatchUseCase notifications;
    private final int batchSize;
    private long afterId;

    public CheckoutReconciliationJob(CheckoutUseCase checkout, NotificationDispatchUseCase notifications,
            @Value("${techzone.reconciliation.batch-size:50}") int batchSize) {
        if(batchSize<1 || batchSize>1000) throw new IllegalArgumentException("Reconciliation batch-size must be 1..1000");
        this.checkout=checkout;this.notifications=notifications;this.batchSize=batchSize;
    }

    @Scheduled(fixedDelayString="${techzone.reconciliation.delay-ms:5000}",initialDelayString="${techzone.reconciliation.initial-delay-ms:5000}")
    public synchronized void reconcilePending() {
        for(int n=0;n<batchSize;n++) {
            try {
                Long id=checkout.findNextPendingCheckoutId(afterId);
                if(id==null) {afterId=0;return;}
                afterId=id;
                try {checkout.reconcile(afterId);}
                catch(Exception failure) {LOG.warn("SD09 failed for order {} ({})",afterId,failure.getClass().getSimpleName());}
            } catch(Exception failure) {LOG.warn("SD09 sweep unavailable ({})",failure.getClass().getSimpleName());return;}
        }
    }

    @Scheduled(fixedDelayString="${techzone.notification.delay-ms:5000}",initialDelayString="${techzone.notification.initial-delay-ms:5000}")
    public void dispatchConfirmations() {
        try {notifications.dispatchDue();}
        catch(Exception failure) {LOG.warn("Notification sweep unavailable ({})",failure.getClass().getSimpleName());}
    }
}
