package techzone.domain.customer;

import java.util.Objects;
import techzone.domain.order.ShippingContact;

/**
 * Persisted full name with the submitted display name and optional name components. A profile and an order snapshot each own their own name row. Allocate a distinct ID for the order snapshot, even when the name text matches a profile.\n\nName values are writable in ORM so the initial insert includes displayName. The checkout aggregate treats its recipient name as a snapshot.
 */
public class FullName {
	private long _fullNameId;
	private java.lang.String _displayName;
	private java.lang.String _familyName;
	private java.lang.String _middleName;
	private java.lang.String _givenName;
	public User _profileOwner;
	public ShippingContact _shippingOwner;

	public FullName() {
	}

	public FullName(long fullNameId, String displayName, String familyName, String middleName,
			String givenName) {
		if (fullNameId < 0) {
			throw new IllegalArgumentException("fullNameId must not be negative");
		}
		_fullNameId = fullNameId;
		_displayName = requireText(displayName, "displayName", 255);
		_familyName = optional(familyName, 255, "familyName");
		_middleName = optional(middleName, 255, "middleName");
		_givenName = optional(givenName, 255, "givenName");
	}

	public long getFullNameId() {
		return _fullNameId;
	}

	public String getDisplayName() {
		return _displayName;
	}

	public String getFamilyName() {
		return _familyName;
	}

	public String getMiddleName() {
		return _middleName;
	}

	public String getGivenName() {
		return _givenName;
	}

	public void assignId(long fullNameId) {
		if (_fullNameId != 0 || fullNameId <= 0) {
			throw new IllegalStateException("FullName identity can only be assigned once");
		}
		_fullNameId = fullNameId;
	}

	public void attachTo(ShippingContact shippingContact) {
		_shippingOwner = Objects.requireNonNull(shippingContact, "shippingContact");
		_profileOwner = null;
	}

	private static String requireText(String value, String name, int maxLength) {
		String normalized = Objects.requireNonNull(value, name).trim();
		if (isBlank(normalized) || normalized.length() > maxLength) {
			throw new IllegalArgumentException(name + " must contain 1 to " + maxLength + " characters");
		}
		return normalized;
	}

	private static String optional(String value, int maxLength, String name) {
		if (isBlank(value)) {
			return null;
		}
		String normalized = value.trim();
		if (normalized.length() > maxLength) {
			throw new IllegalArgumentException(name + " must not exceed " + maxLength + " characters");
		}
		return normalized;
	}

	/** Unicode White_Space plus Java separators and BOM; shared by checkout DTO/domain. */
	public static boolean isBlank(String value) {
		return value == null || value.codePoints().allMatch(c -> Character.isWhitespace(c)
				|| Character.isSpaceChar(c) || c == 0x85 || c == 0xfeff);
	}
}
