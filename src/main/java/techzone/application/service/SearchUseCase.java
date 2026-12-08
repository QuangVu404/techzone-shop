package techzone.application.service;

import techzone.infrastructure.CatalogRepository;
import techzone.infrastructure.DiscoveryRepository;
import techzone.infrastructure.VectorIndex;
import java.util.Comparator;
import java.util.LinkedHashSet;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.ObjectProvider;
import java.util.List;
import techzone.domain.catalog.ProductVariant;
import techzone.domain.discovery.SearchRequest;
import techzone.domain.catalog.Product;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.TransactionException;

@Service
public class SearchUseCase {
	private static final Logger LOGGER = LoggerFactory.getLogger(SearchUseCase.class);

	private final CatalogRepository _catalogRepository;
	private final DiscoveryRepository _discoveryRepository;
	private final boolean logSearchRequests;
	private final CatalogSearchReader reader;
	private final VectorIndex textIndex;
	private final boolean semanticEnabled;
	private final int candidateLimit;
	private final String mode;

	public SearchUseCase(CatalogRepository catalogRepository, DiscoveryRepository discoveryRepository,
			boolean logSearchRequests) {
		this(catalogRepository,discoveryRepository,logSearchRequests,new CatalogSearchReader(catalogRepository),(VectorIndex)null,false,100,"HYBRID");
	}

	@Autowired
	public SearchUseCase(CatalogRepository catalog,DiscoveryRepository discovery,
			@Value("${techzone.discovery.log-search-requests:false}") boolean log,
			CatalogSearchReader reader,@Qualifier("uc01TextIndex") ObjectProvider<VectorIndex> index,
			@Value("${techzone.search.semantic.enabled:false}") boolean enabled,
			@Value("${techzone.search.candidate-limit:100}") int limit,
			@Value("${techzone.search.mode:HYBRID}") String mode) {
		this(catalog,discovery,log,reader,index.getIfAvailable(),enabled,limit,mode);
	}

	/** Explicit dependencies also allow the offline evaluator to run all three retrieval modes. */
	public SearchUseCase(CatalogRepository catalogRepository,DiscoveryRepository discoveryRepository,boolean logSearchRequests,
			CatalogSearchReader reader,VectorIndex textIndex,boolean enabled,int limit,String mode) {
		if(limit<1 || limit>1000 || !java.util.Set.of("KEYWORD","SEMANTIC","HYBRID").contains(mode))throw new IllegalArgumentException("Invalid retrieval policy");
		_catalogRepository = catalogRepository;
		_discoveryRepository = discoveryRepository;
		this.logSearchRequests = logSearchRequests;
		this.reader=reader;this.textIndex=textIndex;this.semanticEnabled=enabled;this.candidateLimit=limit;this.mode=mode;
	}

	public java.util.List<ProductVariant> execute(SearchRequest aRequest) {
		Objects.requireNonNull(aRequest, "request");
		List<ProductVariant> variants = _catalogRepository.findVariants(aRequest);
		logWhenPermitted(aRequest);
		return List.copyOf(variants);
	}

	public CatalogSearchResult executePage(SearchRequest request) {
		Objects.requireNonNull(request, "request");
		CatalogSearchResult result;
		if(!semanticEnabled || "KEYWORD".equals(mode) || request.getQueryText().isBlank() || !"relevance".equals(request.getSortBy())) {
			result=reader.keywordPage(request);
		} else {
			SearchRequest effectiveRequest=enrichNaturalFilters(request);
			try {
				if(textIndex==null)throw new IllegalStateException("UC01 text index is missing");
				List<Long> semantic=uniqueCandidates(textIndex.nearest(effectiveRequest.getQueryText(),candidateLimit));
				List<Long> keyword="SEMANTIC".equals(mode)?List.of():uniqueCandidates(_catalogRepository.findKeywordCandidateIds(effectiveRequest,candidateLimit));
				LinkedHashSet<Long> ids=new LinkedHashSet<>(keyword);ids.addAll(semantic);
				List<ProductVariant> live=reader.eligibleCandidates(List.copyOf(ids),effectiveRequest);
				if(live.isEmpty()) {
					SearchRequest relaxed=relaxToDomainIntent(effectiveRequest);
					if(relaxed!=null) {
						List<Long> rSemantic=uniqueCandidates(textIndex.nearest(relaxed.getQueryText(),candidateLimit));
						List<Long> rKeyword="SEMANTIC".equals(mode)?List.of():uniqueCandidates(_catalogRepository.findKeywordCandidateIds(relaxed,candidateLimit));
						LinkedHashSet<Long> rIds=new LinkedHashSet<>(rKeyword);rIds.addAll(rSemantic);
						live=reader.eligibleCandidates(List.copyOf(rIds),relaxed);
						if(live.isEmpty()) {
							SearchRequest categoryOnly=SearchRequest.forCatalog("",relaxed.filterValues(),relaxed.getSortBy(),relaxed.getPage(),relaxed.getPageSize());
							result=new CatalogSearchResult(reader.keywordPage(categoryOnly).items(),null);
							logWhenPermitted(request);
							return result;
						}
						keyword=rKeyword;semantic=rSemantic;effectiveRequest=relaxed;
					}
				}
				Map<Long,Double> scores=new LinkedHashMap<>();
				for(var ranking:List.of(keyword,semantic))for(int n=0;n<ranking.size();n++)scores.merge(ranking.get(n),1.0/(60+n+1),Double::sum);
				final String rankedQueryText=effectiveRequest.getQueryText();
				Comparator<ProductVariant> order=Comparator.<ProductVariant>comparingInt(v->v.getSku().equalsIgnoreCase(rankedQueryText)?0:1)
						.thenComparing(Comparator.comparingDouble((ProductVariant v)->scores.getOrDefault(v.getVariantId(),0.0)).reversed())
						.thenComparingLong(ProductVariant::getVariantId);
				result=new CatalogSearchResult(live.stream().sorted(order).skip(effectiveRequest.offset()).limit(effectiveRequest.getPageSize()).toList(),null);
			} catch(RuntimeException failure) {
				LOGGER.warn("UC01 text retrieval unavailable ({}); using keyword filters",failure.getClass().getSimpleName());
				result=reader.keywordPage(effectiveRequest);
			}
		}
		logWhenPermitted(request);
		return result;
	}

	private List<Long> uniqueCandidates(List<Long> candidates) {
		if(candidates==null || candidates.size()>candidateLimit)throw new IllegalStateException("Invalid candidate pool");
		LinkedHashSet<Long> ids=new LinkedHashSet<>();
		for(Long id:candidates) {if(id==null || id<=0)throw new IllegalStateException("Invalid candidate identity");ids.add(id);}
		return List.copyOf(ids);
	}

	private void logWhenPermitted(SearchRequest request) {
		if (logSearchRequests) {
			try {
				_discoveryRepository.saveSearchRequest(request);
			} catch (DataAccessException | TransactionException exception) {
				LOGGER.warn("Catalogue search succeeded but the permitted search request could not be logged", exception);
			}
		}
	}

	@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
	public java.util.List<ProductVariant> compareVariants(List<java.lang.Long> aVariantIds) {
		if (aVariantIds == null) {
			throw new IllegalArgumentException("variantId is required");
		}
		LinkedHashMap<Long, Boolean> orderedUniqueIds = new LinkedHashMap<>();
		for (Long variantId : aVariantIds) {
			if (variantId == null || variantId <= 0) {
				throw new IllegalArgumentException("variantId must be positive");
			}
			orderedUniqueIds.putIfAbsent(variantId, Boolean.TRUE);
		}
		if (orderedUniqueIds.size() < 2) {
			throw new IllegalArgumentException("At least two distinct variantId values are required");
		}
		List<Long> orderedIds = List.copyOf(orderedUniqueIds.keySet());
		Map<Long, ProductVariant> variantsById = new LinkedHashMap<>();
		for (ProductVariant variant : _catalogRepository.findVariantsByIds(orderedIds)) {
			variantsById.put(variant.getVariantId(), variant);
		}
		List<Long> missing = orderedIds.stream().filter(id -> !variantsById.containsKey(id)).toList();
		if (!missing.isEmpty()) {
			throw new CatalogNotFoundException("Variant is missing or its product is inactive: " + missing);
		}
		return orderedIds.stream().map(variantsById::get).toList();
	}

	public Product viewProduct(long aProductId) {
		if (aProductId <= 0) {
			throw new IllegalArgumentException("productId must be positive");
		}
		Product product = _catalogRepository.findProductDetails(aProductId);
		if (product == null) {
			throw new CatalogNotFoundException("Product is missing or inactive: " + aProductId);
		}
		return product;
	}

	private static final Pattern UNDER_PRICE = Pattern.compile("(?:dưới|tối đa|không quá|<=)\\s*(\\d+(?:[.,]\\d+)?)\\s*(triệu|tr|m|k|nghìn|ngàn)\\b", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
	private static final Pattern OVER_PRICE = Pattern.compile("(?:trên|từ|tối thiểu|>=)\\s*(\\d+(?:[.,]\\d+)?)\\s*(triệu|tr|m|k|nghìn|ngàn)\\b", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
	private static final Pattern AROUND_PRICE = Pattern.compile("(?:tầm|khoảng|quanh)\\s*(\\d+(?:[.,]\\d+)?)\\s*(triệu|tr|m)\\b", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
	private static final Pattern RAM_PHRASE = Pattern.compile("\\bram\\s*(?:từ|tối thiểu|>=)?\\s*(\\d+(?:[.,]\\d+)?)\\s*(gb|tb)\\b", Pattern.CASE_INSENSITIVE);
	private static final Pattern STORAGE_PHRASE = Pattern.compile("\\b(?:ssd|ổ cứng|lưu trữ|rom)\\s*(?:từ|tối thiểu|>=)?\\s*(\\d+(?:[.,]\\d+)?)\\s*(gb|tb)\\b", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

	private static SearchRequest enrichNaturalFilters(SearchRequest request) {
		String raw = request.getQueryText();
		if (raw == null || raw.isBlank()) return request;
		Map<String, String> filters = new LinkedHashMap<>(request.filterValues());
		boolean changed = false;
		String cleaned = raw;

		if (!filters.containsKey("maxPrice")) {
			Matcher m = UNDER_PRICE.matcher(cleaned);
			if (m.find()) {
				filters.put("maxPrice", toVnd(m.group(1), m.group(2)));
				cleaned = cleaned.replace(m.group(0), " ");
				changed = true;
			}
		}
		if (!filters.containsKey("minPrice")) {
			Matcher m = OVER_PRICE.matcher(cleaned);
			if (m.find()) {
				filters.put("minPrice", toVnd(m.group(1), m.group(2)));
				cleaned = cleaned.replace(m.group(0), " ");
				changed = true;
			}
		}
		if (!filters.containsKey("minPrice") && !filters.containsKey("maxPrice")) {
			Matcher m = AROUND_PRICE.matcher(cleaned);
			if (m.find()) {
				java.math.BigDecimal center = new java.math.BigDecimal(toVnd(m.group(1), m.group(2)));
				filters.put("minPrice", center.multiply(new java.math.BigDecimal("0.75")).setScale(0, java.math.RoundingMode.DOWN).toPlainString());
				filters.put("maxPrice", center.multiply(new java.math.BigDecimal("1.25")).setScale(0, java.math.RoundingMode.UP).toPlainString());
				cleaned = cleaned.replace(m.group(0), " ");
				changed = true;
			}
		}
		if (!filters.containsKey("spec.RAM.min")) {
			Matcher m = RAM_PHRASE.matcher(cleaned);
			if (m.find()) {
				filters.put("spec.RAM.min", SearchRequest.normalizeCapacityGb(m.group(1) + " " + m.group(2)).toPlainString());
				cleaned = cleaned.replace(m.group(0), " ");
				changed = true;
			}
		}
		if (!filters.containsKey("spec.STORAGE.min")) {
			Matcher m = STORAGE_PHRASE.matcher(cleaned);
			if (m.find()) {
				filters.put("spec.STORAGE.min", SearchRequest.normalizeCapacityGb(m.group(1) + " " + m.group(2)).toPlainString());
				cleaned = cleaned.replace(m.group(0), " ");
				changed = true;
			}
		}
		if (!changed) return request;
		String normalized = cleaned.replaceAll("\\s+", " ").trim();
		if (normalized.isEmpty()) normalized = raw;
		return SearchRequest.forCatalog(normalized, filters, request.getSortBy(), request.getPage(), request.getPageSize());
	}

	private static SearchRequest relaxToDomainIntent(SearchRequest request) {
		String raw = request.getQueryText();
		if (raw == null || raw.isBlank()) return null;
		String low = raw.toLowerCase(java.util.Locale.ROOT);
		Map<String, String> filters = new LinkedHashMap<>(request.filterValues());
		String inferredCategory = null;
		if (containsAny(low, "laptop", "macbook", "máy tính", "desktop", "all-in-one", "aio", "pc ")) {
			inferredCategory = "Computer";
		} else if (containsAny(low, "điện thoại", "smartphone", "iphone", "galaxy", "redmi")) {
			inferredCategory = "Smartphone";
		} else if (containsAny(low, "màn hình", "monitor", "chuột", "mouse", "bàn phím", "keyboard")) {
			inferredCategory = "Peripheral";
		} else if (containsAny(low, "pin dự phòng", "sạc dự phòng", "củ sạc", "adapter", "cáp sạc", "dây sạc")) {
			inferredCategory = "MobileAccessory";
		}
		String inferredBrand = null;
		for (var entry : Map.ofEntries(
				Map.entry("iphone", "Apple"), Map.entry("macbook", "Apple"), Map.entry("apple", "Apple"),
				Map.entry("asus", "ASUS"), Map.entry("acer", "Acer"), Map.entry("dell", "Dell"),
				Map.entry("hp", "HP"), Map.entry("msi", "MSI"), Map.entry("lenovo", "Lenovo"),
				Map.entry("samsung", "Samsung"), Map.entry("xiaomi", "Xiaomi"), Map.entry("oppo", "OPPO"),
				Map.entry("logitech", "Logitech"), Map.entry("razer", "Razer"), Map.entry("ugreen", "UGREEN"),
				Map.entry("anker", "Anker"), Map.entry("baseus", "Baseus"), Map.entry("xmobile", "Xmobile"),
				Map.entry("singpc", "SingPC")).entrySet()) {
			if (low.contains(entry.getKey())) {
				inferredBrand = entry.getValue();
				break;
			}
		}
		if (inferredCategory == null && inferredBrand == null) return null;
		if (inferredCategory != null && !filters.containsKey("category")) filters.put("category", inferredCategory);
		if (inferredBrand != null && !filters.containsKey("brand")) filters.put("brand", inferredBrand);
		String coreQuery = inferredBrand != null ? inferredBrand : switch (inferredCategory) {
			case "Computer" -> "laptop máy tính";
			case "Smartphone" -> "điện thoại smartphone";
			case "Peripheral" -> "màn hình chuột bàn phím";
			case "MobileAccessory" -> "sạc dự phòng củ sạc cáp";
			default -> raw;
		};
		return SearchRequest.forCatalog(coreQuery, filters, request.getSortBy(), request.getPage(), request.getPageSize());
	}

	private static boolean containsAny(String text, String... tokens) {
		for (String token : tokens) {
			if (text.contains(token)) return true;
		}
		return false;
	}

	private static String toVnd(String num, String unit) {
		java.math.BigDecimal value = new java.math.BigDecimal(num.replace(',', '.'));
		String u = unit.toLowerCase(java.util.Locale.ROOT);
		long mult = (u.startsWith("tr") || u.equals("m")) ? 1_000_000L : 1_000L;
		return value.multiply(java.math.BigDecimal.valueOf(mult)).setScale(0, java.math.RoundingMode.DOWN).toPlainString();
	}
}
