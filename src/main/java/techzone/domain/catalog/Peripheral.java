package techzone.domain.catalog;

import java.util.List;

/**
 * Store connectionTypes as a serialized JSON array. Interpret the contents as domain collection values through the persistence adapter.
 */
public class Peripheral extends Product {
	private java.lang.String _peripheralType;
	private java.util.List<java.lang.String> _connectionTypes;

	public Peripheral() {
	}

	public Peripheral(long productId, String productName, String brandName, String category,
			String description, String imageUrl, boolean isActive) {
		super(productId, productName, brandName, category, description, imageUrl, isActive);
	}

	public Peripheral(long productId, String productName, String brandName, String category,
			String description, String imageUrl, boolean active, String peripheralType, java.util.List<String> connectionTypes) {
		super(productId, productName, brandName, category, description, imageUrl, active);
		_peripheralType = peripheralType;
		_connectionTypes = connectionTypes == null ? null : java.util.List.copyOf(connectionTypes);
	}

	public String getPeripheralType() { return _peripheralType; }

	public java.util.List<String> getConnectionTypes() { return _connectionTypes; }

	@Override
	public String getSubtypeSummary() {
		String connections = (_connectionTypes == null || _connectionTypes.isEmpty())
				? null
				: String.join(", ", _connectionTypes);
		return joinSummary(getCategory(), _peripheralType, connections);
	}
}
