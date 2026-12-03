package techzone.infrastructure;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.Map;
import java.util.LinkedHashMap;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;
import org.springframework.stereotype.Component;
import techzone.infrastructure.TechZoneFixtureFeedSource.LoadedFeed;
import techzone.infrastructure.TechZoneFixtureFeedSource.RawItem;
import techzone.infrastructure.TechZoneFixtureFeedSource.RawSpecification;

/** Parser for a pinned TechAPI CC-BY-SA snapshot created by the repository crawler. */
@Component
public class TechApiCatalogSource {
	public static final String SOURCE_KEY = "TECHAPI_CC_BY_SA_V1";
	private static final String SCHEMA_VERSION = "1";
	private static final String LICENSE = "CC-BY-SA-4.0";
	private static final int MAX_PAYLOAD_BYTES = 20 * 1024 * 1024;
	private static final Set<String> CATEGORIES = Set.of("laptop", "smartphone", "monitor", "watch");

	private final ObjectMapper objectMapper;
	private final ResourceLoader resourceLoader;

	public TechApiCatalogSource(ObjectMapper objectMapper, ResourceLoader resourceLoader) {
		this.objectMapper = objectMapper;
		this.resourceLoader = resourceLoader;
	}

	public LoadedFeed load(String expectedSourceKey, String location) {
		if (!SOURCE_KEY.equals(expectedSourceKey)) {
			throw new CatalogSourceFormatException("TechAPI sourceKey must be " + SOURCE_KEY);
		}
		byte[] payload = read(location);
		String contentHash = TechZoneFixtureFeedSource.sha256(payload);
		try {
			JsonNode root = objectMapper.readTree(payload);
			if (!SCHEMA_VERSION.equals(text(root, "schemaVersion"))
					|| !SOURCE_KEY.equals(text(root, "sourceKey"))) {
				throw new CatalogSourceFormatException("TechAPI snapshot schema or sourceKey is invalid");
			}
			if (!LICENSE.equals(text(root, "license"))) {
				throw new CatalogSourceFormatException("TechAPI snapshot must retain CC-BY-SA-4.0 attribution");
			}
			String revision = text(root, "revision");
			if (!revision.matches("[0-9a-f]{40}")) {
				throw new CatalogSourceFormatException("TechAPI snapshot revision must be a pinned commit SHA");
			}
			Instant collectedAt = Instant.parse(text(root, "collectedAt"));
			JsonNode itemsNode = root.get("items");
			if (itemsNode == null || !itemsNode.isArray() || itemsNode.isEmpty()) {
				throw new CatalogSourceFormatException("TechAPI snapshot must contain items");
			}
			List<RawItem> items = new ArrayList<>();
			Set<String> sourceItemKeys = new HashSet<>();
			for (JsonNode item : itemsNode) {
				String sourceItemKey = text(item, "sourceItemKey");
				if (!sourceItemKeys.add(sourceItemKey)) {
					throw new CatalogSourceFormatException("Duplicate TechAPI sourceItemKey: " + sourceItemKey);
				}
				items.add(rawItem(item, revision));
			}
			return new LoadedFeed(SOURCE_KEY, location, contentHash, collectedAt, items, payload);
		} catch (CatalogSourceFormatException exception) {
			throw exception;
		} catch (IOException | DateTimeParseException exception) {
			throw new CatalogSourceFormatException("TechAPI snapshot is invalid", exception);
		}
	}

	public String fingerprint(String location) {
		return TechZoneFixtureFeedSource.sha256(read(location));
	}

	private RawItem rawItem(JsonNode item, String revision) {
		String sourceCategory = text(item, "sourceCategory").toLowerCase(Locale.ROOT);
		if (!CATEGORIES.contains(sourceCategory)) {
			throw new CatalogSourceFormatException("Unsupported TechAPI category: " + sourceCategory);
		}
		JsonNode record = item.get("record");
		if (record == null || !record.isObject()) {
			throw new CatalogSourceFormatException("TechAPI item record is required");
		}
		String name = text(record, "name");
		String slug = text(record, "slug");
		String brand = brand(text(record, "brand"));
		JsonNode sourceUrls = record.get("source_urls");
		if (sourceUrls == null || !sourceUrls.isArray() || sourceUrls.isEmpty()) {
			throw new CatalogSourceFormatException("TechAPI record must retain source_urls: " + slug);
		}
		List<RawSpecification> specifications = specifications(record, sourceCategory, slug, revision,
				sourceUrls.get(0).asText());
		Map<String,String> metadata = new LinkedHashMap<>();
		metadata.put("upstreamSlug",slug);
		metadata.put("sourceCategory",sourceCategory);
		metadata.put("revision",revision);
		metadata.put("repositoryPath",text(item,"repositoryPath"));
		metadata.put("sourceUrls",sourceUrls.toString());
		metadata.put("license","CC-BY-SA-4.0");
		metadata.put("licenseUrl","https://creativecommons.org/licenses/by-sa/4.0/");
		metadata.put("attribution","Data from TechAPI");
		metadata.put("sourceRepository","https://github.com/GetTechAPI/TechAPI");
		metadata.put("changes","Selected and normalized by TechZone; decimal GB; model/configuration separated; not technically verified");
		String path=metadata.get("repositoryPath");
		String expectedSourceItem="techapi-"+sourceCategory+"-"+TechZoneFixtureFeedSource.sha256(
				(sourceCategory+"/"+slug).getBytes(java.nio.charset.StandardCharsets.UTF_8)).substring(0,20);
		if (!path.startsWith("data/"+sourceCategory+"/") || path.contains("..")
				|| !text(item,"recordUrl").equals("https://raw.githubusercontent.com/GetTechAPI/TechAPI/"+revision+"/"+path)
				|| !text(item,"sourceItemKey").equals(expectedSourceItem)) metadata.put("sourceIdentityConflict","true");
		for(var reference:sourceUrls) {
			try {
				var uri=java.net.URI.create(reference.asText());
				if(uri.getHost()==null || !("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme())))
					metadata.put("invalidUpstreamReference","true");
			} catch(IllegalArgumentException invalid) { metadata.put("invalidUpstreamReference","true"); }
		}
		for (String field : List.of("base_model_slug","verified","image_url","image_urls","image_license","image_attribution","device_category","storage_options_gb")) {
			if (record.hasNonNull(field)) metadata.put(field,record.get(field).isContainerNode() ? record.get(field).toString() : record.get(field).asText());
		}
		return new RawItem(text(item, "sourceItemKey"), brand, name, first(value(record,"base_model_slug"),name), null,
				category(sourceCategory), variantName(record, name), description(record, sourceCategory, name),
				text(item, "recordUrl"), List.of(), specifications, Map.copyOf(metadata));
	}

	private static List<RawSpecification> specifications(JsonNode record, String category,
			String slug, String revision, String upstreamUrl) {
		List<RawSpecification> specs = new ArrayList<>();
		add(specs, "TECHAPI_SLUG", slug, null);
		add(specs, "SOURCE_CATEGORY", category, null);
		add(specs, "TECHAPI_REVISION", revision, null);
		add(specs, "UPSTREAM_REFERENCE", upstreamUrl, null);
		add(specs, "DATA_LICENSE", LICENSE, null);
		add(specs, "SOC", value(record,"soc"), null);
		add(specs, "RELEASE_DATE", value(record, "release_date"), null);
		add(specs, "RAM", value(record, "ram_gb"), "GB");
		add(specs, "STORAGE", value(record, "storage_gb"), "GB");
		JsonNode variant = record.path("variant");
		JsonNode memory = variant.path("memory");
		add(specs,"RAM",value(memory,"ram_gb"),"GB");
		add(specs,"STORAGE",value(memory,"storage_gb"),"GB");
		add(specs,"STORAGE_OPTIONS",joined(record.get("storage_options_gb")),"GB");
		add(specs,"REGION",value(variant,"region"),null);
		add(specs,"CELLULAR",value(variant.path("network"),"cellular"),null);
		add(specs,"SIM",value(variant,"sim"),null);
		add(specs,"CONDITION",first(value(record,"condition"),value(variant,"condition")),null);
		add(specs, "CPU", first(value(record, "cpu_name"), value(record, "cpu")), null);
		add(specs, "GPU", first(value(record, "gpu_name"), value(record, "gpu")), null);
		add(specs, "GPU_TYPE", value(record,"gpu_type"),null);
		add(specs, "OS", value(record, "os"), null);
		add(specs, "BATTERY", value(record, "battery_mah"), "MAH");
		add(specs, "WEIGHT", value(record, "weight_g"), "G");
		add(specs, "REFRESH_RATE", value(record, "refresh_hz"), "HZ");
		add(specs, "PANEL_TYPE", value(record, "panel_type"), null);
		add(specs, "ASPECT_RATIO", value(record, "aspect_ratio"), null);
		JsonNode display = record.get("display");
		if (display != null && display.isObject()) {
			add(specs, "DISPLAY_SIZE", value(display, "size_inch"), "INCH");
			add(specs, "DISPLAY_RESOLUTION", value(display, "resolution"), null);
			add(specs, "DISPLAY_TYPE", value(display, "type"), null);
		} else {
			add(specs, "DISPLAY_SIZE", value(record, "size_inch"), "INCH");
			add(specs, "DISPLAY_RESOLUTION", value(record, "resolution"), null);
		}
		JsonNode features = record.get("features");
		if (features != null && features.isObject()) {
			add(specs, "RESPONSE_TIME", value(features, "response_time_ms"), "MS");
			add(specs, "PORTS", joined(features.get("ports")), null);
		}
		JsonNode connectivity = record.get("connectivity");
		if (connectivity != null && connectivity.isObject()) {
			add(specs, "BLUETOOTH", value(connectivity, "bluetooth"), null);
			add(specs, "USB", value(connectivity, "usb"), null);
			add(specs,"WIFI",value(connectivity,"wifi"),null);
			add(specs,"CELLULAR",value(connectivity,"cellular"),null);
		}
		return List.copyOf(specs);
	}

	private static String description(JsonNode record, String category, String name) {
		String release = value(record, "release_date");
		return "Data from TechAPI: " + name + " [" + category
				+ (release == null ? "" : ", released " + release) + "]";
	}

	private static String variantName(JsonNode record, String fallback) {
		List<String> parts = new ArrayList<>();
		String ram = value(record, "ram_gb");
		String storage = value(record, "storage_gb");
		if (ram != null) parts.add(ram + " GB RAM");
		if (storage != null) parts.add(storage + " GB");
		return parts.isEmpty() ? fallback : String.join(" / ", parts);
	}

	private static String category(String sourceCategory) {
		return switch (sourceCategory) {
			case "laptop" -> "computer";
			case "smartphone" -> "smartphone";
			case "monitor" -> "peripheral";
			case "watch" -> "watch"; // No approved TechZone subtype mapping exists.
			default -> throw new CatalogSourceFormatException("Unsupported TechAPI category: " + sourceCategory);
		};
	}

	private static String brand(String raw) {
		return switch (raw.toLowerCase(Locale.ROOT)) {
			case "hp", "lg", "ibm", "tcl", "htc", "nec", "msi", "zte" -> raw.toUpperCase(Locale.ROOT);
			default -> Character.toUpperCase(raw.charAt(0)) + raw.substring(1);
		};
	}

	private byte[] read(String location) {
		Resource resource = resourceLoader.getResource(location);
		if (!resource.exists()) throw new CatalogSourceFormatException("TechAPI snapshot does not exist: " + location);
		try (InputStream input = resource.getInputStream()) {
			byte[] payload = input.readNBytes(MAX_PAYLOAD_BYTES + 1);
			if (payload.length > MAX_PAYLOAD_BYTES) {
				throw new CatalogSourceFormatException("TechAPI snapshot exceeds 20 MiB");
			}
			return payload;
		} catch (IOException exception) {
			throw new CatalogSourceFormatException("Could not read TechAPI snapshot", exception);
		}
	}

	private static void add(List<RawSpecification> specs, String key, String value, String unit) {
		if (value != null && !value.isBlank()) specs.add(new RawSpecification(key, value, unit));
	}

	private static String first(String first, String second) {
		return first == null ? second : first;
	}

	private static String joined(JsonNode node) {
		if (node == null || node.isNull()) return null;
		if (!node.isArray()) return node.asText();
		List<String> values = new ArrayList<>();
		node.forEach(value -> values.add(value.asText()));
		return String.join(", ", values);
	}

	private static String text(JsonNode node, String field) {
		String value = value(node, field);
		if (value == null) throw new CatalogSourceFormatException("Missing TechAPI field: " + field);
		return value;
	}

	private static String value(JsonNode node, String field) {
		JsonNode value = node == null ? null : node.get(field);
		if (value == null || value.isNull() || value.isContainerNode()) return null;
		String text = value.asText().trim();
		return text.isEmpty() ? null : text;
	}
}
