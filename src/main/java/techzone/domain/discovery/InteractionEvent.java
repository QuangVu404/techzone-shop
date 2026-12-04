package techzone.domain.discovery;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import techzone.domain.customer.Customer;

public class InteractionEvent {
	private long _eventId;
	private java.lang.Long _variantId;
	private java.lang.String _eventType;
	private java.lang.String _eventSource;
	private java.lang.String _searchQuery;
	private java.lang.String _consentScope;
	private Instant _occurredAt;
	private UUID _eventKey;
	public Customer _customer;

	public InteractionEvent() {}
	public InteractionEvent(long eventId, Customer customer, long variantId, String type, String source,
			String consentScope, Instant occurredAt, UUID eventKey) {
		if(eventId<=0 || variantId<=0 || !java.util.Set.of("VIEW","ADD_TO_CART").contains(type)
				|| !java.util.Set.of("LIVE_UI","CART_SUCCESS","DEMO_FIXTURE").contains(source)
				|| !"PERSONALIZATION".equals(consentScope))throw new IllegalArgumentException("Invalid personalization event");
		_eventId=eventId;_customer=Objects.requireNonNull(customer);_variantId=variantId;
		_eventType=type;_eventSource=source;_consentScope=consentScope;
		_occurredAt=Objects.requireNonNull(occurredAt);_eventKey=eventKey;
	}
	public long getEventId(){return _eventId;}
	public Long getVariantId(){return _variantId;}
	public String getEventType(){return _eventType;}
	public String getEventSource(){return _eventSource;}
	public String getConsentScope(){return _consentScope;}
	public Instant getOccurredAt(){return _occurredAt;}
	public UUID getEventKey(){return _eventKey;}
	public Customer getCustomer(){return _customer;}
}
