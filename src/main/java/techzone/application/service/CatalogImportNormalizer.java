package techzone.application.service;

import java.math.BigDecimal;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;
import techzone.domain.discovery.SearchRequest;
import techzone.infrastructure.CatalogImageValidator;
import techzone.infrastructure.TechZoneFixtureFeedSource;
import techzone.domain.catalog.TechnicalSpec;

@Component
public class CatalogImportNormalizer {
	public static final String VERSION = "8B2";
	private static final Pattern SKU = Pattern.compile("[A-Z0-9][A-Z0-9._-]{2,254}");
	private static final Map<String, String> CATEGORIES = Map.ofEntries(
			Map.entry("COMPUTER", "Computer"), Map.entry("LAPTOP", "Computer"),
			Map.entry("NOTEBOOK", "Computer"), Map.entry("SMARTPHONE", "Smartphone"),
			Map.entry("PHONE", "Smartphone"), Map.entry("PERIPHERAL", "Peripheral"),
			Map.entry("MOUSE", "Peripheral"), Map.entry("KEYBOARD", "Peripheral"),
			Map.entry("DOCK", "Peripheral"), Map.entry("MOBILEACCESSORY", "MobileAccessory"),
			Map.entry("MOBILE ACCESSORY", "MobileAccessory"), Map.entry("ACCESSORY", "MobileAccessory"));

	private final CatalogImageValidator imageValidator;

	public CatalogImportNormalizer(CatalogImageValidator imageValidator) {
		this.imageValidator = imageValidator;
	}

	public NormalizationResult normalize(TechZoneFixtureFeedSource.RawItem raw, java.time.Instant collectedAt) {
		Set<String> reasons = new LinkedHashSet<>();
		String sourceItemKey = text(raw.sourceItemKey());
		if (sourceItemKey == null) {
			reasons.add("MISSING_SOURCE_ITEM_KEY");
		}
		String brand = normalizeBrand(raw.brand());
		String model = text(raw.model());
		if (model == null) {
			reasons.add("MISSING_MODEL");
		}
		String sku = normalizeSku(raw.sku(), reasons);
		String category = normalizeCategory(raw.category());
		if ("watch".equalsIgnoreCase(raw.category())) reasons.add("CATEGORY_MAPPING_REQUIRED:watch");
		if (brand == null || category == null) {
			reasons.add(brand == null ? "MISSING_BRAND" : "INVALID_CATEGORY");
		}

		Map<String, CatalogImportItem.Specification> specs = new LinkedHashMap<>();
		for (TechZoneFixtureFeedSource.RawSpecification rawSpec : raw.specifications()) {
			CatalogImportItem.Specification spec = normalizeSpec(rawSpec, reasons);
			if (spec == null) {
				continue;
			}
			CatalogImportItem.Specification existing = specs.putIfAbsent(spec.key(), spec);
			if (existing != null && !existing.equals(spec)) {
				reasons.add("SPEC_CONFLICT:" + spec.key());
			}
		}
		if (model != null) {
			CatalogImportItem.Specification modelSpec = new CatalogImportItem.Specification("MODEL", model, null);
			CatalogImportItem.Specification existing = specs.putIfAbsent("MODEL", modelSpec);
			if (existing != null && !existing.value().equalsIgnoreCase(model)) {
				reasons.add("SPEC_CONFLICT:MODEL");
			}
		}
		if (specs.keySet().stream().noneMatch(TechnicalSpec::isTechnicalFactKey)) {
			reasons.add("MISSING_TECHNICAL_SPEC");
		}
		boolean techApi = raw.sourceMetadata() != null && raw.sourceMetadata().containsKey("upstreamSlug");
		if (techApi) validateTechApiConfiguration(raw, specs, reasons);

		String identity = sku == null ? modelIdentity(brand, model, specs) : "SKU:" + sku;
		if (identity == null) {
			reasons.add("MISSING_VARIANT_IDENTITY");
		}
		String sourceUrl = normalizeSourceUrl(raw.sourceUrl(), reasons);
		List<String> images = normalizeImages(raw.imageUrls(), reasons);
		String productName = text(raw.productName());
		if (productName == null && brand != null && model != null) {
			productName = brand + " " + model;
		}
		if (productName == null) {
			reasons.add("MISSING_PRODUCT_NAME");
		}
		String variantName = text(raw.variantName());
		if (techApi) variantName = derivedVariantName(specs);
		if (variantName == null) {
			variantName = derivedVariantName(specs);
		}
		if (variantName == null) {
			reasons.add("MISSING_VARIANT_NAME");
		}
		if (variantName != null && variantName.length()>255) reasons.add("VARIANT_NAME_TOO_LONG");
		List<CatalogImportItem.Specification> orderedSpecs = specs.values().stream()
				.sorted(Comparator.comparing(CatalogImportItem.Specification::key)
						.thenComparing(spec -> spec.unit() == null ? "" : spec.unit()))
				.toList();
		String canonical = String.join("\u001f", safe(sourceItemKey), safe(identity), safe(brand),
				safe(productName), safe(model), safe(sku), safe(category), safe(variantName),
				safe(text(raw.description())), safe(sourceUrl), String.join("\u001e", images),
				orderedSpecs.stream().map(spec -> spec.key() + "=" + spec.value() + "@" + safe(spec.unit()))
						.collect(java.util.stream.Collectors.joining("\u001e")))
				+ (raw.sourceMetadata() == null || raw.sourceMetadata().isEmpty() ? "" : new java.util.TreeMap<>(raw.sourceMetadata()).toString());
		String recordHash = TechZoneFixtureFeedSource.sha256(canonical.getBytes(StandardCharsets.UTF_8));
		CatalogImportItem normalized = new CatalogImportItem(sourceItemKey, identity, brand, productName,
				model, sku, category, variantName, text(raw.description()), sourceUrl, collectedAt,
				images, orderedSpecs, recordHash, raw.sourceMetadata());
		return new NormalizationResult(normalized, reasons.isEmpty() ? null : String.join(";", reasons));
	}

	private static void validateTechApiConfiguration(TechZoneFixtureFeedSource.RawItem raw,
			Map<String,CatalogImportItem.Specification> specs, Set<String> reasons) {
		String sourceCategory = raw.sourceMetadata().get("sourceCategory");
		if(raw.sourceMetadata().containsKey("sourceIdentityConflict")) reasons.add("SOURCE_IDENTITY_CONFLICT");
		if(raw.sourceMetadata().containsKey("invalidUpstreamReference")) reasons.add("INVALID_UPSTREAM_REFERENCE");
		if (!raw.sourceMetadata().containsKey("base_model_slug")) reasons.add("MISSING_BASE_MODEL_IDENTITY");
		if (Pattern.compile("(?i)\\b(renewed|used|refurbished|open[ -]box|second[ -]hand)\\b")
				.matcher(safe(raw.productName()) + " " + safe(raw.description())).find()
				|| (specs.containsKey("CONDITION") && !specs.get("CONDITION").value().equalsIgnoreCase("new"))) {
			reasons.add("CONDITION_POLICY_REVIEW");
		}
		List<String> required = switch (safe(sourceCategory)) {
			case "laptop" -> List.of("RAM","STORAGE","CPU","GPU","DISPLAY_SIZE");
			case "smartphone" -> List.of("RAM","STORAGE","SOC","DISPLAY_SIZE");
			case "monitor" -> List.of("DISPLAY_SIZE","DISPLAY_RESOLUTION");
			default -> List.of();
		};
		for (String key : required) {
			if (!specs.containsKey(key) || ((key.equals("RAM") || key.equals("STORAGE"))
					&& new BigDecimal(specs.get(key).value()).signum() <= 0)) reasons.add("MISSING_SKU_SPEC:" + key);
		}
		if (specs.containsKey("STORAGE_OPTIONS") && !specs.containsKey("STORAGE")) reasons.add("UNRESOLVED_STORAGE_OPTIONS");
		String declared = raw.sourceMetadata().get("device_category");
		// device_category also contains marketing segments such as Gaming, General and Thin & Light.
		if (declared != null && Set.of("tablet","watch","smartwatch","smartphone","monitor","desktop")
				.contains(declared.toLowerCase(Locale.ROOT)) && !declared.equalsIgnoreCase(sourceCategory)) {
			reasons.add("SOURCE_CATEGORY_CONFLICT");
		}
	}

	private static CatalogImportItem.Specification normalizeSpec(
			TechZoneFixtureFeedSource.RawSpecification raw, Set<String> reasons) {
		String key = text(raw.key());
		String value = text(raw.value());
		if (key == null || value == null) {
			reasons.add("INVALID_SPEC");
			return null;
		}
		key = key.toUpperCase(Locale.ROOT).replaceAll("\\s+", "_");
		if (key.length()>255 || value.length()>255) { reasons.add("SPEC_VALUE_TOO_LONG:"+key); return null; }
		String unit = text(raw.unit());
		if (key.equals("RAM") || key.equals("STORAGE")) {
			try {
				BigDecimal gb = SearchRequest.normalizeCapacityGb(value + (unit == null ? "" : " " + unit));
				return new CatalogImportItem.Specification(key, gb.stripTrailingZeros().toPlainString(), "GB");
			} catch (IllegalArgumentException exception) {
				reasons.add("INVALID_UNIT:" + key);
				return null;
			}
		}
		return new CatalogImportItem.Specification(key, value,
				unit == null ? null : unit.toUpperCase(Locale.ROOT));
	}

	private List<String> normalizeImages(List<String> rawImages, Set<String> reasons) {
		LinkedHashSet<String> images = new LinkedHashSet<>();
		for (String rawImage : rawImages) {
			try {
				images.add(imageValidator.normalize(rawImage));
			} catch (IllegalArgumentException exception) {
				reasons.add("INVALID_IMAGE:" + safe(text(rawImage)));
			}
		}
		return List.copyOf(images);
	}

	private static String normalizeSourceUrl(String raw, Set<String> reasons) {
		String value = text(raw);
		if (value == null) {
			reasons.add("MISSING_SOURCE_URL");
			return null;
		}
		try {
			URI uri = new URI(value).normalize();
			if (uri.getHost() == null || !("http".equalsIgnoreCase(uri.getScheme())
					|| "https".equalsIgnoreCase(uri.getScheme()))) {
				throw new URISyntaxException(value, "source URL must use HTTP or HTTPS");
			}
			return uri.toASCIIString();
		} catch (URISyntaxException exception) {
			reasons.add("INVALID_SOURCE_URL");
			return value;
		}
	}

	private static String normalizeSku(String raw, Set<String> reasons) {
		String value = text(raw);
		if (value == null) {
			return null;
		}
		String sku = value.toUpperCase(Locale.ROOT).replaceAll("\\s+", "-");
		if (!SKU.matcher(sku).matches()) {
			reasons.add("INVALID_SKU");
		}
		return sku;
	}

	private static String normalizeBrand(String raw) {
		String value = text(raw);
		if (value == null) {
			return null;
		}
		return switch (value.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "")) {
			case "TECHZONE" -> "TechZone";
			case "ORBIT", "ORBITTECHNOLOGIES" -> "Orbit";
			default -> value;
		};
	}

	private static String normalizeCategory(String raw) {
		String value = text(raw);
		return value == null ? null : CATEGORIES.get(value.toUpperCase(Locale.ROOT).replaceAll("[-_]", " ").trim());
	}

	private static String modelIdentity(String brand, String model,
			Map<String, CatalogImportItem.Specification> specs) {
		if (brand == null || model == null || specs.isEmpty()) {
			return null;
		}
		String configuration = specs.values().stream().filter(spec -> TechnicalSpec.isTechnicalFactKey(spec.key())
				&& !spec.key().equals("STORAGE_OPTIONS"))
				.sorted(Comparator.comparing(CatalogImportItem.Specification::key))
				.map(spec -> spec.key() + '=' + spec.value().toUpperCase(Locale.ROOT) + safe(spec.unit()))
				.collect(java.util.stream.Collectors.joining("|"));
		if (configuration.isEmpty()) {
			return null;
		}
		String prefix = "MODEL:" + brand.toUpperCase(Locale.ROOT) + '|' + model.toUpperCase(Locale.ROOT) + '|';
		String readable = prefix + configuration;
		if (readable.length() <= 500) {
			return readable;
		}
		String compact = prefix + "SHA256=" + TechZoneFixtureFeedSource.sha256(
				configuration.getBytes(StandardCharsets.UTF_8));
		return compact.length() <= 500 ? compact : "MODEL_SHA256:" + TechZoneFixtureFeedSource.sha256(
				readable.getBytes(StandardCharsets.UTF_8));
	}

	private static String derivedVariantName(Map<String, CatalogImportItem.Specification> specs) {
		List<String> values = new ArrayList<>();
		for (String key : List.of("RAM", "STORAGE", "CPU", "GPU", "SOC", "DISPLAY_SIZE", "DISPLAY_RESOLUTION",
				"REFRESH_RATE", "CELLULAR", "REGION", "COLOR")) {
			CatalogImportItem.Specification spec = specs.get(key);
			if (spec != null) {
				values.add(spec.value() + (spec.unit() == null ? "" : " " + spec.unit()));
			}
		}
		return values.isEmpty() ? null : String.join(" / ", values);
	}

	private static String text(String value) {
		return value == null || value.isBlank() ? null : value.trim().replaceAll("\\s+", " ");
	}

	private static String safe(String value) {
		return value == null ? "" : value;
	}

	public record NormalizationResult(CatalogImportItem item, String reviewReason) {
	}
}
