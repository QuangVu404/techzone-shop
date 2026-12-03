package techzone.domain.discovery;

import java.util.UUID;
import java.time.Instant;
import techzone.domain.customer.Customer;
import java.math.BigDecimal;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Normalize requested capacity units to GB, validate numeric filters and bounds, and sort deterministically before paging.
 */
public class SearchRequest {
	private static final int MAX_QUERY_LENGTH = 255;
	private static final int MAX_FILTER_LENGTH = 2000;
	private static final int MAX_PAGE_SIZE = 100;
	private static final Pattern CAPACITY = Pattern.compile("^([0-9]+(?:[.,][0-9]+)?)\\s*(GB|TB)?$", Pattern.CASE_INSENSITIVE);
	private static final Set<String> SORTS = Set.of("relevance", "price_asc", "price_desc", "name_asc");

	private long _id;
	private UUID _requestId;
	private java.lang.String _queryText;
	private java.lang.String _filters;
	private java.lang.String _sortBy;
	private int _page;
	private Instant _requestedAt;
	private int _pageSize;
	public Customer _customer;

	public SearchRequest() {
	}

	public SearchRequest(long id, UUID requestId, String queryText, String filters, String sortBy,
			int page, Instant requestedAt, int pageSize, Customer customer) {
		if (id < 0) {
			throw new IllegalArgumentException("id must not be negative");
		}
		_id = id;
		_requestId = Objects.requireNonNull(requestId, "requestId");
		_queryText = normalizeText(queryText);
		_filters = filters == null ? "" : filters.trim();
		if (_filters.length() > MAX_FILTER_LENGTH) {
			throw new IllegalArgumentException("filters must not exceed " + MAX_FILTER_LENGTH + " characters");
		}
		_sortBy = normalizeSort(sortBy);
		if (page < 0) {
			throw new IllegalArgumentException("page must not be negative");
		}
		if (pageSize < 1 || pageSize > MAX_PAGE_SIZE) {
			throw new IllegalArgumentException("pageSize must be between 1 and " + MAX_PAGE_SIZE);
		}
		_page = page;
		_requestedAt = Objects.requireNonNull(requestedAt, "requestedAt");
		_pageSize = pageSize;
		_customer = customer;
		filterValues().forEach((key,value) -> {
			if (key.equals("minPrice") || key.equals("maxPrice") || key.endsWith(".min")) numericFilter(value,key);
		});
	}

	public static SearchRequest forCatalog(String queryText, Map<String, String> filters,
			String sortBy, int page, int pageSize) {
		return new SearchRequest(0, UUID.randomUUID(), queryText, encodeFilters(filters), sortBy,
				page, Instant.now(), pageSize, null);
	}

	public long offset() {
		return Math.multiplyExact((long) _page, _pageSize);
	}

	public static BigDecimal normalizeCapacityGb(String input) {
		if (input == null || input.isBlank()) {
			throw new IllegalArgumentException("capacity is required");
		}
		if (input.length() > 64) throw new IllegalArgumentException("capacity exceeds the supported range");
		Matcher matcher = CAPACITY.matcher(input.trim());
		if (!matcher.matches()) {
			throw new IllegalArgumentException("capacity must be a decimal value in GB or TB");
		}
		BigDecimal value = new BigDecimal(matcher.group(1).replace(',', '.'));
		if (value.signum() < 0) {
			throw new IllegalArgumentException("capacity must not be negative");
		}
		String unit = matcher.group(2);
		value = unit != null && unit.equalsIgnoreCase("TB") ? value.multiply(BigDecimal.valueOf(1000)) : value;
		value = numericFilter(value.toString(), "spec.capacity.min");
		if (value.scale() > 3 || value.compareTo(new BigDecimal("1000000000")) > 0)
			throw new IllegalArgumentException("capacity must be at most 1000000000 GB with at most three decimal places");
		return value;
	}

	/** Exact, bounded decimals before JDBC; no rounding or clamping. Price follows numeric(19,2). */
	public static BigDecimal numericFilter(String input, String field) {
		if (input == null || input.length() > 64) throw new IllegalArgumentException(field + " exceeds the supported numeric range");
		try {
			BigDecimal value = new BigDecimal(input);
			// Bound even zero/excess trailing zeros before normalization or plain-string allocation.
			if (value.signum() < 0 || value.precision() > 32 || value.scale() < -32 || value.scale() > 32)
				throw new IllegalArgumentException(field + " exceeds the supported numeric range");
			value = value.stripTrailingZeros();
			boolean price = field.equals("minPrice") || field.equals("maxPrice");
			int scale = price ? 2 : 6, integerDigits = price ? 17 : 13;
			if (value.scale() > scale || value.precision() - value.scale() > integerDigits)
				throw new IllegalArgumentException(field + " exceeds numeric(" + (integerDigits+scale) + "," + scale + ")");
			return price ? value.setScale(2) : value;
		} catch (NumberFormatException failure) {
			throw new IllegalArgumentException(field + " must be a decimal number", failure);
		}
	}

	public Map<String, String> filterValues() {
		if (_filters == null || _filters.isBlank()) {
			return Map.of();
		}
		Map<String, String> values = new LinkedHashMap<>();
		for (String pair : _filters.split("&")) {
			int separator = pair.indexOf('=');
			if (separator <= 0) {
				throw new IllegalArgumentException("invalid encoded filter");
			}
			String key = decode(pair.substring(0, separator));
			String value = decode(pair.substring(separator + 1));
			values.put(key, value);
		}
		return Collections.unmodifiableMap(values);
	}

	public long getId() {
		return _id;
	}

	public UUID getRequestId() {
		return _requestId;
	}

	public String getQueryText() {
		return _queryText;
	}

	public String getFilters() {
		return _filters;
	}

	public String getSortBy() {
		return _sortBy;
	}

	public int getPage() {
		return _page;
	}

	public Instant getRequestedAt() {
		return _requestedAt;
	}

	public int getPageSize() {
		return _pageSize;
	}

	public Customer getCustomer() {
		return _customer;
	}

	private static String normalizeText(String queryText) {
		if (queryText == null || queryText.isBlank()) {
			return "";
		}
		String normalized = java.text.Normalizer.normalize(queryText,java.text.Normalizer.Form.NFKC).strip().replaceAll("(?U)\\s+", " ");
		if (normalized.length() > MAX_QUERY_LENGTH) {
			throw new IllegalArgumentException("queryText must not exceed " + MAX_QUERY_LENGTH + " characters");
		}
		return normalized;
	}

	private static String normalizeSort(String sortBy) {
		String normalized = sortBy == null || sortBy.isBlank()
				? "relevance" : sortBy.trim().toLowerCase(Locale.ROOT);
		if (!SORTS.contains(normalized)) {
			throw new IllegalArgumentException("unsupported sort: " + normalized);
		}
		return normalized;
	}

	private static String encodeFilters(Map<String, String> filters) {
		if (filters == null || filters.isEmpty()) {
			return "";
		}
		StringBuilder encoded = new StringBuilder();
		filters.entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(entry -> {
			String key = Objects.requireNonNull(entry.getKey(), "filter key").trim();
			String value = Objects.requireNonNull(entry.getValue(), "filter value").trim();
			if (key.isEmpty() || value.isEmpty()) {
				throw new IllegalArgumentException("filter keys and values must not be blank");
			}
			if (encoded.length() > 0) {
				encoded.append('&');
			}
			encoded.append(URLEncoder.encode(key, StandardCharsets.UTF_8));
			encoded.append('=');
			encoded.append(URLEncoder.encode(value, StandardCharsets.UTF_8));
		});
		if (encoded.length() > MAX_FILTER_LENGTH) {
			throw new IllegalArgumentException("filters must not exceed " + MAX_FILTER_LENGTH + " characters");
		}
		return encoded.toString();
	}

	private static String decode(String value) {
		return URLDecoder.decode(value, StandardCharsets.UTF_8);
	}
}
