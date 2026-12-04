package techzone.application.service;

import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import techzone.infrastructure.CatalogRepository;
import techzone.infrastructure.CollaborativeRecommender;
import techzone.infrastructure.DiscoveryRepository;

@Service
public class InteractionUseCase {
    private final DiscoveryRepository discovery;
    private final CatalogRepository catalog;
    private final CollaborativeRecommender collaborative;
    public InteractionUseCase(DiscoveryRepository discovery,CatalogRepository catalog,CollaborativeRecommender collaborative) {
        this.discovery=discovery;this.catalog=catalog;this.collaborative=collaborative;
    }
    public DiscoveryRepository.Preferences preferences(long customerId) {
        discovery.requireActiveCustomer(customerId);
        return discovery.preferences(customerId);
    }
    public boolean available(){return collaborative.available();}
    public DiscoveryRepository.Preferences setEnabled(long customerId,boolean enabled) {
        if(enabled && !available())throw new IllegalArgumentException("Personalization is unavailable");
        return discovery.updatePreferences(customerId,enabled);
    }
    public boolean recordView(long customerId,long variantId,UUID key) {
        if(variantId<=0 || key==null)throw new IllegalArgumentException("A variant and event key are required");
        if(catalog.findVariantById(variantId)==null)throw new RecommendationNotFoundException("Variant is unavailable");
        return available() && discovery.recordInteraction(customerId,variantId,"VIEW","LIVE_UI",key,collaborative.syntheticAllowed());
    }
    /** Optional telemetry runs only after the cart transaction has committed. */
    public void afterCartCommit(long customerId,long variantId) {
        if(!available() || !TransactionSynchronizationManager.isSynchronizationActive())return;
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCommit() {
                try {discovery.recordInteraction(customerId,variantId,"ADD_TO_CART","CART_SUCCESS",UUID.randomUUID(),collaborative.syntheticAllowed());}
                catch(RuntimeException failure) {
                    org.slf4j.LoggerFactory.getLogger(InteractionUseCase.class).warn("Optional cart interaction failed ({})",failure.getClass().getSimpleName());
                }
            }
        });
    }
}
