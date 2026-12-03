package techzone.presentation.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.jwt.JwtDecoders;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.core.*;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;

@Configuration
@EnableWebSecurity
@Profile("!test & !catalog-cli")
public class SecurityConfiguration {
	@Bean
	SecurityFilterChain securityFilterChain(HttpSecurity http,
			@Value("${techzone.security.mode:deny}") String securityMode,
			@Value("${techzone.security.jwt.issuer-uri:}") String issuerUri,
			@Value("${techzone.security.jwt.jwk-set-uri:}") String jwkSetUri,
			@Value("${techzone.security.jwt.audience:}") String audience) throws Exception {
		configureCommonRules(http);
		switch (securityMode.trim().toLowerCase()) {
			case "deny" -> {
				// Safe starter default: public catalogue works, protected routes have no
				// authentication mechanism and therefore return 401.
			}
			case "jwt" -> {
				if (issuerUri == null || issuerUri.isBlank()) {
					throw new IllegalStateException("TECHZONE_JWT_ISSUER_URI is required when TECHZONE_SECURITY_MODE=jwt");
				}
				var decoder=jwkSetUri.isBlank()?JwtDecoders.<org.springframework.security.oauth2.jwt.JwtDecoder>fromIssuerLocation(issuerUri.trim()):NimbusJwtDecoder.withJwkSetUri(jwkSetUri).build();
				if(decoder instanceof NimbusJwtDecoder nimbus) {
					var issuer=JwtValidators.createDefaultWithIssuer(issuerUri.trim());
					nimbus.setJwtValidator(new DelegatingOAuth2TokenValidator<>(issuer,identityPolicy(audience)));
				}
				http.oauth2ResourceServer(oauth -> oauth.jwt(jwt -> jwt.decoder(decoder)));
			}
			default -> throw new IllegalStateException("Unsupported TECHZONE_SECURITY_MODE: " + securityMode);
		}
		return http.build();
	}

	static OAuth2TokenValidator<Jwt> identityPolicy(String audience) {
		return token -> {
			String subject=token.getSubject();
			boolean valid=subject!=null && subject.length()<=255 && !subject.codePoints().allMatch(c->Character.isWhitespace(c)||Character.isSpaceChar(c));
			return valid && (audience.isBlank() || token.getAudience().contains(audience))
				?OAuth2TokenValidatorResult.success():OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token","Invalid subject or audience",null));
		};
	}

	static void configureCommonRules(HttpSecurity http) throws Exception {
		http.csrf(csrf -> csrf.disable())
				.formLogin(form -> form.disable())
				.httpBasic(basic -> basic.disable())
				.logout(logout -> logout.disable())
				.sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
				.exceptionHandling(errors -> errors
						.authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)))
				.authorizeHttpRequests(authorize -> authorize
						.requestMatchers("/", "/index.html", "/assets/**", "/favicon.ico", "/error").permitAll()
						.requestMatchers(HttpMethod.GET, "/api/products", "/api/products/**").permitAll()
						.requestMatchers(HttpMethod.GET, "/api/storefront/config","/api/storefront/readiness").permitAll()
						.requestMatchers(HttpMethod.GET,"/data-sources.html","/catalog/licensed/**").permitAll()
                .requestMatchers(HttpMethod.POST, "/api/products/search/voice/transcriptions").permitAll()
                .requestMatchers(HttpMethod.POST, "/api/products/search/image").permitAll()
                .anyRequest().authenticated());
	}
}
