package techzone.domain.catalog;

/**
 * computerType and formFactor model the available catalog classification. isWorkstation indicates purpose across form factors. Model Laptop/DesktopComputer subtypes once distinct product-level behavior or specifications are confirmed. SKU-dependent values live under ProductVariant and TechnicalSpec.
 */
public class Computer extends Product {
	private java.lang.String _computerType;
	private java.lang.String _formFactor;
	private boolean _isWorkstation;

	public Computer() {
	}

	public Computer(long productId, String productName, String brandName, String category,
			String description, String imageUrl, boolean isActive) {
		super(productId, productName, brandName, category, description, imageUrl, isActive);
	}

	public Computer(long productId, String productName, String brandName, String category,
			String description, String imageUrl, boolean active, String computerType, String formFactor, boolean isWorkstation) {
		super(productId, productName, brandName, category, description, imageUrl, active);
		_computerType = computerType;
		_formFactor = formFactor;
		_isWorkstation = isWorkstation;
	}

	public String getComputerType() { return _computerType; }

	public String getFormFactor() { return _formFactor; }

	public boolean isWorkstation() { return _isWorkstation; }

	@Override
	public String getSubtypeSummary() {
		return joinSummary(getCategory(), _computerType, _formFactor, _isWorkstation ? "Workstation" : null);
	}
}
