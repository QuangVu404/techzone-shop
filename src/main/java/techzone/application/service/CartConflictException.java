package techzone.application.service;

public class CartConflictException extends RuntimeException {
	public CartConflictException(String message) {
		super(message);
	}
}
