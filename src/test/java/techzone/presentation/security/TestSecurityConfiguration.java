package techzone.presentation.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;

@Configuration
@Profile("test & !catalog-cli")
public class TestSecurityConfiguration {
	@Bean
	SecurityFilterChain testSecurityFilterChain(HttpSecurity http,
			@Value("${techzone.security.test-subject-header:X-TechZone-Test-Subject}") String headerName)
			throws Exception {
		SecurityConfiguration.configureCommonRules(http);
		http.addFilterBefore(new TestSubjectAuthenticationFilter(headerName), AnonymousAuthenticationFilter.class);
		return http.build();
	}
}
