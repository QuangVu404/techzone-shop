package techzone.domain.order;

import java.util.Locale;
import java.util.Objects;
import techzone.domain.customer.FullName;

/**
 * One immutable shipping contact captured per order. Store its recipient name in a dedicated FullName row. Copy the phone, address and optional delivery instructions from validated input. Changes to profiles or address books leave this snapshot intact.\n\nWrite the snapshot values on initial insert. Checkout and order updates preserve the stored snapshot.
 */
public class ShippingContact {
	private long _shippingContactId;
	private java.lang.String _phoneNumber;
	private java.lang.String _addressLine;
	private java.lang.String _ward;
	private java.lang.String _district;
	private java.lang.String _provinceOrCity;
	private java.lang.String _postalCode;
	private java.lang.String _countryCode;
	/**
	 * Optional delivery instructions, copied at checkout with the other shipping details.
	 */
	private java.lang.String _deliveryInstructions;
	public SalesOrder _order;
	public FullName _recipientName;

	public ShippingContact() {
	}

	public ShippingContact(long shippingContactId, String phoneNumber, String addressLine, String ward,
			String district, String provinceOrCity, String postalCode, String countryCode,
			String deliveryInstructions, FullName recipientName) {
		if (shippingContactId < 0) {
			throw new IllegalArgumentException("shippingContactId must not be negative");
		}
		_shippingContactId = shippingContactId;
		_phoneNumber = requireText(phoneNumber, "phoneNumber", 32);
		_addressLine = requireText(addressLine, "addressLine", 255);
		_ward = optional(ward, 255, "ward");
		_district = optional(district, 255, "district");
		_provinceOrCity = optional(provinceOrCity, 255, "provinceOrCity");
		_postalCode = optional(postalCode, 32, "postalCode");
		_countryCode = requireText(countryCode, "countryCode", 2);
		if (!_countryCode.matches("[A-Za-z]{2}")) {
			throw new IllegalArgumentException("countryCode must contain exactly two ASCII letters");
		}
		_countryCode = _countryCode.toUpperCase(Locale.ROOT);
		_deliveryInstructions = optional(deliveryInstructions, 500, "deliveryInstructions");
		_recipientName = Objects.requireNonNull(recipientName, "recipientName");
		_recipientName.attachTo(this);
	}

	public long getShippingContactId() {
		return _shippingContactId;
	}

	public String getPhoneNumber() {
		return _phoneNumber;
	}

	public String getAddressLine() {
		return _addressLine;
	}

	public String getWard() {
		return _ward;
	}

	public String getDistrict() {
		return _district;
	}

	public String getProvinceOrCity() {
		return _provinceOrCity;
	}

	public String getPostalCode() {
		return _postalCode;
	}

	public String getCountryCode() {
		return _countryCode;
	}

	public String getDeliveryInstructions() {
		return _deliveryInstructions;
	}

	public FullName getRecipientName() {
		return _recipientName;
	}

	public SalesOrder getOrder() {
		return _order;
	}

	public void assignId(long shippingContactId) {
		if (_shippingContactId != 0 || shippingContactId <= 0) {
			throw new IllegalStateException("ShippingContact identity can only be assigned once");
		}
		_shippingContactId = shippingContactId;
	}

	public void attachTo(SalesOrder order) {
		_order = Objects.requireNonNull(order, "order");
		_recipientName.attachTo(this);
	}

	private static String requireText(String value, String name, int maxLength) {
		String normalized = Objects.requireNonNull(value, name).trim();
		if (FullName.isBlank(normalized) || normalized.length() > maxLength) {
			throw new IllegalArgumentException(name + " must contain 1 to " + maxLength + " characters");
		}
		return normalized;
	}

	private static String optional(String value, int maxLength, String name) {
		if (FullName.isBlank(value)) {
			return null;
		}
		String normalized = value.trim();
		if (normalized.length() > maxLength) {
			throw new IllegalArgumentException(name + " must not exceed " + maxLength + " characters");
		}
		return normalized;
	}
}
