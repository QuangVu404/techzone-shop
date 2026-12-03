package techzone.presentation.controller;

import techzone.application.service.SearchUseCase;
import techzone.application.service.CatalogSearchResult;
import java.util.List;
import techzone.domain.catalog.ProductVariant;
import techzone.domain.discovery.SearchRequest;
import techzone.domain.catalog.Product;
import techzone.domain.catalog.TechnicalSpec;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping(path = "/api/products", produces = MediaType.APPLICATION_JSON_VALUE)
public class SearchController {
	private final SearchUseCase _useCase;
	private final techzone.application.service.CatalogDisplayReader display;

	public SearchController(SearchUseCase useCase, techzone.application.service.CatalogDisplayReader display) {
		_useCase = useCase;
		this.display = display;
	}

	public java.util.List<ProductVariant> search(SearchRequest aRequest) {
		return _useCase.execute(aRequest);
	}

	public java.util.List<ProductVariant> compareVariants(List<java.lang.Long> aVariantIds) {
		return _useCase.compareVariants(aVariantIds);
	}

	public Product viewProduct(long aProductId) {
		return _useCase.viewProduct(aProductId);
	}

	@GetMapping
	public CatalogPage searchProducts(
			@RequestParam(defaultValue = "") String query,
			@RequestParam(required = false) String category,
			@RequestParam(required = false) String brand,
			@RequestParam(required = false) String minPrice,
			@RequestParam(required = false) String maxPrice,
			@RequestParam(required = false) String ramMin,
			@RequestParam(required = false) String storageMin,
			@RequestParam(required = false) Boolean inStock,
			@RequestParam(required = false) List<String> spec,
			@RequestParam(defaultValue = "relevance") String sort,
			@RequestParam(defaultValue = "0") int page,
			@RequestParam(defaultValue = "20") int size) {
		SearchRequest request = CatalogRequestParser.parse(query,category,brand,minPrice,maxPrice,ramMin,storageMin,inStock,spec,sort,page,size);
		CatalogSearchResult result = _useCase.executePage(request);
		List<VariantView> items = result.items().stream().map(VariantView::from).toList();
		return new CatalogPage(request.getPage(), request.getPageSize(), result.exactTotal(), items);
	}

	@GetMapping("/compare")
	public ComparisonView compareProducts(@RequestParam("variantId") List<Long> variantIds) {
		List<ProductVariant> variants = compareVariants(variantIds);
		return ComparisonView.from(variants);
	}

	@GetMapping("/{productId}")
	public ProductDetailView getProduct(@PathVariable long productId) {
		var details = display.read(productId);
		return new ProductDetailView(ProductView.from(details.product()), details.product().getVariants().stream()
				.map(VariantView::from).toList(), details.availability(), details.images(), details.sources());
	}

	public record CatalogPage(int page, int pageSize, Long total, List<VariantView> items) {
	}

	public record ProductView(long productId, String name, String brand, String category,
			String description, String imageUrl, Map<String,Object> attributes) {
		private static ProductView from(Product product) {
			Map<String,Object> attributes=new LinkedHashMap<>();
			if(product instanceof techzone.domain.catalog.Computer computer) {
				attributes.put("computerType",computer.getComputerType());
				attributes.put("formFactor",computer.getFormFactor());
				attributes.put("workstation",computer.isWorkstation());
			} else if(product instanceof techzone.domain.catalog.Smartphone phone) {
				attributes.put("operatingSystemFamily",phone.getOperatingSystemFamily());
				attributes.put("formFactor",phone.getFormFactor());
				attributes.put("biometricMethods",phone.getBiometricMethods());
				attributes.put("ipRating",phone.getIpRating());
			} else if(product instanceof techzone.domain.catalog.Peripheral peripheral) {
				attributes.put("peripheralType",peripheral.getPeripheralType());
				attributes.put("connectionTypes",peripheral.getConnectionTypes());
			} else if(product instanceof techzone.domain.catalog.MobileAccessory accessory) {
				attributes.put("accessoryType",accessory.getAccessoryType());
				attributes.put("materials",accessory.getMaterials());
			}
			attributes.values().removeIf(value -> value==null || value instanceof String text && text.isBlank()
					|| value instanceof java.util.Collection<?> collection && collection.isEmpty());
			return new ProductView(product.getProductId(), product.getProductName(), product.getBrandName(),
					product.getCategory(), product.getDescription(), product.getImageUrl(),Map.copyOf(attributes));
		}
	}

	public record TechnicalSpecView(String key, String value, String unit, String source, boolean verified) {
		private static TechnicalSpecView from(TechnicalSpec spec) {
			return new TechnicalSpecView(spec.getSpecKey(), spec.getSpecValue(), spec.getUnit(), spec.getSource(),spec.hasIntentionalVerification());
		}
	}

	public record VariantView(long variantId, String sku, String name, BigDecimal price,
			BigDecimal salePrice, BigDecimal effectivePrice, int warrantyMonths, ProductView product,
			List<TechnicalSpecView> specifications) {
		public static VariantView from(ProductVariant variant) {
			return new VariantView(variant.getVariantId(), variant.getSku(), variant.getVariantName(),
					variant.getPrice(), variant.getSalePrice(), variant.effectivePrice(), variant.getWarrantyMonths(),
					ProductView.from(variant.getProduct()),
					variant.getTechnicalSpecs().stream().map(TechnicalSpecView::from).toList());
		}
	}

	public record ProductDetailView(ProductView product, List<VariantView> variants,
			List<techzone.infrastructure.CatalogDisplayRepository.Availability> availability,
			List<techzone.infrastructure.CatalogDisplayRepository.Image> images,
			List<techzone.infrastructure.CatalogDisplayRepository.Source> sources) {
	}

	public record ComparisonView(List<VariantView> variants, List<ComparisonSpecRow> specificationRows) {
		private static ComparisonView from(List<ProductVariant> variants) {
			List<VariantView> variantViews = variants.stream().map(VariantView::from).toList();
			Set<SpecCoordinate> coordinates = new LinkedHashSet<>();
			List<Map<SpecCoordinate, TechnicalSpec>> specificationsByVariant = new ArrayList<>();
			for (ProductVariant variant : variants) {
				Map<SpecCoordinate, TechnicalSpec> specifications = new LinkedHashMap<>();
				for (TechnicalSpec specification : variant.getTechnicalSpecs()) {
					if (!TechnicalSpec.isTechnicalFactKey(specification.getSpecKey())) continue;
					SpecCoordinate coordinate = SpecCoordinate.from(specification);
					coordinates.add(coordinate);
					specifications.putIfAbsent(coordinate, specification);
				}
				specificationsByVariant.add(specifications);
			}

			List<ComparisonSpecRow> rows = coordinates.stream()
					.sorted(Comparator.comparing(SpecCoordinate::key)
							.thenComparing(SpecCoordinate::unit, Comparator.nullsFirst(String::compareTo)))
					.map(coordinate -> ComparisonSpecRow.from(coordinate, variants, specificationsByVariant))
					.toList();
			return new ComparisonView(variantViews, rows);
		}
	}

	public record ComparisonSpecRow(String key, String unit, List<ComparisonSpecValue> values) {
		private static ComparisonSpecRow from(SpecCoordinate coordinate, List<ProductVariant> variants,
				List<Map<SpecCoordinate, TechnicalSpec>> specificationsByVariant) {
			List<ComparisonSpecValue> values = new ArrayList<>();
			for (int index = 0; index < variants.size(); index++) {
				TechnicalSpec specification = specificationsByVariant.get(index).get(coordinate);
				values.add(ComparisonSpecValue.from(variants.get(index).getVariantId(), specification));
			}
			return new ComparisonSpecRow(coordinate.key(), coordinate.unit(), List.copyOf(values));
		}
	}

	public record ComparisonSpecValue(long variantId, String value, boolean known, String source, boolean verified) {
		private static final String UNKNOWN = "Chưa rõ";

		private static ComparisonSpecValue from(long variantId, TechnicalSpec specification) {
			return specification == null || specification.getSpecValue()==null || specification.getSpecValue().isBlank()
					? new ComparisonSpecValue(variantId, UNKNOWN, false, null, false)
					: new ComparisonSpecValue(variantId, specification.getSpecValue(), true,
							specification.getSource(), specification.hasIntentionalVerification());
		}
	}

	private record SpecCoordinate(String key, String unit) {
		private static SpecCoordinate from(TechnicalSpec specification) {
			String key = specification.getSpecKey().trim().toUpperCase(Locale.ROOT);
			String unit = specification.getUnit();
			unit = unit == null || unit.isBlank() ? null : unit.trim().toUpperCase(Locale.ROOT);
			return new SpecCoordinate(key, unit);
		}
	}
}
