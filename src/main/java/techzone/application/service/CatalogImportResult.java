package techzone.application.service;

import java.time.Instant;

public record CatalogImportResult(long batchId, String sourceKey, String contentHash,
		String status, int addedCount, int updatedCount, int skippedCount, int reviewCount,
		Instant importedAt, boolean replay) {
}
