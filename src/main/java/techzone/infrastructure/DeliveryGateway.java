package techzone.infrastructure;

import techzone.domain.order.ShipmentStatus;
import techzone.domain.order.VerifiedDelivery;

public interface DeliveryGateway {

	public ShipmentStatus fetchStatus(java.lang.String aTrackingCode);

	public VerifiedDelivery lookupVerifiedDelivery(java.lang.String aEventId);
}