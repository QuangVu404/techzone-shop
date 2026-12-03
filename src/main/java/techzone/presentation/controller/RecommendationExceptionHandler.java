package techzone.presentation.controller;

import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import techzone.application.service.RecommendationAccessDeniedException;
import techzone.application.service.RecommendationNotFoundException;

@RestControllerAdvice(assignableTypes = RecommendationController.class)
public class RecommendationExceptionHandler {
	@ExceptionHandler(IllegalArgumentException.class)
	ProblemDetail invalidRequest(IllegalArgumentException exception) {
		return problem(HttpStatus.BAD_REQUEST, "Invalid recommendation request", exception.getMessage());
	}

	@ExceptionHandler(RecommendationAccessDeniedException.class)
	ProblemDetail forbidden(RecommendationAccessDeniedException exception) {
		return problem(HttpStatus.FORBIDDEN, "Recommendation context access denied", exception.getMessage());
	}

	@ExceptionHandler(RecommendationNotFoundException.class)
	ProblemDetail notFound(RecommendationNotFoundException exception) {
		return problem(HttpStatus.NOT_FOUND, "Recommendation context not found", exception.getMessage());
	}

	@ExceptionHandler(DataAccessException.class)
	ProblemDetail unavailable(DataAccessException exception) {
		return problem(HttpStatus.SERVICE_UNAVAILABLE, "Recommendations temporarily unavailable",
				"The PostgreSQL recommendation data could not be read or saved.");
	}

	private static ProblemDetail problem(HttpStatus status, String title, String detail) {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(status,
				detail == null ? status.getReasonPhrase() : detail);
		problem.setTitle(title);
		return problem;
	}
}
