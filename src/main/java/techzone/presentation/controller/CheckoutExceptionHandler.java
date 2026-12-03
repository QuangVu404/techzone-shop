package techzone.presentation.controller;

import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import techzone.application.service.CheckoutAccessDeniedException;
import techzone.application.service.CheckoutConflictException;
import techzone.application.service.CheckoutNotFoundException;
import techzone.infrastructure.PaymentGatewayUnavailableException;

@RestControllerAdvice(assignableTypes = CheckoutController.class)
public class CheckoutExceptionHandler {
	@ExceptionHandler({IllegalArgumentException.class, HttpMessageNotReadableException.class,
			MissingRequestHeaderException.class})
	ProblemDetail invalidRequest(Exception exception) {
		return problem(HttpStatus.BAD_REQUEST, "Invalid checkout request", exception.getMessage());
	}

	@ExceptionHandler(CheckoutAccessDeniedException.class)
	ProblemDetail forbidden(CheckoutAccessDeniedException exception) {
		return problem(HttpStatus.FORBIDDEN, "Checkout access denied", exception.getMessage());
	}

	@ExceptionHandler(CheckoutNotFoundException.class)
	ProblemDetail notFound(CheckoutNotFoundException exception) {
		return problem(HttpStatus.NOT_FOUND, "Order not found", exception.getMessage());
	}

	@ExceptionHandler(CheckoutConflictException.class)
	ProblemDetail conflict(CheckoutConflictException exception) {
		return problem(HttpStatus.CONFLICT, "Checkout conflict", exception.getMessage());
	}

	@ExceptionHandler(PaymentGatewayUnavailableException.class)
	ProblemDetail gatewayUnavailable(PaymentGatewayUnavailableException exception) {
		return problem(HttpStatus.SERVICE_UNAVAILABLE, "Payment gateway unavailable", exception.getMessage());
	}

	@ExceptionHandler(DataAccessException.class)
	ProblemDetail databaseUnavailable(DataAccessException exception) {
		return problem(HttpStatus.SERVICE_UNAVAILABLE, "Checkout temporarily unavailable",
				"The PostgreSQL checkout could not be read or updated.");
	}

	private static ProblemDetail problem(HttpStatus status, String title, String detail) {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(status,
				detail == null ? status.getReasonPhrase() : detail);
		problem.setTitle(title);
		return problem;
	}
}
