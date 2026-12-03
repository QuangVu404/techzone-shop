package techzone.infrastructure;

/** The provider MUST deduplicate deliveryKey, including a retry after delivery but before acknowledgement. */
public interface NotificationGateway {
    default boolean isConfigured() { return true; }
    void sendConfirmation(String deliveryKey, long orderId, String orderNumber, String recipientEmail);
}
