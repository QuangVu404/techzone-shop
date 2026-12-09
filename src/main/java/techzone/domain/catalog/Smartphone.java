package techzone.domain.catalog;

import java.util.List;

/**
 * Store biometricMethods as a serialized JSON array. Interpret the contents as domain collection values through the persistence adapter.
 */
public class Smartphone extends Product {
	private java.lang.String _operatingSystemFamily;
	private java.lang.String _formFactor;
	private java.util.List<java.lang.String> _biometricMethods;
	private java.lang.String _ipRating;

	public Smartphone() {
	}

	public Smartphone(long productId, String productName, String brandName, String category,
			String description, String imageUrl, boolean isActive) {
		super(productId, productName, brandName, category, description, imageUrl, isActive);
	}

	public Smartphone(long productId, String productName, String brandName, String category,
			String description, String imageUrl, boolean active, String operatingSystemFamily, String formFactor, java.util.List<String> biometricMethods, String ipRating) {
		super(productId, productName, brandName, category, description, imageUrl, active);
		_operatingSystemFamily = operatingSystemFamily;
		_formFactor = formFactor;
		_biometricMethods = biometricMethods == null ? null : java.util.List.copyOf(biometricMethods);
		_ipRating = ipRating;
	}

	public String getOperatingSystemFamily() { return _operatingSystemFamily; }

	public String getFormFactor() { return _formFactor; }

	public java.util.List<String> getBiometricMethods() { return _biometricMethods; }

	public String getIpRating() { return _ipRating; }

	@Override
	public String getSubtypeSummary() {
		return joinSummary(getCategory(), _operatingSystemFamily, _formFactor, _ipRating);
	}
}
