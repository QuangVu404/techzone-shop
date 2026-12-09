package techzone.domain.catalog;

import java.util.List;

/**
 * Store materials as a serialized JSON array. Interpret the contents as domain collection values through the persistence adapter.
 */
public class MobileAccessory extends Product {
	private java.lang.String _accessoryType;
	private java.util.List<java.lang.String> _materials;

	public MobileAccessory() {
	}

	public MobileAccessory(long productId, String productName, String brandName, String category,
			String description, String imageUrl, boolean isActive) {
		super(productId, productName, brandName, category, description, imageUrl, isActive);
	}

	public MobileAccessory(long productId, String productName, String brandName, String category,
			String description, String imageUrl, boolean active, String accessoryType, java.util.List<String> materials) {
		super(productId, productName, brandName, category, description, imageUrl, active);
		_accessoryType = accessoryType;
		_materials = materials == null ? null : java.util.List.copyOf(materials);
	}

	public String getAccessoryType() { return _accessoryType; }

	public java.util.List<String> getMaterials() { return _materials; }

	@Override
	public String getSubtypeSummary() {
		String materials = (_materials == null || _materials.isEmpty())
				? null
				: String.join(", ", _materials);
		return joinSummary(getCategory(), _accessoryType, materials);
	}
}
