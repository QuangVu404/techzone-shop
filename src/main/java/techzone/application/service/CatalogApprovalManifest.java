package techzone.application.service;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

public record CatalogApprovalManifest(String sourceKey, String contentHash,
		List<Approval> approvals, String purpose, String reviewedBy, Instant reviewedAt) {
	public CatalogApprovalManifest(String sourceKey, String contentHash, List<Approval> approvals) {
		this(sourceKey, contentHash, approvals, null, null, null);
	}
	public CatalogApprovalManifest {
		approvals = approvals == null ? List.of() : List.copyOf(approvals);
	}

	public record Approval(String sourceItemKey, boolean approved, String assignedSku,
			BigDecimal price, BigDecimal salePrice, Integer warrantyMonths, Boolean active) {
	}
}
