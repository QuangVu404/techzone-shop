package techzone.application.service;

public class CheckoutAccessDeniedException extends RuntimeException {
	public CheckoutAccessDeniedException(String message) {
		super(message);
	}
}
