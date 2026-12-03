package techzone.presentation.controller;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.web.bind.annotation.*;
import techzone.infrastructure.*;
import java.util.*;

/** Public UI capabilities only. Never publishes secrets, an issuer token or customer identity. */
@RestController
public class StorefrontController {
    private final Config config;
    private final MainCatalogStatus catalog;
    public StorefrontController(Environment env,String mode,String testHeader) {
        this(env,mode,testHeader,null,null,null,"","","");
    }
    @Autowired
    public StorefrontController(Environment env,@Value("${techzone.security.mode:deny}") String mode,
            @Value("${techzone.security.test-subject-header:X-TechZone-Test-Subject}") String testHeader,
            PaymentGateway payment,NotificationGateway notification,MainCatalogStatus catalog,
            @Value("${techzone.security.oidc.url:}")String oidcUrl,@Value("${techzone.security.oidc.realm:}")String realm,
            @Value("${techzone.security.oidc.client-id:}")String client) {
        boolean test=env.acceptsProfiles(Profiles.of("test"));
        if(test && env.acceptsProfiles(Profiles.of("prod","production")))
            throw new IllegalStateException("The test authentication profile must not run in production");
        config=new Config(test?"test":mode,test,test?testHeader:null,env.acceptsProfiles(Profiles.of("demo"))?"demo":env.acceptsProfiles(Profiles.of("production"))?"main":"configured",
            oidcUrl,realm,client,payment!=null && payment.isConfigured(),notification!=null && notification.isConfigured(),payment==null?List.of():payment.supportedPaymentMethods().stream().map(Enum::name).toList());
        this.catalog=catalog;
    }
    @GetMapping("/api/storefront/config")
    public Config config() {return config;}
    @GetMapping("/api/storefront/readiness")
    public Readiness readiness() {
        List<String> missing=new ArrayList<>();long variants=catalog==null?0:catalog.eligibleVariants();
        if(variants==0)missing.add("APPROVED_CATALOG_EMPTY");
        if(!config.paymentConfigured())missing.add("PAYMENT_NOT_CONFIGURED");
        if(!config.notificationConfigured())missing.add("EMAIL_NOT_CONFIGURED");
        return new Readiness(missing.isEmpty()?"READY":"DEGRADED",variants,List.copyOf(missing));
    }
    public record Config(String authenticationMode,boolean testMode,String testSubjectHeader,String deploymentMode,
        String oidcUrl,String oidcRealm,String oidcClientId,boolean paymentConfigured,boolean notificationConfigured,List<String> paymentMethods) {}
    public record Readiness(String status,long commerciallyEligibleVariants,List<String>missing){}
}
