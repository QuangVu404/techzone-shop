package techzone.domain.catalog;

import java.util.Vector;
import java.util.Collection;
import java.util.List;
import java.util.Objects;

public abstract class Product {
	private long _productId;
	private java.lang.String _productName;
	private java.lang.String _brandName;
	private java.lang.String _category;
	private java.lang.String _description;
	private java.lang.String _imageUrl;
	private boolean _isActive;
	public Vector<ProductVariant> _variants = new Vector<ProductVariant>();

	protected Product() {
	}

	protected Product(long productId, String productName, String brandName, String category,
			String description, String imageUrl, boolean isActive) {
		_productId = productId;
		_productName = Objects.requireNonNull(productName, "productName");
		_brandName = brandName;
		_category = Objects.requireNonNull(category, "category");
		_description = description;
		_imageUrl = imageUrl;
		_isActive = isActive;
	}

	public void activate() {
		_isActive = true;
	}

	public void deactivate() {
		_isActive = false;
	}

	public long getProductId() {
		return _productId;
	}

	public String getProductName() {
		return _productName;
	}

	public String getBrandName() {
		return _brandName;
	}

	public String getCategory() {
		return _category;
	}

	public String getDescription() {
		return _description;
	}

	public String getImageUrl() {
		return _imageUrl;
	}

	public boolean isActive() {
		return _isActive;
	}

	public List<ProductVariant> getVariants() {
		return List.copyOf(_variants);
	}

	public String getSubtypeSummary() {
		return _category;
	}

	protected static String joinSummary(String fallback, String... parts) {
		java.util.List<String> tokens = new java.util.ArrayList<>();
		if (parts != null) {
			for (String part : parts) {
				if (part != null && !part.trim().isEmpty()) {
					tokens.add(part.trim());
				}
			}
		}
		return tokens.isEmpty() ? fallback : String.join(" / ", tokens);
	}

	public void replaceVariants(Collection<ProductVariant> variants) {
		_variants.clear();
		for (ProductVariant variant : variants) {
			ProductVariant nonNullVariant = Objects.requireNonNull(variant, "variant");
			nonNullVariant.attachTo(this);
			_variants.add(nonNullVariant);
		}
	}
}
