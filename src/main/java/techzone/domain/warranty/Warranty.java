package techzone.domain.warranty;

import java.time.Instant;
import techzone.domain.order.UnitAllocation;
import java.util.Vector;
import techzone.domain.warranty.RMARequest;

public class Warranty {
	private long _warrantyId;
	private Instant _activatedAt;
	private Instant _expiresAt;
	private java.lang.String _coverageType;
	private WarrantyStatus _warrantyStatus;
	public UnitAllocation _allocation;
	public Vector<RMARequest> _rmaRequests = new Vector<RMARequest>();

	public void activate(Instant aStart, Instant aEnd) {
		throw new UnsupportedOperationException();
	}

	public boolean isValidAt(Instant aAt) {
		throw new UnsupportedOperationException();
	}

	public void expire(Instant aAt) {
		throw new UnsupportedOperationException();
	}

	public void voidCoverage() {
		throw new UnsupportedOperationException();
	}
}