package techzone.application.service;

public class CheckoutNotFoundException extends RuntimeException {
	public CheckoutNotFoundException(String message) {
		super(message);
	}
}
