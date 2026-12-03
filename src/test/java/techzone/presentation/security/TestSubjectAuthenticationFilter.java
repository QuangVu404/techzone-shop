package techzone.presentation.security;

import java.io.IOException;
import java.util.List;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/** Available only from the test-profile security configuration. */
final class TestSubjectAuthenticationFilter extends OncePerRequestFilter {
	private final String headerName;

	TestSubjectAuthenticationFilter(String headerName) {
		this.headerName = headerName;
	}

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
			FilterChain filterChain) throws ServletException, IOException {
		String subject = request.getHeader(headerName);
		if (subject != null && !subject.isBlank()
				&& SecurityContextHolder.getContext().getAuthentication() == null) {
			String normalized = subject.trim();
			if (normalized.length() <= 255) {
				SecurityContextHolder.getContext().setAuthentication(
						UsernamePasswordAuthenticationToken.authenticated(normalized, "test-profile", List.of()));
			}
		}
		filterChain.doFilter(request, response);
	}
}
