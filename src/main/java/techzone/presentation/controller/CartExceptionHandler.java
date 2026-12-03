package techzone.presentation.controller;

import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import techzone.application.service.CartAccessDeniedException;
import techzone.application.service.CartConflictException;
import techzone.application.service.CartNotFoundException;

@RestControllerAdvice(assignableTypes = CartController.class)
public class CartExceptionHandler {
	@ExceptionHandler({IllegalArgumentException.class, HttpMessageNotReadableException.class})
	ProblemDetail invalidRequest(Exception exception) {
		return problem(HttpStatus.BAD_REQUEST, "Invalid cart request", exception.getMessage());
	}

	@ExceptionHandler(CartAccessDeniedException.class)
	ProblemDetail forbidden(CartAccessDeniedException exception) {
		return problem(HttpStatus.FORBIDDEN, "Cart access denied", exception.getMessage());
	}

	@ExceptionHandler(CartNotFoundException.class)
	ProblemDetail notFound(CartNotFoundException exception) {
		return problem(HttpStatus.NOT_FOUND, "Cart item not found", exception.getMessage());
	}

	@ExceptionHandler(CartConflictException.class)
	ProblemDetail conflict(CartConflictException exception) {
		return problem(HttpStatus.CONFLICT, "Cart conflict", exception.getMessage());
	}

	@ExceptionHandler(DataAccessException.class)
	ProblemDetail unavailable(DataAccessException exception) {
		return problem(HttpStatus.SERVICE_UNAVAILABLE, "Cart temporarily unavailable",
				"The PostgreSQL cart could not be read or updated.");
	}

	private static ProblemDetail problem(HttpStatus status, String title, String detail) {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(status,
				detail == null ? status.getReasonPhrase() : detail);
		problem.setTitle(title);
		return problem;
	}
}
