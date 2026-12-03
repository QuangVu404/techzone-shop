package techzone.domain.catalog;

import java.time.Instant;
import java.util.Objects;

/**
 * Use canonical keys RAM and STORAGE for numeric capacities. Store the decimal value as text and use GB as the canonical unit.
 */
public class TechnicalSpec {
	private long _id;
	private java.lang.String _specKey;
	private java.lang.String _specValue;
	private java.lang.String _unit;
	private java.lang.String _source;
	private Instant _verifiedAt;
	private boolean _verificationAttested;
	public ProductVariant _variant;

	public TechnicalSpec() {
	}

	public TechnicalSpec(long id, String specKey, String specValue, String unit,
			String source, Instant verifiedAt) {
		this(id, specKey, specValue, unit, source, verifiedAt,
				!"TECHZONE_TGDD_V1".equals(source) && !"TECHAPI_CC_BY_SA_V1".equals(source)
						&& !"TECHZONE_FIXTURE_V1".equals(source));
	}

	public TechnicalSpec(long id, String specKey, String specValue, String unit,
			String source, Instant verifiedAt, boolean verificationAttested) {
		_id = id;
		_specKey = Objects.requireNonNull(specKey, "specKey");
		_specValue = Objects.requireNonNull(specValue, "specValue");
		_unit = unit;
		_source = source;
		_verifiedAt = verifiedAt;
		_verificationAttested = verificationAttested;
	}

	public void markVerified(Instant aAt) {
		_verifiedAt = Objects.requireNonNull(aAt, "at");
		_verificationAttested = true;
	}

	public boolean hasIntentionalVerification() {
		return _verifiedAt != null && _verificationAttested && hasTechnicalContent(_specKey, _specValue, _source);
	}

	public static boolean hasTechnicalContent(String key, String value, String source) {
		return isTechnicalFactKey(key) && value != null && !value.isBlank() && source != null && !source.isBlank();
	}

	public static boolean isTechnicalFactKey(String key) {
		if (key == null || key.isBlank()) return false;
		String normalized = key.trim().toUpperCase(java.util.Locale.ROOT);
		return !normalized.startsWith("TECHAPI_") && !normalized.startsWith("SOURCE_")
				&& !java.util.Set.of("MODEL","DATA_LICENSE","UPSTREAM_REFERENCE","UPSTREAM_REFERENCES",
						"UPSTREAM_VERIFIED","RELEASE_DATE","CONDITION","STORAGE_OPTIONS").contains(normalized);
	}

	public long getId() {
		return _id;
	}

	public String getSpecKey() {
		return _specKey;
	}

	public String getSpecValue() {
		return _specValue;
	}

	public String getUnit() {
		return _unit;
	}

	public String getSource() {
		return _source;
	}

	public Instant getVerifiedAt() {
		return _verifiedAt;
	}

	public void attachTo(ProductVariant variant) {
		_variant = Objects.requireNonNull(variant, "variant");
	}
}
