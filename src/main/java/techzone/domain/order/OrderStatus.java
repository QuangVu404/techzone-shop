package techzone.domain.order;

public enum OrderStatus {
	PENDING, 
	CONFIRMED, 
	FULFILLING, 
	COMPLETED, 
	CANCELLED, 
	PENDING_PAYMENT, 
	PENDING_REVIEW;
}