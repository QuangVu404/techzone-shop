package techzone.application.service;

public class RecommendationAccessDeniedException extends RuntimeException {
	public RecommendationAccessDeniedException(String message) {
		super(message);
	}
}
