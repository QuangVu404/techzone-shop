package techzone.domain.warranty;

import java.time.Instant;
import techzone.domain.catalog.ProductVariant;

/**
 * Replacement is currently modeled through selectReplacement and the replacement variant link. UC-06 records an RMA request. A separate resolution hierarchy requires confirmation of the repair workflow, approval points and whether an RMA may have more than one resolution.\nThe customer must be the owner of the order covered by the warranty. Validate principal and eligibility in the use case.
 */
public class RMARequest {
	private long _rmaId;
	private long _customerId;
	private java.lang.String _problemDescription;
	private java.lang.String _reasonCode;
	private RMAStatus _rmaStatus;
	private Instant _createdAt;
	public Warranty _warranty;
	public ProductVariant _replacementVariant;

	public void approve() {
		throw new UnsupportedOperationException();
	}

	public void reject() {
		throw new UnsupportedOperationException();
	}

	public void selectReplacement(long aVariantId) {
		throw new UnsupportedOperationException();
	}

	public void close() {
		throw new UnsupportedOperationException();
	}
}