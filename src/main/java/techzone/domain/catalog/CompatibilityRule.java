package techzone.domain.catalog;

import java.time.Instant;
import java.util.Objects;

public class CompatibilityRule {
	private long _ruleId;
	private boolean _isApproved;
	private java.lang.String _ruleType;
	private java.lang.String _rationale;
	private Instant _verifiedAt;
	/**
	 * /**
	 *  * Derived collection of rules whose primaryVariant is this variant. Reuse compatibility_rule.primary_variant_id.
	 *  * /
	 */
	public ProductVariant _defines;
	public ProductVariant _primaryVariant;
	public ProductVariant _accessoryVariant;

	public CompatibilityRule() {
	}

	public CompatibilityRule(long ruleId, boolean isApproved, String ruleType, String rationale,
			Instant verifiedAt, ProductVariant primaryVariant, ProductVariant accessoryVariant) {
		_ruleId = ruleId;
		_isApproved = isApproved;
		_ruleType = Objects.requireNonNull(ruleType, "ruleType");
		_rationale = rationale;
		_verifiedAt = verifiedAt;
		_primaryVariant = Objects.requireNonNull(primaryVariant, "primaryVariant");
		_accessoryVariant = Objects.requireNonNull(accessoryVariant, "accessoryVariant");
		_defines = primaryVariant;
	}

	public boolean matches(long aPrimaryId, long aAccessoryId) {
		return _isApproved && _primaryVariant.getVariantId() == aPrimaryId
				&& _accessoryVariant.getVariantId() == aAccessoryId;
	}

	/**
	 * The current schema has no mandatory-spec mapping. Treat a reviewed rule plus sourced,
	 * verified facts on both variants as the minimum technical evidence for automatic display.
	 */
	public boolean hasVerifiedTechnicalEvidence() {
		return _isApproved && _verifiedAt != null && !isBlank(_rationale)
				&& hasVerifiedSpec(_primaryVariant) && hasVerifiedSpec(_accessoryVariant);
	}

	public void approve(Instant aAt) {
		_isApproved = true;
		_verifiedAt = Objects.requireNonNull(aAt, "at");
	}

	public void reject(java.lang.String aReason, Instant aAt) {
		_isApproved = false;
		_rationale = Objects.requireNonNull(aReason, "reason");
		_verifiedAt = Objects.requireNonNull(aAt, "at");
	}

	public long getRuleId() {
		return _ruleId;
	}

	public boolean isApproved() {
		return _isApproved;
	}

	public String getRuleType() {
		return _ruleType;
	}

	public String getRationale() {
		return _rationale;
	}

	public Instant getVerifiedAt() {
		return _verifiedAt;
	}

	public ProductVariant getPrimaryVariant() {
		return _primaryVariant;
	}

	public ProductVariant getAccessoryVariant() {
		return _accessoryVariant;
	}

	private static boolean hasVerifiedSpec(ProductVariant variant) {
		return variant.getTechnicalSpecs().stream().anyMatch(specification ->
				specification.hasIntentionalVerification() && !isBlank(specification.getSource())
						&& !isBlank(specification.getSpecKey()) && !isBlank(specification.getSpecValue()));
	}

	private static boolean isBlank(String value) {
		return value == null || value.isBlank();
	}
}
