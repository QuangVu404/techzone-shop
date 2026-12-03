package techzone.domain.catalog;

import java.math.BigDecimal;
import java.util.Vector;
import techzone.domain.catalog.TechnicalSpec;
import techzone.domain.catalog.CompatibilityRule;
import java.util.Collection;
import java.util.List;
import java.util.Objects;

public class ProductVariant {
	private long _variantId;
	private java.lang.String _sku;
	private java.lang.String _variantName;
	private BigDecimal _price;
	private BigDecimal _salePrice;
	private int _warrantyMonths;
	public Product _product;
	public Vector<TechnicalSpec> _technicalSpecs = new Vector<TechnicalSpec>();
	/**
	 * /**
	 *  * Derived collection of rules whose primaryVariant is this variant. Reuse compatibility_rule.primary_variant_id.
	 *  * /
	 */
	public Vector<CompatibilityRule> _defines = new Vector<CompatibilityRule>();

	public ProductVariant() {
	}

	public ProductVariant(long variantId, String sku, String variantName, BigDecimal price,
			BigDecimal salePrice, int warrantyMonths, Product product) {
		_variantId = variantId;
		_sku = Objects.requireNonNull(sku, "sku");
		_variantName = Objects.requireNonNull(variantName, "variantName");
		changePrice(price);
		setSalePrice(salePrice);
		if (warrantyMonths < 0) {
			throw new IllegalArgumentException("warrantyMonths must not be negative");
		}
		_warrantyMonths = warrantyMonths;
		_product = Objects.requireNonNull(product, "product");
	}

	public BigDecimal effectivePrice() {
		return _salePrice == null ? _price : _salePrice;
	}

	public void changePrice(BigDecimal aNewPrice) {
		Objects.requireNonNull(aNewPrice, "newPrice");
		if (aNewPrice.signum() < 0) {
			throw new IllegalArgumentException("price must not be negative");
		}
		if (_salePrice != null && _salePrice.compareTo(aNewPrice) > 0) {
			throw new IllegalArgumentException("sale price must not exceed price");
		}
		_price = aNewPrice;
	}

	public void setSalePrice(BigDecimal aNewSalePrice) {
		if (aNewSalePrice != null && (aNewSalePrice.signum() < 0 || aNewSalePrice.compareTo(_price) > 0)) {
			throw new IllegalArgumentException("sale price must be between zero and price");
		}
		this._salePrice = aNewSalePrice;
	}

	public void clearSalePrice() {
		_salePrice = null;
	}

	public long getVariantId() {
		return _variantId;
	}

	public String getSku() {
		return _sku;
	}

	public String getVariantName() {
		return _variantName;
	}

	public BigDecimal getPrice() {
		return _price;
	}

	public BigDecimal getSalePrice() {
		return _salePrice;
	}

	public int getWarrantyMonths() {
		return _warrantyMonths;
	}

	public Product getProduct() {
		return _product;
	}

	public List<TechnicalSpec> getTechnicalSpecs() {
		return List.copyOf(_technicalSpecs);
	}

	public void attachTo(Product product) {
		_product = Objects.requireNonNull(product, "product");
	}

	public void replaceTechnicalSpecs(Collection<TechnicalSpec> technicalSpecs) {
		_technicalSpecs.clear();
		for (TechnicalSpec spec : technicalSpecs) {
			TechnicalSpec nonNullSpec = Objects.requireNonNull(spec, "technicalSpec");
			nonNullSpec.attachTo(this);
			_technicalSpecs.add(nonNullSpec);
		}
	}
}
