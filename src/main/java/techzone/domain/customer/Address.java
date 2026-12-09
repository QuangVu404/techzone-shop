package techzone.domain.customer;

import java.util.Objects;

/**
 * An address-book entry owned by a single Customer. Retain addressId when the label or postal fields change. Select the default through Customer. Historical order shipping data resides in ShippingContact.
 */
public class Address {
	private long _addressId;
	private java.lang.String _label;
	private java.lang.String _addressLine;
	private java.lang.String _ward;
	private java.lang.String _district;
	private java.lang.String _provinceOrCity;
	private java.lang.String _postalCode;
	private java.lang.String _countryCode;
	private boolean _isDefault;
	public Customer _customer;

	public Address() {
	}

	public Address(long addressId, String label, String addressLine, String ward, String district,
			String provinceOrCity, String postalCode, String countryCode, boolean isDefault, Customer customer) {
		if (addressId < 0) {
			throw new IllegalArgumentException("addressId must not be negative");
		}
		_addressId = addressId;
		_isDefault = isDefault;
		_customer = customer;
		applyFields(label, addressLine, ward, district, provinceOrCity, postalCode, countryCode);
	}

	/**
	 * Validate the label and postal fields together before changing the address. Keep addressId and default selection.
	 */
	public void update(java.lang.String aLabel, java.lang.String aAddressLine, java.lang.String aWard,
			java.lang.String aDistrict, java.lang.String aProvinceOrCity, java.lang.String aPostalCode,
			java.lang.String aCountryCode) {
		applyFields(aLabel, aAddressLine, aWard, aDistrict, aProvinceOrCity, aPostalCode, aCountryCode);
	}

	public long getAddressId() {
		return _addressId;
	}

	public String getLabel() {
		return _label;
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

	public boolean isDefault() {
		return _isDefault;
	}

	public Customer getCustomer() {
		return _customer;
	}

	void attachTo(Customer customer, long addressId) {
		if (addressId <= 0) {
			throw new IllegalArgumentException("addressId must be positive");
		}
		_customer = Objects.requireNonNull(customer, "customer");
		_addressId = addressId;
	}

	void markDefault(boolean isDefault) {
		_isDefault = isDefault;
	}

	private void applyFields(String label, String addressLine, String ward, String district,
			String provinceOrCity, String postalCode, String countryCode) {
		String normalizedAddressLine = requireText(addressLine, "addressLine");
		String normalizedCountryCode = requireText(countryCode, "countryCode");
		_label = trimOrNull(label);
		_addressLine = normalizedAddressLine;
		_ward = trimOrNull(ward);
		_district = trimOrNull(district);
		_provinceOrCity = trimOrNull(provinceOrCity);
		_postalCode = trimOrNull(postalCode);
		_countryCode = normalizedCountryCode;
	}

	private static String requireText(String value, String field) {
		if (value == null || value.trim().isEmpty()) {
			throw new IllegalArgumentException(field + " must not be blank");
		}
		return value.trim();
	}

	private static String trimOrNull(String value) {
		if (value == null) {
			return null;
		}
		String trimmed = value.trim();
		return trimmed.isEmpty() ? null : trimmed;
	}
}