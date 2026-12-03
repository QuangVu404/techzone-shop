package techzone.application.service;

public class RecommendationNotFoundException extends RuntimeException {
	public RecommendationNotFoundException(String message) {
		super(message);
	}
}
