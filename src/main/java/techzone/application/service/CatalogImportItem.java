package techzone.application.service;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import techzone.infrastructure.TechZoneFixtureFeedSource;

public record CatalogImportItem(String sourceItemKey, String identityKey, String brand,
		String productName, String model, String sku, String category, String variantName,
		String description, String sourceUrl, Instant collectedAt, List<String> imageUrls,
		List<Specification> specifications, String recordHash, Map<String,String> sourceMetadata) {
	public CatalogImportItem {
		imageUrls = imageUrls == null ? List.of() : List.copyOf(imageUrls);
		specifications = specifications == null ? List.of() : List.copyOf(specifications);
		sourceMetadata = sourceMetadata == null ? Map.of() : Map.copyOf(sourceMetadata);
	}

	public String productIdentityKey() {
		String value = String.join("|", brand == null ? "" : brand, category == null ? "" : category,
				model == null ? "" : model).toUpperCase(Locale.ROOT);
		return TechZoneFixtureFeedSource.sha256(value.getBytes(StandardCharsets.UTF_8));
	}

	public record Specification(String key, String value, String unit) {
	}
}
