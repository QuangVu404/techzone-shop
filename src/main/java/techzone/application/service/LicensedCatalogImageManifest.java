package techzone.application.service;

import java.time.Instant;
import java.util.List;

public record LicensedCatalogImageManifest(String schemaVersion, String sourceKey, Instant collectedAt,
		String purpose, String reviewedBy, Instant reviewedAt, List<Image> images) {
	public record Image(String sourceItemKey, String resourceLocation, String expectedSha256, String sourceUrl,
			String licenseCode, String licenseUrl, String attribution, String rightsEvidence, List<Binding> bindings) {}
	public record Binding(String targetSku, String scope) {}
}
