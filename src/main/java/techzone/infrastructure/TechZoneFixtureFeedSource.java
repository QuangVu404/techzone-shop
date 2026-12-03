package techzone.infrastructure;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;
import org.springframework.stereotype.Component;

/** Parser for the versioned, explicitly approved TechZone fixture JSON feed. */
@Component
public class TechZoneFixtureFeedSource {
	public static final String SCHEMA_VERSION = "1";

	private final ObjectMapper objectMapper;
	private final ResourceLoader resourceLoader;

	public TechZoneFixtureFeedSource(ObjectMapper objectMapper, ResourceLoader resourceLoader) {
		this.objectMapper = objectMapper;
		this.resourceLoader = resourceLoader;
	}

	public LoadedFeed load(String expectedSourceKey, String location) {
		Objects.requireNonNull(expectedSourceKey, "expectedSourceKey");
		Objects.requireNonNull(location, "location");
		byte[] payload = read(location);
		String contentHash = sha256(payload);
		try {
			JsonNode root = objectMapper.readTree(payload);
			if (!SCHEMA_VERSION.equals(text(root, "schemaVersion"))) {
				throw new CatalogSourceFormatException("Unsupported fixture feed schemaVersion; expected " + SCHEMA_VERSION);
			}
			String sourceKey = text(root, "sourceKey");
			if (!expectedSourceKey.equals(sourceKey)) {
				throw new CatalogSourceFormatException("Feed sourceKey does not match the configured source");
			}
			Instant collectedAt = instant(root, "collectedAt");
			JsonNode itemsNode = root.get("items");
			if (itemsNode == null || !itemsNode.isArray()) {
				throw new CatalogSourceFormatException("Fixture feed items must be an array");
			}
			List<RawItem> items = new ArrayList<>();
			for (JsonNode item : itemsNode) {
				List<String> images = new ArrayList<>();
				JsonNode imageNode = item.get("imageUrls");
				if (imageNode != null && imageNode.isArray()) {
					imageNode.forEach(image -> images.add(image.asText()));
				}
				List<RawSpecification> specs = new ArrayList<>();
				JsonNode specNode = item.get("specifications");
				if (specNode != null && specNode.isArray()) {
					for (JsonNode spec : specNode) {
						specs.add(new RawSpecification(nullableText(spec, "key"), nullableText(spec, "value"),
								nullableText(spec, "unit")));
					}
				}
				java.util.Map<String, String> metadata = new java.util.LinkedHashMap<>();
				JsonNode metadataNode = item.get("sourceMetadata");
				if (metadataNode != null && metadataNode.isObject()) {
					metadataNode.fields().forEachRemaining(entry -> {
						JsonNode value = entry.getValue();
						if (value != null && !value.isNull()) {
							metadata.put(entry.getKey(), value.isContainerNode() ? value.toString() : value.asText());
						}
					});
				}
				items.add(new RawItem(nullableText(item, "sourceItemKey"), nullableText(item, "brand"),
						nullableText(item, "productName"), nullableText(item, "model"), nullableText(item, "sku"),
						nullableText(item, "category"), nullableText(item, "variantName"),
						nullableText(item, "description"), nullableText(item, "sourceUrl"), images, specs,
						java.util.Map.copyOf(metadata)));
			}
			return new LoadedFeed(sourceKey, location, contentHash, collectedAt, List.copyOf(items), payload);
		} catch (CatalogSourceFormatException exception) {
			throw exception;
		} catch (IOException | DateTimeParseException exception) {
			throw new CatalogSourceFormatException("Fixture feed is not valid schema version " + SCHEMA_VERSION, exception);
		}
	}

	public String fingerprint(String location) {
		return sha256(read(location));
	}

	public CatalogApprovalPayload loadApproval(String location) {
		byte[] payload = read(location);
		try {
			return new CatalogApprovalPayload(objectMapper.readValue(payload,
					techzone.application.service.CatalogApprovalManifest.class), payload);
		} catch (IOException exception) {
			throw new CatalogSourceFormatException("Approval manifest is not valid JSON", exception);
		}
	}

	private byte[] read(String location) {
		Resource resource = resourceLoader.getResource(location);
		if (!resource.exists()) {
			throw new CatalogSourceFormatException("Catalog source does not exist: " + location);
		}
		try (InputStream input = resource.getInputStream()) {
			return input.readAllBytes();
		} catch (IOException exception) {
			throw new CatalogSourceFormatException("Could not read catalog source: " + location, exception);
		}
	}

	private static String text(JsonNode node, String field) {
		String value = nullableText(node, field);
		if (value == null || value.isBlank()) {
			throw new CatalogSourceFormatException("Missing feed field: " + field);
		}
		return value;
	}

	private static String nullableText(JsonNode node, String field) {
		JsonNode value = node.get(field);
		return value == null || value.isNull() ? null : value.asText();
	}

	private static Instant instant(JsonNode node, String field) {
		return Instant.parse(text(node, field));
	}

	public static String sha256(byte[] payload) {
		try {
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(payload));
		} catch (NoSuchAlgorithmException exception) {
			throw new IllegalStateException("SHA-256 is unavailable", exception);
		}
	}

	public record LoadedFeed(String sourceKey, String location, String contentHash,
			Instant collectedAt, List<RawItem> items, byte[] payload) {
		public LoadedFeed {
			items = List.copyOf(items);
			payload = payload.clone();
		}
	}

	public record RawItem(String sourceItemKey, String brand, String productName,
			String model, String sku, String category, String variantName, String description,
			String sourceUrl, List<String> imageUrls, List<RawSpecification> specifications,
			java.util.Map<String,String> sourceMetadata) {
		public RawItem(String sourceItemKey, String brand, String productName, String model, String sku,
				String category, String variantName, String description, String sourceUrl,
				List<String> imageUrls, List<RawSpecification> specifications) {
			this(sourceItemKey,brand,productName,model,sku,category,variantName,description,sourceUrl,imageUrls,specifications,java.util.Map.of());
		}
	}

	public record RawSpecification(String key, String value, String unit) {
	}

	public record CatalogApprovalPayload(techzone.application.service.CatalogApprovalManifest manifest,
			byte[] payload) {
		public CatalogApprovalPayload {
			payload = payload.clone();
		}
	}
}
