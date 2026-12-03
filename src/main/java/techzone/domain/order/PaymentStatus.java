package techzone.domain.order;

public enum PaymentStatus {
	PENDING, 
	AUTHORIZED, 
	CAPTURED, 
	FAILED, 
	CANCELLED, 
	UNKNOWN, 
	CONFIRMED;
}