package techzone.infrastructure;
import static org.assertj.core.api.Assertions.*;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import techzone.presentation.controller.StorefrontController;
class StorefrontConfigurationTest {
    @Test void productionNeverAdvertisesTestAuthenticationHeader() {
        var env=new MockEnvironment();env.setActiveProfiles("production");
        var config=new StorefrontController(env,"jwt","custom-test-header").config();
        assertThat(config.authenticationMode()).isEqualTo("jwt");
        assertThat(config.testMode()).isFalse();assertThat(config.testSubjectHeader()).isNull();
    }
    @Test void mixedTestAndProductionProfilesFailClosed() {
        var env=new MockEnvironment();env.setActiveProfiles("test","production");
        assertThatThrownBy(()->new StorefrontController(env,"jwt","custom-test-header"))
                .isInstanceOf(IllegalStateException.class);
    }
}
