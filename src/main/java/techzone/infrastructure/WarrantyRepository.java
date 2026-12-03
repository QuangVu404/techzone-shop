package techzone.infrastructure;

import techzone.domain.warranty.Warranty;
import techzone.domain.warranty.RMARequest;
import techzone.domain.order.Shipment;

public class WarrantyRepository {
	private TechZoneDatabase _techZoneDatabase;

	public Warranty findById(long aWarrantyId) {
		throw new UnsupportedOperationException();
	}

	public Warranty findBySerialImei(java.lang.String aSerialImei) {
		throw new UnsupportedOperationException();
	}

	public Warranty findByAllocationId(long aAllocationId) {
		throw new UnsupportedOperationException();
	}

	public void saveWarranty(Warranty aWarranty) {
		throw new UnsupportedOperationException();
	}

	public RMARequest findRmaById(long aRmaId) {
		throw new UnsupportedOperationException();
	}

	public void saveRma(RMARequest aRequest) {
		throw new UnsupportedOperationException();
	}

	public Shipment findShipmentByAllocationId(long aAllocationId) {
		throw new UnsupportedOperationException();
	}
}