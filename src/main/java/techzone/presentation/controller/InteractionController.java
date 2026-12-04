package techzone.presentation.controller;

import java.util.UUID;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import techzone.application.service.InteractionUseCase;
import techzone.application.service.RecommendationAccessDeniedException;
import techzone.infrastructure.CustomerRepository;
import techzone.infrastructure.DiscoveryRepository;

@RestController
@RequestMapping(path="/api/personalization",produces="application/json")
public class InteractionController {
    private final InteractionUseCase useCase;
    private final CustomerRepository customers;
    public InteractionController(InteractionUseCase useCase,CustomerRepository customers){this.useCase=useCase;this.customers=customers;}
    @GetMapping("/preferences")
    public PreferenceView preferences(Authentication principal){return view(useCase.preferences(owner(principal)));}
    @PutMapping(path="/preferences",consumes="application/json")
    public PreferenceView update(Authentication principal,@RequestBody PreferenceRequest request) {
        long customerId=owner(principal);
        if(request.enabled()==null)throw new IllegalArgumentException("enabled is required");
        return view(useCase.setEnabled(customerId,request.enabled()));
    }
    @PostMapping(path="/views",consumes="application/json")
    public EventView view(Authentication principal,@RequestBody ViewRequest request) {
        return new EventView(useCase.recordView(owner(principal),request.variantId(),request.eventKey()));
    }
    private long owner(Authentication principal) {
        if(principal==null || !principal.isAuthenticated())throw new RecommendationAccessDeniedException("Authentication is required");
        var customer=customers.findByAuthSubject(principal.getName());
        if(customer==null)throw new RecommendationAccessDeniedException("An active customer is required");
        return customer.getCustomerId();
    }
    private PreferenceView view(DiscoveryRepository.Preferences preference) {
        return new PreferenceView(useCase.available(),preference.enabled(),"SYNTHETIC_TEST".equals(preference.purpose()));
    }
    public record PreferenceRequest(Boolean enabled){}
    public record ViewRequest(long variantId,UUID eventKey){}
    public record PreferenceView(boolean available,boolean enabled,boolean demoSynthetic){}
    public record EventView(boolean recorded){}
}
