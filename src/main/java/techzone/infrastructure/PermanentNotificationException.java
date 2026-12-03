package techzone.infrastructure;
/** A non-retryable data/protocol/idempotency-window failure, without addresses or provider payloads. */
public final class PermanentNotificationException extends RuntimeException {
    private final String code;
    public PermanentNotificationException(String code) {
        super(code);
        if(!code.matches("[A-Z_]{1,80}"))throw new IllegalArgumentException("Invalid notification diagnostic code");
        this.code=code;
    }
    public String code(){return code;}
}
