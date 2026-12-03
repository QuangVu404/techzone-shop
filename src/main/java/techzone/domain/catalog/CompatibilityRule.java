package techzone.domain.catalog;

import java.time.Instant;
import java.math.BigDecimal;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.function.Predicate;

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

	/** A reviewed pair is necessary; unrelated verified facts cannot satisfy its technical policy. */
	public boolean hasVerifiedTechnicalEvidence() {
		if (!_isApproved || _verifiedAt == null || isBlank(_rationale) || isBlank(_ruleType)
				|| _primaryVariant == null || _accessoryVariant == null
				|| _primaryVariant.getVariantId() == _accessoryVariant.getVariantId()) return false;
		return switch (_ruleType.trim().toUpperCase(Locale.ROOT)) {
			case "HID", "HID_BLUETOOTH" -> fact(_primaryVariant, "BLUETOOTH",
					v -> v.matches("(?i)(?:bluetooth\\s*)?[1-9][0-9]*(?:\\.[0-9]+)*"))
					&& fact(_accessoryVariant, "CONNECTOR", v -> token(v, "bluetooth"));
			case "USB_C_DOCK" -> usbHost(true) && usbAccessory();
			case "USB_C_PD" -> usbHost(false) && usbAccessory();
			case "USB_C_DATA" -> isAccessoryType("Cable")
					&& fact(_primaryVariant, "USB_DATA_CONNECTOR", CompatibilityRule::usbC)
					&& fact(_accessoryVariant, "CABLE_CONNECTORS", "USB-C - USB-C"::equalsIgnoreCase)
					&& fact(_accessoryVariant, "DATA_TRANSFER_SUPPORTED", "Có"::equalsIgnoreCase);
			case "USB_C_BASIC_CHARGER" -> _primaryVariant.getProduct() instanceof Smartphone && isAccessoryType("Charger")
					&& fact(_primaryVariant, "CONNECTOR", CompatibilityRule::usbC)
					&& outputUsbC(_accessoryVariant)
					&& fact(_accessoryVariant, "BASIC_OUTPUT_VOLTAGE", "5"::equals)
					&& "V".equalsIgnoreCase(verified(_accessoryVariant, "BASIC_OUTPUT_VOLTAGE").getUnit())
					&& watts(_accessoryVariant, "POWER_DELIVERY") != null;
			case "USB_C_CHARGER" -> fact(_primaryVariant, "CONNECTOR", CompatibilityRule::usbC)
					&& outputUsbC(_accessoryVariant)
					&& watts(_primaryVariant, "CHARGING_WIRED") != null
					&& watts(_accessoryVariant, "POWER_DELIVERY") != null
					&& watts(_accessoryVariant, "POWER_DELIVERY")
							.compareTo(watts(_primaryVariant, "CHARGING_WIRED")) >= 0;
			case "MODEL_FIT" -> verified(_primaryVariant, "DEVICE_MODEL") != null
					&& fact(_accessoryVariant, "SUPPORTED_MODEL", v -> v.equalsIgnoreCase(
							verified(_primaryVariant, "DEVICE_MODEL").getSpecValue().trim()));
			default -> false;
		};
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

	private boolean usbHost(boolean display) {
		return fact(_primaryVariant, "PORTS", v -> usbC(v) && token(v, "power delivery")
				&& (!display || token(v, "displayport")));
	}

	private boolean isAccessoryType(String type) {
		return _accessoryVariant.getProduct() instanceof MobileAccessory accessory
				&& type.equals(accessory.getAccessoryType());
	}

	private boolean usbAccessory() {
		return fact(_accessoryVariant, "CONNECTOR", CompatibilityRule::usbC)
				&& watts(_accessoryVariant, "POWER_DELIVERY") != null;
	}

	private static TechnicalSpec verified(ProductVariant variant, String key) {
		List<TechnicalSpec> facts = variant.getTechnicalSpecs().stream()
				.filter(s -> key.equalsIgnoreCase(s.getSpecKey().trim())).toList();
		// Ambiguous duplicate keys and unverified source values fail closed.
		return facts.size() == 1 && facts.getFirst().hasIntentionalVerification() ? facts.getFirst() : null;
	}

	private static boolean fact(ProductVariant variant, String key, Predicate<String> accepts) {
		TechnicalSpec spec = verified(variant, key);
		return spec != null && accepts.test(spec.getSpecValue().trim());
	}

	private static BigDecimal watts(ProductVariant variant, String key) {
		TechnicalSpec spec = verified(variant, key);
		if (spec == null || !"W".equalsIgnoreCase(spec.getUnit())
				|| !spec.getSpecValue().matches("[0-9]{1,4}(?:\\.[0-9]{1,3})?")) return null;
		BigDecimal value = new BigDecimal(spec.getSpecValue());
		return value.signum() > 0 ? value : null;
	}

	private static boolean usbC(String value) {
		return !negated(value) && value.toLowerCase(Locale.ROOT).replace('\u2011', '-').replace('\u2010', '-')
				.matches("(?s).*\\b(?:usb[ -]?(?:type[ -]?)?c|type[ -]?c)\\b.*");
	}

	private static boolean token(String value, String token) {
		return !negated(value) && value.toLowerCase(Locale.ROOT).contains(token);
	}

	private static boolean negated(String value) {
		return value.toLowerCase(Locale.ROOT).matches("(?s).*\\b(?:no|not|without|unsupported|không)\\b.*");
	}

	private static boolean outputUsbC(ProductVariant variant) {
		boolean explicitOutput = variant.getTechnicalSpecs().stream()
				.anyMatch(s -> "OUTPUT_CONNECTOR".equalsIgnoreCase(s.getSpecKey().trim()));
		return fact(variant, explicitOutput ? "OUTPUT_CONNECTOR" : "CONNECTOR", CompatibilityRule::usbC);
	}

	private static boolean isBlank(String value) {
		return value == null || value.isBlank();
	}
}
