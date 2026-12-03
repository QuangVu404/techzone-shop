package techzone.application.service;

public class CartAccessDeniedException extends RuntimeException {
	public CartAccessDeniedException(String message) {
		super(message);
	}
}
