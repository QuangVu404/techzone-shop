package techzone.domain.customer;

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

	/**
	 * Validate the label and postal fields together before changing the address. Keep addressId and default selection.
	 */
	public void update(java.lang.String aLabel, java.lang.String aAddressLine, java.lang.String aWard, java.lang.String aDistrict, java.lang.String aProvinceOrCity, java.lang.String aPostalCode, java.lang.String aCountryCode) {
		throw new UnsupportedOperationException();
	}
}