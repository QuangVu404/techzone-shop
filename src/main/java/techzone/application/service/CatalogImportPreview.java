package techzone.application.service;

import java.time.Instant;
import java.util.List;

public record CatalogImportPreview(long batchId, String sourceKey, String sourceLocation,
		String contentHash, Instant collectedAt, String status, int addCount, int updateCount,
		int skipCount, int reviewCount, List<PreviewItem> items) {
	public CatalogImportPreview {
		items = List.copyOf(items);
	}

	public record PreviewItem(long itemId, String sourceItemKey, String identityKey,
			String action, String reviewReason, String approvalStatus,
			Long importedVariantId, CatalogImportItem normalized) {
	}
}
