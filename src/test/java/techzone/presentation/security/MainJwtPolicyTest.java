package techzone.presentation.security;
import static org.assertj.core.api.Assertions.*;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;
class MainJwtPolicyTest {
    private Jwt token(String subject,String audience) {
        var b=Jwt.withTokenValue("unit-test-only").header("alg","RS256").audience(List.of(audience));
        if(subject!=null)b.subject(subject);return b.build();
    }
    @Test void validBoundedSubjectAndApiAudiencePass(){assertThat(SecurityConfiguration.identityPolicy("techzone-api").validate(token("customer-subject","techzone-api")).hasErrors()).isFalse();}
    @Test void missingBlankUnicodeAndOversizedSubjectsFail(){for(String subject:java.util.Arrays.asList(null,"","\u00a0","a".repeat(256)))assertThat(SecurityConfiguration.identityPolicy("techzone-api").validate(token(subject,"techzone-api")).hasErrors()).isTrue();}
    @Test void anotherAudienceIncludingFrontendIdTokenFails(){assertThat(SecurityConfiguration.identityPolicy("techzone-api").validate(token("customer-subject","techzone-storefront")).hasErrors()).isTrue();}
}
