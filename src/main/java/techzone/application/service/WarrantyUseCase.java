package techzone.application.service;

import techzone.infrastructure.WarrantyRepository;
import techzone.infrastructure.DeliveryGateway;
import techzone.domain.warranty.Warranty;
import techzone.domain.warranty.RMARequest;
import java.time.Instant;

public class WarrantyUseCase {
	private WarrantyRepository _warrantyRepository;
	private DeliveryGateway _deliveryGateway;

	public Warranty lookupBySerial(java.lang.String aSerialImei) {
		throw new UnsupportedOperationException();
	}

	public RMARequest requestRma(long aCustomerId, long aWarrantyId, java.lang.String aReasonCode, java.lang.String aProblemDescription) {
		throw new UnsupportedOperationException();
	}

	public RMARequest processRma(long aRmaId, boolean aApproved, java.lang.Long aReplacementVariantId) {
		throw new UnsupportedOperationException();
	}

	public Warranty activateAfterDelivery(long aAllocationId, java.lang.String aEventId, Instant aAt) {
		throw new UnsupportedOperationException();
	}
}