package techzone.domain.discovery;

import java.time.Instant;
import techzone.domain.customer.Customer;

public class InteractionEvent {
	private long _eventId;
	private java.lang.Long _variantId;
	private java.lang.String _eventType;
	private java.lang.String _eventSource;
	private java.lang.String _searchQuery;
	private java.lang.String _consentScope;
	private Instant _occurredAt;
	public Customer _customer;
}